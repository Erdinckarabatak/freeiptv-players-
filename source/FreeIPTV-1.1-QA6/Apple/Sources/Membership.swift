import SwiftUI
import Foundation
import Security
import CryptoKit

enum SessionBox{
    static func read()throws->Login?{
        var q=ListStorage.key("cloud-login-1");q[kSecReturnData as String]=true
        var result:CFTypeRef?
        let rc=SecItemCopyMatching(q as CFDictionary,&result)
        if rc==errSecItemNotFound{return nil}
        guard rc==errSecSuccess,let data=result as? Data else{throw CatalogError.storage}
        return try JSONDecoder().decode(Login.self,from:data)
    }
    static func save(_ login:Login?)throws{
        let q=ListStorage.key("cloud-login-1")
        guard let login else{
            let rc=SecItemDelete(q as CFDictionary)
            guard rc==errSecSuccess || rc==errSecItemNotFound else{throw CatalogError.storage}
            return
        }
        let v:[String:Any]=[kSecValueData as String:try JSONEncoder().encode(login),kSecAttrAccessible as String:kSecAttrAccessibleWhenUnlockedThisDeviceOnly]
        var rc=SecItemUpdate(q as CFDictionary,v as CFDictionary)
        if rc==errSecItemNotFound{rc=SecItemAdd(q.merging(v){_,b in b} as CFDictionary,nil)}
        guard rc==errSecSuccess else{throw CatalogError.storage}
    }
}
@MainActor final class Membership:ObservableObject{
    @Published var signed=false
    @Published private(set) var ownerID=""
    @Published private(set) var cloudVerifiedAt:Date?
    @Published private(set) var cloudBoxBytes:Int?
    @Published private(set) var cloudRecoveryAt:Date?
    // Current rules cap the encrypted base64 box at 10 MiB. This is not the billing quota.
    static let cloudBoxLimit=10_485_760
    private func recordCloud(_ payloadBytes:Int) {
        guard !ownerID.isEmpty,payloadBytes>=0 else{return}
        let bytes=4*((payloadBytes+28+2)/3)
        guard bytes<=Self.cloudBoxLimit else{return}
        cloudVerifiedAt=Date();cloudBoxBytes=bytes
        let defaults=UserDefaults.standard
        defaults.set(cloudVerifiedAt,forKey:"sync.cloud.date."+ownerID)
        defaults.set(bytes,forKey:"sync.cloud.bytes."+ownerID)
    }
    private func loadCloudStatus(_ owner:String){
        let defaults=UserDefaults.standard
        cloudVerifiedAt=defaults.object(forKey:"sync.cloud.date."+owner) as? Date
        let bytes=defaults.integer(forKey:"sync.cloud.bytes."+owner)
        cloudBoxBytes=bytes>0 ? bytes:nil
    }
    private var rehydrate=false
    @Published var paired=false
    @Published var busy=false
    @Published var email=""
    @Published var message=""
    @Published var qrURL=""
    @Published var finishingQR=false
    private var receiver:Task<Void,Never>?
    @Published var pending=""
    private var showRequest=false
    @Published private(set) var linkCode=""
    private var linkUntil=Date.distantPast
    private var linkedID=""
    @Published var devices=[String:String]()
    @Published var conflict=false
    @Published private(set) var initial=false
    @Published private(set) var compact=false
    private var conflictRevision:String?
    private var edits:UInt64=0
    private var lastError:SyncError?
    private var parked=false
    private var wire=CloudWire()
    private var applying=false
    private var changedAt=Date.distantPast
    private var checkedAt=Date.distantPast
    private var ready=false
    enum Pause:String {case imported,oversized}
    @Published private(set) var pause:Pause?
    private func setPause(_ reason:Pause?){
        pause=reason
        UserDefaults.standard.set(reason?.rawValue,forKey:"sync.pause")
    }
    private var dirty:Bool{
        get{UserDefaults.standard.bool(forKey:"sync.pending")}
        set{UserDefaults.standard.set(newValue,forKey:"sync.pending")}
    }
    func changed(){
        guard signed,!applying else{return}
        dirty=true;edits &+= 1;changedAt=Date()
    }
    // A file may be from a different account. Never upload it on foreground,
    // or replace it with a pending cloud revision, without an explicit choice.
    func imported(_ s:ChannelStore){
        guard signed,!applying else{return}
        changed()
        setPause(.imported)
        conflict=false;conflictRevision=nil;lastError=nil
        message=s.t("Yedek bu cihaza alındı. Hesapla eşitleme duraklatıldı.","Backup imported locally. Account sync is paused.")
    }
    func prepare(_ s:ChannelStore)async{
        if ready{return}
        ready=true
        defer{presentRequest(s)}
        do{
            if let l=try SessionBox.read(){
                wire=CloudWire(session:l);showSession(l)
                cloudRecoveryAt=await Vault.shared.cloudRecoveryDate(l.owner)
                if let reason=UserDefaults.standard.string(forKey:"sync.pause").flatMap(Pause.init(rawValue:)){
                    pause=reason
                    message=reason == .imported ? s.t("Cihazdaki yedeğin eşitlenmesi bekliyor.","Local backup sync is paused.") : s.t(SyncError.tooLarge.tr,SyncError.tooLarge.en)
                }
                // Keychain can survive an app reinstall even when its library files do not.
                rehydrate = !initial && !dirty && s.state.accounts.isEmpty && !l.rev.isEmpty
                await poll(s,manual:true)
            }
        }catch{message=s.t("Oturum açılamadı.","Unable to read session.")}
    }
    func incoming(_ link:URL,_ s:ChannelStore){
        let text=link.absoluteString
        guard CloudWire.pairParts(text) != nil else{return}
        cancelQR()
        pending=text;showRequest=true
        presentRequest(s)
    }
    private func presentRequest(_ s:ChannelStore){
        guard showRequest,ready,!pending.isEmpty,!busy,!s.busy,!s.locked,!s.demo,s.player==nil else{return}
        showRequest=false
        s.panel = .account
    }
    private func clearLinkCode(){
        linkCode="";linkedID="";linkUntil = .distantPast
    }
    private func perform(_ s:ChannelStore,_ job:()async throws->Void)async{
        guard !busy,!s.demo else{return}
        busy=true;message=""
        defer{busy=false;presentRequest(s)}
        do{
            try await job()
            lastError=nil
        } catch is CancellationError {
            return
        } catch let problem as SyncError {
            lastError=problem
            if case .revoked=problem,paired{try? await detach(s)}
            if case .conflict=problem {conflict=true}
            if case .tooLarge=problem,signed{setPause(.oversized)}
            let prefix = signed && initial ? s.t("Giriş yapıldı. ","Signed in. ") : ""
            message=prefix+s.t(problem.tr,problem.en)
        } catch {
            message=s.t("İşlem tamamlanamadı. Bağlantı ve depolamayı kontrol et.","Failed. Check connection and storage.")
        }
    }
    private func showSession(_ login:Login){
        if ownerID != login.owner {loadCloudStatus(login.owner);cloudRecoveryAt=nil}
        ownerID=login.owner;email=login.mail;paired=login.paired;signed=true
        initial=login.initial==true;parked=login.parked==true;compact=login.compact==true
    }
    // Preserve verified sign-in across interrupted downloads. Existing keychain
    // sessions with no initial flag continue from their original revision.
    private func commit(initial:Bool,parked:Bool,compact:Bool)async throws{
        guard var login=await wire.session else{throw SyncError.login}
        login.initial=initial;login.parked=parked;login.compact=compact
        do {try SessionBox.save(login)} catch {throw SyncError.storage}
        await wire.checkpoint(login)
        showSession(login)
    }
    private func local(_ s:ChannelStore)async throws->(bytes:Data,compact:Bool){
        var snapshot=try await Vault.shared.snapshot(s.state,allowEmpty:true)
        // Never inherit an artwork omission just because a prior backup was compact.
        snapshot.artworkOmitted=nil
        let model=snapshot
        return try await Task.detached{
            do{
                let full=try Exchange.export(model,rebuildCatalog:true)
                if full.count<=7_864_250 {return (full,true)}
            }catch SyncError.tooLarge{}
            // A smaller transport copy never mutates the device library.
            let light=try Exchange.export(model,omitArtwork:true,rebuildCatalog:true)
            guard light.count<=7_864_250 else{throw SyncError.tooLarge}
            return (light,true)
        }.value
    }
    private func ensureCurrent(_ s:ChannelStore,_ serial:Int,_ changes:UInt64)throws{
        guard s.revision==serial,edits==changes,!s.busy,!s.demo,!s.locked,s.player==nil else{throw SyncError.libraryChanged}
    }
    private func apply(_ bytes:Data,_ s:ChannelStore,expected:Int,changes:UInt64)async throws->Bool{
        let b:LibraryBackup
        do {b=try await Task.detached{try AndroidImport.restore(bytes,password:"").validated(allowEmpty:true)}.value}
        catch {throw SyncError.invalid}
        try ensureCurrent(s,expected,changes)
        // Never substitute guest artwork or DVR data for another account.
        var next=b
        if !initial {
            if b.catalogRebuild==true {next=try await Vault.shared.retainingCatalog(next,from:s.state)}
            if b.artworkOmitted==true {next=try await Vault.shared.retainingArtwork(next,from:s.state)}
            // Android may switch the active viewer or rename a profile. Retain
            // local IDs for unique matches only. DVR files and reminders are
            // keyed by viewer ID and must never jump to the active viewer.
            let previous=Dictionary(grouping:s.state.viewers,by:{$0.historyOwner ?? $0.name})
            let incoming=Dictionary(grouping:next.state.viewers,by:{$0.historyOwner ?? $0.name})
            for index in next.state.viewers.indices {
                let viewer=next.state.viewers[index]
                let owner=viewer.historyOwner ?? viewer.name
                guard !owner.isEmpty,incoming[owner]?.count==1,
                      let matches=previous[owner],matches.count==1 else{continue}
                next.state.viewers[index].id=matches[0].id
            }
            next.state.plans=s.state.plans
        }
        try ensureCurrent(s,expected,changes)
        do {try await s.restore(next,fromAccount:true)}
        catch {throw SyncError.storage}
        if !s.state.accounts.isEmpty {clearLinkCode()}
        return b.catalogRebuild==true || b.artworkOmitted==true
    }
    private func finishSync(_ s:ChannelStore,changes:UInt64,omitted:Bool)async throws{
        let shouldBackup = !s.state.accounts.isEmpty && !paired && edits==changes
        try await commit(initial:false,parked:false,compact:omitted)
        if edits==changes{dirty=false}
        if pause != nil {setPause(nil)}
        conflict=false;conflictRevision=nil;rehydrate=false;checkedAt=Date()
        let count=s.state.accounts.count
        message=dirty ? s.t("Son değişikliklerin eşitlenmesi bekleniyor.","Recent changes are pending.") : s.t("Eşitlendi · \(count) IPTV hesabı","Synced · \(count) IPTV accounts")
        #if os(iOS)
        if shouldBackup {
            do {try await Vault.shared.saveFirstImport(s.state,owner:ownerID)}
            catch {
                message=s.t("Eşitlendi. Cihaz yedeği oluşturulamadı. Boş alanı kontrol et.","Synced. Device backup failed. Check available storage.")
                s.alert=message
            }
        }
        #endif
    }
    private func requireChoice(_ revision:String)throws->Never{
        conflictRevision=revision
        throw SyncError.conflict
    }
    private func firstSync(_ s:ChannelStore,choice:String)async throws{
        let serial=s.revision,changes=edits
        checkedAt=Date()
        message=s.t("Giriş yapıldı. Listelerin ve profillerin getiriliyor…","Signed in. Loading playlists and profiles…")
        let row=try await wire.fetch()
        try ensureCurrent(s,serial,changes)
        if row.bytes==nil && s.state.accounts.isEmpty {
            // An empty receiver must not claim the vault while the source
            // device is still preparing its first upload.
            conflict=false;conflictRevision=nil
            message=s.t("Giriş yapıldı. Diğer cihazdaki listelerin eşitlenmesi bekleniyor.","Signed in. Waiting for playlists from your other device.")
            return
        }
        if row.bytes==nil && (paired || choice=="cloud"){throw SyncError.libraryChanged}
        if !choice.isEmpty && conflictRevision != row.rev {try requireChoice(row.rev)}
        let hasLocalLibrary = !s.state.accounts.isEmpty || s.state.viewers.count>1 || s.viewer.pin != nil
        if row.bytes != nil && hasLocalLibrary && choice.isEmpty {
            try requireChoice(row.rev)
        }
        if choice=="local" && s.state.accounts.isEmpty{throw SyncError.libraryChanged}
        // Save the original guest library once. A retry after an interrupted
        // commit must not replace that copy with the newly downloaded library.
        if !parked {
            try await Vault.shared.park(s.state)
            try ensureCurrent(s,serial,changes)
        }
        if let bytes=row.bytes,choice != "local" {
            if !parked {try await commit(initial:true,parked:true,compact:false)}
            let omitted=try await apply(bytes,s,expected:serial,changes:changes)
            await wire.accept(row)
            try await finishSync(s,changes:changes,omitted:omitted)
            recordCloud(bytes.count)
        }else{
            let data=try await local(s)
            try ensureCurrent(s,serial,changes)
            try await wire.push(data.bytes,matching:row.etag)
            try await finishSync(s,changes:changes,omitted:data.compact)
            recordCloud(data.bytes.count)
        }
    }
    private func join(_ w:CloudWire,_ s:ChannelStore)async throws{
        guard !signed,!s.busy,!s.locked,s.player==nil,!s.demo else{throw SyncError.libraryChanged}
        wire=w
        do{try await commit(initial:true,parked:false,compact:false)}
        catch {wire=CloudWire();throw error}
        dirty=false;conflict=false;conflictRevision=nil
        cloudRecoveryAt=await Vault.shared.cloudRecoveryDate(ownerID)
        setPause(nil)
        if !pending.isEmpty {showRequest=true;return}
        try await firstSync(s,choice:"")
    }
    func signIn(_ s:ChannelStore,mail:String,password:String,create:Bool,resend:Bool=false)async{
        await perform(s){
            let w=CloudWire()
            message=s.t("Hesabın doğrulanıyor…","Verifying your account…")
            if resend{try await w.resend(mail,password);throw SyncError.verify}
            try await w.login(mail,password,signUp:create)
            try await join(w,s)
        }
    }
    func poll(_ s:ChannelStore,manual:Bool=false,choice:String="",resume:Bool=false)async{
        if !linkCode.isEmpty && Date()>=linkUntil {clearLinkCode()}
        presentRequest(s)
        guard signed,!busy,!s.busy,!s.demo,!s.locked,s.player==nil else{return}
        if pause != nil {
            guard resume || !choice.isEmpty else{return}
            setPause(nil)
        }
        // Wait for the owner to review an incoming request before updating
        // the library, which can dismiss the account sheet or require a PIN.
        if !pending.isEmpty && s.panel == .account && choice.isEmpty && !resume{return}
        if conflict && choice.isEmpty{return}
        if !manual {
            guard !conflict,s.detail==nil,s.panel==nil || ((initial || !linkCode.isEmpty) && (s.panel == .account || s.panel == .settings || s.panel == .qr)) else{return}
            let elapsed=Date().timeIntervalSince(checkedAt)
            let interval:TimeInterval = !linkCode.isEmpty ? 4 : (initial ? 12:30)
            if let lastError {
                switch lastError {
                case .tooLarge,.storage,.invalid,.expiredSession,.access,.revoked,.unconfigured:
                    guard dirty,changedAt>checkedAt else{return}
                case .retryLater:guard elapsed>120 else{return}
                default:guard elapsed>=interval else{return}
                }
            }
            guard (dirty && Date().timeIntervalSince(changedAt)>3) || elapsed>=interval else{return}
        }
        checkedAt=Date()
        await perform(s){
            if initial {try await firstSync(s,choice:choice);return}
            let serial=s.revision,changes=edits
            let rev=try await wire.revision()
            try ensureCurrent(s,serial,changes)
            var matching:String?
            var omitted=compact
            let previousRevision=await wire.session?.rev
            if rev != previousRevision || (rehydrate && !dirty && s.state.accounts.isEmpty && !rev.isEmpty){
                if choice.isEmpty && (dirty || (!linkCode.isEmpty && !s.state.accounts.isEmpty)) {
                    // Keep this decision pending across relaunches as well.
                    dirty=true
                    try requireChoice(rev)
                }
                let row=try await wire.fetch()
                try ensureCurrent(s,serial,changes)
                if !choice.isEmpty && conflictRevision != row.rev {try requireChoice(row.rev)}
                if choice != "local" {
                    guard let bytes=row.bytes else{throw SyncError.invalid}
                    if dirty{try await Vault.shared.parkConflict(s.state)}
                    omitted=try await apply(bytes,s,expected:serial,changes:changes)
                    await wire.accept(row)
                    try await finishSync(s,changes:changes,omitted:omitted)
                    recordCloud(bytes.count)
                    return
                }
                matching=row.etag
            }
            if dirty {
                let value=try await local(s)
                try ensureCurrent(s,serial,changes)
                try await wire.push(value.bytes,matching:matching)
                omitted=value.compact
                try await finishSync(s,changes:changes,omitted:omitted)
                recordCloud(value.bytes.count)
                return
            }
            try await finishSync(s,changes:changes,omitted:omitted)
        }
    }
    func backupNow(_ s:ChannelStore)async{
        guard signed,!busy,!s.busy,!s.demo,!s.locked,s.player==nil,!conflict,pause==nil else{return}
        if !initial {changed()}
        await poll(s,manual:true)
    }
    func restoreCloud(_ s:ChannelStore)async{
        guard signed,!initial,!busy,!s.busy,!s.demo,!s.locked,s.player==nil,!conflict,pause==nil else{return}
        await perform(s){
            let serial=s.revision,changes=edits
            let row=try await wire.fetch()
            guard let bytes=row.bytes else{throw SyncError.invalid}
            try ensureCurrent(s,serial,changes)
            try await Vault.shared.saveCloudRecovery(s.state,owner:ownerID)
            cloudRecoveryAt=await Vault.shared.cloudRecoveryDate(ownerID)
            try ensureCurrent(s,serial,changes)
            let omitted=try await apply(bytes,s,expected:serial,changes:changes)
            await wire.accept(row)
            try await finishSync(s,changes:changes,omitted:omitted)
            recordCloud(bytes.count)
        }
    }
    func undoCloudRestore(_ s:ChannelStore)async{
        guard signed,!initial,!busy,!s.busy,!s.demo,!s.locked,s.player==nil,cloudRecoveryAt != nil else{return}
        await perform(s){
            let serial=s.revision,changes=edits
            let copy=try await Vault.shared.cloudRecovery(ownerID)
            try ensureCurrent(s,serial,changes)
            // Persist the pause before replacing local data. A relaunch cannot upload
            // the older copy without a separate user decision.
            setPause(.imported)
            changed()
            conflict=false;conflictRevision=nil
            try await s.restore(copy,fromAccount:true,preserveCurrent:true)
            message=s.t("Önceki cihaz kopyası geri alındı. Bulut eşitlemesi duraklatıldı.","Previous device copy restored. Cloud sync is paused.")
        }
    }
    private func detach(_ s:ChannelStore)async throws{
        applying=true
        defer{applying=false}
        let keepCurrent=initial && !parked
        if !keepCurrent && dirty {try await Vault.shared.parkConflict(s.state)}
        let old=s.state.accounts
        let guest:DirectoryState
        if keepCurrent {guest=s.state}
        else{
            guest=try await Vault.shared.guest()
            s.revision+=1;try await Vault.shared.save(guest,s.revision)
        }
        try SessionBox.save(nil);signed=false;paired=false;email="";dirty=false
        ownerID="";cloudRecoveryAt=nil;rehydrate=false;initial=false;parked=false;compact=false;conflictRevision=nil;lastError=nil
        setPause(nil);clearLinkCode();showRequest=false
        devices=[:];pending="";conflict=false;wire=CloudWire()
        if keepCurrent {s.panel=nil;return}
        s.state=guest;s.catalog=Catalog([]);s.guide=[:];s.panel=nil;s.change(.home)
        s.locked=guest.current.pin != nil || guest.viewers.count>1
        if s.locked{s.panel = .profiles}else{await s.activate(guest.active)}
        for a in old where !guest.accounts.contains(where:{$0.id==a.id}){await Vault.shared.discard(a.id)}
    }
    func signOut(_ s:ChannelStore)async{
        await perform(s){
            if paired,let uid=await wire.session?.uid {try? await wire.revoke(uid)}
            try await detach(s)
        }
    }
    func cancelQR(){
        guard !finishingQR else{return}
        receiver?.cancel()
        qrURL=""
    }
    func beginQR(_ s:ChannelStore) {
        guard receiver==nil,!signed,!busy,!s.demo,pending.isEmpty else{return}
        message=""
        receiver=Task { @MainActor in
            defer{receiver=nil;qrURL="";finishingQR=false}
            await perform(s){
                let w=CloudWire()
                try Task.checkCancellation()
                let url=try await w.pairStart()
                var acquired=false
                defer{if !acquired {Task{await w.discardReceiver(url)}}}
                try Task.checkCancellation()
                guard CloudWire.pairParts(url) != nil else{throw SyncError.invalid}
                qrURL=url
                let expiry=Date().addingTimeInterval(295)
                while Date()<expiry {
                    try await Task.sleep(for:.seconds(2))
                    try Task.checkCancellation()
                    if try await w.finishPair(url){
                        acquired=true
                        if Task.isCancelled {
                            if !signed,let uid=await w.session?.uid {try? await w.revoke(uid)}
                            return
                        }
                        finishingQR=true;qrURL=""
                        do{try await join(w,s)}
                        catch{
                            if !signed,let uid=await w.session?.uid {try? await w.revoke(uid)}
                            throw error
                        }
                        return
                    }
                }
                throw SyncError.expired
            }
            if Task.isCancelled && !finishingQR {message=""}
        }
    }
    func authorize(_ s:ChannelStore,label:String,request:String)async{
        await perform(s){
            // The owner is already verified even while waiting for the first
            // upload. A linked device is never allowed to grant access.
            guard let login=await wire.session,login.uid==ownerID,login.owner==ownerID,
                  signed,!paired,!ownerID.isEmpty,!s.locked,!s.busy,s.player==nil,
                  request==pending,let (nonce,device,_)=CloudWire.pairParts(request) else{throw SyncError.invalid}
            let name=label.trim.isEmpty ? "Android":String(label.trim.prefix(50))
            try await wire.approve(request,label:name)
            if pending==request {pending=""}
            devices[device]=name
            // Android can confirm the recipient before publishing its local
            // provider credentials. This code is independent of the QR prefix.
            let challenge=Data(("freeiptv/confirm/"+nonce.lowercased()+"/"+login.owner).utf8)
            linkCode=SHA256.hash(data:challenge).prefix(3).map{String(format:"%02X",$0)}.joined()
            linkedID=device;linkUntil=Date().addingTimeInterval(300)
            checkedAt=Date()
            message=s.t("Cihaza izin verildi.","Device approved.")
        }
    }
    func list(_ s:ChannelStore,remove:String?=nil)async{
        await perform(s){
            if let remove{
                try await wire.revoke(remove)
                if remove==linkedID {clearLinkCode()}
            }
            devices=try await wire.devices()
        }
    }
}
struct AccountScreen:View{
    @EnvironmentObject var s:ChannelStore
    @ObservedObject var m:Membership
    var showPair=false
    @State private var requested=false
    @State private var useMail=false
    @State private var mail=""
    @State private var password=""
    @State private var label="Android"
    @State private var confirm=false
    @State private var resumeSync=false
    @State private var restoreCloud=false
    @State private var undoCloud=false
    var body:some View {
        Form{
            if m.signed {
                Section(s.t("FreeIPTV hesabı","FreeIPTV account")){
                    if m.busy {ProgressView()}
                    if !m.message.isEmpty {Text(m.message).foregroundStyle(Ink.gold)}
                    connected
                }
            }else if showPair && !useMail && m.pending.isEmpty {
                receive
            }else{
                Section(showPair ? s.t("Mevcut hesabım","Existing account"):s.t("FreeIPTV hesabı","FreeIPTV account")){
                    if m.busy{ProgressView()}
                    if !m.message.isEmpty {Text(m.message).foregroundStyle(Ink.gold)}
                    fields
                }
            }
        }.onAppear{
            if showPair && !requested && !m.signed && m.pending.isEmpty{
                requested=true;m.beginQR(s)
            }
        }.onDisappear{if showPair{m.cancelQR()};password=""}
        .confirmationDialog(s.t("Misafir listesi geri yüklenecek. Önce eşitle.","Your previous guest data will return. Sync first."),isPresented:$confirm,titleVisibility:.visible){
            Button(s.t("Çıkış yap","Sign out"),role:.destructive){Task{await m.signOut(s)}}
        }
        .confirmationDialog(s.t("Bu yedek hesabına yüklenebilir ve diğer cihazlardaki listelerin yerini alabilir. Eşitlemeye devam edilsin mi?","This backup may be uploaded to your account and replace playlists on your other devices. Resume sync?"),isPresented:$resumeSync,titleVisibility:.visible){
            Button(s.t("Eşitlemeye devam et","Resume sync")){Task{await m.poll(s,manual:true,resume:true)}}
            Button(s.t("Cihazda tut","Keep on device"),role:.cancel){}
        }
        .confirmationDialog(s.t("Bulut kopyası bu cihazdaki listeleri ve izleme geçmişini değiştirecek. Önce güvenli yerel kurtarma kopyası oluşturulacak.","The cloud copy will replace local playlists and watch history. A protected local recovery copy will be saved first."),isPresented:$restoreCloud,titleVisibility:.visible){
            Button(s.t("Buluttan geri yükle","Restore from cloud"),role:.destructive){Task{await m.restoreCloud(s)}}
            Button(s.t("İptal","Cancel"),role:.cancel){}
        }
        .confirmationDialog(s.t("Bulut geri yüklenmeden önceki cihaz kopyası geri gelecek. Buluta otomatik gönderilmeyecek.","The copy from before cloud restore will return to this device. It will not upload automatically."),isPresented:$undoCloud,titleVisibility:.visible){
            Button(s.t("Önceki cihaz kopyasını geri al","Recover previous local copy"),role:.destructive){Task{await m.undoCloudRestore(s)}}
            Button(s.t("İptal","Cancel"),role:.cancel){}
        }
    }
    @ViewBuilder var receive:some View {
        Section {
            VStack(spacing:12){
                Text(s.t("Android hesabımı getir","Connect my Android account"))
                    .font(.headline).foregroundStyle(Ink.gold).accessibilityIdentifier("qr-account")
                if m.finishingQR{
                    ProgressView(s.t("Listelerin getiriliyor…","Loading your playlists…"))
                }else if let parts=CloudWire.pairParts(m.qrURL){
                    Text(s.t("Kodu, FreeIPTV hesabının açık olduğu telefonun kamerasıyla tara.","Use the camera on the phone signed in to FreeIPTV.")).font(.subheadline)
                    QR(url:m.qrURL).accessibilityElement(children:.ignore)
                        .accessibilityLabel(s.t("Hesap eşleştirme kodu","Account pairing QR code")).accessibilityIdentifier("qr-symbol")
                    Text(parts.0.prefix(6).uppercased()).font(.title2.monospaced().bold()).foregroundStyle(Ink.gold)
                        .privacySensitive().accessibilityIdentifier("qr-compare")
                    Text(s.t("İki ekrandaki kod aynıysa Android’de “Cihaza izin ver”e dokun.","If both codes match, tap “Approve device” on Android.")).font(.subheadline)
                    Text(s.t("5 dakika geçerli. Kodu paylaşma.","Valid for 5 minutes. Keep this code private.")).font(.caption).foregroundStyle(.secondary)
                }else if m.busy || !requested{
                    ProgressView(s.t("Kod hazırlanıyor…","Preparing code…"))
                }else{
                    if !m.message.isEmpty {Text(m.message).font(.subheadline)}
                    Button(s.t("Yeni kod al","Get a new code")){m.beginQR(s)}.accessibilityIdentifier("qr-retry")
                }
            }.multilineTextAlignment(.center).frame(maxWidth:.infinity).padding(.vertical,8)
        }
        if !m.finishingQR{
            Section {
                Button{m.cancelQR();useMail=true}label:{
                    Label(s.t("Mevcut hesabımla giriş yap","Sign in with my existing account"),systemImage:"envelope")
                }.accessibilityIdentifier("qr-use-email")
            } footer:{
                Text(s.t("Kamera FreeIPTV’yi açmazsa aynı e-posta ve FreeIPTV parolanla giriş yap. Sunucu adresi gerekmez.","If the camera cannot open FreeIPTV, sign in with the same email and FreeIPTV password. No server URL is needed."))
            }
        }
    }
    func submit(_ create:Bool,_ resend:Bool=false){
        let p=password,addr=mail;password=""
        Task{await m.signIn(s,mail:addr,password:p,create:create,resend:resend)}
    }
    @ViewBuilder var fields:some View{
        if !m.pending.isEmpty{
            Text(s.t("Cihaza izin vermek için kendi FreeIPTV hesabına giriş yap. Sonra iki cihazdaki kodu karşılaştır.","Sign in to your FreeIPTV account to approve the other device. Then compare the codes.")).font(.subheadline)
        }else if showPair{
            Text(s.t("Android’de eşitlediğin FreeIPTV hesabının e-postasını ve parolasını gir.","Use the email and password of the FreeIPTV account synced on Android.")).font(.subheadline)
        }else{
        Text(s.t("Android’de kullandığın FreeIPTV hesabıyla giriş yap. Listelerin, IPTV hesapların, profillerin, favorilerin ve ayarların otomatik gelir.","Sign in with the same FreeIPTV account you use on Android. Your playlists, IPTV accounts, profiles, favorites and settings load automatically.")).font(.subheadline)
        }
        TextField(s.t("E-posta","Email"),text:$mail).textInputAutocapitalization(.never).autocorrectionDisabled().accessibilityIdentifier("account-mail")
        SecureField(s.t("Parola · en az 10 karakter","Password · 10+ characters"),text:$password).accessibilityIdentifier("account-secret")
        Group{
            Button(s.t("Giriş yap","Sign in")){submit(false)}.accessibilityIdentifier("account-login")
            if !showPair && m.pending.isEmpty{
            Button(s.t("Hesap oluştur","Create account")){submit(true)}
            Button(s.t("Doğrulama e-postasını tekrar gönder","Resend verification")){submit(false,true)}
            }
        }.disabled(m.busy || password.utf16.count<10 || !mail.contains("@"))
        if showPair && m.pending.isEmpty{
            Button(s.t("QR koduna dön","Back to QR")){password="";useMail=false;m.beginQR(s)}.disabled(m.busy).accessibilityIdentifier("qr-return")
        }else if m.pending.isEmpty{
            NavigationLink{QRChoices()}label:{Text(s.t("Telefonla eşleştir","Pair with phone"))}.disabled(m.busy).accessibilityIdentifier("account-qr")
            Button(s.t("Misafir olarak devam et","Continue as guest")){s.panel=nil}.disabled(m.busy)
        }else{
            Button(s.t("İptal","Cancel")){m.pending="";s.panel=nil}.disabled(m.busy)
        }
    }
    @ViewBuilder var connected:some View{
        Text(m.paired ? s.t("Bağlı cihaz","Linked device"):m.email).privacySensitive().accessibilityIdentifier("account-connected")
        if !m.paired {
            approval.disabled(m.busy || s.busy)
        }else if !m.pending.isEmpty {
            Text(s.t("Yeni cihazlara yalnızca ana hesap izin verebilir.","Only the account owner can approve a device."))
            Button(s.t("Kapat","Close")){m.pending=""}
        }
        VStack(alignment:.leading,spacing:5) {
            Label(s.t("Bulut yedeği","Cloud backup"),systemImage:"icloud").font(.headline)
            if let date=m.cloudVerifiedAt {
                Text(s.t("Son doğrulanan kopya: ","Last verified copy: ")+date.formatted(date:.abbreviated,time:.shortened))
            }else{Text(s.t("Henüz bu cihazda doğrulanmış yedek yok.","No backup verified on this device yet."))}
            if let bytes=m.cloudBoxBytes {
                Text(s.t("Şifreli kopya: ","Encrypted copy: ")+ByteCountFormatter.string(fromByteCount:Int64(bytes),countStyle:.binary))
            }
            Text(s.t("Bir yedek için teknik sınır: 10 MiB (şifreli veri). Hesap paket kotası farklıdır.","Technical limit per encrypted backup: 10 MiB. Account quota is separate."))
            Text(s.t("IPTV girişleri, canlı kanallar, favoriler ve izleme konumları eşitlenir. Film ve dizi katalogları sunucudan yeniden alınır.","IPTV logins, live channels, favorites and progress sync. Movie and series catalogs reload from their providers."))
        }.font(.caption).foregroundStyle(.secondary)
        if m.compact && !m.conflict && !m.busy {
            Text(s.t("Film ve dizi katalogları yeniden alınır; bazı görseller yerelde kalabilir.","Movies and series reload from the provider; some artwork may remain local.")).font(.caption)
        }
        Group{
            if m.conflict{
                Text(s.t("Bulutu seçersen bu cihazın listeleri değişir. Bu cihazı seçersen diğer cihazlardaki listeler değişir. Listeler birleştirilmez.","The cloud copy replaces this device’s playlists. The local copy replaces the playlists on your other devices. The copies will not be merged.")).font(.caption)
                Button(s.t("Buluttaki kopyayı kullan","Keep cloud version")){Task{await m.poll(s,manual:true,choice:"cloud")}}
                if !s.state.accounts.isEmpty {
                    Button(s.t("Yerel kopyayı kullan","Keep local version")){Task{await m.poll(s,manual:true,choice:"local")}}
                }
            }else if let reason=m.pause {
                Text(reason == .imported
                    ? s.t("Yedek yalnızca bu cihazda. Hesapla eşitlemek için onay ver.","This backup is only on this device. Confirm to sync it to your account.")
                    : s.t("Kayıtlar bu cihazda korundu. Eşitleme boyut sınırında durdu.","Data remains on this device. Sync paused at the size limit."))
                    .font(.footnote).accessibilityIdentifier("sync-paused")
                Button(s.t("Eşitlemeye devam et","Resume sync")){resumeSync=true}.accessibilityIdentifier("sync-resume")
            }else{
                Button(s.t("Şimdi yedekle","Back up now")){Task{await m.backupNow(s)}}.accessibilityIdentifier("cloud-backup-now")
                Button(s.t("Şimdi eşitle","Sync now")){Task{await m.poll(s,manual:true)}}
                Button(s.t("Buluttan geri yükle","Restore from cloud")){restoreCloud=true}
                    .disabled(m.initial || s.busy).accessibilityIdentifier("cloud-restore")
            }
            if let recovery=m.cloudRecoveryAt,!m.initial {
                Text(s.t("Yerel kurtarma kopyası: ","Local recovery copy: ")+recovery.formatted(date:.abbreviated,time:.shortened)).font(.caption).foregroundStyle(.secondary)
                Button(s.t("Önceki cihaz kopyasını geri al","Recover previous local copy")){undoCloud=true}
                    .accessibilityIdentifier("cloud-recovery")
            }
            if !m.paired {
                Button(s.t("QR ile bağlanan cihazlar","QR-linked devices")){Task{await m.list(s)}}
                ForEach(m.devices.keys.sorted(),id:\.self){id in
                    Button((m.devices[id] ?? "")+" · "+s.t("Erişimi kaldır","Revoke"),role:.destructive){Task{await m.list(s,remove:id)}}
                }
            }
            Button(s.t("Çıkış yap","Sign out"),role:.destructive){confirm=true}
        }.disabled(m.busy)
    }
    @ViewBuilder var approval:some View {
        let request=m.pending
        if let parts=CloudWire.pairParts(request){
            Text(s.t("Yalnızca iki ekrandaki kod aynıysa kendi cihazına izin ver. Bağlanan cihaz kayıtlı IPTV girişlerine erişebilir ve listeleri değiştirebilir.","Only approve your own device if both screens show the same code. It can access saved IPTV credentials and change playlists."))
                .font(.footnote)
            Text(parts.0.prefix(6).uppercased()).font(.title.monospaced().bold())
                .privacySensitive().accessibilityIdentifier("approve-compare")
            TextField(s.t("Cihaz adı","Device name"),text:$label)
            Button(s.t("Cihaza izin ver","Approve device")){Task{await m.authorize(s,label:label,request:request)}}
                .accessibilityIdentifier("approve-device")
            Button(s.t("Reddet","Deny")){m.pending=""}.accessibilityIdentifier("deny-device")
        }else if !m.linkCode.isEmpty {
            Text(s.t("Bağlantı kodu","Link code")).font(.headline)
            Text(m.linkCode).font(.title.monospaced().bold()).foregroundStyle(Ink.gold)
                .privacySensitive().accessibilityIdentifier("approved-link-code")
            Text(s.t("Android’de bağlantı kodu çıkarsa karşılaştır. Aynıysa Android’de “Kodlar aynı, eşitle”ye dokun. İki uygulamayı açık tut.","If Android shows a link code, compare it here. If it matches, tap “Codes match, sync” on Android. Keep both apps open."))
                .font(.footnote)
        }else if s.state.accounts.isEmpty && m.pause==nil && !m.conflict {
            #if os(iOS)
            Text(s.t("Android’den aktar","Transfer from Android")).font(.headline)
            Text(s.t("Android’de Ayarlar → Tümü → FreeIPTV hesabı → iPhone ile eşleştir’i aç. Kodu bu cihazın Kamera uygulamasıyla tara ve FreeIPTV’yi aç.","On Android go to Settings → All → FreeIPTV account → Pair with iPhone. Scan the code with this device’s Camera app and open FreeIPTV."))
                .font(.footnote).accessibilityIdentifier("android-transfer-guide")
            #endif
        }
    }
}
