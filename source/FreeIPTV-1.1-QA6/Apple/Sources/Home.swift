import SwiftUI
import AVKit
func timeText(_ seconds:Double)->String {
    guard seconds.isFinite,seconds>=0,seconds<1e8 else{return "--:--"}
    let s=Int(seconds)
    return s>=3600 ? String(format:"%d:%02d:%02d",s/3600,s/60%60,s%60):String(format:"%02d:%02d",s/60,s%60)
}
struct LibraryView:View {
    @EnvironmentObject var store:ChannelStore
    @Environment(\.scenePhase) var phase
    @StateObject var dvr=Recorder()
    @StateObject var notices=Notices()
    @FocusState var card:String?
    @State private var tip=false
    @StateObject private var received=IncomingBackup()
    @State private var initialized=false
    @MainActor private func showReceived(){
        guard initialized,received.file != nil,!store.locked,!store.busy,!store.restoringLibrary,
              !store.demo,store.player==nil,store.panel==nil else{return}
        store.panel = .backup
    }
    var body:some View {
        GeometryReader{ geo in
            #if os(iOS)
            AndroidRoot(size:geo.size)
            #else
            let wide=geo.size.width>740
            VStack(spacing:onTV ? 22:10){
                #if DEBUG && targetEnvironment(simulator)
                if !store.labOutcome.isEmpty {Text(store.labOutcome)}
                #endif
                if store.detail==nil {
                    header
                    if !store.locked && !store.catalog.channels.isEmpty {nav}
                }
                if store.busy {ProgressView().tint(Ink.gold)}
                if store.locked {
                    Spacer()
                    Button(store.t("Profil seç","Choose profile")){store.panel = .profiles}
                    Spacer()
                }else if let detail=store.detail {DetailScreen(item:detail).id(detail.id)}
                else if store.catalog.channels.isEmpty {welcome}
                else {
                    if store.showSearch {
                        TextField(store.t("Kanal, film veya dizi ara","Search channels, movies and series"),text:$store.search)
                            .textFieldStyle(.plain).padding().background(Ink.card,in:RoundedRectangle(cornerRadius:16))
                            .onChange(of:store.search){_,_ in store.rebuild()}
                    }
                    if store.tab == .home && store.search.isEmpty {HomeScreen()}
                    else if store.tab == .history {RecentScreen()}
                    else if store.tab == .recordings {RecordingScreen()}
                    else {
                        if !wide {categoryRow}
                        HStack(alignment:.top,spacing:onTV ? 42:14){
                            if wide {categoryList.frame(width:onTV ? 345:198)}
                            if store.tab == .guide {GuideScreen()}
                            else {grid}
                        }
                    }
                }
            }.frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading).padding(.horizontal,onTV ? 16:15).padding(.top,onTV ? 0:8)
            #endif
        }
        .background(LinearGradient(colors:[Ink.card,Ink.canvas,Ink.canvas],startPoint:.topLeading,endPoint:.bottomTrailing).ignoresSafeArea())
        .disabled(store.restoringLibrary)
        .environmentObject(dvr)
        .environmentObject(notices)
        .task{await store.setup();await store.membership.prepare(store);initialized=true;showReceived();await notices.check(store)}
        .onOpenURL{url in
            #if os(iOS)
            if url.isFileURL {
                guard url.pathExtension.lowercased()=="fiptv",!store.demo,!store.restoringLibrary,
                      received.file==nil,store.player==nil else{return}
                received.file=url
                showReceived()
                return
            }
            #endif
            store.membership.incoming(url,store)
        }
        .onChange(of:store.busy){_,v in if !v {showReceived()}}
        .onChange(of:store.locked){_,v in if !v {showReceived()}}
        .onReceive(Timer.publish(every:5,on:.main,in:.common).autoconnect()){now in dvr.runDue(store,now);if phase == .active {Task{await store.membership.poll(store);if store.account?.synced==0 {await store.refreshIfDue()}}};if Int(now.timeIntervalSince1970)%300<5{Task{await store.refreshIfDue();await notices.check(store)}}}
        .onChange(of:phase){_,p in if p == .active {Task{await store.membership.poll(store,manual:true);await store.refreshIfDue();await notices.check(store)}}}
        .sheet(item:$store.panel,onDismiss:{store.rebuild();showReceived()}){p in
            PanelView(panel:p).environmentObject(received).environmentObject(store).environmentObject(notices).disabled(store.restoringLibrary)
        }
        .fullScreenCover(item:$store.player,onDismiss:{store.rebuild();card=store.lastCard}){s in
            WatchView(session:s).environmentObject(store).environmentObject(dvr)
        }
        .alert(store.t("Kaldığın yerden devam et?","Resume playback?"),isPresented:Binding(get:{store.resume != nil},set:{if !$0{store.resume=nil}}),presenting:store.resume){item in
            Button(store.t("Devam et","Continue")){store.play(item,store.recentFor(item)?.resume ?? 0)}
            Button(store.t("Baştan başla","Start over")){store.play(item,0)}
            Button(store.t("Vazgeç","Cancel"),role:.cancel){}
        } message:{item in Text(item.name+" · "+timeText(store.recentFor(item)?.resume ?? 0))}
        .alert("FreeIPTV",isPresented:Binding(get:{store.alert != nil && store.panel==nil && store.player==nil},set:{if !$0{store.alert=nil}})){
            Button("OK"){store.alert=nil}
        } message:{ Text(store.alert ?? "") }
        #if os(tvOS)
        .onExitCommand{
            if store.detail != nil {store.detail=nil}
            else if store.showSearch {store.showSearch=false;store.search="";store.rebuild()}
            else if store.tab != .home {store.change(.home)}
        }
        #endif
    }
    var header:some View {
        HStack(spacing:onTV ? 16:6){
            Brand().minimumScaleFactor(0.7)
            Spacer(minLength:0)
            if dvr.current != nil {Button("●"){dvr.stop()}.foregroundStyle(.red)}
            if !store.locked {
                if !store.catalog.channels.isEmpty {
                    IconAction(symbol:"magnifyingglass",label:store.t("Ara","Search"),active:store.showSearch){
                        store.showSearch.toggle();store.search="";store.rebuild()
                    }
                }
                IconAction(symbol:"plus",label:store.t("Liste ekle","Add playlist")){store.add()}
                Button{store.panel = .profiles}label:{
                    Text(store.viewer.name).lineLimit(1).minimumScaleFactor(0.64).font(.system(size:onTV ? 26:14,weight:.bold)).padding(.horizontal,onTV ? 20:8).frame(minWidth:onTV ? 120:42,maxWidth:onTV ? 275:105,minHeight:onTV ? 62:44)
                }.buttonStyle(Tile()).accessibilityLabel(store.viewer.name).accessibilityIdentifier("profile-name")
                IconAction(symbol:"gearshape",label:store.t("Ayarlar","Settings")){store.panel = .settings}
            }
        }.disabled(store.busy)
    }
    var nav:some View {
        ScrollView(.horizontal) {
            HStack(spacing:onTV ? 12:6) {
                ForEach(SectionID.allCases){section in
                    let active=store.tab==section
                    Button {store.change(section)} label:{
                        VStack(spacing:5){
                            Image(systemName:section.icon).font(.system(size:onTV ? 28:19,weight:.semibold))
                            Text(section.label(store.en)).font(.system(size:onTV ? 23:12,weight:.semibold))
                        }.foregroundStyle(active ? Ink.gold:Color.white).frame(width:onTV ? 174:77,height:onTV ? 88:59).contentShape(Rectangle())
                    }.buttonStyle(Tile(active:active,radius:14)).accessibilityIdentifier("tab-"+String(section.rawValue))
                }
            }.padding(5)
        }.scrollIndicators(.hidden).fixedSize(horizontal:false,vertical:true).accessibilityIdentifier("main-tabs")
    }
    var welcome:some View {
        ScrollView {
            VStack(alignment:.leading,spacing:onTV ? 28:18) {
                Image(systemName:"play.rectangle.on.rectangle.fill").font(.system(size:onTV ? 78:48)).foregroundStyle(Ink.gold)
                Text(store.t("Canlı TV, film ve dizi","Live TV, movies and series")).font(.largeTitle.bold())
                Text(store.t("Kendi listeni yükle veya örneklerle menüyü dene. Yayın ve abonelik dahil değildir.","Load your playlist or explore the sample. No subscriptions or channels included.")).foregroundStyle(Ink.muted)
                Button{store.panel = .account} label:{Label(store.t("Giriş yap · isteğe bağlı","Sign in · optional"),systemImage:"person.icloud").frame(maxWidth:.infinity).padding()}.buttonStyle(Tile()).accessibilityIdentifier("account-entry")
                Button{store.add()} label:{Label(store.t("Liste ekle","Add playlist"),systemImage:"plus.circle.fill").frame(maxWidth:.infinity).padding()}.buttonStyle(Tile(active:true))
                Button{store.preview()} label:{Label(store.t("Örnekleri dene","Try sample"),systemImage:"play.fill").frame(maxWidth:.infinity).padding()}.buttonStyle(Tile()).accessibilityIdentifier("try-demo")
            }.frame(maxWidth:onTV ? 850:470).padding(.top,onTV ? 120:38).padding(6).frame(maxWidth:.infinity)
        }
    }
    func groupButton(_ label:String,_ name:String?,_ vertical:Bool)->some View{
        Button{store.select(name)}label:{
            HStack{Text(label).lineLimit(1).font(.system(size:onTV ? 26:15,weight:.medium));if vertical {Spacer(minLength:2)}}
                .padding(.horizontal,onTV ? 19:13).frame(height:onTV ? 64:42).contentShape(Rectangle())
        }.buttonStyle(Tile(active:store.group==name,radius:13)).accessibilityIdentifier("group-"+label)
    }
    @ViewBuilder func groupItems(_ vertical:Bool)->some View {
        groupButton(store.t("Tümü","All"),nil,vertical)
        ForEach(store.groups,id:\.self){g in groupButton(g,g,vertical)}
    }
    var categoryList:some View{ScrollView{LazyVStack(spacing:10){groupItems(true)}.padding(5)}}
    var categoryRow:some View{ScrollView(.horizontal){LazyHStack(spacing:8){groupItems(false)}.padding(4)}.frame(height:51).scrollIndicators(.hidden).accessibilityIdentifier("categories")}
    var grid:some View {
        let posters=store.tab == .movies || store.tab == .series
        let list=store.prefs.poster==2
        let width:CGFloat=posters && !list ? (onTV ? (store.prefs.poster==0 ? 197:280):(store.prefs.poster==0 ? 105:150)):(onTV ? 350:235)
        return VStack(spacing:10){
            HStack {
                Text(store.tab.label(store.en)).font(.headline)
                Text(String(store.filtered.count)).font(.caption).foregroundStyle(Ink.muted)
                Spacer()
                Button{store.prefs.sort=(store.prefs.sort+1)%4;store.rebuild();store.save()} label:{
                    Label([store.t("Sırala","Sort"),"A–Z","Z–A",store.t("Yeni","Latest")][store.prefs.sort],systemImage:"arrow.up.arrow.down").font(.caption.bold()).padding(10)
                }.buttonStyle(Tile())
                IconAction(symbol:"slider.horizontal.3",label:store.t("Kategoriler","Categories")){store.panel = .groups}
            }
            if store.filtered.isEmpty && !store.busy {Text(store.t("Bu seçimde içerik yok.","No items for this selection.")).foregroundStyle(Ink.muted).padding().font(.callout)}
            ScrollView {
                LazyVGrid(columns:list && posters ? [GridItem(.flexible())]:[GridItem(.adaptive(minimum:width),spacing:onTV ? 18:11)],spacing:onTV ? 18:12){
                    ForEach(store.filtered){ch in
                        ItemButton(ch:ch,poster:posters && !list).focused($card,equals:ch.id)
                    }
                }.padding(5)
            }.id(store.tab.label(false)+(store.group ?? ""))
        }.frame(maxWidth:.infinity)
    }
}

