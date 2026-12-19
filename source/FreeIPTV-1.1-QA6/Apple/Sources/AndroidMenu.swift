#if os(iOS)
import SwiftUI
import AVFoundation

extension Color {
    init(rgb:Int){self.init(red:Double(rgb>>16 & 255)/255,green:Double(rgb>>8 & 255)/255,blue:Double(rgb & 255)/255)}
}
enum AndroidLook {
    static let text=Color(rgb:0xf0f4f9), muted=Color(rgb:0xa8b2c8), gold=Color(rgb:0xf5c76b)
    static let ink=Color(rgb:0x0b0d14), panel=Color(rgb:0x131620), card=Color(rgb:0x1a1e2b)
    static let edge=Color(rgb:0x30384d), raised=Color(rgb:0x23293a), blue=Color(rgb:0x5b9bff)
    static let tabs:[SectionID]=[.home,.live,.guide,.sports,.movies,.series,.favorites]
    static let icons=["🏠","📡","📅","⚽","🎬","🎞","★"]
    static let grad=LinearGradient(colors:[blue,Color(rgb:0x8b74ff),Color(rgb:0xc678dd)],startPoint:.leading,endPoint:.trailing)
    static func label(_ tab:SectionID,_ en:Bool)->String {tab == .favorites ? (en ? "Favorites":"Favori"):tab.label(en)}
    static func font(_ n:CGFloat,_ bold:Bool=false)->Font{.custom(bold ? "Outfit-Bold":"Outfit-Medium",fixedSize:n)}
}
private typealias A = AndroidLook
struct CompactAction:View {
    var name:String
    var style:Int
    var action:()->Void
    var symbol:String?
    init(_ name:String,_ style:Int=0,symbol:String?=nil,_ action:@escaping ()->Void){self.name=name;self.style=style;self.symbol=symbol;self.action=action}
    private var stroke:Color {switch style {case 1:return A.blue;case 2:return .clear;case 3:return Color(rgb:0x38bdf8).opacity(0.7);case 4:return Color(rgb:0xe96d9a);default:return A.edge}}
    private var fill:Color {switch style{case 1:return A.blue.opacity(0.25);case 3,4:return stroke.opacity(0.23);default:return A.card}}
    var body:some View {
        Button(action:action){
            HStack(spacing:4){
                if let symbol{Image(systemName:symbol).font(.system(size:14,weight:.medium))}
                if !name.isEmpty{Text(name).font(A.font(12,style>0)).lineLimit(1).minimumScaleFactor(0.78)}
            }
                .foregroundStyle(style==2 ? Color(rgb:0x070b14):style==5 ? A.gold:A.text)
                .padding(.horizontal,9).frame(minWidth:31,minHeight:34)
                .background{if style==2{A.grad}else{fill}}.clipShape(RoundedRectangle(cornerRadius:10))
                .overlay(RoundedRectangle(cornerRadius:10).stroke(stroke,lineWidth:1))
                .padding(.vertical,5).contentShape(Rectangle())
        }.buttonStyle(.plain)
    }
}
struct AndroidBar:View {
    @EnvironmentObject var s:ChannelStore
    let wide:Bool
    var body:some View {
        VStack(spacing:0){
            HStack(spacing:6){
                Button{ s.change(.home) }label:{
                    Text("✦ FreeIPTV").font(A.font(16,true)).lineLimit(1).minimumScaleFactor(0.77).foregroundStyle(A.gold)
                        .frame(minHeight:44)
                }.buttonStyle(.plain).accessibilityIdentifier("brand-home")
                if wide {buttons(true)}else{Spacer(minLength:0)}
                if !s.locked{
                    CompactAction("",s.globalMute ? 4:3,symbol:s.globalMute ? "speaker.slash.fill":"speaker.wave.2.fill"){s.globalMute.toggle()}
                        .accessibilityLabel(s.globalMute ? s.t("Sesi aç","Unmute"):s.t("Sesi kapat","Mute")).accessibilityIdentifier("global-mute")
                    CompactAction(wide ? s.t("Ekle","Add"):"",symbol:"plus"){s.add()}.accessibilityLabel(s.t("Liste ekle","Add playlist")).accessibilityIdentifier("add-list")
                    CompactAction(String(s.viewer.name.prefix(wide ? 10:6)),symbol:"person.crop.circle"){s.panel = .profiles}.accessibilityLabel(s.viewer.name).accessibilityIdentifier("profile-name")
                    CompactAction("",symbol:"gearshape"){s.panel = .settings}.accessibilityLabel(s.t("Ayarlar","Settings")).accessibilityIdentifier("settings")
                }
            }.padding(.horizontal,wide ? 14:10).padding(.vertical,3).frame(maxWidth:.infinity)
                .background(Color(rgb:0x0e111b)).overlay(Rectangle().stroke(A.edge.opacity(0.45)))
            if !s.locked && !wide {buttons(false)}
        }.disabled(s.busy)
    }
    func buttons(_ horizontal:Bool)->some View{
        HStack(spacing:horizontal ? 6:0){
            ForEach(A.tabs){tab in
                let selected=s.tab==tab
                let name=A.label(tab,s.en)
                let icon=tab.icon
                let tint=selected || tab == .favorites ? A.gold:A.muted
                Button{s.change(tab)}label:{
                    Group {
                        if horizontal {Label(name,systemImage:icon).font(A.font(12,true)).padding(.horizontal,4).frame(height:34)}
                        else{VStack(spacing:3){
                            Image(systemName:icon).font(.system(size:15))
                            Text(name).font(A.font(10.5,selected || tab == .favorites))
                        }.frame(height:46)}
                    }.lineLimit(1).minimumScaleFactor(0.73).foregroundStyle(tint).frame(maxWidth:.infinity)
                        .background(selected ? A.gold.opacity(0.16):horizontal ? A.card:.clear,in:RoundedRectangle(cornerRadius:10))
                        .contentShape(Rectangle())
                }.buttonStyle(.plain).accessibilityLabel(name).accessibilityIdentifier("tab-"+String(tab.rawValue))
                    .accessibilityAddTraits(selected ? .isSelected:[])
            }
        }.padding(.horizontal,4).padding(.vertical,5)
            .background(horizontal ? Color.clear:Color(rgb:0x0b0e17))
            .overlay(Rectangle().stroke(horizontal ? .clear:A.gold.opacity(0.22)))
            .accessibilityElement(children:.contain).accessibilityIdentifier("main-tabs")
    }
}
struct AndroidFooter:View{
    @EnvironmentObject var s:ChannelStore
    var body:some View{
        (Text("✦ FreeIPTV Players  ·  "+s.t("Yüklü Sürüm","Installed version")+"  ").foregroundColor(A.muted)
        + Text((UIDevice.current.userInterfaceIdiom == .pad ? "iPad ":"iPhone ")+Notices.version).foregroundColor(A.gold))
            .font(A.font(10.5,true)).lineLimit(1).minimumScaleFactor(0.7).frame(maxWidth:.infinity,minHeight:27)
            .background(Color(rgb:0x0e111b)).overlay(Rectangle().stroke(A.edge.opacity(0.7)))
    }
}
private struct AccountEntry:View {
    @EnvironmentObject var s:ChannelStore
    @ObservedObject var account:Membership
    var body:some View {
        if account.signed {
            Button { s.panel = .account } label: {
                HStack(spacing:10) {
                    if account.busy {ProgressView().tint(A.gold)}
                    else {Image(systemName:account.conflict ? "exclamationmark.icloud":"person.icloud").foregroundStyle(A.gold)}
                    VStack(alignment:.leading,spacing:3) {
                        Text(s.t("FreeIPTV hesabı","FreeIPTV account")).font(A.font(15,true))
                        if !account.message.isEmpty { Text(account.message).font(A.font(13)).foregroundStyle(A.muted).multilineTextAlignment(.leading).fixedSize(horizontal:false,vertical:true) }
                    }
                    Spacer()
                    Image(systemName:"chevron.right").font(.caption).foregroundStyle(A.muted)
                }.padding(12).background(A.card,in:RoundedRectangle(cornerRadius:12))
            }.buttonStyle(.plain).accessibilityIdentifier("account-status")
            if let source=s.account, source.base != nil, s.catalog.channels.isEmpty {
                CompactAction(s.t("Kayıtlı listeyi yenile","Refresh saved playlist"),1){Task{await s.load(source)}}.disabled(s.busy || account.busy)
            }
        } else {
            Text(s.t("Android’de kullandığın FreeIPTV hesabıyla giriş yap. Listelerin ve ayarların otomatik gelir.","Sign in with your FreeIPTV account from Android to load your playlists and settings."))
                .font(A.font(14)).foregroundStyle(A.muted).fixedSize(horizontal:false,vertical:true)
            HStack(spacing:7){
                CompactAction(s.t("Giriş yap","Sign in"),2){s.panel = .account}.accessibilityIdentifier("account-entry")
                CompactAction(s.t("QR ile giriş","QR sign-in")){s.panel = .qr}.accessibilityIdentifier("qr-entry")
                CompactAction(s.t("Elle ekle","Add manually")){s.add()}
            }.frame(maxWidth:.infinity,alignment:.leading)
        }
    }
}
struct AndroidHome:View {
    @EnvironmentObject var s:ChannelStore
    let wide:Bool
    var hero:Channel? {s.homeRows.prefix(2).compactMap{$0.first}.first}
    var body:some View {
        ScrollView{
            LazyVStack(alignment:.leading,spacing:wide ? 18:14){
                if s.catalog.channels.isEmpty {
                    AccountEntry(account:s.membership)
                    HStack{
                        CompactAction(s.t("Yedekten geri yükle","Restore a backup"),5){s.panel = .backup}
                        CompactAction(s.t("Örnekleri dene","Try sample")){s.preview()}.accessibilityIdentifier("try-demo")
                    }
                }
                banner
                let keep=s.recent.filter{!$0.finished && $0.position>0 && $0.channel.kind != .live}.prefix(15).map(\.channel)
                section(s.t("▶ Kaldığın Yerden Devam Et","▶ Continue watching"),Array(keep),.history)
                ForEach([0,1,3,2,4],id:\.self){i in
                    if s.homeRows.indices.contains(i) && !s.homeRows[i].isEmpty{
                        let dest:[SectionID]=[.series,.movies,.live,.sports,.favorites]
                        let titles=s.en ? ["Recently Added Series","Recently Added Movies","Live TV","⚽ Live Matches & Sports","Favorites"]:["Son Eklenen Diziler","Son Eklenen Filmler","Canlı TV","⚽ Canlı Maç & Spor Kanalları","Favoriler"]
                        let title=(i==0 || i==1) && !s.homeRows[i].contains{($0.date ?? 0)>0} ? (i==0 ? s.t("Diziler","Series"):s.t("Filmler","Movies")):titles[i]
                        section(title,s.homeRows[i],dest[i])
                    }
                }
                HStack(spacing:6){
                    CompactAction(s.t("Son izlenenler","Recent")){s.change(.history)}
                    CompactAction(s.t("Kayıtlar","Recordings")){s.change(.recordings)}
                    if s.demo {CompactAction(s.t("Örneklerden çık","Exit sample"),5){s.endPreview()}}
                }
            }.padding(.horizontal,wide ? 20:12).padding(.vertical,10)
        }.frame(maxWidth:.infinity,maxHeight:.infinity)
    }
    var banner:some View {
        HStack(spacing:12){
            if wide,let c=hero,c.logo != nil{Poster(ch:c).frame(width:105)}
            VStack(alignment:.leading,spacing:7){
                Text("✦ "+s.t("ÖNE ÇIKAN","FEATURED")+" · "+featured).lineLimit(1).font(A.font(11,true)).foregroundStyle(A.gold)
                Text(hero?.name ?? s.account?.name ?? s.t("FreeIPTV Players'a Hoş Geldin","Welcome to FreeIPTV Players"))
                    .font(A.font(wide ? 24:19,true)).lineLimit(2)
                Text(s.t("Canlı TV, Spor, 4K Filmler ve Sezonlu Diziler — tek dokunuşla izlemeye başla.","Live TV, sports, 4K movies and series. Start watching with a tap."))
                    .font(A.font(12)).foregroundStyle(A.muted).fixedSize(horizontal:false,vertical:true).lineSpacing(3)
                ScrollView(.horizontal){
                    HStack(spacing:8){
                        if let ch=hero{
                            CompactAction(ch.kind == .series ? s.t("▶ Sezonları Gör & İzle","▶ Seasons & episodes"):s.t("▶ Hemen İzle","▶ Watch now"),2){s.detail=ch}
                        }
                        CompactAction(s.t("📡 Canlı TV'ye Geç","📡 Live TV"),1){s.change(.live)}
                        CompactAction(s.t("⚽ Spor","⚽ Sports")){s.change(.sports)}
                    }
                }.scrollIndicators(.hidden)
            }.frame(maxWidth:.infinity,alignment:.leading)
        }.padding(wide ? 20:14)
        .background(LinearGradient(colors:[Color(rgb:0x141b34),Color(rgb:0x261d4a),Color(rgb:0x0e121e)],startPoint:.leading,endPoint:.trailing),in:RoundedRectangle(cornerRadius:18))
        .overlay(RoundedRectangle(cornerRadius:18).stroke(A.gold.opacity(0.45)))
    }
    var featured:String {
        guard let c=hero else{return "FREEIPTV PLAYERS"}
        return (c.kind == .series ? s.t("DİZİ","SERIES"):s.t("FİLM","MOVIE"))+" · "+c.group
    }
    func section(_ title:String,_ items:[Channel],_ dest:SectionID)->some View{
        VStack(alignment:.leading,spacing:7){
            HStack{
                Text(title).font(A.font(15,true)).foregroundStyle(dest == .history ? A.gold:A.text)
                Spacer()
                Button(s.t("Tümünü Gör →","See all →")){s.change(dest)}
                    .font(A.font(12,true)).foregroundStyle(A.gold)
            }.lineLimit(1).minimumScaleFactor(0.78)
            if items.isEmpty{
                Text(s.t("Yarım bıraktığın filmler ve bölümler burada görünür.","Unfinished movies and episodes appear here.")).font(A.font(12)).foregroundStyle(A.muted)
            }else{
                ScrollView(.horizontal){
                    LazyHStack(spacing:12){
                        ForEach(items){c in
                            if c.kind == .live{CompactAction("📺 "+c.name){s.change(dest);s.open(c)}}
                            else{AndroidPoster(ch:c,keep:dest == .history,wide:wide).frame(width:dest == .history ? 155:(wide ? 132:108))}
                        }
                    }
                }.scrollIndicators(.hidden)
            }
        }
    }
}
struct AndroidPoster:View {
    @EnvironmentObject var s:ChannelStore
    var ch:Channel
    var keep=false
    var wide=false
    var body:some View {
        Button {if keep{s.open(ch)}else{s.detail=ch}} label:{
            VStack(alignment:.leading,spacing:0){
                ZStack{
                    A.raised
                    Image(systemName:keep ? "play.circle":ch.kind == .series ? "tv":"film").font(.title).foregroundStyle(A.muted)
                    if let link=ch.logo{
                        GeometryReader{geo in
                            AsyncImage(url:link){phase in
                                if let img=phase.image {img.resizable().scaledToFill().frame(width:geo.size.width,height:geo.size.height).clipped()}
                            }
                        }
                    }
                }.frame(height:keep ? 95:wide ? 175:139).clipped()
                VStack(alignment:.leading,spacing:3){
                    MediaScrollingTitle(title:ch.name,font:A.font(12,true),height:18)
                    if keep,let recent=s.recentFor(ch){
                        if recent.duration>0{ProgressView(value:max(0,min(1,recent.position/recent.duration))).tint(A.blue)}
                        Text("▶ "+timeText(recent.position)).foregroundStyle(A.gold).font(A.font(11))
                    }else{Text(ch.group).font(A.font(10.5)).foregroundStyle(A.muted)}
                }.lineLimit(1).padding(8)
            }.frame(maxWidth:.infinity,alignment:.leading).background(A.card)
            .clipShape(RoundedRectangle(cornerRadius:12)).overlay(RoundedRectangle(cornerRadius:12).stroke(A.edge))
        }.buttonStyle(.plain).accessibilityIdentifier("play-"+ch.name)
        .overlay(alignment:.topTrailing){MediaFavoriteButton(channel:ch).background(.black.opacity(0.62),in:Circle()).padding(3)}
        .contextMenu{
            Button(s.favorite(ch) ? s.t("Favorilerden çıkar","Unfavorite"):s.t("Favoriye ekle","Favorite")){s.toggle(ch)}
            if keep {Button(s.t("Geçmişten kaldır","Remove from history")){s.viewer.recent.removeValue(forKey:s.viewer.prefixed(ch.id));s.save();s.rebuild()}}
        }
    }
}
#endif
#if os(iOS)
struct BrowseTools:View {
    @EnvironmentObject var s:ChannelStore
    var body:some View{
        HStack(spacing:6){
            TextField(s.tab == .movies ? s.t("🔍 Film ara...","🔍 Find a movie"):s.tab == .series ? s.t("🔍 Dizi ara...","🔍 Find a series"):s.t("🔍 Kanal ara...","🔍 Find a channel"),text:$s.search)
                .font(A.font(13)).textFieldStyle(.plain).padding(.horizontal,9).frame(height:38).background(A.card,in:RoundedRectangle(cornerRadius:10))
                .submitLabel(.search).autocorrectionDisabled().onChange(of:s.search){_,_ in s.rebuild()}.accessibilityIdentifier("browse-search")
            if !s.search.isEmpty{CompactAction("✕"){s.search=""}.accessibilityLabel(s.t("Temizle","Clear"))}
            else if s.tab != .favorites {CompactAction(["⇅","A–Z","Z–A",s.t("Yeni","New")][s.prefs.sort]){s.prefs.sort=(s.prefs.sort+1)%4;s.rebuild();s.save()}.accessibilityLabel(s.t("Sırala","Sort"))}
        }
    }
}
struct AndroidBrowse:View {
    @EnvironmentObject var s:ChannelStore
    @State private var organizeFavorites=false
    @State private var orderFavorites=false
    @EnvironmentObject var dvr:Recorder
    let wide:Bool
    let height:CGFloat
    var vod:Bool{s.tab == .movies || s.tab == .series}
    var live:Bool{s.tab == .live || s.tab == .sports}
    var body:some View {
        VStack(spacing:0){
            if live && height>510 && !wide {
                VStack(spacing:7){
                    Text(s.t("📡 Canlı Yayın","📡 Live TV")).font(A.font(15,true)).foregroundStyle(A.gold)
                    Text(s.t("Aşağıdan kategori ve kanal seçin","Choose a category and channel below")).font(A.font(12)).foregroundStyle(A.muted)
                }.frame(maxWidth:.infinity).frame(height:min(195,height*0.24)).background(.black).overlay(Rectangle().stroke(A.gold.opacity(0.35)))
            }
            HStack(alignment:.top,spacing:0){
                rail.frame(width:wide ? 198:108)
                VStack(spacing:6){
                    tools
                    if s.tab == .guide {GuideScreen()}
                    else if s.filtered.isEmpty && !s.busy {
                        VStack(spacing:12){
                            Text(s.t("Bu seçimde içerik yok.","Nothing here yet.")).font(A.font(13)).foregroundStyle(A.muted)
                            if s.catalog.channels.isEmpty {CompactAction(s.t("QR ile giriş","QR sign-in"),2){s.panel = .qr};CompactAction(s.t("Elle ekle","Add manually")){s.add()}}
                        }.frame(maxWidth:.infinity,maxHeight:.infinity)
                    }else{entries}
                }.padding(7)
            }
        }.frame(maxWidth:.infinity,maxHeight:.infinity)
        .sheet(isPresented:$organizeFavorites){FavoriteFolderEditor(draft:s.viewer.favoriteFolders ?? [:]).environmentObject(s)}
        .sheet(isPresented:$orderFavorites){FavoriteOrderEditor().environmentObject(s)}
    }
    var rail:some View{
        VStack(alignment:.leading,spacing:5){
            Text(s.tab == .movies ? s.t("FİLM TÜRLERİ","MOVIE GENRES"):s.tab == .series ? s.t("DİZİ TÜRLERİ","SERIES GENRES"):s.t("KATEGORİLER","CATEGORIES")).foregroundStyle(A.gold).font(A.font(11,true)).padding(.horizontal,4)
            Button(s.t("Düzenle","Edit")){if s.tab == .favorites {organizeFavorites=true}else{s.panel = .groups}}.foregroundStyle(Color(rgb:0x75d9ad)).font(A.font(12,true)).padding(.horizontal,5).frame(minHeight:31)
            ScrollView{
                LazyVStack(alignment:.leading,spacing:3) {
                    category(nil)
                    ForEach(s.groups,id:\.self){g in category(g)}
                }
            }.accessibilityIdentifier("categories")
        }.padding(.horizontal,4).padding(.vertical,10).background(A.panel)
    }
    func category(_ g:String?)->some View{
        let label=g ?? s.t("Tümü","All")
        let active=s.group==g || (g==nil && !s.groups.contains(s.group ?? ""))
        return Button{s.select(g)}label:{
            Text(label).font(A.font(12,active)).lineLimit(2).foregroundStyle(active ? A.gold:A.text).padding(.horizontal,5)
                .frame(maxWidth:.infinity,minHeight:40,alignment:.leading).background(active ? A.raised:.clear,in:RoundedRectangle(cornerRadius:8))
                .contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityIdentifier("group-"+label)
    }
    var tools:some View{
        HStack(spacing:5){BrowseTools()
            if s.tab == .favorites {CompactAction(s.t("Sırala","Order")){orderFavorites=true}.accessibilityIdentifier("favorite-order")}
        }
    }
    var entries:some View{
        ScrollView{
            if vod && s.prefs.poster != 2{
                LazyVGrid(columns:[GridItem(.adaptive(minimum:s.prefs.poster==1 ? 152:96),spacing:9)],spacing:10){
                    ForEach(s.filtered){ch in AndroidPoster(ch:ch,wide:wide)}
                }
            }else{
                LazyVStack(spacing:6){
                    ForEach(s.filtered){ch in
                        HStack(spacing:2){
                            Button{if ch.kind == .live{s.open(ch)}else{s.detail=ch}}label:{
                                HStack(spacing:7){
                                    StationLogo(channel:ch,size:34)
                                    VStack(alignment:.leading,spacing:4){
                                        MediaScrollingTitle(title:ch.name,font:A.font(13,true),height:19)
                                        Text(s.shows(ch).first(where:\.current)?.title ?? ch.group).font(A.font(11)).foregroundStyle(A.muted)
                                    }.lineLimit(1)
                                    Spacer(minLength:0)
                                }.padding(.vertical,9).padding(.leading,7).contentShape(Rectangle())
                            }.buttonStyle(.plain).accessibilityIdentifier("play-"+ch.name)
                            .contextMenu{if ch.kind == .live{Button(s.t("Önizleme","Preview")){s.detail=ch}}}
                            MediaFavoriteButton(channel:ch)
                        }.background(A.card,in:RoundedRectangle(cornerRadius:10))
                    }
                }
            }
        }.scrollDismissesKeyboard(.immediately).id(String(s.tab.rawValue)+(s.group ?? ""))
    }
}
struct AndroidRoot:View {
    @EnvironmentObject var s:ChannelStore
    @EnvironmentObject var dvr:Recorder
    var size:CGSize
    var body:some View {
        let wide=size.width>=920
        VStack(spacing:0){
            if s.detail==nil {AndroidBar(wide:wide)}
            if !s.locked && s.tab == .home && s.detail==nil {TransferReceipt()}
            if s.busy{ProgressView().tint(A.gold)}
            if dvr.current != nil{Button(s.t("● Kaydı durdur","● Stop recording")){dvr.stop()}.foregroundStyle(.red)}
            #if DEBUG && targetEnvironment(simulator)
            if !s.labOutcome.isEmpty{Text(s.labOutcome)}
            #endif
            if s.locked{Button(s.t("Profil seç","Choose profile")){s.panel = .profiles}.frame(maxHeight:.infinity)}
            else if let d=s.detail{DetailScreen(item:d).id(d.id).padding(12)}
            else{
                switch s.tab{
                case .home:AndroidHome(wide:wide)
                case .live,.sports:LiveDeck().id(s.tab.rawValue)
                case .movies,.series:CinemaShelf().id(s.tab.rawValue)
                case .history:RecentScreen()
                case .recordings:RecordingScreen()
                default:AndroidBrowse(wide:wide,height:size.height)
                }
                AndroidFooter()
            }
        }.frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.top).background(A.ink.ignoresSafeArea()).foregroundStyle(A.text)
    }
}
#endif
#if os(iOS)
private struct CinemaShelf:View {
    @EnvironmentObject var s:ChannelStore
    @State private var filterOpen=false
    @State private var picker=false
    @State private var filter=""
    var body:some View {
        VStack(spacing:9){
            HStack{
                BrowseTools()
                Menu{
                    ForEach(0..<3,id:\.self){i in
                        Button{ s.prefs.poster=i;s.save() }label:{
                            Label([s.t("Afişler","Posters"),s.t("Büyük afişler","Large posters"),s.t("Liste","List")][i],systemImage:i==s.prefs.poster ? "checkmark":"rectangle.grid.2x2")
                        }
                    }
                    Button(s.t("Kategorileri düzenle","Edit categories")){s.panel = .groups}
                }label:{Image(systemName:"slider.horizontal.3").frame(width:40,height:38).background(A.card,in:RoundedRectangle(cornerRadius:10))}
            }
            HStack{
                Text(s.tab == .movies ? s.t("Filmler","Movies"):s.t("Diziler","Series")).font(A.font(21,true))
                Text(String(s.filtered.count)).font(A.font(13)).foregroundStyle(A.muted)
                Spacer()
                Button{filterOpen=true}label:{Image(systemName:"line.3.horizontal.decrease.circle").foregroundStyle(s.cinemaYear.isEmpty && s.cinemaRating==0 ? A.muted:A.gold).frame(width:38,height:38)}.accessibilityLabel(s.t("Filtre","Filter"))
                Button{filter="";picker=true}label:{Label(s.t("Türler","Genres"),systemImage:"square.grid.2x2").font(A.font(14,true)).foregroundStyle(A.gold).frame(minHeight:34)}
            }
            ScrollViewReader{proxy in
                ScrollView(.horizontal,showsIndicators:false){
                    LazyHStack(spacing:7){
                        Button{s.select(nil);s.cinemaNewest=true;s.rebuild()}label:{
                            Text(s.t("Son eklenenler","Recently added")).font(A.font(13,true)).foregroundStyle(s.cinemaNewest ? A.ink:A.text)
                                .padding(.horizontal,14).frame(height:35).background(s.cinemaNewest ? A.gold:A.card,in:Capsule())
                        }.buttonStyle(.plain)
                        chip(nil);ForEach(s.groups,id:\.self){g in chip(g).id(g)}
                    }
                }.frame(height:37).onChange(of:s.groups){_,_ in if let g=s.group{proxy.scrollTo(g,anchor:.center)}}
            }
            ScrollView{
                if s.cinemaNewest && s.search.isEmpty && s.cinemaYear.isEmpty && s.cinemaRating==0 {
                    let history=s.recent.filter{$0.channel.kind==s.tab.kind && $0.resume>0 && $0.channel.kind != .live}
                    if !history.isEmpty{
                        Text(s.t("Kaldığın yerden devam et","Continue watching")).font(A.font(16,true)).frame(maxWidth:.infinity,alignment:.leading)
                        ScrollView(.horizontal,showsIndicators:false){
                            HStack(spacing:8){
                                ForEach(Array(history.prefix(12)),id:\.channel.id){seen in
                                    Button{s.open(seen.channel,ask:false);s.play(seen.channel,seen.resume)}label:{
                                        VStack(alignment:.leading,spacing:6){
                                            MediaScrollingTitle(title:seen.channel.name,font:A.font(13,true),height:19)
                                            ProgressView(value:seen.duration>0 ? min(1,seen.resume/seen.duration):0).tint(A.gold)
                                        }.padding(10).frame(width:144).background(A.card,in:RoundedRectangle(cornerRadius:10))
                                    }.buttonStyle(.plain)
                                }
                            }
                        }
                    }
                    Text(s.tab == .movies ? s.t("Son eklenen filmler","Recently added movies"):s.t("Son eklenen diziler","Recently added series")).font(A.font(16,true)).frame(maxWidth:.infinity,alignment:.leading)
                }
                if s.filtered.isEmpty && !s.busy{Text(s.t("Sonuç bulunamadı","No results")).foregroundStyle(A.muted).padding()}
                LazyVGrid(columns:s.prefs.poster==2 ? [GridItem(.flexible())]:[GridItem(.adaptive(minimum:s.prefs.poster==1 ? 150:103,maximum:235),spacing:10)],spacing:15){
                    ForEach(s.filtered){c in CinemaTile(c:c,list:s.prefs.poster==2)}
                }
            }.scrollDismissesKeyboard(.immediately).id(s.group)
        }.padding(.horizontal,12).padding(.top,8)
        .sheet(isPresented:$filterOpen){
            NavigationStack{
                Form{
                    Picker(s.t("Yıl","Year"),selection:$s.cinemaYear){
                        Text(s.t("Tümü","All")).tag("")
                        ForEach(s.cinemaYears,id:\.self){Text($0).tag($0)}
                    }
                    Picker(s.t("En düşük sağlayıcı puanı","Minimum provider rating"),selection:$s.cinemaRating){
                        Text(s.t("Tümü","All")).tag(0)
                        ForEach([5,7,8],id:\.self){Text("\($0)+").tag($0)}
                    }
                    Button(s.t("Sıfırla","Reset")){s.cinemaYear="";s.cinemaRating=0}
                }.navigationTitle(s.t("Filtrele","Filter"))
                    .toolbar{Button(s.t("Tamam","Done")){s.rebuild();filterOpen=false}}
            }.onDisappear{s.rebuild()}
        }
        .sheet(isPresented:$picker){
            NavigationStack{
                List{
                    Button(s.t("Son eklenenler","Recently added")){s.select(nil);s.cinemaNewest=true;s.rebuild();picker=false}
                    Button(s.t("Tümü","All")){s.select(nil);picker=false}
                    ForEach(s.groups.filter{filter.isEmpty || $0.localizedCaseInsensitiveContains(filter)},id:\.self){g in
                        Button(g){s.select(g);picker=false}
                    }
                }.navigationTitle(s.t("Türler","Genres")).navigationBarTitleDisplayMode(.inline)
                .searchable(text:$filter,prompt:s.t("Tür ara","Find genre"))
                .toolbar{Button(s.t("Kapat","Close")){picker=false}}
            }
        }
    }
    func chip(_ g:String?)->some View{
        let active=g==s.group && !s.cinemaNewest
        return Button{s.select(g)}label:{
            Text(g ?? s.t("Tümü","All")).lineLimit(1).font(A.font(13,true)).foregroundStyle(active ? A.ink:A.text)
            .padding(.horizontal,14).frame(height:35).background(active ? A.gold:A.card,in:Capsule())
        }
    }
}
private struct CinemaTile:View {
    @EnvironmentObject var s:ChannelStore
    let c:Channel
    let list:Bool
    var body:some View{
        let seen=s.recentFor(c)
        let layout=list ? AnyLayout(HStackLayout(spacing:13)):AnyLayout(VStackLayout(alignment:.leading,spacing:7))
        Button{s.detail=c}label:{
            layout{
                Color.clear.aspectRatio(2/3.0,contentMode:.fit).frame(width:list ? 72:nil)
                    .overlay{GeometryReader{g in
                        ZStack{
                            A.raised
                            VStack(spacing:9){
                                Image(systemName:c.isSeries ? "tv":"film").font(.title3).foregroundStyle(.white.opacity(0.7))
                                if !list{Text(c.name).font(A.font(15,true)).lineLimit(3).multilineTextAlignment(.center).padding(.horizontal,6)}
                            }
                            if let url=c.logo{AsyncImage(url:url){phase in if let image=phase.image{image.resizable().scaledToFill().frame(width:g.size.width,height:g.size.height).clipped()}}}
                        }.frame(width:g.size.width,height:g.size.height)
                    }}
                    .overlay(alignment:.topLeading){
                        if !list,let value=c.rating,!value.isEmpty,value != "0"{Text("★ "+value).font(A.font(11,true)).lineLimit(1).foregroundStyle(A.gold).padding(5).background(.black.opacity(0.78),in:Capsule()).padding(5)}
                    }
                    .overlay(alignment:.bottom){if let seen,seen.resume>0,seen.duration>0{ProgressView(value:min(1,seen.resume/seen.duration)).tint(A.gold).padding(.horizontal,5).padding(.bottom,4)}}
                    .clipShape(RoundedRectangle(cornerRadius:12))
                VStack(alignment:.leading,spacing:4){
                    MediaScrollingTitle(title:c.name,font:A.font(list ? 16:14,true),height:22)
                    Text([c.year,c.group].compactMap{$0}.filter{!$0.isEmpty}.joined(separator:" · ")).font(A.font(11)).foregroundStyle(A.muted).lineLimit(1)
                    if list,let seen,seen.resume>0{Text("▶ "+timeText(seen.resume)).font(A.font(12)).foregroundStyle(A.gold)}
                }.frame(maxWidth:.infinity,alignment:.leading)
            }.padding(list ? 6:0).background(list ? A.card:Color.clear,in:RoundedRectangle(cornerRadius:14)).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityIdentifier("play-"+c.name)
        .overlay(alignment:.topTrailing){MediaFavoriteButton(channel:c).background(.black.opacity(0.62),in:Circle()).padding(3)}
        .contextMenu{Button(s.favorite(c) ? s.t("Favorilerden çıkar","Unfavorite"):s.t("Favoriye ekle","Favorite")){s.toggle(c)}}
    }
}
#endif


#if os(iOS)
private struct FavoriteFolderEditor:View {
    @EnvironmentObject var s:ChannelStore
    @Environment(\.dismiss) var dismiss
    @State var draft:[String:Set<String>]
    @State private var selected=""
    @State private var name=""
    @State private var query=""
    var body:some View{
        NavigationStack{
            List{
                Section(s.t("Klasörler","Folders")){
                    HStack{
                        TextField(s.t("Yeni klasör","New folder"),text:$name)
                        Button{
                            let n=String(name.trimmingCharacters(in:.whitespacesAndNewlines).prefix(45))
                            if !n.isEmpty {if draft[n]==nil{draft[n]=[]};selected=n;name=""}
                        }label:{Image(systemName:"plus.circle.fill")}
                    }
                    ForEach(draft.keys.sorted(),id:\.self){n in
                        Button{selected=n}label:{
                            HStack{Text(n);Spacer();if n==selected{Image(systemName:"checkmark")}}
                        }
                    }
                    if draft[selected] != nil{
                        Button(s.t("Klasörü kaldır","Remove folder"),role:.destructive){draft.removeValue(forKey:selected);selected=draft.keys.sorted().first ?? ""}
                    }
                }
                if draft[selected] != nil{
                    Section(s.t("Favorilerim","My favorites")){
                        TextField(s.t("Favori ara","Find favorite"),text:$query)
                        ForEach(s.catalog.channels.filter{s.favorite($0) && s.viewer.allowed($0) && (query.isEmpty || $0.name.localizedCaseInsensitiveContains(query))}){c in
                            Button{
                                if draft[selected]?.contains(c.stationKey)==true {draft[selected]?.remove(c.stationKey)}
                                else{draft[selected]?.insert(c.stationKey)}
                            }label:{HStack{Text(c.name);Spacer();if draft[selected]?.contains(c.stationKey)==true{Image(systemName:"checkmark.circle.fill")}}}
                        }
                    }
                }
            }.navigationTitle(s.t("Favori klasörleri","Favorite folders"))
            .toolbar{
                ToolbarItem(placement:.cancellationAction){Button(s.t("İptal","Cancel")){dismiss()}}
                ToolbarItem(placement:.confirmationAction){Button(s.t("Kaydet","Save")){
                    s.viewer.favoriteFolders=draft;s.save();s.rebuild();dismiss()
                }}
            }
            .onAppear{selected=draft.keys.sorted().first ?? ""}
        }
    }
}
#endif

#if os(iOS)
struct FavoriteOrderEditor:View {
    @EnvironmentObject var s:ChannelStore
    @Environment(\.dismiss) var dismiss
    @State private var draft=[Channel]()
    @State private var owner:UUID?
    var body:some View{
        NavigationStack{
            List{
                HStack{
                    Button("A–Z"){draft.sort{$0.name.localizedStandardCompare($1.name) == .orderedAscending}}
                    Spacer()
                    Button("Z–A"){draft.sort{$0.name.localizedStandardCompare($1.name) == .orderedDescending}}
                }.buttonStyle(.borderless)
                ForEach(Array(draft.enumerated()),id:\.element.id){i,ch in
                    HStack{
                        Text(ch.name).lineLimit(2)
                        Spacer()
                        Button{draft.swapAt(i,i-1)}label:{Image(systemName:"arrow.up")}.buttonStyle(.borderless)
                            .disabled(i==0).accessibilityIdentifier("favorite-order-up-"+ch.name)
                        Button{draft.swapAt(i,i+1)}label:{Image(systemName:"arrow.down")}.buttonStyle(.borderless)
                            .disabled(i+1>=draft.count).accessibilityIdentifier("favorite-order-down-"+ch.name)
                    }
                }
            }.navigationTitle(s.t("Favori sırası","Favorite order"))
                .toolbar{
                    ToolbarItem(placement:.cancellationAction){Button(s.t("İptal","Cancel")){dismiss()}}
                    ToolbarItem(placement:.confirmationAction){Button(s.t("Kaydet","Save")){
                        guard owner==s.viewer.id else{dismiss();return}
                        var used=Set<String>()
                        let current=draft.map(\.favoriteOrderKey).filter{used.insert($0).inserted}
                        let other=(s.viewer.favoriteOrder ?? []).filter{!used.contains($0)}
                        s.viewer.favoriteOrder=current+other;s.save();s.rebuild(clear:false);dismiss()
                    }.accessibilityIdentifier("favorite-order-save")}
                }
                .onAppear{
                    owner=s.viewer.id
                    draft=s.viewer.orderedFavorites(s.catalog.channels.filter{s.favorite($0) && s.viewer.allowed($0)})
                }
        }
    }
}
#endif
