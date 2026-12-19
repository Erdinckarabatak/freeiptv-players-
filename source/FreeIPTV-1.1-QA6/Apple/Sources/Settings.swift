import SwiftUI
import UniformTypeIdentifiers
import CryptoKit

struct Settings:View {
    @EnvironmentObject var s:ChannelStore
    @State var clear=false
    var body:some View {
        Form {
            Section(s.t("Hesap","Account")){
                if !s.demo{NavigationLink{AccountScreen(m:s.membership)}label:{Label(s.t("FreeIPTV hesabı","FreeIPTV account"),systemImage:"person.icloud")}.accessibilityIdentifier("sync-settings")}
                NavigationLink{ProfileEditor()}label:{Label(s.t("Profil adı ve PIN","Profile name & PIN"),systemImage:"person.crop.circle")}.accessibilityIdentifier("profile-edit")
                if !s.demo {
                    NavigationLink{Playlists()}label:{Label(s.t("Listelerim","Playlists"),systemImage:"rectangle.stack")}
                    NavigationLink{Backups()}label:{Label(s.t("Yedekle ve geri yükle","Backup & restore"),systemImage:"externaldrive")}.accessibilityIdentifier("settings-backup")
                    NavigationLink{QRChoices()}label:{Label(s.t("QR ile giriş","QR sign-in"),systemImage:"qrcode")}.accessibilityIdentifier("settings-qr")
                }
                NavigationLink{Categories()}label:{Label(s.t("Ülke ve kategori seç","Countries & groups"),systemImage:"globe")}
            }
            Section(s.t("Görünüm","Appearance")){
                Picker("Dil · Language",selection:$s.prefs.english){Text("Türkçe").tag(false);Text("English").tag(true)}
                Choices(title:s.t("Afişler","Posters"),choices:s.en ? ["Grid","Large","List"]:["Izgara","Büyük","Liste"],value:$s.prefs.poster)
                Choices(title:s.t("Sıralama","Sort"),choices:[s.t("Varsayılan","Default"),"A–Z","Z–A",s.t("En yeni","Newest")],value:$s.prefs.sort)
                NavigationLink(s.t("Ses, görüntü ve altyazı","Video, audio & subtitles")){PlaybackSettings()}
            }
            Section(s.t("Geçmiş","History")){
                Button(s.t("Son izlenenler","Recent")){s.panel=nil;s.change(.history)}
                Button(s.t("Kayıtlar ve planlar","Recordings and plans")){s.panel=nil;s.change(.recordings)}
                Toggle(s.t("Geçmişi ve kaldığım yeri kaydet","Save history and progress"),isOn:$s.prefs.history)
                Toggle(s.t("30 günden eski kayıtları sil","Expire after 30 days"),isOn:$s.prefs.expire)
                Button(s.t("Geçmişi temizle","Clear history"),role:.destructive){clear=true}
            }
            Section(s.t("Otomatik yenileme","Playlist refresh")){
                Toggle(s.t("Listeleri otomatik yenile","Auto refresh playlists"),isOn:$s.prefs.autoRefresh)
                Picker(s.t("Yenileme aralığı","Interval"),selection:$s.prefs.refreshHours){Text("6 h").tag(6);Text("24 h").tag(24)}
                if let a=s.account,a.base != nil {Button(s.t("Şimdi yenile","Refresh now")){Task{await s.load(a)}}.disabled(s.busy)}
                Button(s.t("Görsel önbelleğini temizle","Clear image cache")){URLCache.shared.removeAllCachedResponses();s.alert=s.t("Temizlendi","Cleared")}
            }
            Section {
                NavigationLink(s.t("Uygulama güncellemeleri ve duyurular","App updates & notices")){Updates()}
                NavigationLink(s.t("Paylaş","Share")){ShareApp()}
                NavigationLink(s.t("Hakkında ve lisanslar","About & licenses")){About()}
                if s.demo{Button(s.t("Örneklerden çık","Exit sample")){s.endPreview()}}
            }
        }.onChange(of:s.prefs){_,_ in s.viewer.prune();s.save();s.rebuild()}
        .confirmationDialog(s.t("Profil geçmişi silinsin mi?","Delete profile history?"),isPresented:$clear,titleVisibility:.visible){
            Button(s.t("Sil","Delete"),role:.destructive){s.viewer.recent=[:];s.save();s.rebuild()}
        }
    }
}
struct Choices:View {
    let title:String
    let choices:[String]
    @Binding var value:Int
    var body:some View {Picker(title,selection:$value){ForEach(choices.indices,id:\.self){i in Text(choices[i]).tag(i)}}}
}
struct PlaybackSettings:View {
    @EnvironmentObject var s:ChannelStore
    var body:some View {
        Form {
            Section(s.t("Oynatıcı","Player")){
                Choices(title:s.t("Görüntü","Aspect ratio"),choices:s.en ? ["Fit","Stretch","Zoom","4:3"]:["Sığdır","Genişlet","Yakınlaştır","4:3"],value:$s.prefs.aspect)
                Choices(title:s.t("Kalite sınırı · HLS","HLS quality limit"),choices:["Auto","720p","1080p","4K"],value:$s.prefs.quality)
                Picker(s.t("Çözücü","Decoder"),selection:$s.prefs.decoder){
                    Text("Auto").tag("auto");Text(s.t("Donanım","Hardware")).tag("hardware");Text(s.t("Yazılım","Software")).tag("software")
                }
                Picker(s.t("Canlı yayın biçimi","Live format"),selection:$s.prefs.format){Text("Auto").tag("auto");Text("HLS").tag("hls");Text("TS").tag("ts")}
                Choices(title:s.t("Tampon","Buffer"),choices:["Normal",s.t("Büyük","Large"),"XL"],value:$s.prefs.buffer)
                Picker(s.t("İzleme hızı","Playback speed"),selection:$s.prefs.speed){ForEach([0.5,0.75,1,1.25,1.5,1.75,2.0],id:\.self){x in Text(String(x)+"×").tag(x)}}
            }
            Section(s.t("Altyazı","Subtitles")){
                Choices(title:s.t("Yazı boyutu","Text size"),choices:["S","M","L","XL"],value:$s.prefs.subSize)
                Toggle(s.t("Sarı yazı","Yellow text"),isOn:$s.prefs.yellow)
                Toggle(s.t("Koyu arka plan","Dark background"),isOn:$s.prefs.subBG)
            }
            Section{
                Toggle(s.t("Sonraki bölümü oynat","Autoplay next episode"),isOn:$s.prefs.autoplay)
                Toggle(s.t("Sessiz önizleme","Silent preview"),isOn:$s.prefs.quiet)
                Toggle(s.t("Kontrolleri otomatik gizle","Hide controls automatically"),isOn:$s.prefs.autoHide)
                if onTV {Toggle(s.t("Kare hızını eşleştir","Match frame rate"),isOn:$s.prefs.afr)}
                Choices(title:s.t("Arka plan","Background"),choices:[s.t("Kapalı","Off"),s.t("Ses","Audio"),"PiP",s.t("Ses + PiP","Audio + PiP")],value:$s.prefs.background)
                Text(s.t("Biçim, tampon ve çözücü değişiklikleri sonraki açılışta geçerlidir. PiP için uyumlu video gerekir.","Format, buffer and decoder apply on next playback. PiP requires compatible media.")).font(.caption)
            }
        }.onChange(of:s.prefs){_,_ in s.save()}
    }
}
@MainActor final class IncomingBackup:ObservableObject {
    @Published var file:URL?
}
@MainActor final class TransferStatus:ObservableObject {
    @Published var rows=0
}
struct TransferReceipt:View {
    @EnvironmentObject var s:ChannelStore
    var body:some View {
        if let text=s.importSummary {
            HStack(spacing:12){
                Image(systemName:"checkmark.circle.fill").foregroundStyle(.green)
                Text(text).font(.subheadline).fixedSize(horizontal:false,vertical:true)
                    .accessibilityIdentifier("import-result")
                Spacer()
                Button {s.importSummary=nil} label:{Image(systemName:"xmark.circle.fill").font(.title2)}
                    .accessibilityLabel(s.t("Bilgiyi kapat","Dismiss"))
            }.padding(12).background(Color.green.opacity(0.12),in:RoundedRectangle(cornerRadius:12)).padding(.horizontal)
        }
    }
}
struct Backups:View {
    @EnvironmentObject private var received:IncomingBackup
    @StateObject private var status=TransferStatus()
    @State private var fileData:Data?
    @State private var protectedFile=false
    @State private var note=""
    @State private var selecting=false
    #if os(iOS)
    @MainActor private func pick(_ path:URL){
        guard !working,!selecting,!s.busy,!s.locked else{return}
        fileData=nil;url=nil;note="";selecting=true
        Task{
            defer{selecting=false}
            let ok=path.startAccessingSecurityScopedResource()
            defer{if ok{path.stopAccessingSecurityScopedResource()}}
            do{
                let bytes=try await Task.detached(priority:.userInitiated){()throws->Data in
                    if let size=try? path.resourceValues(forKeys:[.fileSizeKey]).fileSize, size>=500_000_000 {throw CatalogError.tooLarge}
                    let bytes=try Data(contentsOf:path)
                    guard !bytes.isEmpty,bytes.count<500_000_000 else{throw CatalogError.backup}
                    return bytes
                }.value
                url=path
                protectedFile=bytes.starts(with:AndroidImport.encrypted) || bytes.starts(with:Secret.header)
                fileData=bytes
            }catch{note=s.t("Dosya açılamadı. Dosyalar’da indirme tamamlanınca tekrar seç.","Unable to read the file. Wait for the download to finish in Files, then select it again.")}
        }
    }
    @MainActor private func acceptIncoming(){
        guard let path=received.file,!s.busy,!s.locked,!working,!selecting else{return}
        received.file=nil
        pick(path)
    }
    @MainActor private func importSelected(){
        guard let bytes=fileData,let path=url,!working,!s.locked,!s.busy else{return}
        guard !s.membership.busy else{note=s.t("Hesap kontrolü bitince tekrar dokun.","Try again when the account check finishes.");return}
        let pass=password
        password="";working=true;note="";status.rows=0
        Task{
            defer{working=false}
            do{
                let meter=status
                try await s.importBytes(bytes,file:path.lastPathComponent,password:pass,preserveCurrent:true,progress:{ n in
                    Task{@MainActor in meter.rows=n}
                })
                fileData=nil;url=nil
                let count=s.state.accounts.count
                let saved=s.state.accounts.filter{$0.address.isEmpty}.count
                let extra=saved>0 ? s.t(" Sağlayıcı kaydı olmayan yerel liste sayısı: \(saved)."," Local playlists without a provider record: \(saved)."):""
                s.importSummary=s.t("Aktarım tamamlandı. Cihazda \(count) liste var.","Transfer complete. \(count) playlists on this device.")+extra
            }catch CryptoKitError.authenticationFailure {
                note=s.t("Yedek parolası eşleşmedi veya dosya hasarlı. Kayıtların değişmedi.","Wrong backup password or damaged file. No changes made.")
            }catch CatalogError.tooLarge {
                note=s.t("Yedek boyut sınırını aşıyor. Kayıtların değişmedi.","Backup exceeds the size limit. No changes made.")
            }catch {
                note=s.t("Aktarım tamamlanamadı. Dosyayı ve boş alanı kontrol et. Önceki kayıtlar korundu.","Unable to import. Check the file and free space. Previous data was preserved.")
            }
        }
    }
    @ViewBuilder private var importSection:some View {
        Section(s.t("Android’den iPhone’a aktar","Import from Android")){
            if selecting{ProgressView(s.t("Dosya okunuyor…","Reading file…"))}
            else if working && fileData != nil {
                ProgressView()
                if s.restoringLibrary {Text(s.t("Listeler şifrelenip kaydediliyor…","Encrypting and saving playlists…"))}
                else if status.rows>0 {Text(s.t("\(status.rows) kayıt okundu. Kontrol ediliyor…","Read \(status.rows) entries. Checking…")).monospacedDigit()}
                else {Text(s.t("Yedek açılıyor…","Opening backup…"))}
                Text(s.t("Aktarım bitene kadar bu ekranı açık tut.","Keep this screen open until the transfer completes.")).font(.footnote)
            }else if fileData != nil {
                Label(url?.lastPathComponent ?? "FreeIPTV",systemImage:"doc.fill").lineLimit(2)
                if protectedFile {
                    SecureField(s.t("Yedek parolası","Backup password"),text:$password).textInputAutocapitalization(.never).autocorrectionDisabled().accessibilityIdentifier("import-pass")
                    Text(s.t("Android’de bu dosyayı oluştururken seçtiğin yedek parolasını gir.","Use the backup password you chose on Android.")).font(.footnote)
                }
                Text(s.t("Yedek mevcut listelerin ve profillerin yerini alır. Önceki kayıtlar için kurtarma kopyası saklanır. M3U dosyası yeni liste olarak eklenir.","The backup replaces playlists and profiles. A recovery copy is kept. An M3U file adds a new playlist.")).font(.footnote)
                Button(s.t("Bu cihaza aktar","Import to this device")){importSelected()}.disabled(protectedFile && password.isEmpty).accessibilityIdentifier("import-confirm")
                Button(s.t("Vazgeç","Cancel"),role:.cancel){password="";fileData=nil;url=nil;note=""}
            }else{
                Button{password="";importing=true}label:{Label(s.t("Dosyalar’dan yedek seç","Choose backup in Files"),systemImage:"folder")}.accessibilityIdentifier("backup-files")
                Text(s.t("iCloud Drive veya İndirilenler’den .fiptv dosyasını seç. QR kodu ya da FreeIPTV girişi gerekmez. M3U da açabilirsin.","Choose a .fiptv file from iCloud Drive or Downloads. No QR code or sign-in required. M3U files are also supported.")).font(.footnote)
            }
            if !note.isEmpty {Text(note).foregroundStyle(.orange)}
        }
    }
    #endif
    @EnvironmentObject var s:ChannelStore
    @State var password=""
    @State var importing=false; @State var exporting=false; @State var confirm=false; @State var working=false
    #if os(iOS)
    @State var doc=ListDocument(data:Data())
    #endif
    @State var url:URL?
    @State private var importDate:Date?
    @State private var importOwner=""
    @State private var recoveryAvailable=false
    @State private var recoveryConfirm=false
    func run(_ job:@escaping ()async throws->Void){
        working=true
        Task{@MainActor in defer{working=false}
            do{try await job()}catch{s.alert=s.t("İşlem tamamlanamadı. Dosyayı, parolayı ve depolamayı kontrol et.","Failed. Check file, password and storage.")}
        }
    }
    var body:some View {
        Form{
            if working && fileData==nil{ProgressView()}
            #if os(iOS)
            importSection
            #endif
            if fileData==nil && !selecting {
                NavigationLink(s.t("Şifreli yedeği başka cihazdan al","Receive an encrypted backup")){PairView(backupOnly:true)}.accessibilityIdentifier("backup-receive")
            }
            #if os(iOS)
            if let importDate, importOwner==s.membership.ownerID, !importOwner.isEmpty {
                FirstImportCopy(m:s.membership,stamp:importDate,copyOwner:importOwner)
            }
            #endif
            Section(s.t("Cihaz yedeği","Device backup")){
                Button(s.t("Şimdi yedekle","Back up now")){
                    run{try await Vault.shared.localBackup(s.state);s.alert=s.t("Yedeklendi","Backup saved")}
                }.disabled(s.state.accounts.isEmpty)
                Button(s.t("Son yedeği geri yükle","Restore local backup")){confirm=true}.disabled(fileData != nil)
                if recoveryAvailable {
                    Button(s.t("Aktarım öncesi yedeği geri yükle","Restore pre-transfer recovery copy")){recoveryConfirm=true}
                }
                if onTV {Text(s.t("Apple TV yer açarken yerel dosyaları silebilir. Ayrı bir kopya sakla.","Apple TV may reclaim local files. Keep another copy."))}
            }
            #if os(iOS)
            if fileData==nil && !selecting {
            Section(s.t("Dışa aktar","Export")){
                SecureField(s.t("Yedek parolası","Backup password"),text:$password)
                Button(s.t("Şifreli yedek dışa aktar","Export encrypted backup")){
                    let pass=password
                    run{let value=try await Vault.shared.snapshot(s.state)
                        let data=try await Task.detached{try value.export(password:pass)}.value
                        doc=ListDocument(data:data);exporting=true
                    }
                }.disabled(password.count<8 || s.state.accounts.isEmpty)
                Text(s.t("Android ve Apple yedekleri desteklenir. Dışa aktarmak için en az 8 karakterli bir parola gir. Hesap bilgilerin yedeğe dahildir.","Apple and Android backups supported. Use at least 8 characters for export. Backups include credentials.")).font(.caption)
            }
            }
            #endif
        }.disabled(working || s.busy || selecting).interactiveDismissDisabled(working || selecting)
        .task{
            let owner=s.membership.ownerID
            importDate=await Vault.shared.accountBackupDate(owner)
            importOwner=owner
            recoveryAvailable=await Vault.shared.hasTransferRecovery()
        }
        .confirmationDialog(s.t("Aktarım öncesindeki kayıtları geri yükle?","Restore your data from before the transfer?"),isPresented:$recoveryConfirm,titleVisibility:.visible){
            Button(s.t("Geri yükle","Restore")){
                run{try await s.restore(try await Vault.shared.transferRecovery(),fromAccount:true);s.membership.changed();s.alert=s.t("Aktarım öncesindeki kayıtlar geri yüklendi.","Pre-transfer data restored.")}
            }
        }
        #if os(iOS)
        .task{
            #if DEBUG && targetEnvironment(simulator)
            if CommandLine.arguments.contains("-directFileFixture"), let url=Bundle.main.url(forResource:"fixture",withExtension:"fiptv"){received.file=url}
            #endif
            acceptIncoming()
        }
        .onChange(of:received.file){_,_ in acceptIncoming()}
        .onChange(of:s.busy){_,_ in acceptIncoming()}
        .fileImporter(isPresented:$importing,allowedContentTypes:[.data]){r in
            if case let .success(path)=r {pick(path)}
        }
        .fileExporter(isPresented:$exporting,document:doc,contentType:.data,defaultFilename:"FreeIPTV-Apple.fiptv"){r in
            if case .success=r{s.alert=s.t("Kaydedildi","Saved")};doc=ListDocument(data:Data())
        }
        #endif
        .confirmationDialog(s.t("Cihaz yedeği mevcut profilleri ve listeleri değiştirir.","A device backup replaces profiles and playlists."),isPresented:$confirm,titleVisibility:.visible){
            Button(s.t("Devam et","Continue")){
                run{try await s.restore(try await Vault.shared.localRestore(),preserveCurrent:true)}
            }
        }
    }
}
#if os(iOS)
struct ListDocument:FileDocument {
    static var readableContentTypes:[UTType] { [.data] }
    let data:Data
    init(data:Data){self.data=data}
    init(configuration:ReadConfiguration) throws {
        guard let file=configuration.file.regularFileContents else {throw CatalogError.backup};data=file
    }
    func fileWrapper(configuration:WriteConfiguration) throws -> FileWrapper {FileWrapper(regularFileWithContents:data)}
}
#endif
struct About:View {
    @EnvironmentObject var s:ChannelStore
    var body:some View{
        Form{
            Text("FreeIPTV Players · "+Notices.version)
            Text(s.t("Yayın veya abonelik sunmaz. Yalnızca kullanma iznin olan içerikleri ekle ve kaydet.","No streams or subscriptions supplied. Only use and record content you have permission to access."))
            Text(s.t("Listelerin ve giriş bilgilerin cihazında tutulur. Seçilen sağlayıcı, yayın ve afiş sunucuları bağlantını görür. Duyurular GitHub üzerinden alınır.","Playlists and sign-in details stay on device. Your provider, streaming and artwork hosts see your connection. Notices are fetched from GitHub."))
            NavigationLink("VLCKit · VideoLAN · LGPL"){
                ScrollView {Text((Bundle.main.url(forResource:"COPYING",withExtension:"txt").flatMap{try? String(contentsOf:$0)}) ?? "https://www.videolan.org/vlc/libvlc.html").font(.caption).padding()}.focusable()
            }
        }
    }
}

