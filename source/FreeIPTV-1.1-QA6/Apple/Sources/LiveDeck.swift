#if os(iOS)
import SwiftUI
private typealias L = AndroidLook

struct MediaScrollingTitle:View {
    let title:String
    var font:Font = .system(size:14,weight:.semibold)
    var height:CGFloat = 20
    var enabled=true
    @Environment(\.accessibilityReduceMotion) private var reduced
    @AppStorage("live.marquee") private var motion=true
    @State private var width:CGFloat=0
    @State private var start=Date()
    var body:some View {
        GeometryReader{ box in
            let distance=max(0,width-box.size.width)
            let moving=enabled && motion && !reduced && distance>1 && box.size.width>0
            TimelineView(.animation(minimumInterval:1/20,paused:!moving)){ tick in
                let phase=max(0,tick.date.timeIntervalSince(start)).truncatingRemainder(dividingBy:Double(distance)/28+3.0)
                Text(title).font(font).lineLimit(1).fixedSize(horizontal:true,vertical:false)
                    .background(GeometryReader{g in Color.clear.onAppear{width=g.size.width}
                        .onChange(of:g.size.width){_,w in width=w;start=Date()}})
                    .offset(x:moving ? -min(distance,CGFloat(max(0,phase-1)*28)):0)
                    .frame(maxWidth:.infinity,alignment:.leading)
            }.onChange(of:title){_,_ in start=Date()}
             .onChange(of:box.size.width){_,_ in start=Date()}
             .onChange(of:moving){_,_ in start=Date()}
        }.frame(height:height).clipped().accessibilityLabel(title)
    }
}

struct MediaFavoriteButton:View {
    @EnvironmentObject private var s:ChannelStore
    let channel:Channel
    var body:some View {
        let marked=s.favorite(channel)
        Button {s.toggle(channel)} label:{
            Image(systemName:marked ? "star.fill":"star")
                .font(.system(size:17,weight:.semibold))
                .foregroundStyle(marked ? L.gold:.white.opacity(0.84))
                .frame(width:44,height:44).contentShape(Rectangle())
        }.buttonStyle(.plain)
         .accessibilityLabel(s.t("Favori ","Favorite ")+channel.name)
         .accessibilityValue(marked ? s.t("Eklendi","Added"):s.t("Eklenmedi","Not added"))
         .accessibilityIdentifier("favorite-"+channel.name)
    }
}

