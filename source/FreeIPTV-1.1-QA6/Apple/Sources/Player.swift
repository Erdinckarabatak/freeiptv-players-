import SwiftUI
import AVFoundation
import UIKit

final class VideoSurface:UIView {
    override class var layerClass:AnyClass { AVPlayerLayer.self }
    var videoLayer: AVPlayerLayer {layer as! AVPlayerLayer}
}
struct PlayerCanvas:UIViewRepresentable {
    let player:AVPlayer
    func makeUIView(context:Context)->VideoSurface {
        let view=VideoSurface();view.videoLayer.videoGravity = .resizeAspect
        view.videoLayer.player=player;view.isUserInteractionEnabled=false
        return view
    }
    func updateUIView(_ view:VideoSurface,context:Context) {view.videoLayer.player=player}
    static func dismantleUIView(_ view:VideoSurface,coordinator:()) {view.videoLayer.player=nil}
}
struct PreviewSignal:View {
    let channel:Channel
    var body:some View {
        GeometryReader { geo in
            let size=geo.size
            let a=Ink.accent(channel)
            ZStack {
                LinearGradient(colors:[a.opacity(0.82),Ink.blue,Ink.canvas],startPoint:.topTrailing,endPoint:.bottomLeading)
                TimelineView(.animation(minimumInterval:1.0/24)) { clock in
                    Canvas {c,sz in
                        let t=clock.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy:80) * .pi / 8
                        for n in 0..<22 {
                            var p=Path()
                            let k=Double(n)
                            p.move(to:CGPoint(x:-20,y:sz.height*0.8+k*6))
                            p.addCurve(to:CGPoint(x:sz.width+20,y:sz.height*(0.2+k*0.028)),
                               control1:CGPoint(x:sz.width*0.35,y:sz.height*(-0.22+0.2*sin(t)+k*0.04)),
                               control2:CGPoint(x:sz.width*0.66,y:sz.height*(1.08+0.15*cos(t+k*0.05))))
                            c.stroke(p,with:.color(.white.opacity(0.15)),lineWidth:1.5)
                        }
                    }
                }
                VStack(spacing:12) {
                    Image(systemName:channel.group=="Spor" ? "soccerball" : channel.group=="Yerel" ? "building.2.fill" : "newspaper.fill")
                        .font(.system(size:min(size.width,size.height)*0.13))
                    Text(channel.name).font(.system(size:min(size.width,size.height)*0.086,weight:.heavy,design:.rounded))
                    Text("ÖRNEK YAYIN").font(.system(size:onTV ? 22:11,weight:.bold)).tracking(3).foregroundStyle(Ink.gold)
                }.padding(.bottom,size.height*0.07)
            }
        }.ignoresSafeArea()
    }
}

struct StationCard:View {
    let channel:Channel
    let number:Int
    let current:Bool
    let focused:Bool
    let compact:Bool
    var body:some View {
        let height:CGFloat=onTV ? 126 : (compact ? 66:84)
        return HStack(spacing:onTV ? 18:10){
            StationLogo(channel:channel,size:onTV ? 66:(compact ? 35:44))
            VStack(alignment:.leading,spacing:onTV ? 8:4) {
                HStack(spacing:6) {
                    if current {
                        Image(systemName:"waveform").foregroundStyle(Ink.gold)
                        Text("ŞİMDİ").foregroundStyle(Ink.gold)
                    } else {Text(String(format:"%02d",number)).foregroundStyle(Ink.muted)}
                }.font(.system(size:onTV ? 19:11,weight:.bold,design:.rounded)).monospacedDigit()
                #if os(iOS)
                MediaScrollingTitle(title:channel.name,font:.system(size:15,weight:.semibold),height:20)
                #else
                Text(channel.name).font(.system(size:27,weight:.semibold)).lineLimit(2).minimumScaleFactor(0.78)
                    .multilineTextAlignment(.leading)
                #endif
            }
            Spacer(minLength:0)
        }
        .padding(.horizontal,onTV ? 21:12)
        .frame(width:onTV ? 338:(compact ? 170:184),height:height)
        .background(focused ? Ink.blue : Ink.card.opacity(0.97),in:RoundedRectangle(cornerRadius:17))
        .overlay(RoundedRectangle(cornerRadius:17).stroke(focused ? Color.white : current ? Ink.gold : Ink.outline,lineWidth:focused ? 4 : current ? 2:1))
        .overlay(alignment:.bottom){if current {Capsule().fill(Ink.gold).frame(width:onTV ? 65:42,height:onTV ? 6:3)}}
        .contentShape(Rectangle())
    }
}