#if os(iOS)
private struct FirstImportCopy:View {
    @EnvironmentObject var s:ChannelStore
    @ObservedObject var m:Membership
    let stamp:Date
    @State private var ask=false
    @State private var restoring=false
    let copyOwner:String
    var body:some View {
        Section {
            if m.signed && !m.paired && !m.initial && !m.ownerID.isEmpty {
                if copyOwner==m.ownerID {
                    Label(s.t("İlk eşitleme yedeği","First sync backup"),systemImage:"lock.shield")
                    Text(stamp.formatted(date:.abbreviated,time:.shortened)).font(.caption)
                    Text(s.t("İlk eşitlemedeki hesapların ve listelerin bu cihazda şifreli olarak saklanır. Sonraki eşitlemeler bu kopyayı değiştirmez.","This device keeps an encrypted copy of your accounts and playlists from the first sync. Later syncs leave it unchanged.")).font(.footnote)
                    Button(s.t("İlk eşitleme yedeğini geri yükle","Restore first sync backup")){ask=true}
                        .disabled(restoring || s.busy || m.busy || m.conflict)
                        .accessibilityIdentifier("restore-first-sync")
                }
            }
        }
        .confirmationDialog(s.t("Bu yedek geçerli profillerin ve listelerin yerini alır. Değişiklik diğer cihazlarına da eşitlenir.","This replaces your current profiles and playlists. The change will sync to your other devices."),isPresented:$ask,titleVisibility:.visible) {
            Button(s.t("Geri yükle","Restore"),role:.destructive) {
                let owner=copyOwner
                restoring=true
                Task{@MainActor in
                    defer{restoring=false}
                    do {
                        let copy=try await Vault.shared.firstImport(owner)
                        guard !owner.isEmpty,m.ownerID==owner,m.signed,!m.initial,!m.paired,!m.busy,!m.conflict,!s.busy else{throw CatalogError.storage}
                        try await s.restore(copy,fromAccount:true,preserveCurrent:true)
                        m.changed()
                        s.alert=s.t("İlk eşitleme yedeği geri yüklendi.","First sync backup restored.")
                    } catch {s.alert=s.t("Yedek açılamadı. Hesabını ve depolama alanını kontrol et.","Could not restore. Check your account and available storage.")}
                }
            }
        }
    }
}
#endif
