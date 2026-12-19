import SwiftUI
import AVKit
import MediaPlayer
import CoreMedia
#if os(iOS)
import MobileVLCKit
#else
import TVVLCKit
#endif
struct VideoView:UIViewRepresentable {
    @ObservedObject var e:Engine
    var aspect:Int
    final class Stage:UIView {
        var video=VideoSurface()
        var drawable=UIView()
        override init(frame:CGRect){super.init(frame:frame);clipsToBounds=true;addSubview(video);addSubview(drawable);isUserInteractionEnabled=false}
        required init?(coder:NSCoder){fatalError()}
        var mode=0
        var nativeSize=CGSize.zero
        override func layoutSubviews(){
            super.layoutSubviews();var box=bounds
            if mode==3{box=AVMakeRect(aspectRatio:CGSize(width:4,height:3),insideRect:bounds)}
            video.frame=box
            video.videoLayer.videoGravity=mode==0 ? .resizeAspect:(mode==2 ? .resizeAspectFill:.resize)
            if mode==2,nativeSize.width>0,nativeSize.height>0{
                let scale=max(bounds.width/nativeSize.width,bounds.height/nativeSize.height)
                let w=scale*nativeSize.width,h=scale*nativeSize.height
                box=CGRect(x:(bounds.width-w)/2,y:(bounds.height-h)/2,width:w,height:h)
            }
            drawable.frame=box
        }
    }
    func makeUIView(context:Context)->Stage {
        let v=Stage(frame:.zero);v.video.videoLayer.player=e.player;e.connect(v);return v
    }
    func updateUIView(_ v:Stage,context:Context){
        v.mode=aspect;v.drawable.isHidden = !e.alternate;v.video.isHidden=e.alternate
        v.nativeSize=e.vlc?.videoSize ?? .zero;v.setNeedsLayout()
        if e.alternate{e.ratio(aspect)}
    }
    static func dismantleUIView(_ v:Stage,coordinator:()){v.video.videoLayer.player=nil}
}
struct Routes:UIViewRepresentable{
    func makeUIView(context:Context)->AVRoutePickerView{let v=AVRoutePickerView();v.tintColor = .white;v.activeTintColor = .systemBlue;return v}
    func updateUIView(_ view:AVRoutePickerView,context:Context){}
}
struct Track:Identifiable {let id:Int;let label:String;let selected:Bool}
@MainActor final class Engine:ObservableObject {
    let player=AVPlayer()
    private var savedVideoTrack:Int32?
    private var backgroundAudio=false
    private var preferredAudioApplied=false
    private var preferredSubtitleApplied=false
    #if os(iOS)
    private var remoteTargets:[(MPRemoteCommand,Any)]=[]
    private static weak var remoteOwner:Engine?
    private func configureRemote(){
        Self.remoteOwner?.clearRemote()
        Self.remoteOwner=self
        let center=MPRemoteCommandCenter.shared()
        for (command,state) in [(center.playCommand,false),(center.pauseCommand,true),(center.togglePlayPauseCommand,nil),(center.stopCommand,true)] as [(MPRemoteCommand,Bool?)]{
            let token=command.addTarget{[weak self] _ in
                Task{@MainActor in
                    guard let self,Self.remoteOwner===self else{return}
                    if state == nil || self.paused != state! {self.toggle()}
                }
                return .success
            }
            remoteTargets.append((command,token))
        }
        nowPlaying()
    }
    private func nowPlaying(){
        guard Self.remoteOwner===self,let channel else{return}
        var data:[String:Any]=[MPMediaItemPropertyTitle:channel.name,MPNowPlayingInfoPropertyPlaybackRate:paused ? 0 : Double(rate),MPNowPlayingInfoPropertyIsLiveStream:channel.kind == .live]
        if duration>0{data[MPMediaItemPropertyPlaybackDuration]=duration;data[MPNowPlayingInfoPropertyElapsedPlaybackTime]=position}
        MPNowPlayingInfoCenter.default().nowPlayingInfo=data
    }
    private func clearRemote(){
        for (command,token) in remoteTargets{command.removeTarget(token)}
        remoteTargets=[]
        if Self.remoteOwner===self{MPNowPlayingInfoCenter.default().nowPlayingInfo=nil;Self.remoteOwner=nil}
    }
    #endif
    func audioOnly(_ enabled:Bool){
        #if os(iOS)
        backgroundAudio=enabled
        if let v=vlc {
            if enabled {
                if v.currentVideoTrackIndex >= 0 {
                    savedVideoTrack=v.currentVideoTrackIndex
                    v.currentVideoTrackIndex = -1
                }
            } else if let index=savedVideoTrack {
                v.currentVideoTrackIndex=index
                savedVideoTrack=nil
            }
        }
        #endif
    }
    var vlc:VLCMediaPlayer?
    weak var view:VideoView.Stage?
    var pip:AVPictureInPictureController?
    @Published var alternate=false
    @Published var failed=false
    @Published var waiting=false
    @Published var paused=false
    @Published var position=0.0
    @Published var duration=0.0
    @Published var muted=false
    @Published var ended=false
    @Published var info=""
    @Published var voices=[Track]()
    @Published var subtitles=[Track]()
    var item:AVPlayerItem?{player.currentItem}
    var audio:AVMediaSelectionGroup?
    var caption:AVMediaSelectionGroup?
    var loadTracks:Task<Void,Never>?
    var channel:Channel?
    var settings=OptionsState()
    private var retries=0
    private var lastAspect=""
    private var seekTo=0.0
    private var seekTarget:Double?
    private var seekStarted=Date.distantPast
    var resuming:Bool {seekTo>0 || seekTarget != nil}
    private var progressed=Date()
    private var lastTime=0.0
    private var rate:Float{channel?.kind == .live ? 1:Float(settings.speed)}
    func connect(_ v:VideoView.Stage){
        view=v;vlc?.drawable=v.drawable
        if AVPictureInPictureController.isPictureInPictureSupported(){
            pip=AVPictureInPictureController(playerLayer:v.video.videoLayer)
            configurePiP()
        }
    }
    func configurePiP(){
        #if os(iOS)
        player.audiovisualBackgroundPlaybackPolicy = settings.allowsBackgroundAudio ? .continuesIfPossible : .automatic
        pip?.canStartPictureInPictureAutomaticallyFromInline=settings.background>=2
        #endif
    }
    func ratio(_ mode:Int){
        guard let player=vlc,let frame=view?.bounds,frame.width>0 else{return}
        let value=mode==3 ? "4:3":(mode==1 ? "\(Int(frame.width)):\(Int(frame.height))":"")
        if value==lastAspect{return};lastAspect=value
        if value.isEmpty {player.videoAspectRatio=nil}
        else {value.withCString{player.videoAspectRatio=UnsafeMutablePointer(mutating:$0)}}
    }
    func tune(_ ch:Channel,_ p:OptionsState,_ start:Double=0,force:Bool=false){
        retries=0;settings=p;channel=ch;ended=false
        begin(start,force:force)
    }
    func source(_ c:Channel)->URL {
        let url=c.stream
        guard c.kind == .live,c.remoteID != nil,url.query==nil,url.fragment==nil,url.path.range(of:#"/live/[^/]+/[^/]+/[0-9]+\.(ts|m3u8)$"#,options:.regularExpression) != nil else{return url}
        if settings.format=="auto" && retries<2 {return url}
        let useTS=settings.format=="ts" || (settings.format=="auto" && url.pathExtension=="m3u8")
        return url.deletingPathExtension().appendingPathExtension(useTS ? "ts":"m3u8")
    }
    func begin(_ start:Double,force:Bool=false){
        stop()
        guard let ch=channel,!ch.demo else{return}
        let url=source(ch),ext=url.pathExtension.lowercased()
        try? AVAudioSession.sharedInstance().setCategory(.playback,mode:.moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        waiting=true;seekTo=start;seekTarget=nil;position=0;duration=0;progressed=Date();lastTime=0
        configurePiP()
        preferredAudioApplied=false;preferredSubtitleApplied=false
        #if os(iOS)
        configureRemote()
        #endif
        alternate=force || ["rtsp","rtmp"].contains(url.scheme?.lowercased() ?? "") || settings.decoder=="software" || ["avi","flv","ts","mkv","webm","mpg","mpeg","wmv"].contains(ext) || retries%2==1
        let buffer=[1500,3500,6500][settings.buffer]
        if alternate{
            let opts=["--no-video-title-show","--network-caching=\(buffer)","--freetype-rel-fontsize=\([24,18,14,10][settings.subSize])","--freetype-color=\(settings.yellow ? 16776960:16777215)","--freetype-background-opacity=\(settings.subBG ? 170:0)"]
            let v=VLCMediaPlayer(options:opts)
            vlc=v;v.drawable=view?.drawable
            let media=VLCMedia(url:url)
            if settings.decoder=="software"{media.addOption(":no-videotoolbox")}
            if settings.decoder=="hardware"{media.addOption(":videotoolbox")}
            v.media=media;v.play();v.audio?.isMuted=muted;lastAspect=""
            return
        }
        let source=AVPlayerItem(url:url)
        source.preferredForwardBufferDuration=[10,20,30][settings.buffer]
        let color:[CGFloat]=settings.yellow ? [1,1,1,0]:[1,1,1,1]
        let attrs:[String:Any]=[kCMTextMarkupAttribute_ForegroundColorARGB as String:color,
            kCMTextMarkupAttribute_BackgroundColorARGB as String:[settings.subBG ? 0.7:0,0,0,0],
            kCMTextMarkupAttribute_RelativeFontSize as String:[80,100,135,175][settings.subSize]]
        if let rule=AVTextStyleRule(textMarkupAttributes:attrs){source.textStyleRules=[rule]}
        player.replaceCurrentItem(with:source);player.isMuted=muted;quality(settings.quality)
        player.playImmediately(atRate:rate)
        loadTracks=Task{[weak self] in
            let a=try? await source.asset.loadMediaSelectionGroup(for:.audible)
            let sub=try? await source.asset.loadMediaSelectionGroup(for:.legible)
            guard !Task.isCancelled,let self,self.item===source else{return}
            self.audio=a;self.caption=sub;self.tracks()
            #if os(tvOS)
            if self.settings.afr,let track=try? await source.asset.loadTracks(withMediaType:.video).first,
               let fps=try? await track.load(.nominalFrameRate),fps>0,
               let format=try? await track.load(.formatDescriptions).first,self.item===source,
               let display=self.view?.window?.avDisplayManager,display.isDisplayCriteriaMatchingEnabled{
                display.preferredDisplayCriteria=AVDisplayCriteria(refreshRate:fps,formatDescription:format)
            }
            #endif
        }
    }
    func quality(_ n:Int){settings.quality=n;item?.preferredMaximumResolution=[CGSize.zero,CGSize(width:1280,height:720),CGSize(width:1920,height:1080),CGSize(width:3840,height:2160)][n]}
    func speed(_ n:Double){settings.speed=n;if !paused{if let vlc{vlc.rate=rate}else{player.rate=rate}}}
    func recover(){
        guard let channel,!failed,!paused else{return}
        if retries < (channel.kind == .live ? 3:1) {
            retries+=1;begin(channel.kind == .live ? 0:max(position,seekTarget ?? seekTo))
        }else{failed=true;waiting=false}
    }
    func tick(){
        guard let c=channel,!c.demo,!failed,!ended else{return}
        if let v=vlc{
            if backgroundAudio && savedVideoTrack == nil {audioOnly(true)}
            if v.state == .error {recover();return}
            if v.state == .ended || (v.state == .stopped && lastTime>0) {
                if c.kind == .live {recover()}
                else if v.state == .ended || (duration>0 && max(position,lastTime)>=duration*0.97) {ended=true}
                else {recover()}
                return
            }
            position=Double(v.time.intValue)/1000
            duration=max(0,Double(v.media?.length.intValue ?? 0)/1000)
            waiting=position<=0 && !paused
            if position>0 && abs(v.rate-rate)>0.01 && !paused{v.rate=rate}
            let size=v.videoSize
            if size.height>0 {info="\(Int(size.height))p · VLC"}
        }else if let item{
            if item.status == .failed {recover();return}
            waiting=player.timeControlStatus == .waitingToPlayAtSpecifiedRate
            let n=player.currentTime().seconds,d=item.duration.seconds
            if n.isFinite {position=max(0,n)}
            if d.isFinite {duration=max(0,d)}
            if item.presentationSize.height>0 {info="\(Int(item.presentationSize.height))p · AV"}
        }
        if let target=seekTarget,abs(position-target)<3 {seekTarget=nil}
        if let target=seekTarget,Date().timeIntervalSince(seekStarted)>8 {
            // Retry rather than replacing an existing bookmark with a position near zero.
            seekTarget=nil;seekTo=target
        }
        if seekTo>0 && duration>0 && (vlc==nil || position>0) {
            let t=seekTo;seekTo=0
            if t<duration*0.97 {seekTarget=t;seekStarted=Date();seek(t)}
        }
        if paused || abs(position-lastTime)>0.02 || (vlc==nil && player.timeControlStatus == .playing && c.kind == .live && item?.isPlaybackLikelyToKeepUp==true){lastTime=position;progressed=Date()}
        if Date().timeIntervalSince(progressed)>[15,24,36][settings.buffer]{recover();return}
        tracks()
    }
    func tracks(){
        func list(_ sub:Bool)->[Track]{
            if let v=vlc{
                let labels=(sub ? v.videoSubTitlesNames:v.audioTrackNames) as? [String] ?? []
                let ids=(sub ? v.videoSubTitlesIndexes:v.audioTrackIndexes) as? [NSNumber] ?? []
                let selected=sub ? v.currentVideoSubTitleIndex:v.currentAudioTrackIndex
                return ids.enumerated().compactMap{ n,id -> Track? in
                    guard id.intValue>=0 else{return nil}
                    let label=labels.indices.contains(n) ? labels[n]:""
                    return Track(id:id.intValue,label:label.isEmpty ? "#"+id.stringValue:label,selected:id.int32Value==selected)
                }
            }
            guard let group=sub ? caption:audio,let source=item else{return []}
            let selected=source.currentMediaSelection.selectedMediaOption(in:group)
            return group.options.enumerated().map{n,o in let lang=o.locale?.languageCode.flatMap{Locale(identifier:settings.english ? "en":"tr").localizedString(forLanguageCode:$0)}
                let named=lang.map{o.displayName.localizedCaseInsensitiveContains($0) ? o.displayName:$0+" · "+o.displayName} ?? o.displayName
                return Track(id:n,label:named,selected:o==selected)}
        }
        voices=list(false);subtitles=list(true)
        let prefs=UserDefaults.standard
        for sub in [false,true]{
            if sub ? preferredSubtitleApplied : preferredAudioApplied {continue}
            let available=sub ? subtitles:voices
            if available.isEmpty{continue}
            let wanted=prefs.string(forKey:sub ? "player.subtitle" : "player.audio")
            if sub {preferredSubtitleApplied=true}else{preferredAudioApplied=true}
            if sub && wanted=="__off__" {applyTrack(-1,true)}
            else if let wanted,let found=available.first(where:{$0.label==wanted}),!found.selected {applyTrack(found.id,sub)}
        }
    }
    func select(_ id:Int,_ sub:Bool) {
        let choices=sub ? subtitles:voices
        if sub && id<0{UserDefaults.standard.set("__off__",forKey:"player.subtitle")}
        else if let track=choices.first(where:{$0.id==id}){UserDefaults.standard.set(track.label,forKey:sub ? "player.subtitle":"player.audio")}
        applyTrack(id,sub);tracks()
    }
    private func applyTrack(_ id:Int,_ sub:Bool) {
        if let v=vlc {if sub{v.currentVideoSubTitleIndex=Int32(id)}else{v.currentAudioTrackIndex=Int32(id)}}
        else if let group=sub ? caption:audio {item?.select(group.options.indices.contains(id) ? group.options[id]:nil,in:group)}
    }
    func toggle(){
        guard item != nil || vlc != nil else{return}
        if let v=vlc {if paused {v.play()}else{v.pause()}}
        else if paused {player.playImmediately(atRate:rate)}else{player.pause()}
        paused.toggle();progressed=Date()
        #if os(iOS)
        nowPlaying()
        #endif
    }
    func mute(){muted.toggle();player.isMuted=muted;vlc?.audio?.isMuted=muted}
    func seek(_ seconds:Double){
        guard duration>0 else{return}
        let n=min(duration,max(0,seconds))
        if let v=vlc {v.position=Float(n/duration)}else{player.seek(to:CMTime(seconds:n,preferredTimescale:600),toleranceBefore:.zero,toleranceAfter:.zero)}
        position=n;progressed=Date()
    }
    func stop(){
        savedVideoTrack=nil;seekTarget=nil;seekTo=0
        #if os(iOS)
        clearRemote()
        #endif
        loadTracks?.cancel();loadTracks=nil
        #if os(tvOS)
        view?.window?.avDisplayManager.preferredDisplayCriteria=nil
        #endif
        if let v=vlc{v.drawable=nil;v.stop();vlc=nil}
        player.pause();player.replaceCurrentItem(with:nil)
        audio=nil;caption=nil;voices=[];subtitles=[];failed=false;waiting=false;paused=false;info="";position=0;duration=0
    }
}
