import Foundation
#if canImport(FoundationXML)
import FoundationXML
#endif
struct Plan:Identifiable,Codable,Sendable {
    var id=UUID()
    var channel:Channel
    var title:String
    var start:Date
    var minutes:Int
    var record:Bool
    var viewer:UUID?
    var end:Date {start.addingTimeInterval(Double(minutes)*60)}
}
struct Program:Identifiable,Sendable {
    let id=UUID()
    let start:Date,end:Date,title:String,summary:String
    var current:Bool {start<=Date() && end>Date()}
}
final class XMLGuide:NSObject,XMLParserDelegate {
    var items=[String:[Program]]()
    var key="",field="",title="",summary=""
    var start:Date?,end:Date?
    let format=DateFormatter()
    override init(){super.init();format.locale=Locale(identifier:"en_US_POSIX");format.timeZone=TimeZone(secondsFromGMT:0);format.dateFormat="yyyyMMddHHmmss Z"}
    func parse(_ data:Data)throws->[String:[Program]] {
        let xml=XMLParser(data:data);xml.delegate=self;xml.shouldResolveExternalEntities=false
        guard xml.parse() else {throw CatalogError.download}
        return items.mapValues{$0.sorted{$0.start<$1.start}}
    }
    func date(_ input:String?)->Date? {
        guard let input else{return nil}
        let parts=input.split(separator:" ")
        guard let first=parts.first else{return nil}
        return format.date(from:String(first)+(first.count==12 ? "00":"")+" "+(parts.count>1 ? String(parts[1]):"+0000"))
    }
    func parser(_ parser:XMLParser,didStartElement e:String,namespaceURI:String?,qualifiedName:String?,attributes a:[String:String]=[:]){
        field=e
        if e=="programme"{key=a["channel"] ?? "";start=date(a["start"]);end=date(a["stop"]);title="";summary=""}
    }
    func parser(_ parser:XMLParser,foundCharacters s:String){if field=="title"{title+=s};if field=="desc"{summary+=s}}
    func parser(_ parser:XMLParser,foundCDATA data:Data){self.parser(parser,foundCharacters:String(decoding:data,as:UTF8.self))}
    func parser(_ parser:XMLParser,didEndElement e:String,namespaceURI:String?,qualifiedName:String?){
        field=""
        if e=="programme",!key.isEmpty,let x=start,let y=end,y>x,!title.isEmpty {items[key,default:[]].append(Program(start:x,end:y,title:title,summary:summary))}
    }
}
enum Guide {
    static func load(_ a:Account)async throws->[String:[Program]]{
        guard let u=ListReader.http(a.guide) else{return [:]}
        var data=try await Provider.get(u).0
        if data.starts(with:[31,139]) {data=try AndroidImport.gzip(data)}
        return try XMLGuide().parse(data)
    }
    static func listings(_ a:Account?,_ ch:Channel)async throws->[Program] {
        if ch.demo {
            let now=Date().addingTimeInterval(-900)
            return (0..<8).map{i in
                let start=now.addingTimeInterval(1800*Double(i))
                return Program(start:start,end:start.addingTimeInterval(1800),title:ch.name+" · "+String(i+1),summary:"")
            }
        }
        guard let a,a.mode=="xtream",let id=ch.remoteID else{return []}
        let data=try await Provider.fetch(a.api("get_short_epg",["stream_id":id,"limit":"12"])) as? Object
        func decode(_ s:String)->String {if let data=Data(base64Encoded:s),let text=String(data:data,encoding:.utf8){return text};return s}
        let fmt=DateFormatter();fmt.locale=Locale(identifier:"en_US_POSIX");fmt.dateFormat="yyyy-MM-dd HH:mm:ss"
        return (data?["epg_listings"] as? [Object] ?? []).compactMap{r in
            guard let x=Double(r.str("start_timestamp")).map(Date.init(timeIntervalSince1970:)) ?? fmt.date(from:r.str("start")),
                  let y=Double(r.str("stop_timestamp","end_timestamp")).map(Date.init(timeIntervalSince1970:)) ?? fmt.date(from:r.str("end","stop")),y>x else {return nil}
            return Program(start:x,end:y,title:decode(r.str("title")),summary:decode(r.str("description")))
        }
    }
}
