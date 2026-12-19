import Foundation
@main struct Integration {
 static func main()async throws {
    let base=CommandLine.arguments[1]
    var a=Account()
    a.name="Self-test";a.address=base;a.mode="xtream";a.user="user+1";a.password="demo&/+="
    let r=try await Provider.load(a,format:"auto")
    precondition(r.missing.isEmpty && r.rows.map(\.kind)==[.live,.live,.movie,.series])
    precondition(r.account.connections==5 && r.rows[2].group=="Drama")
    let movie=try await Provider.detail(r.rows[2],a)
    let list=try await Provider.detail(r.rows[3],a)
    precondition(movie.about?.contains("Synopsis")==true)
    precondition(list.episodes?.map(\.season)==[1,1,2])
    let days=try await Guide.listings(a,r.rows[0])
    precondition(days.first?.title=="Ekran")
    print("PASS Xtream escaped login, categories, movie details, series, seasons, guide")
    a.guide=base+"/guide.xml.gz"
    let guide=try await Guide.load(a)
    precondition(guide["c1"]?.first?.title=="News")
    print("PASS compressed XMLTV")
    a.mode="stalker";a.mac="02:00:00:00:00:01"
    let portal=try await Provider.load(a,format:"auto")
    precondition(portal.rows.count==1 && portal.rows[0].name=="MyTV")
    print("PASS portal handshake, token and listing")
    a=Account();a.name="Play";a.address=base+"/list.m3u"
    let m=try await Provider.load(a,format:"auto")
    precondition(m.rows.count==2 && m.rows[0].stream.absoluteString==base+"/test.ts" && m.rows[1].kind == .movie)
    print("PASS remote M3U and relative media links")
    for (n,bytes) in [("test.ts",188000),("master.m3u8",376000)] {
        let clip=URL(fileURLWithPath:"output/test-"+n+".tmp")
        let c=Channel("demo","test",URL(string:base+"/"+n)!)
        try await Capture.write(Plan(channel:c,title:n,start:Date(),minutes:1,record:true),to:clip)
        let data=try Data(contentsOf:clip)
        precondition(data.count==bytes)
        try FileManager.default.removeItem(at:clip)
    }
    print("PASS direct transport and nested HLS recording")
    let b=try Data(contentsOf:URL(fileURLWithPath:"Tests/fixture.fiptv"))
    let plain=try AndroidImport.unpack(b,password:"demo72")
    let old=try LibraryBackup.restore(AndroidImport.plain+plain,password:"")
    precondition(old.state.account?.user=="user+1")
    for end in [0,30,100,65536,b.count-1]{
        precondition((try? LibraryBackup.restore(b.prefix(end),password:"demo72"))==nil)
    }
    print("PASS Android unencrypted and truncated/invalid encrypted backups")
    var v=Viewer(name:"A")
    let channel=r.rows[0]
    precondition(channel.isSports && v.allowed(channel))
    v.hidden.insert(channel.lockKey);precondition(!v.allowed(channel))
    v.hidden=[];v.locked.insert(channel.lockKey);precondition(!v.allowed(channel))
    v.note(movie,74,100);precondition(v.seen(movie)?.resume==74)
    v.note(movie,98,100);precondition(v.seen(movie)?.resume==0)
    v.prefs.history=false;precondition(v.seen(movie)==nil)
    print("PASS hidden sports, group lock, history off, resume and completion")
    if let bytes=try? Data(contentsOf:URL(fileURLWithPath:"output/feed-check.json")){
        let body=try Feed.verify(bytes)
        precondition(body.str("app")=="freeiptv-players")
        var envelope=try JSONSerialization.jsonObject(with:bytes) as! Object
        envelope["payload"]=Data("modified".utf8).base64EncodedString()
        let altered=try JSONSerialization.data(withJSONObject:envelope)
        precondition((try? Feed.verify(altered))==nil)
        print("PASS signed v82 feed, tampered payload rejected")
    }
 }
}
