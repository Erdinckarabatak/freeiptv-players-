import Foundation
import SwiftUI

enum SectionID:Int,CaseIterable,Identifiable {
    case home,live,guide,sports,movies,series,favorites,history,recordings
    var id:Int {rawValue}
    var icon:String {["house.fill","tv.fill","calendar","trophy.fill","film.fill","rectangle.stack.fill","star.fill","clock.fill","record.circle"][rawValue]}
    func label(_ en:Bool)->String { (en ? ["Home","Live TV","Guide","Sports","Movies","Series","Favorites","Recent","DVR"]:["Ana Sayfa","Canlı TV","Rehber","Spor","Filmler","Diziler","Favoriler","Son","DVR"])[rawValue] }
    var kind:Kind? {
        switch self {case .movies:return .movie;case .series:return .series;case .live,.guide,.sports:return .live;default:return nil}
    }
}
extension String {
    var folded:String {folding(options:[.caseInsensitive,.diacriticInsensitive],locale:Locale(identifier:"tr_TR")).lowercased().replacingOccurrences(of:"ı",with:"i")}
    var trim:String {trimmingCharacters(in:.whitespacesAndNewlines)}
}
enum Panel:String,Identifiable {case qr,backup,account,add,settings,profiles,groups,info,share;var id:String{rawValue}}
@MainActor final class ChannelStore:ObservableObject {
    let membership=Membership()
    @Published var state=DirectoryState()
    @Published var catalog=Catalog([])
    @Published var tab=SectionID.home
    @Published var panel:Panel?
    @Published var busy=false
    @Published private(set) var restoringLibrary=false
    private var justSynced=false
    @Published var globalMute=false
    @Published var demo=false
    @Published var locked=false
    @Published var alert:String?
    @Published var importSummary:String?
    @Published var player:PlayerSession?
    @Published var detail:Channel?
    @Published var editing:Account?
    @Published var group:String?
    @Published var cinemaNewest=true
    @Published var cinemaYear=""
    @Published var cinemaRating=0
    @Published var cinemaYears=[String]()
    @Published var search=""
    @Published var resume:Channel?
    @Published var previews:Channel?
    @Published var chosen:Channel?
    @Published var guide=[String:[Program]]()
    @Published var guideBusy=false
    @Published var sleepUntil:Date?
    @Published var filtered=[Channel]()
    @Published var groups=[String]()
    @Published var recent=[Seen]()
    @Published var homeRows=[[Channel]]()
    @Published var showSearch=false
    @Published var lastCard:String?
    var pending=[Channel]()
    #if DEBUG && targetEnvironment(simulator)
    @Published var labOutcome=""
    #endif
    var started=false
    var savedDemo:(DirectoryState,Catalog)?
    var generation=0,revision=0
    var refreshGuide:Task<Void,Never>?
    var filterWork:Task<Void,Never>?
    var account:Account? {state.account}
    var viewer:Viewer {get {state.current}set{state.current=newValue}}
    var prefs:OptionsState {get{viewer.prefs}set{viewer.prefs=newValue}}
    var en:Bool {prefs.english}
    var favorites:Set<String>{viewer.favorites}
    func t(_ tr:String,_ english:String)->String{en ? english:tr}
    func favorite(_ ch:Channel)->Bool{viewer.favorites.contains(viewer.prefixed(ch.parentID ?? ch.id))}
    func change(_ section:SectionID){
        detail=nil;previews=nil;showSearch=false;search="";tab=section;group=nil
        cinemaNewest=true;cinemaYear="";cinemaRating=0
        if section == .live {group=viewer.group}
        rebuild()
    }
    func select(_ title:String?){group=title;search="";if tab == .movies || tab == .series {cinemaNewest=false};if tab == .live {viewer.group=title;save()};rebuild()}
    func toggle(_ c:Channel) {
        let key=viewer.prefixed(c.parentID ?? c.id)
        if viewer.favorites.contains(key){viewer.favorites.remove(key)}else{viewer.favorites.insert(key)}
        save()
        // Favorite stars are derived from state. Keep the visible channel list intact.
        if tab == .favorites || tab == .home {rebuild(clear:false)}
    }
    func save(notify:Bool=true) {
        guard !demo,!locked else{return}
        if notify {membership.changed()}
        revision+=1;let copy=state,token=revision
        Task {do {try await Vault.shared.save(copy,token)} catch {alert=t("Kaydedilemedi. Cihazın depolamasını kontrol et.","Save failed. Check device storage.")}}
    }
    func recentFor(_ c:Channel)->Seen? {
        guard prefs.history else{return nil}
        if c.isSeries {
            return viewer.recent.filter{$0.key.hasPrefix(viewer.prefixed("")) && $0.value.channel.parentID==c.id}
                .map(\.value).max{$0.date<$1.date}
        }
        if let seen=viewer.seen(c){return seen}
        return viewer.recent.filter{$0.key.hasPrefix(viewer.prefixed("")) && $0.value.channel.stream==c.stream}
            .map(\.value).max{$0.date<$1.date}
    }
    func remember(_ c:Channel,position:Double,duration:Double){
        guard !c.stream.isFileURL,!locked else{return}
        viewer.note(c,position,duration);save()
    }
    func setup() async {
        guard !started else{return};started=true
        #if DEBUG
        #if targetEnvironment(simulator)
        if CommandLine.arguments.contains("-cloud-recovery-qa"),CloudConfig.current.emulator {
            guard let mail=ProcessInfo.processInfo.environment["FIPTV_LAB_MAIL"],mail.hasPrefix("qa92-"),mail.hasSuffix("@example.net") else{labOutcome="RECOVERY FAIL MAIL";return}
            do {
                if let saved=try await Vault.shared.load(){state=saved}
                await membership.prepare(self)
                if membership.signed{await membership.signOut(self)}
                guard state.accounts.isEmpty else{labOutcome="RECOVERY FAIL NONEMPTY";return}
                locked=false;panel=nil
                let pw="QA.Only+Recovery92!"
                await membership.signIn(self,mail:mail,password:pw,create:false)
                guard membership.signed,!membership.initial,!membership.conflict,let film=catalog.channels.first(where:{$0.kind == .movie}),
                      recentFor(film)?.position==88,viewer.recent.values.contains(where:{$0.channel.kind == .series && $0.position==73}),viewer.favorites.count==1 else{labOutcome="RECOVERY FAIL ANDROID IMPORT "+membership.message;return}
                let other=CloudWire();try await other.login(mail,pw,signUp:false)
                let initial=try await other.fetch()
                remember(film,position:103,duration:300)
                await membership.backupNow(self)
                let updated=try await other.fetch()
                guard updated.rev != initial.rev,membership.cloudVerifiedAt != nil else{labOutcome="RECOVERY FAIL BACKUP "+membership.message;return}
                remember(film,position:140,duration:300)
                await membership.restoreCloud(self)
                guard let pulled=catalog.channels.first(where:{$0.kind == .movie}),recentFor(pulled)?.position==103,membership.cloudRecoveryAt != nil else{labOutcome="RECOVERY FAIL CLOUD RESTORE "+membership.message;return}
                await membership.undoCloudRestore(self)
                guard let returned=catalog.channels.first(where:{$0.kind == .movie}),recentFor(returned)?.position==140,membership.pause == .imported,
                      await Vault.shared.cloudRecoveryDate("different-qa-owner")==nil else{labOutcome="RECOVERY FAIL UNDO "+membership.message;return}
                await membership.poll(self,manual:true)
                let unchanged=try await other.fetch()
                guard unchanged.rev==updated.rev else{labOutcome="RECOVERY FAIL PAUSE";return}
                await membership.poll(self,manual:true,resume:true)
                let final=try await other.fetch()
                guard final.rev != updated.rev,let data=final.bytes else{labOutcome="RECOVERY FAIL RESUME "+membership.message;return}
                let restored=try AndroidImport.restore(data,password:"").validated(allowEmpty:true)
                guard restored.state.current.recent.values.contains(where:{$0.channel.kind == .movie && $0.position==140}),
                      restored.state.current.recent.values.contains(where:{$0.channel.kind == .series && $0.position==73}) else{labOutcome="RECOVERY FAIL FINAL";return}
                labOutcome="RECOVERY IOS PASS"
            }catch{labOutcome="RECOVERY FAIL "+String(describing:type(of:error))}
            return
        }
        if CommandLine.arguments.contains("-check-cloud"),CloudConfig.current.emulator {
            guard let mail=ProcessInfo.processInfo.environment["FIPTV_LAB_MAIL"],mail.hasSuffix("@example.net") else{alert="No lab account";return}
            await membership.prepare(self)
            if membership.signed{await membership.signOut(self)}
            await membership.signIn(self,mail:mail,password:"QA.Şifre+2026-Only",create:false)
            let login=try? SessionBox.read()
            let correct=membership.signed && login?.mail==mail && state.viewers.count==2 && viewer.name=="Deneme" && Secret.verify("2097",viewer.pin) && state.account?.user=="user+1" && viewer.favorites.count==2 && viewer.recent.values.first?.resume==122
            let issue=membership.message
            if correct {try? await Task.sleep(for:.seconds(5))}
            if membership.signed {await membership.signOut(self)}
            panel=nil;locked=false
            let clean=(try? SessionBox.read()) == nil && state.accounts.isEmpty && !membership.signed && state.current.name=="Misafir"
            labOutcome=correct && clean ? "CLOUD PASS":"CLOUD ERROR "+issue
            return
        }
        #endif
        #if targetEnvironment(simulator)
        if CommandLine.arguments.contains("-verifyTransferSafety"){
            do{
                let recovery=try await Vault.shared.transferRecovery()
                guard let current=try await Vault.shared.load(),current.current.name=="Deneme",
                      recovery.state.current.name=="Aktarım Öncesi",recovery.state.accounts.count==1,
                      recovery.data.values.first?.count==2200 else{throw CatalogError.backup}
                alert="TRANSFER SAFETY PASS"
            }catch{alert="TRANSFER SAFETY ERROR"}
            return
        }
        if CommandLine.arguments.contains("-backupTransferFixture"),let file=Bundle.main.url(forResource:"fixture",withExtension:"fiptv"){
            do{
                var before=try await Task.detached{try LibraryBackup.restore(Data(contentsOf:file),password:"demo72")}.value
                var viewer=before.state.current;viewer.name="Aktarım Öncesi";viewer.pin=nil;viewer.prefs.autoRefresh=false
                before.state.viewers=[viewer];before.state.active=0
                for i in before.state.accounts.indices {before.state.accounts[i].guide=""}
                try await restore(before)
                panel = .backup
            }catch{alert="TRANSFER FIXTURE ERROR"}
            return
        }
        #endif
        if CommandLine.arguments.contains("-verifyVault"){
            do{
                guard let restored=try await Vault.shared.load(),restored.account?.user=="user+1",restored.account?.password=="test&2",restored.current.name=="Deneme",Secret.verify("2097",restored.current.pin),restored.current.favorites.count==1,let key=restored.account?.id else{throw CatalogError.backup}
                let rows=try await Vault.shared.rows(key)
                guard rows.count==2200,restored.current.recent.values.first?.resume==87 else{throw CatalogError.backup}
                alert="VAULT PASS"
            }catch{alert="VAULT ERROR"}
            return
        }
        if CommandLine.arguments.contains("-restoreSample"),let file=Bundle.main.url(forResource:"fixture",withExtension:"fiptv"){
            do{try await importBytes(Data(contentsOf:file),file:"fixture.fiptv",password:"demo72")}
            catch{alert="RESTORE ERROR"};return
        }
        if CommandLine.arguments.contains("-movies") || CommandLine.arguments.contains("-series"){
            preview();change(CommandLine.arguments.contains("-movies") ? .movies:.series)
            #if os(tvOS)
            detail=catalog.channels.first{$0.kind==tab.kind}
            #endif
            return
        }
        if CommandLine.arguments.contains("-showDemo") || CommandLine.arguments.contains("-showPlayer") || CommandLine.arguments.contains("-localPlayer") || CommandLine.arguments.contains("-showHome") {
            preview()
            if CommandLine.arguments.contains("-autoHide") && CommandLine.arguments.contains("NO"){prefs.autoHide=false}
            if !CommandLine.arguments.contains("-showHome"){change(.live);select(CommandLine.arguments.contains("-localPlayer") ? "Yerel":"Spor")}
            if CommandLine.arguments.contains("-showPlayer") || CommandLine.arguments.contains("-localPlayer"),let ch=catalog.entries(in:group ?? "")?.first{open(ch)}
            return
        }
        if CommandLine.arguments.contains("-testTracks") {
            guard let url=Bundle.main.url(forResource:"testtrack",withExtension:"mkv") else{return}
            let sample=Channel("Test MKV","Lab",url,kind:.movie)
            demo=true;catalog=Catalog([sample]);tab = .movies;rebuild();open(sample);return
        }
        if CommandLine.arguments.contains("-testSeriesAutoplay") || CommandLine.arguments.contains("-testSeriesAutoplayOff") {
            guard let b64=ProcessInfo.processInfo.environment["IPTV_LOCAL_CLIP"],let bytes=Data(base64Encoded:b64) else{return}
            let dir=FileManager.default.temporaryDirectory
            let parent=Channel("QA Dizi","Lab",dir.appendingPathComponent("qa-series.mp4"),kind:.series)
            var items=[Channel]()
            for (season,episode) in [(1,1),(1,2),(2,1)] {
                let url=dir.appendingPathComponent("qa-series-\(season)-\(episode).mp4")
                guard (try? bytes.write(to:url,options:.atomic)) != nil else{return}
                var ep=Channel("QA S\(season) B\(episode)","Lab",url,kind:.series)
                ep.parentID=parent.id;ep.season=season;ep.episode=episode;items.append(ep)
            }
            demo=true;prefs.autoplay = !CommandLine.arguments.contains("-testSeriesAutoplayOff");prefs.autoHide=false
            catalog=Catalog(items);tab = .series;rebuild();open(items[0],queue:items,ask:false);return
        }
        if CommandLine.arguments.contains("-testVideo"),let b64=ProcessInfo.processInfo.environment["IPTV_LOCAL_CLIP"],let bytes=Data(base64Encoded:b64) {
            let url=FileManager.default.temporaryDirectory.appendingPathComponent("fixture.mp4")
            guard (try? bytes.write(to:url,options:.atomic)) != nil else{return}
            let vod=CommandLine.arguments.contains("-vod")
            let sample=(1...12).map {Channel("Test \($0)",$0<9 ? "Spor":"Yerel",url,kind:vod ? .movie:.live)}
            demo=true;catalog=Catalog(sample);tab=vod ? .movies:.live;group="Spor";rebuild();open(sample[0]);return
        }
        #endif
        do {
            if let d=try await Vault.shared.load(){state=d}
            else if let old=await Task.detached(operation:{try? ListStorage.read(ListStorage.saved)}).value {
                revision+=1;state=try await Vault.shared.replace(.legacy(old),revision:revision)
                if let oldStars=UserDefaults.standard.stringArray(forKey:"starred") {viewer.favorites=Set(oldStars.map{viewer.prefixed($0)})}
                viewer.group=UserDefaults.standard.string(forKey:"lastCategory") ?? old.activeGroup
                prefs.autoRefresh=UserDefaults.standard.bool(forKey:"refreshList")
                prefs.autoHide=UserDefaults.standard.object(forKey:"autoHide") as? Bool ?? true
                save()
            } else if let address=ListStorage.address(){await load(Account(legacy:address));return}
            if viewer.pin != nil || state.viewers.count>1 {locked=true;panel = .profiles;return}
            await activate(state.active)
        } catch {locked=true;alert=t("Kayıtlar açılamadı. Mevcut veriler korundu.","Unable to open your data. Saved files were retained.")}
    }
    func activate(_ index:Int, afterSync:Bool=false, restoredRows:[Channel]?=nil)async {
        guard state.viewers.indices.contains(index),!busy else {return}
        let useCached=afterSync || justSynced
        justSynced=false
        let switching=state.active != index
        state.active=index;locked=false;viewer.prune()
        panel=nil;detail=nil;catalog=Catalog([]);guide=[:];change(.home);save(notify:switching)
        guard let a=account else{return}
        busy=true
        do{
            // Reuse the validated in-memory rows immediately after commit. Decoding the
            // new encrypted file again doubles peak memory for large provider lists.
            let rows:[Channel]
            if let restoredRows {rows=restoredRows}
            else {rows=try await Vault.shared.rows(a.id)}
            catalog=await Task.detached{Catalog(rows)}.value
        }catch {if a.base==nil{alert=t("Liste dosyasını tekrar aç.","Open the playlist file again.")}}
        busy=false;rebuild();fetchGuide()
        if useCached {
            // Login must finish even when a provider is unreachable or needs a later refresh.
            nextTry=a.synced==0 ? .distantPast : Date().addingTimeInterval(300)
            return
        }
        if a.base != nil && (a.synced==0 || catalog.channels.isEmpty || (prefs.autoRefresh && Date().timeIntervalSince1970-a.synced>Double(prefs.refreshHours*3600))) {await load(a)}
    }
    var nextTry=Date.distantPast
    func refreshIfDue()async {
        guard started,!demo,!locked,!busy,!membership.busy,!membership.initial,panel==nil,player==nil,detail==nil,let a=account,a.base != nil,Date()>nextTry,(a.synced==0 || (prefs.autoRefresh && Date().timeIntervalSince1970-a.synced>=Double(prefs.refreshHours)*3600)) else{return}
        nextTry=Date().addingTimeInterval(900)
        let previous=tab,filter=group,query=search
        await load(a)
        if previous != .home && !locked {change(previous);group=filter;search=query;rebuild()}
    }
    func choose(_ a:Account)async {guard !busy else{return};viewer.list=a.id;viewer.group=nil;membership.changed();await activate(state.active)}
    func remove(_ a:Account)async {
        guard !busy else{return}
        let before=state
        let ids=Set(((try? await Vault.shared.rows(a.id)) ?? []).map(\.id))
        state.plans.removeAll{ids.contains($0.channel.id)}
        state.accounts.removeAll{$0.id==a.id}
        for i in state.viewers.indices {
            if state.viewers[i].list==a.id {state.viewers[i].list=state.accounts.first?.id}
            state.viewers[i].recent=state.viewers[i].recent.filter{!$0.key.hasPrefix(a.id.uuidString)}
            state.viewers[i].favorites=state.viewers[i].favorites.filter{!$0.hasPrefix(a.id.uuidString)}
        }
        revision+=1
        do {try await Vault.shared.save(state,revision);membership.changed();await Vault.shared.discard(a.id);await activate(state.active)}
        catch {state=before;alert=CatalogError.storage.errorDescription}
    }
    func preview(){
        if !demo {savedDemo=(state,catalog)}
        demo=true;let p=prefs;state=DirectoryState();prefs=p;catalog=Catalog.preview;guide=[:];panel=nil;change(.home)
    }
    func endPreview(){
        if let savedDemo {state=savedDemo.0;catalog=savedDemo.1}
        savedDemo=nil;demo=false;panel=nil;change(.home);fetchGuide()
    }
    func add(_ a:Account?=nil){if demo{endPreview()};editing=a;panel = .add}
    func load(_ account:Account)async {
        guard !busy else{return}
        generation+=1;let serial=generation;busy=true;nextTry=Date().addingTimeInterval(900)
        defer{if generation==serial{busy=false}}
        do {
            var result=try await Provider.load(account,format:prefs.format)
            guard generation==serial else{return}
            if !result.missing.isEmpty,let old=try? await Vault.shared.rows(account.id) {
                let absent=Set(result.missing).subtracting(Set(result.rows.map(\.kind)))
                result.rows.append(contentsOf:old.filter{absent.contains($0.kind)})
            }
            if account.synced==0 && !result.missing.isEmpty {result.account.synced=0}
            try await install(result)
            if !result.missing.isEmpty {alert=t("Bazı kataloglar yenilenemedi. Varsa son kayıtlar korundu.","Some catalogues could not be refreshed. Previous entries were retained.")}
        }catch{if generation==serial{alert=t("Liste alınamadı. Sunucu ve giriş bilgilerini kontrol et.","Playlist unavailable. Check the server and sign-in details.")}}
    }
    func install(_ value:Loaded)async throws {
        guard !value.rows.isEmpty else {throw CatalogError.empty}
        let a=value.account
        try await Vault.shared.put(value.rows,for:a.id)
        var d=state
        if let idx=d.accounts.firstIndex(where:{$0.id==a.id}){d.accounts[idx]=a}else{d.accounts.append(a)}
        if d.current.list != a.id {d.current.group=nil}
        d.current.list=a.id;revision+=1
        try await Vault.shared.save(d,revision);state=d;membership.changed()
        catalog=await Task.detached{Catalog(value.rows)}.value
        panel=nil;editing=nil;change(.home);fetchGuide()
    }
    func fetchGuide(){
        refreshGuide?.cancel();guide=[:];guideBusy=false
        guard let a=account,!a.guide.isEmpty else{return}
        guideBusy=true
        refreshGuide=Task {
            let info=try? await Guide.load(a)
            guard !Task.isCancelled,self.account?.id==a.id else{return}
            guide=info ?? [:];guideBusy=false
        }
    }
    func shows(_ c:Channel)->[Program]{guide[c.epg?.isEmpty==false ? c.epg! : c.name] ?? guide[c.name] ?? []}
    func importBytes(_ bytes:Data,file:String,password:String,preserveCurrent:Bool=false,progress:(@Sendable (Int)->Void)?=nil)async throws {
        guard !membership.busy,!restoringLibrary,player==nil else{throw SyncError.libraryChanged}
        let wasBusy=busy,serial=revision
        busy=true
        defer{busy=wasBusy}
        if bytes.starts(with:Data("#EXT".utf8)) || ["m3u","m3u8"].contains((file as NSString).pathExtension.lowercased()){
            var a=Account();a.name=file
            let rows=try await Task.detached{try ListReader.parse(bytes).channels}.value
            guard revision==serial else{throw SyncError.libraryChanged}
            try await install(Loaded(account:a,rows:rows));return
        }
        let backup=try await Task.detached(priority:.userInitiated){try LibraryBackup.restore(bytes,password:password,progress:progress)}.value
        try Task.checkCancellation()
        guard revision==serial else{throw SyncError.libraryChanged}
        try await restore(backup,preserveCurrent:preserveCurrent)
    }
    func restore(_ backup:LibraryBackup,fromAccount:Bool=false,preserveCurrent:Bool=false)async throws {
        guard !restoringLibrary,player==nil,(fromAccount ? !busy : !membership.busy) else {throw SyncError.conflict}
        let wasBusy=busy
        restoringLibrary=true; busy=true
        defer{restoringLibrary=false;busy=wasBusy}
        revision+=1
        let next=try await Vault.shared.replace(backup,revision:revision,allowEmpty:fromAccount,preserving:preserveCurrent ? state:nil)
        refreshGuide?.cancel();filterWork?.cancel()
        state=next;importSummary=nil
        if !fromAccount {membership.imported(self)}
        catalog=Catalog([]);guide=[:];guideBusy=false
        editing=nil;resume=nil;chosen=nil;pending=[];panel=nil
        locked=viewer.pin != nil || state.viewers.count>1
        // A restore is complete locally. Do not make sign-in or a file restore
        // wait on provider authentication and several sequential catalog requests.
        let cached=backup.state.account.flatMap{backup.data[$0.id.uuidString]}
        justSynced=true
        change(.home)
        busy=false
        if locked{panel = .profiles}else{await activate(state.active,afterSync:true,restoredRows:cached)}
    }
    func open(_ c:Channel,queue:[Channel]?=nil,ask:Bool=true){
        guard !locked,viewer.allowed(c) else{return}
        if c.isSeries {detail=c;return}
        let items:[Channel]
        if let queue {items=queue}
        else if c.kind == .live {
            let universe=catalog.session(for:c)
            let visibility=viewer
            let hide=visibility.hidden.contains{$0.hasPrefix("station:")}
            items=universe.filter{visibility.allowed($0) && (!hide || !visibility.hidden.contains($0.stationKey)) && (tab != .sports || $0.isSports) && (tab != .favorites || favorite($0))}
        } else {items=[c]}
        pending=items.contains{$0.id==c.id} ? items:[c]
        if ask && c.kind != .live && (recentFor(c)?.resume ?? 0)>5 {resume=c;return}
        play(c,0)
    }
    func play(_ c:Channel,_ time:Double) {
        guard viewer.allowed(c),!locked else{return}
        resume=nil;lastCard=c.parentID ?? c.id;previews=nil
        player=PlayerSession(list:pending,start:c.id,position:time)
    }
    func rebuild(clear:Bool=true){
        filterWork?.cancel()
        let p=viewer,list=catalog,section=tab,q=search.trim.folded,g=group
        let isVod=section == .movies || section == .series
        let newest=cinemaNewest,year=cinemaYear,minRating=cinemaRating
        if clear {filtered=[];groups=[];homeRows=[];recent=[]}
        filterWork=Task{
            if !q.isEmpty {try? await Task.sleep(for:.milliseconds(170))}
            guard !Task.isCancelled else{return}
            let result=await Task.detached(priority:.userInitiated){()->([Channel],[String],[[Channel]],[Seen],[String]) in
                let hide=p.hidden.contains{$0.hasPrefix("station:")}
                func visible(_ c:Channel)->Bool{p.allowed(c) && (!hide || c.kind != .live || !p.hidden.contains(c.stationKey))}
                let history=p.prefs.history ? p.recent.filter{$0.key.hasPrefix(p.prefixed("")) && visible($0.value.channel)}.map(\.value).sorted{$0.date>$1.date} : []
                // Home only renders five shelves of 24 items. Keep the newest titles
                // as indices instead of copying and sorting the entire film catalog.
                if section == .home && q.isEmpty {
                    let source=list.channels
                    var shelves=Array(repeating:[Int](),count:5)
                    let prefix=p.prefixed("")
                    for (index,item) in source.enumerated() where visible(item) {
                        if shelves[4].count<24,!p.favorites.isEmpty,p.favorites.contains(prefix+item.id){shelves[4].append(index)}
                        guard item.kind != .live else {
                            if shelves[2].count<24{shelves[2].append(index)}
                            if shelves[3].count<24,item.isSports{shelves[3].append(index)}
                            continue
                        }
                        let shelf=item.kind == .series ? 0:1
                        let date=item.date ?? 0
                        if shelves[shelf].count==24,date < (source[shelves[shelf][23]].date ?? 0){continue}
                        // Equal release dates retain the previous reverse source order.
                        let at=shelves[shelf].firstIndex{(source[$0].date ?? 0)<=date} ?? shelves[shelf].count
                        shelves[shelf].insert(index,at:at)
                        if shelves[shelf].count>24{shelves[shelf].removeLast()}
                    }
                    var rows=shelves.map{indices in indices.map{source[$0]}}
                    if p.favoriteOrder?.isEmpty == false {
                        rows[4]=Array(p.orderedFavorites(source.filter{p.favorites.contains(prefix+$0.id) && visible($0)}).prefix(24))
                    }
                    return ([],[],rows,history,[])
                }
                let required=section.kind
                var all=list.channels.filter{item in
                    if let required,item.kind != required{return false}
                    if section == .favorites && !p.favorites.contains(p.prefixed(item.id)){return false}
                    return visible(item) && (section != .sports || item.isSports)
                }
                var names=Set<String>()
                let folderPrefix="📁 "
                let custom=p.favoriteFolders ?? [:]
                let standard=all.compactMap{names.insert($0.group).inserted ? $0.group:nil}
                let types=[Kind.live,Kind.movie,Kind.series].filter{k in all.contains{$0.kind==k}}
                func typeName(_ k:Kind)->String {
                    switch k{
                    case .live:return p.prefs.english ? "★ Live TV":"★ Canlı TV"
                    case .movie:return p.prefs.english ? "★ Movies":"★ Filmler"
                    case .series:return p.prefs.english ? "★ Series":"★ Diziler"
                    }
                }
                let groups=section == .favorites ? custom.keys.sorted().map{folderPrefix+$0}+types.map{typeName($0)}+standard:standard
                let years=isVod ? Set(all.compactMap { c -> String? in
                    let y=String((c.year ?? "").prefix(4));return y.count==4 && Int(y) != nil ? y:nil
                }).sorted(by:>) : []
                if let g {
                    if section == .favorites && g.hasPrefix(folderPrefix),let entries=custom[String(g.dropFirst(folderPrefix.count))]{
                        all=all.filter{entries.contains($0.stationKey)}
                    }else if section == .favorites,let type=types.first(where:{typeName($0)==g}){
                        all=all.filter{$0.kind==type}
                    }else if names.contains(g){all=all.filter{$0.group==g}}
                }
                if isVod && !year.isEmpty {all=all.filter{($0.year ?? "").hasPrefix(year)}}
                if isVod && minRating>0 {all=all.filter{(Double($0.rating ?? "") ?? -1)>=Double(minRating)}}
                if !q.isEmpty{all=all.filter{($0.name+" "+$0.group).folded.contains(q)}}
                if section == .favorites, p.favoriteOrder?.isEmpty == false {all=p.orderedFavorites(all)}
                else {switch isVod && newest && q.isEmpty ? 3 : p.prefs.sort{
                case 1:all.sort{$0.name.localizedStandardCompare($1.name) == .orderedAscending}
                case 2:all.sort{$0.name.localizedStandardCompare($1.name) == .orderedDescending}
                case 3:all=all.reversed().sorted{($0.date ?? 0)>($1.date ?? 0)}
                default:break
                }
                }
                return (all,groups,[],history,years)
            }.value
            guard !Task.isCancelled else{return}
            (filtered,groups,homeRows,recent,cinemaYears)=result
        }
    }
}