private struct LivePreview:View {
    @Environment(\.scenePhase) var phase
    @State private var suspended=false
    @EnvironmentObject var s:ChannelStore
    @StateObject var e=Engine()
    let ch:Channel
    let close:()->Void
    let expand:()->Void
    var body:some View {
        ZStack {
            Color.black
            if ch.demo { PreviewSignal(channel:ch) } else { VideoView(e:e,aspect:s.prefs.aspect) }
            LinearGradient(colors:[.black.opacity(0.45),.clear,.black.opacity(0.85)],startPoint:.top,endPoint:.bottom).allowsHitTesting(false)
            Button{e.stop();expand()}label:{Color.clear.contentShape(Rectangle())}.accessibilityIdentifier("live-expand").accessibilityLabel(s.t("Tam ekran","Full screen"))
            if e.waiting {ProgressView().tint(.white).allowsHitTesting(false)}
            if e.failed {Button(s.t("Yeniden dene","Retry")){e.tune(ch,s.prefs)}.buttonStyle(.borderedProminent)}
            VStack {
                HStack{
                    Text(s.t("● CANLI","● LIVE")).font(L.font(11,true)).padding(5).background(.red,in:RoundedRectangle(cornerRadius:5))
                    Spacer()
                    Text(e.info.components(separatedBy:" · ").first ?? "").font(L.font(12,true))
                    Button{close()}label:{Image(systemName:"xmark.circle.fill").frame(width:42,height:38)}.accessibilityIdentifier("live-close")
                }
                Spacer()
                HStack {
                    VStack(alignment:.leading,spacing:2){
                        MediaScrollingTitle(title:ch.name,font:L.font(16,true),height:22)
                        if let p=s.shows(ch).first(where:\.current){Text(p.title).font(L.font(12))}
                    }.lineLimit(1)
                    Spacer()
                    Button{e.stop();expand()}label:{Image(systemName:"arrow.up.left.and.arrow.down.right").frame(width:42,height:42)}
                }
            }.padding(.horizontal,12).foregroundStyle(.white)
        }.clipped().onAppear{e.muted=s.globalMute;e.tune(ch,s.prefs)}
        .onChange(of:s.globalMute){_,v in if e.muted != v {e.mute()}}
        .onReceive(Timer.publish(every:0.6,on:.main,in:.common).autoconnect()){_ in e.tick()}
        .onChange(of:phase){_,next in
            if next == .background {
                if s.prefs.allowsBackgroundAudio { e.audioOnly(true) }
                else if !e.paused && !(s.prefs.background==2 && e.pip?.isPictureInPictureActive==true) {
                    e.toggle()
                    suspended=true
                }
            } else if next == .active {
                e.audioOnly(false)
                if suspended && e.paused {e.toggle()}
                suspended=false
            }
        }
        .onDisappear{e.stop()}
    }
}
struct LiveDeck:View {
    @EnvironmentObject var s:ChannelStore
    @AppStorage("live.rows") var rows=false
    @AppStorage("live.marquee") var moving=true
    @State var chosen:Channel?
    @State var picker=false
    @State var editingStations=false
    @State var filter=""
    @State var expanded=false
    var history:[Channel]{Array(s.recent.map(\.channel).filter{$0.kind == .live && (s.tab != .sports || $0.isSports)}.prefix(10))}
    func pick(_ c:Channel){
        guard s.viewer.allowed(c),!s.locked else{return}
        if chosen?.id==c.id {expanded=true;s.open(c)}
        else {chosen=c}
    }
    func chip(_ g:String?)->some View{
        let active=s.group==g
        let name=g ?? s.t("Tümü","All")
        return Button{s.select(g);picker=false}label:{
            Text(name).font(L.font(13,true)).lineLimit(1).padding(.horizontal,13).frame(height:36)
                .foregroundStyle(active ? L.ink:L.text).background(active ? L.gold:L.card,in:Capsule())
        }.accessibilityIdentifier("group-"+name)
    }
    var filters:some View{
        HStack(spacing:6){
            Button{filter="";picker=true}label:{Image(systemName:"square.grid.2x2").frame(width:38,height:38).background(L.card,in:RoundedRectangle(cornerRadius:10))}.accessibilityLabel(s.t("Kategoriler","Categories"))
            ScrollViewReader{proxy in
                ScrollView(.horizontal,showsIndicators:false){
                    LazyHStack(spacing:6){chip(nil);ForEach(s.groups,id:\.self){g in chip(g).id(g)}}
                }.frame(height:40).accessibilityIdentifier("categories")
                .onChange(of:s.groups,initial:true){_,_ in if let g=s.group {proxy.scrollTo(g,anchor:.center)}}
                .onChange(of:s.group){_,g in if let g {proxy.scrollTo(g,anchor:.center)}}
            }
        }
    }
    var drawer:some View{
        NavigationStack{
            List{
                Button(s.t("Tümü","All")){s.select(nil);picker=false}
                ForEach(s.groups.filter{filter.isEmpty || $0.localizedCaseInsensitiveContains(filter)},id:\.self){g in
                    Button{s.select(g);picker=false}label:{HStack{Text(g);Spacer();if s.group==g{Image(systemName:"checkmark")}}}
                }
            }.searchable(text:$filter,prompt:s.t("Kategori ara","Search categories"))
            .navigationTitle(s.t("Kategoriler","Categories")).navigationBarTitleDisplayMode(.inline)
            .toolbar{Button(s.t("Kapat","Close")){picker=false}}
        }
    }
    var recent:some View{
        VStack(alignment:.leading,spacing:5){
            Text(s.t("Son izlenenler","Recently watched")).font(L.font(16,true))
            ScrollView(.horizontal,showsIndicators:false){
                HStack(spacing:9){ForEach(history){c in
                    Button{pick(c)}label:{VStack{StationLogo(channel:c,size:45);MediaScrollingTitle(title:c.name,font:L.font(11),height:16)}.frame(width:68)}
                }}
            }
        }
    }
    func cell(_ c:Channel,compact:Bool)->some View{
        let selected=c.id==chosen?.id
        let show=s.shows(c).first(where:\.current)
        let star=MediaFavoriteButton(channel:c)
        return ZStack(alignment:.topTrailing){
            Button{pick(c)}label:{
                let layout=compact ? AnyLayout(HStackLayout(spacing:10)):AnyLayout(VStackLayout(spacing:6))
                layout{
                    StationLogo(channel:c,size:compact ? 43:51)
                    VStack(alignment:compact ? .leading:.center,spacing:2){
                        MediaScrollingTitle(title:c.name,font:L.font(compact ? 14:13,true),height:19)
                        Text(show?.title ?? c.group).font(L.font(11)).foregroundStyle(L.muted).lineLimit(1)
                        if compact,let show,show.end>show.start{
                            ProgressView(timerInterval:show.start...show.end,countsDown:false){EmptyView()}currentValueLabel:{EmptyView()}.tint(L.gold).frame(height:5)
                        }
                    }.frame(maxWidth:.infinity,alignment:compact ? .leading:.center)
                }.padding(.leading,8).padding(.trailing,compact ? 48:8).padding(.top,compact ? 9:35).padding(.bottom,10).contentShape(Rectangle())
            }.accessibilityIdentifier("play-"+c.name)
            .contextMenu{Button(s.t("Program bilgisi","Program details")){chosen=nil;s.detail=c};Button(s.t("Tam ekran","Full screen")){chosen=nil;s.open(c)}}
            star
        }.foregroundStyle(selected ? L.gold:L.text)
        .background(selected ? L.gold.opacity(0.12):L.card,in:RoundedRectangle(cornerRadius:14))
        .overlay(RoundedRectangle(cornerRadius:14).stroke(selected ? L.gold:Color.white.opacity(0.06)))
    }
    var results:some View{
        let compact=rows || chosen != nil
        return ScrollViewReader{proxy in
            ScrollView{
                if s.filtered.isEmpty && !s.busy {
                    Text(s.t("Kanal bulunamadı","No channels found")).padding()
                    if s.catalog.channels.isEmpty{CompactAction(s.t("QR ile giriş","QR sign-in"),2){s.panel = .qr};CompactAction(s.t("Elle ekle","Add manually")){s.add()}}
                }
                LazyVGrid(columns:compact ? [GridItem(.flexible())]:[GridItem(.adaptive(minimum:96,maximum:165),spacing:8)],spacing:8){
                    ForEach(s.filtered){c in cell(c,compact:compact).id(c.id)}
                }.padding(1)
            }.scrollDismissesKeyboard(.immediately)
            .onChange(of:chosen?.id){old,n in if let key=n ?? old {proxy.scrollTo(key,anchor:.center)}}
        }
    }
    var body:some View{
        GeometryReader{g in
            VStack(spacing:7){
                if let c=chosen,!expanded,s.player==nil {
                    LivePreview(ch:c,close:{chosen=nil},expand:{pick(c)}).id(c.id)
                    .frame(height:min(g.size.width*9/16,g.size.height*0.36))
                }
                HStack{
                    BrowseTools()
                    Menu{
                        Button(rows ? s.t("Logo kartları","Logo cards"):s.t("Liste görünümü","List view")){rows.toggle()}
                        Toggle(s.t("Kayan kanal adı","Scrolling channel name"),isOn:$moving)
                        Button(s.t("Kategorileri düzenle","Edit categories")){s.panel = .groups}
                    }label:{Image(systemName:"slider.horizontal.3").frame(width:38,height:38).background(L.card,in:RoundedRectangle(cornerRadius:10))}
                }
                HStack{
                    Label(s.tab == .sports ? s.t("Spor","Sports"):s.t("Canlı TV","Live TV"),systemImage:s.tab == .sports ? "sportscourt":"tv").font(L.font(16,true))
                    Text(String(s.filtered.count)).font(L.font(12)).foregroundStyle(L.muted)
                    Spacer()
                    Button{editingStations=true}label:{Label(s.t("Kanalları düzenle","Edit channels"),systemImage:"pencil").font(L.font(13,true)).foregroundStyle(L.gold).frame(minHeight:32)}.accessibilityIdentifier("edit-stations")
                }
                if chosen==nil && !rows && s.search.isEmpty && !history.isEmpty && g.size.height>420 {recent}
                filters
                results
            }.padding(.horizontal,10).padding(.top,6).buttonStyle(.plain)
        }.sheet(isPresented:$picker){drawer}
        .sheet(isPresented:$editingStations){
            StationEditor{keys in
                if let c=chosen,keys.contains(c.stationKey){chosen=nil}
                s.viewer.hidden=Set(s.viewer.hidden.filter{!$0.hasPrefix("station:")}).union(keys)
                s.save();s.rebuild()
            }
        }
        .onChange(of:s.player?.id){_,id in if id==nil{expanded=false}}
        .onChange(of:s.panel != nil){_,v in if v{chosen=nil}}
        .onChange(of:s.account?.id){_,_ in chosen=nil}
        .onChange(of:s.viewer.id){_,_ in chosen=nil}
    }
}
#endif
#if os(iOS)
import CryptoKit

