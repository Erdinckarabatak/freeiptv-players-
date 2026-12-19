import Foundation

typealias Object=[String:Any]
extension Dictionary where Key==String,Value==Any {
    func str(_ keys:String...)->String {
        for k in keys {
            guard let x=self[k], !(x is NSNull) else {continue}
            let s=String(describing:x).trimmingCharacters(in:.whitespacesAndNewlines)
            if !s.isEmpty && s != "null" {return s}
        }
        return ""
    }
    func dict(_ k:String)->Object { self[k] as? Object ?? [:] }
    func image(_ keys:[String],relativeTo base:URL?=nil)->URL? {for k in keys {if let u=ListReader.artwork(str(k),relativeTo:base){return u}};return nil}
}
struct Account:Codable,Identifiable,Equatable,Sendable {
    var id=UUID()
    var name=""
    var mode="m3u"
    var address=""
    var user=""
    var password=""
    var mac=""
    var guide=""
    var expires=0.0
    var connections=0
    var synced=0.0
    var base:URL? {ListReader.http(address)}
    init(){}
    init(legacy:String?){
        address=legacy ?? "";name="FreeIPTV"
        guard let url=base, url.lastPathComponent=="get.php",var c=URLComponents(url:url,resolvingAgainstBaseURL:false) else {return}
        user=c.queryItems?.first(where:{$0.name=="username"})?.value ?? ""
        password=c.queryItems?.first(where:{$0.name=="password"})?.value ?? ""
        guard !user.isEmpty,!password.isEmpty else {return}
        c.query=nil;c.fragment=nil
        if let u=c.url {address=u.deletingLastPathComponent().absoluteString;mode="xtream"}
    }
    func endpoint(_ file:String,_ items:[URLQueryItem])throws->URL {
        guard var b=base else {throw CatalogError.invalid}
        if ["player_api.php","get.php","xmltv.php"].contains(b.lastPathComponent) {b=b.deletingLastPathComponent()}
        if !file.isEmpty {b.appendPathComponent(file)}
        guard var c=URLComponents(url:b,resolvingAgainstBaseURL:false) else {throw CatalogError.invalid}
        c.queryItems=items;c.percentEncodedQuery=c.percentEncodedQuery?.replacingOccurrences(of:"+",with:"%2B")
        guard let u=c.url else {throw CatalogError.invalid};return u
    }
    func api(_ action:String="",_ extra:[String:String]=[:],file:String="player_api.php")throws->URL {
        var q=[URLQueryItem(name:"username",value:user),URLQueryItem(name:"password",value:password)]
        if !action.isEmpty {q.append(.init(name:"action",value:action))}
        for (k,v) in extra {q.append(.init(name:k,value:v))}
        return try endpoint(file,q)
    }
    func media(_ kind:Kind,_ id:String,_ ext:String)throws->URL {
        guard !user.isEmpty,!password.isEmpty, !id.isEmpty,id.allSatisfy({$0.isNumber}),ext.allSatisfy({$0.isLetter || $0.isNumber}) else {throw CatalogError.invalid}
        var c=URLComponents(url:try endpoint("player_api.php",[]).deletingLastPathComponent(),resolvingAgainstBaseURL:false)!
        c.query=nil
        let parts=[kind.rawValue,user,password,id+"."+ext].map{$0.addingPercentEncoding(withAllowedCharacters:.alphanumerics.union(CharacterSet(charactersIn:"-._~"))) ?? ""}
        c.percentEncodedPath=(c.percentEncodedPath.hasSuffix("/") ? c.percentEncodedPath:c.percentEncodedPath+"/")+parts.joined(separator:"/")
        guard let u=c.url else {throw CatalogError.invalid};return u
    }
}
struct Loaded:Sendable {var account:Account;var rows:[Channel];var missing=[Kind]()}
enum Provider {
    static func get(_ url:URL,_ headers:[String:String]=[:],limit:Int=125_000_000)async throws->(Data,URL){
        guard ListReader.http(url.absoluteString) != nil else {throw CatalogError.invalid}
        var r=URLRequest(url:url,cachePolicy:.reloadIgnoringLocalCacheData,timeoutInterval:35)
        r.httpShouldHandleCookies=false
        for (key,value) in headers {r.setValue(value,forHTTPHeaderField:key)}
        let config=URLSessionConfiguration.ephemeral
        config.timeoutIntervalForResource=125
        let session=URLSession(configuration:config);defer{session.finishTasksAndInvalidate()}
        let (data,resp)=try await session.data(for:r)
        guard let h=resp as? HTTPURLResponse,200..<300 ~= h.statusCode, data.count<=limit,!data.isEmpty else {throw CatalogError.download}
        return (data,h.url ?? url)
    }
    static func fetch(_ url:URL,_ headers:[String:String]=[:])async throws->Any {
        let data=try await get(url,headers).0
        return try JSONSerialization.jsonObject(with:data)
    }
    static func load(_ input:Account,format:String)async throws->Loaded {
        guard let url=input.base else {throw CatalogError.invalid}
        var a=input;a.synced=Date().timeIntervalSince1970
        if a.mode=="stalker" {return try await portal(a)}
        if a.mode != "xtream" {
            let (data,source)=try await get(url)
            return try Loaded(account:a,rows:ListReader.parse(data,base:source).channels)
        }
        guard !a.user.isEmpty,!a.password.isEmpty else {throw CatalogError.invalid}
        var channels=[Channel](),missing=[Kind]()
        if let data=try? await fetch(a.api()) as? Object {
            let info=data.dict("user_info")
            if info.str("auth")=="0"{throw CatalogError.download}
            a.expires=Double(info.str("exp_date")) ?? 0;a.connections=Int(info.str("max_connections")) ?? 0
        }
        for kind in Kind.allCases {
            try Task.checkCancellation()
            let k=kind == .movie ? "vod":kind.rawValue
            let cat=(try? await fetch(a.api("get_"+k+"_categories")) as? [Object]) ?? []
            var groups=[String:String]()
            for g in cat {groups[g.str("category_id")]=g.str("category_name")}
            let action=kind == .series ? "get_series":"get_"+k+"_streams"
            guard let data=try? await fetch(a.api(action)) as? [Object] else {missing.append(kind);continue}
            channels += parse(data,kind:kind,groups:groups,account:a,format:format)
        }
        if channels.isEmpty {
            let (data,final)=try await get(a.api("",["type":"m3u_plus","output":format=="ts" ? "ts":"m3u8"],file:"get.php"))
            channels=try ListReader.parse(data,base:final).channels
            missing=Kind.allCases.filter{k in !channels.contains{$0.kind==k}}
        }
        guard !channels.isEmpty else {throw CatalogError.empty}
        var ids=Set<String>();return Loaded(account:a,rows:channels.filter{ids.insert($0.id).inserted},missing:missing)
    }
    static func parse(_ data:[Object],kind:Kind,groups:[String:String],account:Account,format:String)->[Channel] {
        data.compactMap { row in
            let id=row.str("stream_id","series_id","id"),name=row.str("name","title")
            guard !id.isEmpty,!name.isEmpty,!(name.hasPrefix("###") && name.hasSuffix("###")) else {return nil}
            let g=groups[row.str("category_id")] ?? row.str("category_name")
            let e=row.str("container_extension")
            let ext=kind == .live ? (format=="ts" ? "ts":"m3u8"):(e.isEmpty ? "mp4":e)
            guard let u=try? account.media(kind,id,ext) else {return nil}
            let fallback=kind == .live ? "Canlı TV":(kind == .movie ? "Filmler":"Diziler")
            var c=Channel(name,g.isEmpty ? fallback:g,u,logo:row.image(kind == .live ? ["stream_icon","logo"]:["cover","stream_icon","movie_image"],relativeTo:(try? account.endpoint("player_api.php",[]))),epgID:row.str("epg_channel_id"),kind:kind,remote:id)
            c.year=row.str("year","releaseDate","release_date");c.rating=row.str("rating","rating_5based")
            c.about=row.str("plot","description");c.date=Double(row.str("added","last_modified"))
            if let date=c.date,date>100000000000 {c.date=date/1000}
            c.archiveDays=Int(row.str("tv_archive_duration"))
            return c
        }
    }
    static func episodes(_ obj:Object,for parent:Channel,account:Account)->[Channel] {
        var result=[Channel]()
        func parseList(_ value:Any,season:Int) {
            if let array=value as? [Any] {for (idx,e) in array.enumerated(){parseList(e,season:season==0 ? idx+1:season)};return}
            guard let row=value as? Object else {return}
            let id=row.str("id","stream_id")
            let direct=ListReader.http(row.str("direct_source"))
            if id.isEmpty && direct==nil {
                for (key,v) in row {parseList(v,season:Int(key) ?? season)}
                return
            }
            let s=Int(row.str("season","season_number")) ?? max(1,season)
            let n=Int(row.str("episode_num","episode_number")) ?? (result.count+1)
            let ext=row.str("container_extension").isEmpty ? row.dict("info").str("container_extension"):row.str("container_extension")
            guard let url=direct ?? (try? account.media(.series,id,ext.isEmpty ? "mp4":ext)) else {return}
            var c=Channel(parent.name+" · S"+String(s)+" B"+String(n),parent.group,url,logo:row.dict("info").image(["movie_image"],relativeTo:(try? account.endpoint("player_api.php",[]))) ?? parent.logo,kind:.series,remote:id.isEmpty ? nil:id)
            c.season=s;c.episode=n;c.parentID=parent.id;c.title=row.str("title","name");c.about=row.dict("info").str("plot","description")
            result.append(c)
        }
        if let arr=obj["episodes"] as? [Object],arr.first?.str("id","stream_id").isEmpty==false {parseList(arr,season:1)}
        else if let data=obj["episodes"] {parseList(data,season:0)}
        var seen=Set<String>()
        return result.filter{seen.insert($0.id).inserted}.sorted{($0.season ?? 1,$0.episode ?? 1)<($1.season ?? 1,$1.episode ?? 1)}
    }
    static func detail(_ c:Channel,_ a:Account?)async throws->Channel {
        var parent=c
        if c.demo,c.isSeries {
            parent.episodes=(0..<6).map{ i in
                var ep=Channel(c.name+" · S"+String(i/3+1)+" B"+String(i%3+1),c.group,c.stream.appendingPathComponent(String(i)),kind:.series)
                ep.season=i/3+1;ep.episode=i%3+1;ep.parentID=c.id;return ep
            }
            return parent
        }
        guard let a,a.mode=="xtream",let id=c.remoteID else {return c}
        let url=try a.api(c.isSeries ? "get_series_info":"get_vod_info",[c.isSeries ? "series_id":"vod_id":id])
        guard let obj=try await fetch(url) as? Object else {throw CatalogError.download}
        let info=obj.dict("info")
        let about=[info.str("plot","description"),info.str("genre"),info.str("director"),info.str("cast","actors"),info.str("duration")].filter{!$0.isEmpty}.joined(separator:"\n")
        if !about.isEmpty {parent.about=about}
        if c.isSeries {parent.episodes=episodes(obj,for:c,account:a);if parent.episodes?.isEmpty != false {throw CatalogError.empty}}
        return parent
    }
    static func foldEpisodes(_ entries:[Channel])->[Channel] {
        let regex=try! NSRegularExpression(pattern:#"(?i)^(.+?)[ ._\-]+(?:s(?:eason)?\s*(\d+)\s*[ ._\-]*(?:e|b|episode)\s*(\d+)|(\d+)x(\d+))\b"#)
        var list=[Channel](),indices=[String:Int]()
        for var e in entries {
            guard e.kind == .series else {list.append(e);continue}
            let name=e.name as NSString
            let m=regex.firstMatch(in:e.name,range:NSRange(location:0,length:name.length))
            func part(_ n:Int)->String? {guard let r=m?.range(at:n),r.location != NSNotFound else {return nil};return name.substring(with:r)}
            let title=part(1) ?? e.name
            let key=e.group+"|"+title
            let index=indices[key] ?? list.count
            if index==list.count {
                var p=Channel(title,e.group,e.stream,logo:e.logo,kind:.series)
                p.episodes=[];list.append(p);indices[key]=index
            }
            e.parentID=list[index].id;e.season=Int(part(2) ?? part(4) ?? "1")
            e.episode=Int(part(3) ?? part(5) ?? "") ?? ((list[index].episodes?.count ?? 0)+1)
            list[index].episodes?.append(e)
        }
        for i in indices.values {list[i].episodes?.sort{($0.season ?? 0,$0.episode ?? 0)<($1.season ?? 0,$1.episode ?? 0)}}
        return list
    }
    static func portal(_ a:Account)async throws->Loaded {
        guard let base=a.base,a.mac.range(of:#"^([a-fA-F0-9]{2}:){5}[a-fA-F0-9]{2}$"#,options:.regularExpression) != nil else {throw CatalogError.invalid}
        func endpoint(_ type:String,_ action:String)throws->URL {
            try a.endpoint(base.pathExtension=="php" ? "":"portal.php",(type=="stb" ? [URLQueryItem(name:"token",value:"")]:[])+[URLQueryItem(name:"type",value:type),URLQueryItem(name:"action",value:action),URLQueryItem(name:"JsHttpRequest",value:"1-xml")])
        }
        var headers=["Cookie":"mac="+a.mac.uppercased().replacingOccurrences(of:":",with:"%3A")+"; stb_lang=en; timezone=UTC"]
        guard let data=try await fetch(endpoint("stb","handshake"),headers) as? Object else {throw CatalogError.download}
        let token=data.dict("js").str("token")
        guard !token.isEmpty else {throw CatalogError.download}
        headers["Authorization"]="Bearer "+token
        guard let result=try await fetch(endpoint("itv","get_all_channels"),headers) as? Object,let arr=result.dict("js")["data"] as? [Object] else {throw CatalogError.empty}
        var seen=Set<String>()
        let rows=arr.compactMap{r ->Channel? in
            let cmd=r.str("cmd").replacingOccurrences(of:"ffmpeg ",with:"").replacingOccurrences(of:"ffrt ",with:"")
            guard !cmd.isEmpty,let stream=ListReader.http(cmd,relativeTo:base), !r.str("name").isEmpty else{return nil}
            return Channel(r.str("name"),r.str("tv_genre_name").isEmpty ? "Stalker TV":r.str("tv_genre_name"),stream,logo:r.image(["logo"],relativeTo:(try? endpoint("itv","get_all_channels"))),epgID:r.str("xmltv_id"),kind:.live,remote:r.str("id"))
        }.filter{seen.insert($0.id).inserted}
        guard !rows.isEmpty else {throw CatalogError.empty}
        return Loaded(account:a,rows:rows)
    }
}