struct WatchView:View {
    let session:PlayerSession
    @EnvironmentObject private var store:ChannelStore
    @EnvironmentObject private var dvr:Recorder
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var phase
    @StateObject private var engine=Engine()
    @State private var index:Int
    @State private var shown=true
    @State private var idle:Task<Void,Never>?
    @State private var options=false
    @State private var lastSave=Date.distantPast
    @State private var suspended=false
    @State private var jump=""
    @State private var slider:Double?
    @FocusState private var focused:String?
    init(session:PlayerSession) {
        self.session=session
        _index=State(initialValue:session.list.firstIndex(where:{$0.id==session.start}) ?? 0)
    }
    private var current:Channel {session.list[index]}
    private var vod:Bool {current.kind != .live}
    var body:some View {
        GeometryReader {geo in
            let compact=geo.size.height<460
            ZStack {
                Color.black.ignoresSafeArea()
                if current.demo {PreviewSignal(channel:current)}
                else {VideoView(e:engine,aspect:store.prefs.aspect).ignoresSafeArea()}
                #if DEBUG
                if CommandLine.arguments.contains("-testVideo") || CommandLine.arguments.contains("-testTracks") || CommandLine.arguments.contains("-testSeriesAutoplay") || CommandLine.arguments.contains("-testSeriesAutoplayOff"){
                    if engine.position>0.4 {
                        Text("Test video \(Int(engine.position))").accessibilityIdentifier("video-advanced-"+current.name)
                    }
                    if engine.voices.count>0 {
                        let audio=engine.voices.firstIndex(where:\.selected) ?? -1
                        let text=engine.subtitles.firstIndex(where:\.selected) ?? -1
                        Text("Tracks \(engine.voices.count)/\(engine.subtitles.count) · \(audio)/\(text)").offset(y:32).accessibilityIdentifier("tracks-status")
                    }
                }
                #endif
                if engine.waiting {ProgressView().tint(.white).scaleEffect(1.4)}
                if engine.failed {
                    Text(store.t("Yayın açılamadı. Tekrar dene.","Unable to play. Please retry.")).font(.headline).padding(.bottom,compact ? 50:80)
                }
                #if os(iOS)
                Color.clear.contentShape(Rectangle()).onTapGesture {if shown {hide()}else{show()}}
                    .accessibilityLabel(shown ? "Şeridi gizle":"Kontrolleri göster")
                    .gesture(DragGesture(minimumDistance:45).onEnded{v in
                        guard vod,abs(v.translation.width)>abs(v.translation.height)*1.5 else{return}
                        let forward=v.translation.width<0
                        engine.seek(engine.position+(forward ? 10:-10))
                        show()
                    })
                #else
                if !shown {
                    Button(action:show){Color.clear.frame(maxWidth:.infinity,maxHeight:.infinity).contentShape(Rectangle())}
                        .buttonStyle(.plain).focused($focused,equals:"screen").onMoveCommand{direction in
                            if !vod && (direction == .up || direction == .down){step(direction == .up ? 1:-1)}
                            if vod && (direction == .right || direction == .left){engine.seek(engine.position+(direction == .right ? 10:-10))}
                            show()
                        }.accessibilityLabel("Kontrolleri göster")
                }
                #endif
                if shown {
                    VStack(spacing:0) {
                        controls(compact:compact)
                        Spacer(minLength:2)
                        if vod{transport}
                        if !vod || session.list.count>1 {strip(compact:compact)}
                    }.transition(.opacity)
                }
            }
        }.foregroundStyle(.white).background(Color.black.ignoresSafeArea())
        .onAppear{
            UIApplication.shared.isIdleTimerDisabled=true
            engine.muted=store.globalMute
            engine.tune(current,store.prefs,session.position);reset()
        }
        .onDisappear{
            store.globalMute=engine.muted
            idle?.cancel();save();engine.stop()
            UIApplication.shared.isIdleTimerDisabled=false
            try? AVAudioSession.sharedInstance().setActive(false,options:.notifyOthersOnDeactivation)
        }
        .onChange(of:phase){_,next in
            if next == .background {
                save()
                if store.prefs.allowsBackgroundAudio {engine.audioOnly(true)}
                if !engine.paused && (store.prefs.background==0 || (store.prefs.background==2 && engine.pip?.isPictureInPictureActive != true)){engine.toggle();suspended=true}
            }else if next == .active {
                engine.audioOnly(false)
                if suspended && engine.paused {engine.toggle()}
                suspended=false
            }
        }
        .onChange(of:engine.paused){_,paused in if paused {save()}}
        .onChange(of:engine.failed){_,bad in if bad {show()}}
        .onChange(of:focused){_,_ in reset()}
        .onChange(of:options){_,_ in reset()}
        .onChange(of:engine.ended){_,end in
            if end{
                save()
                if store.prefs.autoplay,let next=nextSeriesIndex(session.list,current:index),
                   !store.locked,store.viewer.allowed(session.list[next]) {switchTo(next,fromBeginning:true)}
                else{dismiss()}
            }
        }
        .onReceive(Timer.publish(every:0.55,on:.main,in:.common).autoconnect()){now in
            engine.tick()
            if let until=store.sleepUntil,until<=now{store.sleepUntil=nil;dismiss();return}
            if now.timeIntervalSince(lastSave)>15 && engine.position>0{save()}
        }
        .onReceive(NotificationCenter.default.publisher(for:.AVPlayerItemFailedToPlayToEndTime)){event in
            if let bad=event.object as? AVPlayerItem,bad===engine.item{engine.recover()}
        }
        .onReceive(NotificationCenter.default.publisher(for:.AVPlayerItemDidPlayToEndTime)){event in
            if let source=event.object as? AVPlayerItem,source===engine.item{
                if vod {engine.ended=true}else{engine.recover()}
            }
        }
        .sheet(isPresented:$options){menu}
        #if os(tvOS)
        .onExitCommand {dismiss()}
        .onPlayPauseCommand {engine.toggle();show()}
        #else
        .statusBarHidden(!shown)
        .persistentSystemOverlays(shown ? .automatic:.hidden)
        #endif
    }
    func save(){
        guard !current.demo,!engine.failed,!engine.resuming,engine.position>0 || engine.ended || (!vod && !engine.waiting) else{return}
        store.remember(current,position:engine.ended ? engine.duration:engine.position,duration:engine.duration);lastSave=Date()
    }
    func step(_ direction:Int){let n=session.list.count;guard n>1 else{return};switchTo((index+direction+n)%n)}
    func switchTo(_ n:Int,fromBeginning:Bool=false){
        guard session.list.indices.contains(n) else{return}
        if index != n {save();index=n;lastSave = .distantPast;slider=nil}
        let item=session.list[n];store.lastCard=item.parentID ?? item.id
        engine.tune(item,store.prefs,fromBeginning ? 0:(store.recentFor(item)?.resume ?? 0))
        focused=item.id;show()
    }
    func controls(compact:Bool)->some View{
        let starred=store.favorite(current)
        return HStack(spacing:onTV ? 18:6) {
            IconAction(symbol:"chevron.left",label:store.t("Listeye dön","Back to list")){dismiss()}
            VStack(alignment:.leading){
                #if os(iOS)
                MediaScrollingTitle(title:current.name,font:.system(size:16,weight:.semibold),height:22).accessibilityIdentifier("playing-title")
                #else
                Text(current.name).font(.system(size:34,weight:.semibold)).lineLimit(1).accessibilityIdentifier("playing-title")
                #endif
                if !engine.info.isEmpty && !compact {Text(engine.info).foregroundStyle(Ink.muted).font(.caption)}
            }
            Spacer(minLength:0)
            if engine.failed {IconAction(symbol:"arrow.clockwise",label:"Yeniden dene"){switchTo(index)}}
            if !current.demo && !engine.failed {
                IconAction(symbol:engine.paused ? "play.fill":"pause.fill",label:engine.paused ? store.t("Oynat","Play"):store.t("Duraklat","Pause")){engine.toggle();reset()}
            }
            if !current.stream.isFileURL {IconAction(symbol:starred ? "star.fill":"star",label:store.t("Favori","Favorite"),active:starred){store.toggle(current);reset()}}
            IconAction(symbol:"slider.horizontal.3",label:store.t("Ses ve altyazı","Audio & subtitles")){options=true}.accessibilityIdentifier("watch-options")
            if onTV || compact {IconAction(symbol:"rectangle.expand.vertical",label:store.t("Şeridi gizle","Hide controls")){hide()}}
        }.padding(.horizontal,onTV ? 18:12).padding(.vertical,compact ? 4:10)
        .background(LinearGradient(colors:[.black.opacity(0.82),.clear],startPoint:.top,endPoint:.bottom).ignoresSafeArea())
    }
    var transport:some View{
        VStack(spacing:5){
            HStack{
                IconAction(symbol:"gobackward.10",label:"−10"){engine.seek(engine.position-10);reset()}
                Text(timeText(slider ?? engine.position)).font(.caption).monospacedDigit()
                #if os(iOS)
                Slider(value:Binding(get:{slider ?? min(max(0,engine.position),max(1,engine.duration))},set:{slider=$0}),in:0...max(1,engine.duration),onEditingChanged:{editing in
                    if editing{idle?.cancel()}else{if let slider{engine.seek(slider)};slider=nil;reset()}
                }).disabled(engine.duration<=0)
                #else
                ProgressView(value:min(max(0,engine.position),max(1,engine.duration)),total:max(1,engine.duration))
                #endif
                Text(timeText(engine.duration)).font(.caption).monospacedDigit()
                IconAction(symbol:"goforward.10",label:"+10"){engine.seek(engine.position+10);reset()}
            }
        }.padding(.horizontal).background(.black.opacity(0.58))
    }
    func trackSummary(_ sub:Bool)->some View{
        let entries=sub ? engine.subtitles:engine.voices
        let title=sub ? store.t("Altyazılar","Subtitles"):store.t("Ses dilleri","Audio languages")
        let current=entries.first(where:{$0.selected})?.label
        return VStack(alignment:.leading,spacing:4){
            Label(title+" · "+String(entries.count),systemImage:sub ? "captions.bubble":"waveform")
            if let current {Text(current).font(.caption).foregroundStyle(.secondary)}
            else if sub && !entries.isEmpty {Text(store.t("Kapalı","Off")).font(.caption).foregroundStyle(.secondary)}
        }
    }
    func trackList(_ sub:Bool)->some View{
        let tracks=sub ? engine.subtitles:engine.voices
        return List {
            if sub{Button(store.t("Kapalı","Off")){engine.select(-1,true)}}
            if tracks.isEmpty {Text(engine.waiting ? store.t("Yükleniyor…","Loading…"):store.t("Yayında uygun dil bulunamadı.","No matching tracks in this stream."))}
            ForEach(Array(tracks.enumerated()),id:\.element.id){n,t in
                Button{engine.select(t.id,sub)}label:{
                    Label("\(n+1) · "+t.label,systemImage:t.selected ? "checkmark.circle.fill":"circle")
                }.accessibilityIdentifier((sub ? "sub-":"audio-")+String(n))
            }
        }
    }
    var menu:some View{
        NavigationStack{
            Form{
                Section(current.name){
                    NavigationLink{trackList(false)}label:{trackSummary(false)}.accessibilityIdentifier("voices")
                    NavigationLink{trackList(true)}label:{trackSummary(true)}.accessibilityIdentifier("captions")
                    Button(engine.muted ? store.t("Sesi aç","Unmute"):store.t("Sesi kapat","Mute")){engine.mute()}
                    if !current.demo && !engine.alternate{
                        if engine.pip?.isPictureInPicturePossible==true{
                            Button("PiP"){options=false;engine.pip?.startPictureInPicture()}
                        }
                        HStack{Text("AirPlay");Spacer();Routes().frame(width:60,height:54)}
                    }
                    if !current.demo && !engine.alternate {
                        Button(store.t("Diğer çözücüyle aç","Open with VLC")){options=false;engine.tune(current,store.prefs,engine.position,force:true)}
                    }
                }
                Section{
                    if !vod {
                        HStack {
                            TextField(store.t("Kanal numarası","Channel number"),text:$jump)
                            Button(store.t("Git","Go")){if let n=Int(jump),n>0,n<=session.list.count{options=false;switchTo(n-1);jump=""}}
                        }
                        if let program=store.shows(current).first(where:\.current){Text(program.title)}
                        if !current.demo {
                            if dvr.current != nil {Button(store.t("Kaydı durdur","Stop recording")){dvr.stop()}}
                            else{
                                Button(store.t("30 dakika kaydet","Record 30 minutes")){
                                    dvr.start(Plan(channel:current,title:current.name,start:Date(),minutes:30,record:true,viewer:store.viewer.id),store)
                                }
                                Text(store.t("Yalnızca iznin olan yayınları kaydet. Ek bağlantı gerekebilir.","Record permitted streams only. May use another connection.")).font(.caption)
                            }
                            if !dvr.status.isEmpty{Text(dvr.status)}
                        }
                    }
                    NavigationLink(store.t("Görüntü ve oynatma","Playback settings")){PlaybackSettings()}
                    NavigationLink(store.t("Uyku zamanlayıcısı","Sleep timer")){
                        List{
                            Button(store.t("Kapalı","Off")){store.sleepUntil=nil;options=false}
                            ForEach([15,30,45,60,90,120],id:\.self){n in Button(String(n)+store.t(" dk"," min")){store.sleepUntil=Date().addingTimeInterval(Double(n*60));options=false}}
                        }
                    }
                    if let until=store.sleepUntil{Text(until.formatted(date:.omitted,time:.shortened))}
                }
            }.toolbar{Button(store.t("Kapat","Close")){options=false}}
        }.onChange(of:store.prefs){old,p in
            engine.quality(p.quality);engine.speed(p.speed)
            if old.yellow != p.yellow || old.subBG != p.subBG || old.subSize != p.subSize {engine.tune(current,p,engine.position)}
        }
    }
    func strip(compact:Bool)->some View {
        VStack(spacing:onTV ? 17:6) {
            HStack {
                Text(current.group).font(.system(size:onTV ? 34:18,weight:.bold,design:.rounded)).lineLimit(1)
                if onTV {
                    Text("·").foregroundStyle(Ink.muted)
                    Text(store.t("← →  Gezin     OK  İzle","← →  Browse     OK  Play")).font(.system(size:23,weight:.medium)).foregroundStyle(Ink.muted)
                }
                Spacer()
                Text("\(index+1) / \(session.list.count)").font(.system(size:onTV ? 25:14,weight:.medium)).foregroundStyle(Ink.muted).monospacedDigit()
            }.padding(.horizontal,onTV ? 20:17)
            ScrollViewReader {reader in
                ScrollView(.horizontal) {
                    LazyHStack(spacing:onTV ? 24:11) {
                        ForEach(session.list.indices,id:\.self) {i in
                            let ch=session.list[i]
                            Button {
                                if i != index || engine.failed {switchTo(i)} else {hide()}
                                withAnimation(.easeOut(duration:0.2)) {reader.scrollTo(ch.id,anchor:.center)}
                                reset()
                            } label:{
                                StationCard(channel:ch,number:i+1,current:i==index,focused:focused==ch.id,compact:compact)
                            }.buttonStyle(StationPress()).focused($focused,equals:ch.id).id(ch.id)
                            .accessibilityLabel(ch.name).accessibilityValue(i==index ? "Oynatılıyor":"")
                            .accessibilityIdentifier("rail-"+ch.name)
                        }
                    }.padding(.horizontal,onTV ? 20:16).padding(.vertical,onTV ? 10:4)
                }
                .accessibilityIdentifier("channel-strip")
                .frame(height:onTV ? 150 : compact ? 76:94)
                .scrollIndicators(.hidden)
                .task {
                    reader.scrollTo(current.id,anchor:.center)
                    await Task.yield()
                    #if os(tvOS)
                    focused=current.id
                    #endif
                }
                .onChange(of:focused) {_,id in
                    if let id,id != "screen" {withAnimation(.easeOut(duration:0.18)){reader.scrollTo(id,anchor:.center)}}
                }
                #if os(iOS)
                .simultaneousGesture(DragGesture(minimumDistance:5).onChanged{ _ in idle?.cancel() }.onEnded{_ in reset()})
                #endif
            }
        }.padding(.bottom,compact ? 2:10).padding(.top,compact ? 8:18)
        .background(LinearGradient(colors:[.clear,.black.opacity(0.78),.black.opacity(0.91)],startPoint:.top,endPoint:.bottom).ignoresSafeArea())
    }
    func show(){shown=true;reset()}
    func hide(){
        idle?.cancel()
        withAnimation(.easeInOut(duration:0.16)) {shown=false}
        #if os(tvOS)
        focused="screen"
        #endif
    }
    func reset() {
        idle?.cancel()
        guard store.prefs.autoHide,shown,!options,!engine.failed,!engine.paused else {return}
        idle=Task { @MainActor in
            do {try await Task.sleep(for:.seconds(8))} catch {return}
            if !Task.isCancelled {hide()}
        }
    }
}
struct StationPress:ButtonStyle {
    func makeBody(configuration:Configuration)->some View {
        configuration.label.scaleEffect(configuration.isPressed ? 0.96:1)
    }
}