private struct StationEditor:View {
    @EnvironmentObject var s:ChannelStore
    @Environment(\.dismiss) var dismiss
    @State var search=""
    @State var only=false
    @State var stations=[Channel]()
    @State var hidden:Set<String>=[]
    let apply:(Set<String>)->Void
    var body:some View{
        NavigationStack {
            VStack(spacing:8){
                Picker("",selection:$only){
                    Text(s.t("Tümü","All")).tag(false)
                    Text(s.t("Gizlenenler","Hidden")).tag(true)
                }.pickerStyle(.segmented).padding(.horizontal)
                List{
                    if stations.isEmpty {Text(s.t("Gösterilecek kanal yok","No matching channels")).foregroundStyle(.secondary)}
                    ForEach(stations){c in
                        let key=c.stationKey
                        let off=hidden.contains(key)
                        Button{
                            if off {hidden.remove(key)} else {hidden.insert(key)}
                        } label:{
                            HStack{
                                StationLogo(channel:c,size:38)
                                VStack(alignment:.leading){
                                    Text(c.name).foregroundStyle(.primary)
                                    Text(c.group).font(.caption).foregroundStyle(.secondary)
                                }
                                Spacer()
                                Label(off ? s.t("Göster","Show"):s.t("Gizle","Hide"),systemImage:off ? "eye":"eye.slash")
                                    .font(.caption).fixedSize().foregroundStyle(off ? L.gold:L.muted)
                            }
                        }.accessibilityIdentifier("visibility-"+c.name)
                    }
                }.listStyle(.plain)
            }.navigationTitle(s.t("Kanalları düzenle","Edit channels")).navigationBarTitleDisplayMode(.inline)
            .searchable(text:$search,prompt:s.t("Kanal ara","Search channels"))
            .toolbar{
                ToolbarItem(placement:.cancellationAction){Button(s.t("İptal","Cancel")){dismiss()}}
                ToolbarItem(placement:.confirmationAction){Button(s.t("Kaydet","Save")){apply(hidden);dismiss()}.accessibilityIdentifier("save-visibility")}
            }
        }.onAppear{hidden=Set(s.viewer.hidden.filter{$0.hasPrefix("station:")})}
        .task(id:Query(term:search,only:only,keys:only ? hidden:[])){
            let p=s.viewer,source=s.catalog.channels,q=search.trim.folded,sport=s.tab == .sports,keys=hidden,limit=only
            if !q.isEmpty {try? await Task.sleep(for:.milliseconds(160))}
            guard !Task.isCancelled else{return}
            let result=await Task.detached{source.filter{c in
                c.kind == .live && p.allowed(c) && (!sport || c.isSports) && (q.isEmpty || (c.name+" "+c.group).folded.contains(q)) && (!limit || keys.contains(c.stationKey))
            }}.value
            if !Task.isCancelled{stations=result}
        }
    }
    struct Query:Equatable {var term:String;var only:Bool;var keys:Set<String>}
}
#endif
