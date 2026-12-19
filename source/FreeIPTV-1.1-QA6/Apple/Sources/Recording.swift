import SwiftUI
import Foundation
#if os(iOS)
import UserNotifications
#endif

struct Clip:Identifiable {
    let url:URL
    let name:String
    var id:URL {url}
}
enum Capture {
    static func write(_ plan:Plan,to file:URL)async throws{
        guard FileManager.default.createFile(atPath:file.path,contents:nil) else{throw CatalogError.storage}
        let out=try FileHandle(forWritingTo:file)
        defer{try? out.close()}
        let client=URLSession(configuration:.ephemeral)
        defer{client.invalidateAndCancel()}
        var target=plan.channel.stream
        var done=Set<URL>(),count=0
        while Date()<plan.end {
            try Task.checkCancellation()
            let (bytes,response)=try await client.bytes(from:target)
            guard let http=response as? HTTPURLResponse,(200...299).contains(http.statusCode),let url=response.url else{throw CatalogError.invalid}
            var buf=Data();var playlist=target.pathExtension=="m3u8" || response.mimeType?.lowercased().contains("mpegurl")==true
            for try await byte in bytes{
                buf.append(byte)
                if buf.count==7 && buf.starts(with:Data("#EXTM3U".utf8)){playlist=true}
                if playlist && buf.count>2_000_000 {throw CatalogError.tooLarge}
                if !playlist && buf.count>=65536 {
                    try Task.checkCancellation();try out.write(contentsOf:buf);buf.removeAll(keepingCapacity:true)
                    if Date()>=plan.end{return}
                }
            }
            if !playlist {if !buf.isEmpty {try out.write(contentsOf:buf)};return}
            let text=String(decoding:buf,as:UTF8.self)
            guard text.hasPrefix("#EXTM3U"),!text.contains("#EXT-X-KEY"),!text.contains("#EXT-X-MAP"),!text.contains("#EXT-X-BYTERANGE") else {throw CatalogError.invalid}
            let entries=text.components(separatedBy:.newlines).map{$0.trimmingCharacters(in:.whitespacesAndNewlines)}.filter{!$0.isEmpty && !$0.hasPrefix("#")}.compactMap{URL(string:$0,relativeTo:url)?.absoluteURL}
            if text.contains("#EXT-X-STREAM-INF"){
                guard count<3,let first=entries.first,ListReader.http(first.absoluteString) != nil else {throw CatalogError.invalid}
                target=first;count+=1;continue
            }
            for u in entries where !done.contains(u) {
                guard Date()<plan.end else{return}
                try Task.checkCancellation()
                let segment=try await Provider.get(u,limit:32_000_000).0
                guard segment.first==0x47 else{throw CatalogError.invalid}
                try out.write(contentsOf:segment);done.insert(u)
            }
            if text.contains("#EXT-X-ENDLIST"){return}
            try await Task.sleep(for:.seconds(2))
        }
    }
}
@MainActor final class Recorder:ObservableObject {
    @Published var current:Plan?
    @Published var clips=[Clip]()
    @Published var status=""
    var operation:Task<Void,Never>?
    func dir(_ id:UUID)throws->URL {
        let path=try ListStorage.location("clips").deletingLastPathComponent().appendingPathComponent(id.uuidString+"-dvr")
        try FileManager.default.createDirectory(at:path,withIntermediateDirectories:true)
        return path
    }
    func refresh(_ s:ChannelStore){
        guard let folder=try? dir(s.viewer.id),let paths=try? FileManager.default.contentsOfDirectory(at:folder,includingPropertiesForKeys:nil) else{clips=[];return}
        clips=paths.filter{$0.pathExtension=="ts"}.sorted{$0.lastPathComponent>$1.lastPathComponent}.map{Clip(url:$0,name:$0.deletingPathExtension().lastPathComponent)}
    }
    func start(_ p:Plan,_ s:ChannelStore){
        guard current==nil,!p.channel.demo,p.viewer==s.viewer.id,s.viewer.allowed(p.channel),let folder=try? dir(s.viewer.id) else{status=s.t("Kayıt başlatılamadı","Cannot record");return}
        let label=String(p.channel.name.filter{$0.isLetter || $0.isNumber || $0==" "}.prefix(45))
        let date=DateFormatter();date.dateFormat="yyyy-MM-dd HH-mm-ss"
        let file=folder.appendingPathComponent(date.string(from:Date())+" "+label+".part")
        current=p;status=""
        operation=Task{
            defer{current=nil;operation=nil;refresh(s)}
            do{try await Capture.write(p,to:file)}
            catch{if !Task.isCancelled {status=s.t("Yayın kayda uygun değil veya kesildi.","Recording unsupported or interrupted.")}}
            if let size=try? file.resourceValues(forKeys:[.fileSizeKey]).fileSize,size>188 {
                do{try FileManager.default.moveItem(at:file,to:file.deletingPathExtension().appendingPathExtension("ts"))}
                catch{status=s.t("Kayıt saklanamadı","Unable to save recording")}
            }else{try? FileManager.default.removeItem(at:file)}
        }
    }
    func stop(){operation?.cancel()}
    func cancel(_ p:Plan,_ s:ChannelStore){
        s.state.plans.removeAll{$0.id==p.id};s.save()
        #if os(iOS)
        UNUserNotificationCenter.current().removePendingNotificationRequests(withIdentifiers:[p.id.uuidString])
        #endif
    }
    func schedule(_ p:Plan,_ s:ChannelStore){
        guard !p.channel.demo,p.viewer==s.viewer.id,!s.state.plans.contains(where:{$0.channel.id==p.channel.id && $0.start==p.start && $0.record==p.record && $0.viewer==p.viewer}) else{return}
        s.state.plans.append(p);s.save()
        #if os(iOS)
        Task{
            let center=UNUserNotificationCenter.current()
            guard (try? await center.requestAuthorization(options:[.alert,.sound]))==true,p.start>Date(),s.state.plans.contains(where:{$0.id==p.id}) else{return}
            let c=UNMutableNotificationContent();c.title="FreeIPTV";c.body=s.t("Planladığın yayın başlıyor.","Your scheduled show is starting.");c.sound = .default
            let t=UNTimeIntervalNotificationTrigger(timeInterval:max(1,p.start.timeIntervalSinceNow),repeats:false)
            try? await center.add(UNNotificationRequest(identifier:p.id.uuidString,content:c,trigger:t))
        }
        #endif
    }
    func runDue(_ s:ChannelStore,_ now:Date){
        guard s.started,!s.locked,!s.demo,!s.busy else{return}
        if let current,current.end<=now || current.viewer != s.viewer.id {stop()}
        for p in s.state.plans where p.viewer==s.viewer.id && p.start<=now {
            if p.end<=now || !s.viewer.allowed(p.channel){cancel(p,s);continue}
            if p.record && current != nil {continue}
            if p.record{start(p,s)}else{s.alert=p.channel.name+" · "+p.title}
            cancel(p,s)
        }
    }
}
struct GuideScreen:View {
    @EnvironmentObject var s:ChannelStore
    @State var channel:Channel?
    var body:some View{
        ScrollView{
            LazyVStack(spacing:12){
                if s.guideBusy{ProgressView()}
                ForEach(s.filtered){c in
                    Button{channel=c}label:{
                        HStack{
                            StationLogo(channel:c,size:onTV ? 65:38)
                            VStack(alignment:.leading,spacing:5){
                                Text(c.name).font(.headline)
                                let rows=s.shows(c).filter{$0.end>Date()}.sorted{$0.start<$1.start}
                                if rows.isEmpty {Text(s.t("Yayın akışını aç","Show guide")).font(.caption)}
                                ForEach(rows.prefix(2)){r in
                                    Text(r.start.formatted(date:.omitted,time:.shortened)+"   "+r.title).foregroundStyle(r.current ? Ink.gold:Ink.muted).font(.caption)
                                }
                            }
                            Spacer()
                        }.padding(12)
                    }.buttonStyle(Tile())
                }
            }.padding(5)
        }.sheet(item:$channel){c in GuideDay(c:c)}
    }
}
struct GuideDay:View {
    @EnvironmentObject var s:ChannelStore
    @EnvironmentObject var dvr:Recorder
    @Environment(\.dismiss) var dismiss
    var c:Channel
    @State var shows=[Program]()
    @State var loading=true
    @State var scheduled=false
    var body:some View {
        NavigationStack {
            Form{
                Button(s.t("Şimdi izle","Watch now")){dismiss();Task{try? await Task.sleep(for:.milliseconds(450));s.open(c)}}
                if loading{ProgressView()}
                else if shows.isEmpty {Text(s.t("Yayın bilgisi yok","Guide unavailable"))}
                if scheduled {Text(s.t("DVR listesine eklendi","Scheduled")).foregroundStyle(Ink.gold)}
                Text(s.t("Kayıt için uygulamayı açık tut. Yalnızca iznin olan yayınları kaydet.","Keep the app open for recording. Only record permitted streams.")).font(.caption)
                ForEach(shows){r in
                    Section(r.start.formatted(date:.abbreviated,time:.shortened)+" · "+r.title){
                        if !r.summary.isEmpty{Text(r.summary)}
                        if !c.demo {
                            if !r.current {Button(s.t("Hatırlat","Remind me")){schedule(r,false)}}
                            Button(s.t("Kaydet","Record")){schedule(r,true)}
                        }
                    }
                }
            }.navigationTitle(c.name).toolbar{Button(s.t("Kapat","Close")){dismiss()}}
        }.task{
            var rows=s.shows(c)
            if rows.isEmpty {rows=(try? await Guide.listings(s.account,c)) ?? []}
            shows=rows.filter{$0.end>Date()}.sorted{$0.start<$1.start};loading=false
        }
    }
    func schedule(_ r:Program,_ record:Bool){
        let plan=Plan(channel:c,title:r.title,start:r.start,minutes:max(1,Int(ceil(r.end.timeIntervalSince(r.start)/60))),record:record,viewer:s.viewer.id)
        dvr.schedule(plan,s);scheduled=true
    }
}
struct RecordingScreen:View{
    @EnvironmentObject var s:ChannelStore
    @EnvironmentObject var dvr:Recorder
    @State var erase:Clip?
    var body:some View{
        Form{
            if let p=dvr.current {Button("● "+p.title+" · "+s.t("Durdur","Stop")){dvr.stop()}}
            if !dvr.status.isEmpty {Text(dvr.status)}
            Text(s.t("Rehberden kayıt veya hatırlatma ekle. Kayıt sırasında uygulamayı açık tut. Apple TV yerel kayıtları silebilir.","Schedule from Guide. Keep FreeIPTV open while recording. Apple TV may reclaim local storage."))
            Section(s.t("Planlananlar","Scheduled")){
                ForEach(s.state.plans.filter{$0.viewer==s.viewer.id && s.viewer.allowed($0.channel)}){p in
                    Text((p.record ? "● ":"◷ ")+p.title+" · "+p.start.formatted())
                    Button(s.t("İptal","Cancel")){dvr.cancel(p,s)}
                }
            }
            Section(s.t("Kayıtlar","Recordings")){
                ForEach(dvr.clips){clip in
                    Button(clip.name){s.open(Channel(clip.name,"DVR",clip.url,kind:.movie))}
                    Button(s.t("Sil","Delete"),role:.destructive){erase=clip}
                }
            }
        }.onAppear{dvr.refresh(s)}
        .confirmationDialog(s.t("Kayıt silinsin mi?","Delete recording?"),isPresented:Binding(get:{erase != nil},set:{if !$0{erase=nil}}),titleVisibility:.visible,presenting:erase){clip in
            Button(s.t("Sil","Delete"),role:.destructive){try? FileManager.default.removeItem(at:clip.url);dvr.refresh(s)}
        }
    }
}
