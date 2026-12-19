import SwiftUI
import CryptoKit
import CoreImage
import UIKit
let site=URL(string:"https://erdinckarabatak.github.io/freeiptv-players-/indir/")!
func qr(_ text:String)->UIImage? {
    guard let f=CIFilter(name:"CIQRCodeGenerator") else{return nil}
    f.setValue(Data(text.utf8),forKey:"inputMessage")
    guard let i=f.outputImage?.transformed(by:CGAffineTransform(scaleX:8,y:8)),let cg=CIContext().createCGImage(i,from:i.extent) else{return nil}
    return UIImage(cgImage:cg)
}
struct QR:View {
    let url:String
    var body:some View{
        if let image=qr(url){
            Image(uiImage:image).resizable().interpolation(.none).scaledToFit().padding(14).background(.white,in:RoundedRectangle(cornerRadius:10)).frame(width:onTV ? 330:224).privacySensitive()
        }
    }
}
struct ShareApp:View {
    @EnvironmentObject var s:ChannelStore
    var body:some View{
        VStack(spacing:20){
            Text(s.t("Android indirme sayfası","Android download page"))
            QR(url:site.absoluteString)
            Text(site.absoluteString).font(.caption)
            #if os(iOS)
            ShareLink(item:site)
            #endif
            Text(s.t("Bu bağlantı Apple test erişimi veya hesap bilgisi içermez.","This link contains no Apple test access or sign-in details.")).font(.footnote)
        }.padding()
    }
}
enum Feed {
    static func verify(_ data:Data)throws->Object {
        guard data.count<=32768,let env=try JSONSerialization.jsonObject(with:data) as? Object,
              let payload=Data(base64Encoded:env.str("payload")),let sig=Data(base64Encoded:env.str("signature")) else{throw CatalogError.invalid}
        let check=try P256.Signing.PublicKey(derRepresentation:Data(base64Encoded:"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEjENNk6pCkkQnHFbxzYU1IVyIyPL74mzofXkRdiVmbc4RD/QA6ZHHuUqi35lwb0d4J7lc7i53dW3liaSz5gIL4A==")!)
        guard try check.isValidSignature(.init(derRepresentation:sig),for:payload),let payload=try JSONSerialization.jsonObject(with:payload) as? Object,payload.str("app")=="freeiptv-players",payload.str("schema")=="1" else {throw CatalogError.invalid}
        return payload
    }
}
@MainActor final class Notices:ObservableObject {
    static var version:String {(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")+" ("+(Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "")+")"}
    @Published var text=""
    var checking=false
    var last=Date.distantPast
    func check(_ s:ChannelStore,manual:Bool=false)async{
        guard !checking,!s.locked,!s.demo,manual || ((s.prefs.announcements || s.prefs.autoUpdate) && Date().timeIntervalSince(last)>900) else{return}
        checking=true;last=Date();defer{checking=false}
        let defaults=UserDefaults.standard
        do{
            let (bytes,url)=try await Provider.get(site.appendingPathComponent("notifications-v1.json"),limit:32768)
            guard url.host==site.host,url.scheme=="https" else {throw CatalogError.invalid}
            let body=try Feed.verify(bytes)
            guard let revision=Int(body.str("revision")),revision>=defaults.integer(forKey:"signedVersion") else{throw CatalogError.invalid}
            defaults.set(revision,forKey:"signedVersion")
            let note=body.dict("notice"),target=onTV ? "tvos":"ios",now=Date().timeIntervalSince1970
            let build=Int(body.dict("apple").dict(target).str("build"))
            text=s.t("Duyurular kontrol edildi. Apple sürümünü TestFlight’ta kontrol et.","Notices checked. Check the Apple build in TestFlight.")
            var show=[String]()
            if let build,build>(Int(Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "") ?? 0),manual || s.prefs.autoUpdate {
                show.append(s.t("Yeni sürüm TestFlight’ta · ","New build in TestFlight · ")+String(build))
            }
            if s.prefs.announcements,["freeiptv_all","freeiptv_apple","freeiptv_"+target].contains(note.str("target")),let start=Double(note.str("start")),let end=Double(note.str("end")),start<=now,now<=end,!note.str("body").isEmpty {
                show.append(String(note.str("title").prefix(90))+"\n"+String(note.str("body").prefix(550)))
            }
            if !show.isEmpty {
                text=show.joined(separator:"\n")
                if !manual,revision>defaults.integer(forKey:"noticeSeen"),!s.locked,s.panel==nil,s.player==nil,s.alert==nil{
                    s.alert=text;defaults.set(revision,forKey:"noticeSeen")
                }
            }
        }catch{text=s.t("Duyuru kaynağına erişilemedi veya imza doğrulanamadı.","Notice feed unavailable or invalid signature.")}
    }
}
struct Updates:View {
    @EnvironmentObject var s:ChannelStore
    @EnvironmentObject var notices:Notices
    var body:some View{
        Form{
            Section("FreeIPTV · "+Notices.version){
                Toggle(s.t("Uygulama içi duyurular","In-app notices"),isOn:$s.prefs.announcements)
                Toggle(s.t("Sürüm duyurularını otomatik kontrol et","Automatically check release notices"),isOn:$s.prefs.autoUpdate)
                Button(s.t("Duyuruları kontrol et","Check notices")){Task{await notices.check(s,manual:true)}}.disabled(s.demo)
                if !notices.text.isEmpty {Text(notices.text)}
            }
            Section("TestFlight"){
                Text(onTV ? "TestFlight → FreeIPTV → More → Turn On Automatic Updates":"TestFlight → FreeIPTV → App Information → Automatic Updates")
                Text(s.t("Kurulum ve güncellemeleri TestFlight yönetir. Liste yenileme ayrıdır.","TestFlight handles installation and updates. Playlist refresh is separate."))
                #if os(iOS)
                Button(s.t("TestFlight’ı aç","Open TestFlight")){
                    UIApplication.shared.open(URL(string:"itms-beta://")!,options:[:]){success in
                        if !success {UIApplication.shared.open(URL(string:"https://testflight.apple.com/")!)}
                    }
                }
                #endif
            }
        }.onChange(of:s.prefs){_,_ in s.save()}
    }
}
