import SwiftUI
import Network
import CryptoKit
import Darwin

@MainActor final class Pair:ObservableObject {
    @Published var link=""
    @Published var result:Account?
    @Published var received:Data?
    @Published var failed=false
    @Published var transferProgress:Double?
    @Published var parsedCount=0
    // Keep one growing Swift buffer. Bridging an NSMutableData to Data on
    // every receive can copy the entire accumulated payload for each packet.
    @MainActor private final class Buffer {var bytes=Data()}
    private var listener:NWListener?
    private var path=""
    private var backupOnly=false
    private var active=[NWConnection]()
    private var expiry:Task<Void,Never>?
    static func address()->String?{
        var first:UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&first)==0,let first else{return nil}
        defer{freeifaddrs(first)}
        var next:UnsafeMutablePointer<ifaddrs>?=first
        while let i=next?.pointee {
            next=i.ifa_next
            guard String(cString:i.ifa_name).hasPrefix("en"),let a=i.ifa_addr,a.pointee.sa_family==AF_INET else{continue}
            var b=[CChar](repeating:0,count:128)
            if getnameinfo(a,socklen_t(a.pointee.sa_len),&b,128,nil,0,NI_NUMERICHOST)==0{return String(cString:b)}
        }
        return nil
    }
    func start(backupOnly:Bool){
        self.backupOnly=backupOnly
        close();failed=false;result=nil;received=nil;transferProgress=nil
        guard let ip=Self.address(),let address=IPv4Address(ip) else{failed=true;return}
        let params=NWParameters.tcp
        params.requiredLocalEndpoint = .hostPort(host:.ipv4(address),port:.any)
        guard let server=try? NWListener(using:params) else{failed=true;return}
        listener=server;path="/"+UUID().uuidString
        server.stateUpdateHandler={[weak self,weak server] state in
            Task{@MainActor in
                guard let self,let server,self.listener===server else{return}
                switch state {
                case .ready:if let port=server.port {self.link="http://"+ip+":"+String(port.rawValue)+self.path}
                case .failed:self.failed=true;self.close()
                default:break
                }
            }
        }
        server.newConnectionHandler={[weak self,weak server] c in
            Task{@MainActor in
                guard let self,let server,self.listener===server,self.active.count<3 else{c.cancel();return}
                self.active.append(c);c.start(queue:.global(qos:.utility));self.read(c,Buffer())
                Task{try? await Task.sleep(for:.seconds(90));self.drop(c)}
            }
        }
        server.start(queue:.main)
        expiry=Task{[weak self] in try? await Task.sleep(for:.seconds(300));if !Task.isCancelled{self?.close();self?.failed=true}}
    }
    func drop(_ c:NWConnection){active.removeAll{$0===c};c.cancel();if active.isEmpty && received==nil{transferProgress=nil}}
    func close(){
        expiry?.cancel();listener?.cancel();listener=nil;link="";path=""
        active.forEach{$0.cancel()};active=[];transferProgress=nil
    }
    private func read(_ c:NWConnection,_ input:Buffer){
        c.receive(minimumIncompleteLength:1,maximumLength:65536){[weak self] bytes,_,done,err in
            Task{@MainActor in
                guard let self,self.active.contains(where:{$0===c}),let bytes,err==nil else{self?.drop(c);return}
                input.bytes.append(bytes)
                let data=input.bytes
                guard let split=data.prefix(8192).range(of:Data("\r\n\r\n".utf8)) else{
                    if input.bytes.count>=8192 || done{self.drop(c)}else{self.read(c,input)};return
                }
                let header=String(decoding:data[..<split.lowerBound],as:UTF8.self).components(separatedBy:"\r\n")
                let method=header.first?.components(separatedBy:" ") ?? []
                func field(_ name:String)->String {header.first{$0.lowercased().hasPrefix(name+":")}.map{String($0.dropFirst(name.count+1)).trim} ?? ""}
                guard !self.path.isEmpty,method.count==3,method[1]==self.path,"http://"+field("host")+self.path==self.link else{self.drop(c);return}
                if method[0]=="GET" {self.reply(c,Self.page(backupOnly:self.backupOnly),false);return}
                guard method[0]=="POST",field("origin").isEmpty || field("origin")+self.path==self.link,let n=Int(field("content-length")),n>0,n<=64_000_000 else{self.drop(c);return}
                let body=data[split.upperBound...]
                if self.backupOnly {self.transferProgress=min(1,Double(body.count)/Double(n))}
                if body.count<n {if done{self.transferProgress=nil;self.drop(c)}else{self.read(c,input)};return}
                if self.backupOnly {
                    guard body.count==n,body.starts(with:AndroidImport.encrypted) || body.starts(with:Secret.header) else{
                        self.reply(c,"Yalnızca şifreli .fiptv yedeği kullanılabilir.",false);return
                    }
                    self.received=Data(body)
                }
                else {
                    guard n<=16384,field("content-type").hasPrefix("application/x-www-form-urlencoded") else{self.drop(c);return}
                    var fields=[String:String]()
                    for pair in String(decoding:body,as:UTF8.self).split(separator:"&"){
                        let kv=pair.split(separator:"=",maxSplits:1,omittingEmptySubsequences:false)
                        if kv.count==2 {fields[String(kv[0])]=String(kv[1]).replacingOccurrences(of:"+",with:" ").removingPercentEncoding}
                    }
                    var a=Account();a.mode=fields["mode"] ?? "";a.address=fields["url"]?.trim ?? "";a.user=fields["user"] ?? "";a.password=fields["password"] ?? "";a.mac=fields["mac"] ?? "";a.name=fields["name"]?.trim ?? ""
                    guard ["m3u","xtream","stalker"].contains(a.mode),let host=a.base?.host else{self.reply(c,"Invalid URL",false);return}
                    if a.name.isEmpty {a.name=host};self.result=a
                }
                self.reply(c,"FreeIPTV · Cihazda onayla / Confirm on device",true)
            }
        }
    }
    func reply(_ c:NWConnection,_ message:String,_ final:Bool){
        if final {active.removeAll{$0===c};close()}
        let text="HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\nContent-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; form-action 'self'\r\nContent-Length: \(message.utf8.count)\r\nConnection: close\r\n\r\n"+message
        c.send(content:Data(text.utf8),completion:.contentProcessed{[weak self] _ in c.cancel();Task{@MainActor in self?.drop(c)}})
    }
    static func page(backupOnly:Bool)->String {
        let header="""
    <meta name=viewport content="width=device-width,initial-scale=1"><title>FreeIPTV</title>
    <style>body{background:#0d1422;color:white;max-width:420px;margin:auto;padding:5%;font:17px system-ui}h2{color:#ffda72}input,select,button{box-sizing:border-box;padding:13px;margin:5px 0;width:100%;border:none;border-radius:10px;font-size:16px}button{background:#ffda72}</style>
    <h2>FreeIPTV</h2>
    """
        if !backupOnly{return header+"""
    <h3>Yeni yayın listesi ekle / Add a new playlist</h3>
    <p>Android hesabını aktarmak için bu sayfayı kapat. iPhone’da Ayarlar → QR ile giriş bölümünü aç.</p>
    <p>Bu yerel HTTP bağlantısı şifrelenmez. Yalnızca güvendiğin ağda kullan. / Trusted LAN only.</p>
    <form method=post autocomplete=off><select name=mode><option value=m3u>M3U<option value=xtream>Xtream<option value=stalker>Stalker MAC</select>
    <input name=name placeholder="Liste adı / Name"><input name=url required type=url placeholder="https://"><input name=user placeholder="Kullanıcı / Username">
    <input name=password type=password placeholder="Parola / Password"><input name=mac placeholder="MAC"><button>Gönder / Send</button></form>
    """}
        return header+"""
    <h3>Şifreli yedek aktar / Transfer encrypted backup</h3>
    <p>Şifreli .fiptv dosyasını seç. Yedek parolasını yalnızca iPhone, iPad veya Apple TV’ye gir.</p>
    <input type=file id=f><button id=send onclick="sendFile()">Yedek gönder / Transfer</button><progress id=p max=100 value=0 hidden style="width:100%"></progress><p id=status role=status></p>
    <script>
    async function sendFile(){
        let file=document.getElementById('f').files[0],s=document.getElementById('status'),b=document.getElementById('send'),p=document.getElementById('p');
        if(!file||file.size>64000000){s.textContent='Dosya seç / Select file · Max 64 MB';return}
        b.disabled=true;
        try{
            let head=await file.slice(0,20).text();
            if(head.startsWith('FreeIPTV-Android-2')){s.textContent='Bu yedek şifresiz. Dosyayı iPhone’da aç veya Android’de şifreli yedek oluştur. / Open this unencrypted file locally on iPhone or create an encrypted backup on Android.';b.disabled=false;return}
            if(!/^FreeIPTV-(Android-1|Apple-2)/.test(head)){s.textContent='Şifreli / Encrypted only';b.disabled=false;return}
            p.hidden=false;p.value=0;s.textContent='Yükleniyor / Uploading';
            let x=new XMLHttpRequest();
            x.open('POST',location.href);x.timeout=90000;
            x.upload.onprogress=e=>{if(e.lengthComputable){p.value=Math.floor(100*e.loaded/e.total);s.textContent='Aktarılıyor / Transferring · '+p.value+'%'}};
            x.onload=()=>{if(x.status===200&&x.responseText.includes('Confirm on device')){p.value=100;s.textContent='Dosya ulaştı. iPhone/iPad/Apple TV’de yedek parolasını gir ve onayla. / File received. Enter the backup password on the receiving device and confirm.'}else{s.textContent=x.responseText||'Tekrar dene / Retry';b.disabled=false}};
            x.onerror=x.ontimeout=()=>{s.textContent='Bağlantıyı kontrol et / Check connection';b.disabled=false};x.send(file)
        }catch{s.textContent='Tekrar dene / Retry';b.disabled=false}
    }
    </script>
    """
    }
}
struct PairView:View {
    let backupOnly:Bool
    @StateObject var pair=Pair()
    @EnvironmentObject var s:ChannelStore
    @State var password=""
    @State var working=false
    @State private var error=""
    @State private var writing=false
    @FocusState private var passwordFocused:Bool
    private func restore(_ data:Data) {
        guard !working,!s.busy,!password.isEmpty else{return}
        guard !s.membership.busy else {
            error=s.t("Hesap eşitlemesi sürüyor. Bittiğinde tekrar dene.","Account sync is running. Try again when it finishes.")
            return
        }
        let entered=password,tracker=pair,serial=s.revision
        passwordFocused=false;working=true;error="";s.busy=true;tracker.parsedCount=0
        Task{@MainActor in
            defer{working=false;writing=false;s.busy=false}
            let backup:LibraryBackup
            do {
                backup=try await Task.detached(priority:.userInitiated) {
                    try LibraryBackup.restore(data,password:entered,progress:{count in
                        Task{@MainActor in tracker.parsedCount=count}
                    })
                }.value
            }catch{
                password=""
                switch error {
                case CryptoKitError.authenticationFailure:
                    self.error=s.t("Yedek parolası yanlış veya dosya hasarlı. Kayıtların değişmedi.","Incorrect backup password or damaged file. Your data is unchanged.")
                case CatalogError.tooLarge:
                    self.error=s.t("Yedek bu sürümün boyut sınırını aşıyor. Kayıtların değişmedi.","The backup exceeds this version’s size limit. Your data is unchanged.")
                default:
                    self.error=s.t("Yedek dosyası eksik veya okunamıyor. Kayıtların değişmedi.","Incomplete or unreadable backup. Your data is unchanged.")
                }
                return
            }
            writing=true
            do {
                guard s.revision==serial else{throw SyncError.libraryChanged}
                try await s.restore(backup,preserveCurrent:true)
                password=""
                let n=backup.state.accounts.count
                s.alert=s.t("Yedek başarıyla geri yüklendi. \(n) IPTV listesi aktarıldı. Önceki kayıtların güvenlik yedeğinde korundu.","Backup restored. Transferred \(n) IPTV playlists. Your previous data was saved in a recovery copy.")
            }catch{
                self.error=s.t("Aktarım tamamlanamadı. Hesap eşitlemesini ve boş alanı kontrol et. Kayıtların değişmedi.","Restore failed. Check account sync and available storage. Your data is unchanged.")
            }
        }
    }
    private var status:String {
        if writing{return s.t("Listeler cihazda şifrelenip kaydediliyor…","Encrypting and saving playlists on this device…")}
        let n=pair.parsedCount
        if n>0{return s.t("\(n) kayıt okundu. Listeler kontrol ediliyor…","Read \(n) entries. Checking playlists…")}
        return s.t("Yedek açılıyor…","Opening backup…")
    }
    var body:some View {
        ScrollView{VStack(spacing:18){
            if let a=pair.result {
                Text(a.base?.host ?? "FreeIPTV").font(.headline)
                Text(a.name)
                Button(s.t("Bağlan ve kaydet","Connect & save")){Task{await s.load(a)}}.disabled(s.busy)
            }else if let data=pair.received {
                Label(s.t("Yedek dosyası ulaştı","Backup received"),systemImage:"checkmark.circle.fill")
                    .font(.headline).foregroundStyle(Color.green)
                    .accessibilityIdentifier("backup-received")
                Text(ByteCountFormatter.string(fromByteCount:Int64(data.count),countStyle:.file)).font(.caption).foregroundStyle(Ink.muted)
                VStack(alignment:.leading,spacing:10){
                    Text(s.t("Yedek parolası","Backup password")).font(.headline).foregroundStyle(.white)
                    SecureField("",text:$password,prompt:Text(s.t("Yedek parolanı gir","Enter backup password")).foregroundStyle(Ink.muted))
                        .textFieldStyle(.plain)
                        .foregroundStyle(.white)
                        .tint(Ink.gold)
                        .padding(14)
                        .frame(minHeight:52)
                        .background(Ink.card,in:RoundedRectangle(cornerRadius:12))
                        .overlay(RoundedRectangle(cornerRadius:12).stroke(Ink.gold,lineWidth:1.5))
                        .focused($passwordFocused)
                        .accessibilityIdentifier("backup-transfer-password")
                        .disabled(working)
                    Text(s.t("Android’de yedeği oluştururken belirlediğin parola. Hesap şifren veya PIN değil.","The password you set when creating the backup, not your account password or PIN.")).font(.footnote).foregroundStyle(Ink.muted)
                    Text(s.t("Geri yükleme listelerini ve profillerini değiştirir. Önce mevcut verilerin şifreli güvenlik yedeği alınır.","Restore replaces playlists and profiles. An encrypted recovery copy of your current data is created first.")).font(.footnote).foregroundStyle(Ink.gold)
                    if !error.isEmpty {
                        Text(error).font(.footnote).foregroundStyle(Color.red).accessibilityIdentifier("backup-transfer-error")
                    }
                }.frame(maxWidth:.infinity,alignment:.leading)
                if working {ProgressView(status).accessibilityIdentifier("backup-working")}
                Button {restore(data)} label:{
                    Text(s.t("Onayla ve geri yükle","Confirm restore")).font(.headline).frame(maxWidth:.infinity).padding(.vertical,6)
                }.buttonStyle(.borderedProminent)
                    .tint(Ink.gold)
                    .foregroundStyle(.black)
                    .disabled(working || password.isEmpty)
                    .accessibilityIdentifier("backup-restore-confirm")
            }else if !pair.link.isEmpty{
                Text(backupOnly ? s.t("Şifreli yedek aktar","Transfer encrypted backup"):s.t("Yeni yayın listesi ekle","Add a new playlist")).font(.headline)
                if let progress=pair.transferProgress,backupOnly {
                    ProgressView(value:progress){Text(s.t("Dosya alınıyor","Receiving file"))}currentValueLabel:{Text("\(Int(progress*100))%")}
                }else{
                    Text(s.t("Aynı ağdaki telefonla tara · 5 dakika","Scan on the same network · 5 minutes"))
                    QR(url:pair.link)
                }
                if backupOnly {
                    Text(s.t("Yalnızca şifreli .fiptv dosyasını seç. Parolayı bu cihazda gir.","Choose an encrypted .fiptv file. Enter the password on this device.")).font(.caption)
                }else{
                    Text(s.t("Yalnızca güvendiğin ağda kullan. Yerel HTTP bağlantısı şifrelenmez.","Only use on a trusted network. Local HTTP is unencrypted.")).font(.caption)
                }
            }else if pair.failed {Text(s.t("Yerel ağı ve izinleri kontrol et.","Check local network and permissions."))}
            else{ProgressView()}
            Button(s.t(pair.received == nil ? "Kodu yenile":"Aktarımı iptal et ve yeni kod al",pair.received == nil ? "New code":"Cancel transfer and get new code")){
                password="";error="";pair.start(backupOnly:backupOnly)
            }.disabled(working)
        }.padding()}.navigationBarBackButtonHidden(working)
            .onAppear{
                #if DEBUG
                #if targetEnvironment(simulator)
                if backupOnly,CommandLine.arguments.contains("-backupTransferFixture"),let url=Bundle.main.url(forResource:"fixture",withExtension:"fiptv"),let data=try? Data(contentsOf:url){pair.received=data;return}
                #endif
                #endif
                pair.start(backupOnly:backupOnly)
            }.onDisappear{pair.close()}
    }
}

struct QRChoices:View {
    @EnvironmentObject var s:ChannelStore
    var body:some View {
        AccountScreen(m:s.membership,showPair:true)
    }
}
