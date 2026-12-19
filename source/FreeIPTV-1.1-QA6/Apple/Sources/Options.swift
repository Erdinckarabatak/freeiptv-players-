import SwiftUI
import UniformTypeIdentifiers
import UIKit

struct PanelView:View {
    @EnvironmentObject var s:ChannelStore
    let panel:Panel
    var body:some View {
        NavigationStack {
            VStack(spacing:4){
                HStack {Brand();Spacer()
                    if !s.locked {Button(s.t("Kapat","Close")){s.panel=nil}.disabled(s.busy)}
                }.padding(.horizontal)
                if s.busy {ProgressView()}
                if s.locked || panel == .profiles {TransferReceipt();Profiles()}
                else {
                    switch panel {
                    case .qr:QRChoices()
                    case .backup:Backups()
                    case .account:AccountScreen(m:s.membership)
                    case .add:AccountForm(account:s.editing ?? Account())
                    case .groups:Categories()
                    case .settings:Settings()
                    case .info:About()
                    case .share:ShareApp()
                    default:EmptyView()
                    }
                }
            }
            .interactiveDismissDisabled(s.locked || s.busy)
            .alert("FreeIPTV",isPresented:Binding(get:{s.alert != nil},set:{if !$0{s.alert=nil}})){
                Button("OK"){s.alert=nil}
            } message:{Text(s.alert ?? "")}
        }.tint(Ink.gold)
    }
}
struct Profiles:View {
    @EnvironmentObject var s:ChannelStore
    @State var selected:Int?
    @State var pin=""
    @State var bad=false
    @State var count=0
    @State var wait=false
    var body:some View {
        Form {
            Section(s.t("Kim izliyor?","Who is watching?")){
                ForEach(Array(s.state.viewers.enumerated()),id:\.element.id){i,v in
                    Button{pin="";bad=false
                        if v.pin==nil {Task{await s.activate(i)}}else{selected=i}
                    }label:{Label(v.name,systemImage:v.pin==nil ? "person.circle":"lock.circle")}.disabled(wait || s.busy)
                    if selected==i {
                        SecureField("PIN",text:$pin)
                        if bad {Text(wait ? s.t("30 saniye bekle","Wait 30 seconds"):s.t("PIN hatalı","Incorrect PIN")).foregroundStyle(.red)}
                        Button(s.t("Giriş","Sign in")){
                            if Secret.verify(pin,v.pin) {Task{await s.activate(i)}}
                            else {pin="";bad=true;count+=1;if count>=5 {wait=true;Task{try? await Task.sleep(for:.seconds(30));wait=false;count=0}}}
                        }.disabled(wait || s.busy)
                    }
                }
            }
            if !s.locked && !s.busy {
                Section { NavigationLink { ProfileEditor() } label: {
                    Label(s.t("Profil adını değiştir","Rename profile"),systemImage:"pencil")
                }.accessibilityIdentifier("profile-rename-direct") }
            }
        }
    }
}
struct ProfileEditor:View {
    @EnvironmentObject var s:ChannelStore
    @State var name=""
    @State var old=""
    @State var pin=""
    @State var again=""
    @State var fresh=""
    @State var erase=false
    @State var savedName:String?
    func good()->Bool {
        if Secret.verify(old,s.viewer.pin){return true}
        s.alert=s.t("Mevcut PIN hatalı","Incorrect current PIN");return false
    }
    var body:some View {
        Form{
            Section(s.t("Profil adı","Profile name")){
                TextField(s.t("İsim","Name"),text:$name).accessibilityIdentifier("new-name")
                Button(s.t("Adı kaydet","Save name")){
                    if !s.state.viewers.contains(where:{$0.id != s.viewer.id && $0.name.folded==name.trim.folded}) {
                        if s.viewer.historyOwner==nil{s.viewer.historyOwner=s.viewer.name}
                        s.viewer.name=name.trim;s.save();savedName=name.trim
                    }
                    else{s.alert=s.t("Bu isim kullanılıyor","Name in use")}
                }.disabled(name.trim.isEmpty || name.trim.count>60 || name.trim.folded=="kids" || name.trim.folded=="profil ekle").accessibilityIdentifier("save-name")
                if savedName==name.trim {Text(s.t("Profil adı kaydedildi","Profile name saved")).font(.footnote).accessibilityIdentifier("profile-name-saved")}
            }
            Section(s.t("Ebeveyn denetimi","Parental controls")){
                if s.viewer.pin != nil {
                    Toggle(s.t("Çocuk filtresi","Kids filter"),isOn:Binding(get:{s.viewer.kids==true},set:{flag in if good(){s.viewer.kids=flag;s.save();s.rebuild()}}))
                    Text(s.t("Yalnızca başlık ve grup işaretlerini denetler. Güvenli seçim için grupları da kilitle.","Checks title and group labels only. Lock groups to further restrict access.")).font(.caption)
                }
                if s.viewer.pin != nil {SecureField(s.t("Mevcut PIN","Current PIN"),text:$old)}
                SecureField(s.t("Yeni PIN · 4–8 rakam","New PIN · 4–8 digits"),text:$pin)
                SecureField(s.t("Tekrar","Repeat"),text:$again)
                Button(s.t("PIN kaydet","Save PIN")){
                    guard good() else{return}
                    do{s.viewer.pin=try Secret.pin(pin);old="";pin="";again="";s.save();s.alert=s.t("Kaydedildi","Saved")}catch{s.alert="PIN · \(s.t("Hata","Error"))"}
                }.disabled(pin != again || !(4...8).contains(pin.count) || !pin.allSatisfy(\.isNumber))
                if s.viewer.pin != nil {
                    Button(s.t("PIN kaldır","Remove PIN"),role:.destructive){if good(){s.viewer.pin=nil;s.viewer.kids=nil;s.viewer.locked=[];s.save();old=""}}
                }
            }
            Section(s.t("Yeni profil","New profile")){
                TextField(s.t("İsim","Name"),text:$fresh)
                Button(s.t("Profil ekle","Add profile")){
                    guard good() else{return}
                    var v=Viewer(name:fresh.trim)
                    if s.state.viewers.contains(where:{($0.historyOwner ?? $0.name).folded==fresh.trim.folded}){v.historyOwner=v.id.uuidString}
                    v.list=s.viewer.list;v.hidden=s.viewer.hidden;v.locked=s.viewer.locked;v.pin=s.viewer.pin;v.kids=s.viewer.kids
                    v.prefs.english=s.en;s.state.viewers.append(v);s.save();fresh="";s.alert=s.t("Profil eklendi","Profile saved")
                }.disabled(fresh.trim.isEmpty || s.state.viewers.count>=100 || s.state.viewers.contains{$0.name.folded==fresh.trim.folded})
                if s.state.viewers.count>1 {
                    Button(s.t("Bu profili sil","Remove this profile"),role:.destructive){if good(){erase=true}}
                }
            }
        }.onAppear{name=s.viewer.name}
        .toolbar{ToolbarItem(placement:.confirmationAction){
            Button(s.t("Bitti","Done")){s.panel=nil}.accessibilityIdentifier("profile-edit-close")
        }}
        .confirmationDialog(s.t("Profil ve geçmişi silinsin mi?","Remove profile and its history?"),isPresented:$erase,titleVisibility:.visible){
            Button(s.t("Sil","Delete"),role:.destructive){
                let id=s.viewer.id
                s.state.plans.removeAll{$0.viewer==id}
                var copy=s.state;copy.viewers.remove(at:copy.active);copy.active=0;s.state=copy;s.save()
                s.catalog=Catalog([]);s.locked=true;s.panel = .profiles
            }
        }
    }
}
struct AccountForm:View {
    @EnvironmentObject var s:ChannelStore
    @State var account:Account
    @State var reveal=false
    var body:some View {
        Form {
            if s.editing==nil{
                Section{
                    NavigationLink{QRChoices()}label:{Label(s.t("QR ile giriş","QR sign-in"),systemImage:"qrcode")}.accessibilityIdentifier("add-qr")
                }
                Section(s.t("Yeni liste","New playlist")){
                    NavigationLink{PairView(backupOnly:false)}label:{Label(s.t("Başka telefondan liste ekle","Add a playlist from another phone"),systemImage:"plus.rectangle.on.rectangle")}.accessibilityIdentifier("add-provider")
                }
            }
            Section(s.t("Liste bilgileri","Playlist details")){
                TextField(s.t("Liste adı","Playlist name"),text:$account.name)
                Picker(s.t("Giriş türü","Sign-in method"),selection:$account.mode){
                    Text("M3U").tag("m3u");Text("Xtream").tag("xtream");Text("Stalker MAC").tag("stalker")
                }
                if reveal {
                    TextField(s.t("Sunucu veya liste adresi","Server or playlist URL"),text:$account.address)
                } else {SecureField(s.t("Sunucu veya liste adresi","Server or playlist URL"),text:$account.address)}
                Toggle(s.t("Adresi göster","Show URL"),isOn:$reveal)
                if account.mode=="xtream" {
                    TextField(s.t("Kullanıcı adı","Username"),text:$account.user).privacySensitive()
                    SecureField(s.t("Parola","Password"),text:$account.password)
                } else if account.mode=="stalker"{TextField("MAC",text:$account.mac)}
                SecureField(s.t("XMLTV adresi · isteğe bağlı","Optional XMLTV URL"),text:$account.guide)
                Text(s.t("Giriş bilgilerin bu cihazda şifreli saklanır. Mümkünse HTTPS kullan.","Credentials stay encrypted on this device. Prefer HTTPS.")).font(.caption)
                Button(s.t("Bağlan ve kaydet","Connect & save")){
                    var a=account
                    a.address=a.address.trim;a.user=a.user.trim;a.guide=a.guide.trim
                    if a.mode != "xtream"{a.user="";a.password=""}
                    if a.mode != "stalker"{a.mac=""}
                    guard let url=a.base, a.guide.isEmpty || ListReader.http(a.guide) != nil else{s.alert=s.t("Geçerli bir adres gir","Enter a valid URL");return}
                    if a.name.trim.isEmpty {a.name=url.host ?? "FreeIPTV"}
                    Task{await s.load(a)}
                }.disabled(s.busy || account.address.trim.isEmpty || (account.mode=="xtream" && (account.user.isEmpty || account.password.isEmpty)) || (account.mode=="stalker" && account.mac.isEmpty))
            }
            if s.editing==nil {
                Section{
                    NavigationLink(s.t("M3U veya Android / Apple yedeği aç","Open M3U or Android / Apple backup")){Backups()}
                    Button(s.t("Örnek kataloğu aç","Explore sample library")){s.preview()}
                }
            }
        }.autocorrectionDisabled().textInputAutocapitalization(.never)
    }
}
struct Playlists:View {
    @EnvironmentObject var s:ChannelStore
    @State var remove:Account?
    var body:some View{
        Form {
            Button(s.t("Liste ekle","Add playlist")){s.add()}
            ForEach(s.state.accounts){a in
                Section(a.name){
                    Button {Task{await s.choose(a)}}label:{Label(a.mode.uppercased()+" · "+a.name,systemImage:a.id==s.viewer.list ? "checkmark.circle.fill":"circle")}
                    if !a.user.isEmpty {Text(a.user).privacySensitive()}
                    if a.expires>0 {Text(s.t("Bitiş · ","Expires · ")+Date(timeIntervalSince1970:a.expires).formatted(date:.abbreviated,time:.omitted))}
                    if a.connections>0 {Text(s.t("Bağlantı · ","Connections · ")+String(a.connections))}
                    if a.base != nil {
                        Button(s.t("Düzenle","Edit")){s.add(a)}
                        Button(s.t("Listeyi yenile","Refresh playlist")){Task{await s.load(a)}}
                    }
                    Button(s.t("Listeyi sil","Remove playlist"),role:.destructive){remove=a}
                }
            }
        }.disabled(s.busy)
        .confirmationDialog(s.t("Liste tüm profillerden silinsin mi?","Remove playlist from all profiles?"),isPresented:Binding(get:{remove != nil},set:{if !$0{remove=nil}}),titleVisibility:.visible,presenting:remove){a in
            Button(s.t("Sil","Remove"),role:.destructive){Task{await s.remove(a)}}
        }
    }
}
struct Categories:View {
    @EnvironmentObject var s:ChannelStore
    @State var kind=Kind.live
    @State var pin=""
    @State var query=""
    @State var groups=[String]()
    @State var allowed=false
    func set(_ key:String,_ visible:Bool){
        let k=kind.rawValue+"|"+key
        if visible{s.viewer.hidden.remove(k)}else{s.viewer.hidden.insert(k)}
    }
    var body:some View {
        Form {
            if !allowed && s.viewer.pin != nil {
                SecureField("PIN",text:$pin)
                Button(s.t("Kilidi aç","Unlock")){allowed=Secret.verify(pin,s.viewer.pin);pin=""}
            }else{
                Picker(s.t("Bölüm","Section"),selection:$kind){
                    Text(SectionID.live.label(s.en)).tag(Kind.live);Text(SectionID.movies.label(s.en)).tag(Kind.movie);Text(SectionID.series.label(s.en)).tag(Kind.series)
                }
                Text(s.t("Canlı TV seçimlerin Spor bölümüne de uygulanır.","Live TV selections also apply to Sports.")).font(.caption)
                TextField(s.t("Ülke veya grup ara","Search country or group"),text:$query)
                Button(s.t("Tümünü göster","Show all")){for g in groups {set(g,true)};s.save()}
                Button(s.t("Tümünü gizle","Hide all")){for g in groups {set(g,false)};s.save()}
                ForEach(groups.filter{query.isEmpty || $0.folded.contains(query.folded)},id:\.self){g in
                    let k=kind.rawValue+"|"+g
                    Toggle(g,isOn:Binding(get:{!s.viewer.hidden.contains(k)},set:{set(g,$0);s.save()}))
                    if s.viewer.pin != nil {
                        Button{if s.viewer.locked.contains(k) || s.viewer.locked.contains(g){s.viewer.locked.remove(k);s.viewer.locked.remove(g)}else{s.viewer.locked.insert(k)};s.save()}label:{
                            Label(s.viewer.locked.contains(k) ? s.t("Kilidi kaldır","Unlock"):s.t("Kilitle","Lock"),systemImage:s.viewer.locked.contains(k) ? "lock.fill":"lock.open")
                        }
                    }
                }
            }
        }.task(id:kind){let rows=s.catalog.channels,section=kind
            groups=await Task.detached{Array(Set(rows.lazy.filter{$0.kind==section}.map(\.group))).sorted()}.value
        }.onDisappear{s.rebuild()}
    }
}