struct ItemButton:View {
    @EnvironmentObject var store:ChannelStore
    let ch:Channel
    var poster=false
    var continuation=false
    var body:some View {
        Button{
            if ch.kind == .live || continuation {store.open(ch)}
            else {store.detail=ch}
        }label:{
            if poster {
                VStack(alignment:.leading,spacing:7){
                    Poster(ch:ch)
                    Text(ch.name).lineLimit(1).font(.system(size:onTV ? 23:14,weight:.medium))
                    if let seen=store.recentFor(ch),seen.duration>0 {ProgressView(value:min(1,seen.position/seen.duration)).tint(Ink.gold)}
                }.padding(7).contentShape(Rectangle())
            }else{
                HStack(spacing:onTV ? 18:11){
                    StationLogo(channel:ch,size:onTV ? 60:46)
                    VStack(alignment:.leading,spacing:4){
                        Text(ch.name).font(.system(size:onTV ? 25:16,weight:.semibold)).lineLimit(1)
                        Text(store.shows(ch).first(where:\.current)?.title ?? ch.group).font(.system(size:onTV ? 21:13)).foregroundStyle(Ink.muted).lineLimit(1)
                        if continuation,let s=store.recentFor(ch),s.duration>0 {
                            Text(timeText(s.position)+" / "+timeText(s.duration)).font(.caption)
                        }
                    }
                    Spacer(minLength:2)
                    Image(systemName:store.favorite(ch) ? "star.fill":"play.fill").font(.system(size:onTV ? 21:14)).foregroundStyle(Ink.gold)
                }.padding(onTV ? 18:12).frame(maxWidth:.infinity,alignment:.leading).contentShape(Rectangle())
            }
        }.buttonStyle(Tile()).accessibilityIdentifier("play-"+ch.name)
        .contextMenu{
            Button(store.favorite(ch) ? store.t("Favorilerden çıkar","Unfavorite"):store.t("Favoriye ekle","Favorite")){store.toggle(ch)}
            if ch.kind == .live {Button(store.t("Önizleme","Preview")){store.detail=ch}}
            if continuation {Button(store.t("Geçmişten kaldır","Remove from history")){store.viewer.recent.removeValue(forKey:store.viewer.prefixed(ch.id));store.save();store.rebuild()}}
        }
    }
}
struct Poster:View {
    let ch:Channel
    var body:some View{
        ZStack(alignment:.bottomLeading){
            Rectangle().fill(LinearGradient(colors:[Ink.accent(ch).opacity(0.9),Ink.blue,Ink.canvas],startPoint:.topTrailing,endPoint:.bottomLeading))
            VStack(alignment:.leading,spacing:10){
                Image(systemName:ch.kind == .movie ? "film":"rectangle.stack").font(.title2)
                Text(ch.name).font(.headline.bold()).lineLimit(2).minimumScaleFactor(0.55).allowsTightening(true)
            }.padding(10)
            if let url=ch.logo {GeometryReader{geo in AsyncImage(url:url){phase in if let img=phase.image {img.resizable().scaledToFill().frame(width:geo.size.width,height:geo.size.height).clipped()}}}}
        }.aspectRatio(0.69,contentMode:.fit).clipShape(RoundedRectangle(cornerRadius:11))
    }
}
struct HomeScreen:View {
    @EnvironmentObject var s:ChannelStore
    var body:some View {
        ScrollView{
            LazyVStack(alignment:.leading,spacing:onTV ? 26:15){
                if let first=s.homeRows.flatMap({$0}).first {
                    Button{first.kind == .live ? s.open(first) : (s.detail=first)} label:{
                        HStack(spacing:14){
                            VStack(alignment:.leading,spacing:10){
                                Text(s.t("ÖNE ÇIKAN","FEATURED")+" · "+first.group).lineLimit(1).font(.caption.bold()).foregroundStyle(Ink.gold)
                                Text(first.name).lineLimit(2).font(onTV ? .largeTitle.bold():.title2.bold())
                                Text([first.year,first.rating].compactMap{$0}.filter{!$0.isEmpty}.joined(separator:"   ★ ")).font(.caption)
                                Label(s.t("İzle","Watch"),systemImage:"play.fill").foregroundStyle(Ink.gold).font(.headline)
                            }
                            Spacer()
                            if first.kind == .live {StationLogo(channel:first,size:onTV ? 144:75)} else {Poster(ch:first).frame(width:onTV ? 160:85)}
                        }.padding(onTV ? 28:15).background(LinearGradient(colors:[Ink.blue.opacity(0.9),Ink.accent(first).opacity(0.32)],startPoint:.leading,endPoint:.trailing),in:RoundedRectangle(cornerRadius:16)).contentShape(Rectangle())
                    }.buttonStyle(Tile())
                }
                let keep=s.recent.filter{!$0.finished && $0.position>0 && $0.channel.kind != .live}.prefix(14).map(\.channel)
                if !keep.isEmpty {row(s.t("İzlemeye devam et","Continue watching"),keep,.history,true)}
                ForEach(s.homeRows.indices,id:\.self){i in
                    let entries=s.homeRows[i]
                    let id:[SectionID]=[.series,.movies,.live,.sports,.favorites]
                    if !entries.isEmpty {row(i<2 ? s.t("Son eklenen ","Latest ")+id[i].label(s.en):id[i].label(s.en),entries,id[i],false)}
                }
                Text("FreeIPTV Players  ·  "+Notices.version).foregroundStyle(Ink.muted).font(.caption)
            }.padding(6)
        }
    }
    func row(_ title:String,_ items:[Channel],_ id:SectionID,_ keep:Bool)->some View{
        VStack(spacing:6){
            HStack{
                Text(title).font(.headline)
                Spacer()
                Button(s.t("Tümü","All")+" ›"){s.change(id)}.font(.caption.bold()).padding(6)
            }
            ScrollView(.horizontal){
                HStack(spacing:12){
                    ForEach(items){ch in
                        let poster=ch.kind != .live
                        ItemButton(ch:ch,poster:poster,continuation:keep).frame(width:poster ? (onTV ? 190:126):(onTV ? 353:219))
                    }
                }.padding(5)
            }.scrollIndicators(.hidden)
        }
    }
}
struct RecentScreen:View {
    @EnvironmentObject var s:ChannelStore
    var body:some View{
        ScrollView{LazyVStack{
            if s.recent.isEmpty {Text(s.t("İzleme geçmişi boş","No history"))}
            ForEach(s.recent.filter{s.search.isEmpty || $0.channel.name.folded.contains(s.search.folded)},id:\.channel.id){seen in
                ItemButton(ch:seen.channel,continuation:true)
            }
        }.padding(5)}
    }
}
struct DetailScreen:View {
    @EnvironmentObject var s:ChannelStore
    let item:Channel
    @State var info:Channel?
    @State var failed=false
    @State var season=1
    @State var livePlayer:AVPlayer?
    @FocusState var play:Bool
    var episodes:[Channel] {info?.episodes ?? []}
    var seasons:[Int] {Set(episodes.compactMap(\.season)).sorted()}
    var body:some View{
        VStack{
            HStack{
                IconAction(symbol:"chevron.left",label:s.t("Geri","Back")){s.detail=nil}
                Text(item.name).lineLimit(1).font(.headline)
                Spacer()
                IconAction(symbol:s.favorite(item) ? "star.fill":"star",label:s.t("Favori","Favorite"),active:s.favorite(item)){s.toggle(item)}
            }
            ScrollView{
                VStack(alignment:.leading,spacing:16){
                    if item.kind == .live,let livePlayer {PlayerCanvas(player:livePlayer).aspectRatio(16/9,contentMode:.fit).frame(maxHeight:onTV ? 450:245)}
                    else {
                        HStack(alignment:.top,spacing:onTV ? 28:15){
                            Poster(ch:item).frame(width:onTV ? 180:102)
                            VStack(alignment:.leading,spacing:10){
                                Text(item.group).foregroundStyle(Ink.gold).font(.caption)
                                Text(item.name).font(.title2.bold())
                                Text([item.year,item.rating].compactMap{$0}.filter{!$0.isEmpty}.joined(separator:"  ★  ")).font(.caption)
                                if let about=(info ?? item).about {Text(about).lineLimit(7).font(.callout).foregroundStyle(Ink.muted)}
                            }
                        }
                    }
                    if item.isSeries && episodes.isEmpty {
                        if failed {Button(s.t("Bölümleri tekrar yükle","Retry episodes")){Task{await load()}}}
                        else{ProgressView()}
                    }else{
                        Button {
                            if item.isSeries {
                                let last=s.recentFor(item)
                                let ordered=episodes.sorted{($0.season ?? 0,$0.episode ?? 0)<($1.season ?? 0,$1.episode ?? 0)}
                                let previous=ordered.firstIndex{$0.stream==last?.channel.stream}
                                let next=previous.map{last?.finished==true && $0+1<ordered.count ? $0+1:$0}
                                let start=next.map{ordered[$0]} ?? ordered.first{$0.season==season}
                                if let start {s.open(start,queue:ordered)}
                            }else{s.open(item)}
                        }label:{
                            Label(s.t("Şimdi izle","Watch now"),systemImage:"play.fill").font(.headline).frame(maxWidth:.infinity).padding()
                        }.buttonStyle(Tile(active:true)).focused($play).accessibilityIdentifier("watch-now")
                    }
                    if !episodes.isEmpty {
                        ScrollView(.horizontal){
                            HStack{ForEach(seasons,id:\.self){n in
                                Button{season=n}label:{Text(s.t("Sezon ","Season ")+String(n)).padding(12)}.buttonStyle(Tile(active:season==n)).accessibilityIdentifier("season-"+String(n))
                            }}.padding(5)
                        }
                        let queue=episodes.filter{$0.season==season}
                        LazyVStack{
                            ForEach(queue){e in
                                Button{s.open(e,queue:episodes.sorted{($0.season ?? 0,$0.episode ?? 0)<($1.season ?? 0,$1.episode ?? 0)})}label:{
                                    HStack{
                                        Text("▶  "+String(e.episode ?? 1)).foregroundStyle(Ink.gold)
                                        Text(e.title?.isEmpty==false ? e.title! : e.name).lineLimit(2)
                                        Spacer()
                                        if let seen=s.recentFor(e) {Text(seen.finished ? "✓":timeText(seen.resume)).font(.caption)}
                                    }.padding().contentShape(Rectangle())
                                }.buttonStyle(Tile()).accessibilityIdentifier("episode-"+String(e.episode ?? 1))
                            }
                        }
                    }
                }.padding(6)
            }
        }
        .task(id:item.id){await load()}
        .onChange(of:s.player?.id){_,id in if id != nil {livePlayer?.pause()} else {livePlayer?.play()}}
        .onDisappear{livePlayer?.pause()}
        #if os(tvOS)
        .onExitCommand{s.detail=nil}
        #endif
    }
    func load()async{
        failed=false
        if item.kind == .live {
            if !item.demo {let p=AVPlayer(url:item.stream);p.isMuted=s.prefs.quiet;p.play();livePlayer=p}
        }else{
            do{info=try await Provider.detail(item,s.account);season=s.recentFor(item)?.channel.season.flatMap{seasons.contains($0) ? $0:nil} ?? seasons.first ?? 1;if item.isSeries && episodes.isEmpty{failed=true}}
            catch{failed=true}
        }
        play=true
    }
}
