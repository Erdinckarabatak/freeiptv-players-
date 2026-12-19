import Foundation
@main struct Check {
 static func main() throws {
   let fixture="""
   #EXTM3U
   #EXTINF:-1 tvg-name="beIN, Sports" group-title="Spor" tvg-id="01",beIN Sports 1
   https://example.invalid/1
   #EXTINF:-1 group-title="Yerel",ATV
   https://example.invalid/atv
   #EXTINF:-1 group-title='Spor',beIN Sports 2
   https://example.invalid/2
   #EXTINF:-1,Show TV
   #EXTGRP:Yerel
   show.m3u8
   #EXTINF:-1 group-title="Spor",beIN Sports 3
   https://example.invalid/3
   #EXTINF:-1,Detay
   https://example.invalid/99
   """
   let c=try ListReader.parse(Data(fixture.replacingOccurrences(of:"\n",with:"\r\n").utf8),base:URL(string:"https://example.invalid/list.m3u"))
   precondition(c.names == ["Spor","Yerel","Genel"])
   precondition(c.session(for:c.channels[2]).map(\.name)==["beIN Sports 1","beIN Sports 2","beIN Sports 3"])
   precondition(c.session(for:c.channels[1]).map(\.name)==["ATV","Show TV"])
   precondition(c.session(for:c.channels[1],favorites:[c.channels[2].id]).count==1)
   precondition(c.channels[3].stream.absoluteString=="https://example.invalid/show.m3u8")
   precondition((try? ListReader.parse(Data("not a list".utf8)))==nil)
   let h=try ListReader.parse(Data("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=50\n1.m3u8".utf8),base:URL(string:"https://example.invalid/video"))
   precondition(h.channels.count==1 && h.channels.first!.stream.lastPathComponent=="video")
   let combined="""
   #EXTM3U
   #EXTINF:-1 group-title="Yerel",A
   https://example.invalid/live/42.m3u8
   #EXTINF:-1 group-title="Film",Yol
   https://example.invalid/movie/3.mkv
   #EXTINF:-1 group-title="Dizi",Kıyı S02E05
   https://example.invalid/series/7.mp4
   #EXTINF:-1 group-title="Dizi",Kıyı S01E01
   https://example.invalid/series/6.mp4
   """
   let rows=try ListReader.parse(Data(combined.utf8)).channels
   precondition(rows.count==3 && rows.map(\.kind)==[.live,.movie,.series])
   precondition(rows[2].name=="Kıyı" && rows[2].episodes?.map(\.season)==[1,2])
   var a=Account();a.mode="xtream";a.user="u+x";a.password="y/z";a.address="https://example.invalid/"
   let f=Provider.parse([["name":"Yol","stream_id":77,"category_id":1,"container_extension":"mkv"]],kind:.movie,groups:["1":"Film"],account:a,format:"auto")
   precondition(f.count==1 && f[0].group=="Film" && f[0].stream.absoluteString.contains("movie/u%2Bx/y%2Fz/77.mkv"))
   let eps=Provider.episodes(["episodes":["2":[["episode_num":"3","id":7]],"1":[["episode_num":1,"id":9]]]],for:rows[2],account:a)
   let direct=Provider.episodes(["episodes":["3":[["direct_source":"https://example.invalid/file.mkv","episode_num":1]]]],for:rows[2],account:a)
   precondition(direct.count==1 && direct.first?.stream.lastPathComponent=="file.mkv")
   precondition(eps.map(\.season)==[1,2] && eps[1].episode==3)
   print("PASS M3U titles, mixed episodes, Xtream categories, URL escaping, ordered seasons")
   print("PASS order, exact categories, favorites, HLS, relative streams, CRLF, malformed input")
 }
}
