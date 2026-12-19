import Foundation
import CryptoKit

enum Kind:String,Codable,CaseIterable,Sendable {
    case live, movie, series
    static func infer(_ url: URL,_ group: String, _ name:String) -> Kind {
        let g=group.folding(options:[.caseInsensitive,.diacriticInsensitive],locale:Locale(identifier:"tr_TR")).lowercased().replacingOccurrences(of:"ı",with:"i")
        let path=url.path.lowercased()
        if path.contains("/series/") || ["dizi","series","shows","sezon"].contains(where:g.contains) || name.range(of:#"(?i)\bS\d{1,3}\s*[EB]\d{1,4}\b"#,options:.regularExpression) != nil {return .series}
        if path.contains("/live/"){return .live}
        if path.contains("/movie/") || ["mkv","mp4","avi","mov","m4v"].contains(url.pathExtension.lowercased()) || ["film","movie","vod","sinema"].contains(where:g.contains) {return .movie}
        return .live
    }
}
struct Channel: Identifiable, Codable, Equatable, Sendable {
    private(set) var id: String
    let name: String
    let group: String
    let stream: URL
    var logo: URL?
    var type:Kind?
    var epg:String?
    var remoteID:String?
    var about:String?
    var archiveDays:Int?
    // Retain platform fields that differ from our playback identifiers.
    var sourceStreamID:String?
    var archiveAvailable:Bool?
    var year:String?
    var rating:String?
    var date:Double?
    var season:Int?
    var episode:Int?
    var title:String?
    var parentID:String?
    var episodes:[Channel]?
    var kind:Kind {type ?? Kind.infer(stream,group,name)}
    var lockKey:String {kind.rawValue+"|"+group}
    var isSeries:Bool {kind == .series && season == nil}
    var isSports:Bool {kind == .live && (group+" "+name).range(of:#"(?i)spor|sports?|bein|eurosport|exxen spor|espn|dazn|futbol|football|soccer|tennis|basketbol|basketball|motorsport|nba|nfl|nhl|ufc|formula 1|f1\b|laliga|premier league"#,options:.regularExpression) != nil}
    var demo: Bool { stream.scheme == "demo" }
    // Same lower-case ID as before, without formatting 16 separate strings for each row.
    private static let digits=Array("0123456789abcdef".utf8)
    private static func identity(_ value:String)->String {
        let hash=SHA256.hash(data:Data(value.utf8))
        var bytes=[UInt8]();bytes.reserveCapacity(32)
        for byte in hash.prefix(16) {
            bytes.append(digits[Int(byte >> 4)]);bytes.append(digits[Int(byte & 15)])
        }
        return String(decoding:bytes,as:UTF8.self)
    }
    // Keep existing favourite keys stable, but distinguish streams whose last path components coincide.
    mutating func disambiguateIdentity() {
        id=Self.identity(id+"\u{1f}"+kind.rawValue+"\u{1f}"+stream.absoluteString)
    }
    mutating func reserveIdentity(in keys: inout Set<String>) -> Bool {
        if keys.insert(id).inserted {return true}
        disambiguateIdentity()
        return keys.insert(id).inserted
    }
    init(_ name: String, _ group: String, _ stream: URL, logo: URL? = nil, epgID: String = "",kind:Kind?=nil,remote:String?=nil) {
        self.name = name
        self.group = group
        self.stream = stream
        self.logo = logo
        type=kind ?? Kind.infer(stream,group,name)
        self.epg=epgID
        remoteID=remote
        let path = remote.map{(kind?.rawValue ?? "")+$0} ?? stream.lastPathComponent
        let key = [group, name, epgID, stream.host ?? "", path].joined(separator:"\u{1f}")
        id = Self.identity(key)
    }
}
enum CatalogError: LocalizedError {
    case invalid, empty, tooLarge, download, backup, storage
    var errorDescription: String? {
        switch self {
        case .invalid: return "Adres http:// veya https:// ile başlamalı."
        case .empty: return "Bu listede oynatılabilir bir kanal bulunamadı."
        case .tooLarge: return "Liste çok büyük. Sağlayıcından yalnızca canlı TV listesini iste."
        case .download: return "Liste alınamadı. Adresi ve internet bağlantısını kontrol et."
        case .backup: return "Yedek okunamadı. Mevcut listen değişmedi."
        case .storage: return "Liste kaydedilemedi. Cihazındaki boş alanı kontrol et."
        }
    }
}
struct Catalog: Sendable {
    let channels: [Channel]
    let names: [String]
    // This optional lookup is not needed on the browse or restore paths.
    var index:[String:Channel] {
        Dictionary(channels.lazy.map{($0.id,$0)},uniquingKeysWith:{first,_ in first})
    }
    // Keep positions instead of duplicating a potentially 300,000-row channel array.
    private let positions:[String:[Int]]
    func entries(in group:String)->[Channel]? {
        positions[group]?.map{channels[$0]}
    }
    init(_ entries:[Channel]) {
        channels=entries
        var names=[String](),groups=[String:[Int]]()
        for (i,channel) in entries.enumerated() {
            if groups[channel.group]==nil {names.append(channel.group)}
            groups[channel.group,default:[]].append(i)
        }
        self.names=names
        self.positions=groups
    }
    // Freeze the category at playback entry. Searching and changing focus never retune.
    func session(for selected: Channel, favorites: Set<String>? = nil) -> [Channel] {
        let peers = (entries(in:selected.group) ?? [selected]).filter{$0.kind==selected.kind}
        guard let favorites else { return peers }
        return peers.filter { favorites.contains($0.id) || $0.id == selected.id }
    }
    static let preview: Catalog = {
        let samples = [("Spor",["Arena Spor","Arena Spor 2","Kort TV","Gol 24","Rota Spor","Potada","Yarış TV","File Spor"]),
                       ("Yerel",["Kent TV","Sahil TV","Meydan","Şehir 24","Ada TV","Anadolu","Bölge TV"]),
                       ("Haber",["Gündem","Ajans 24","Bugün","Bülten"])]
        var channels=samples.enumerated().flatMap { i,section in
            section.1.enumerated().map { n,name in
                Channel(name,section.0,URL(string:"demo://sample/\(i)-\(n)")!)
            }
        }
        for (i,name) in ["Gökyüzünün Rengi","Son Vapur","Rüzgârın Peşinde","Kuzey Işığı","Yol Ayrımı","Ada"].enumerated() {
            var ch=Channel(name,i%2==0 ? "Macera":"Dram",URL(string:"demo://sample/movie/\(i)")!,kind:.movie)
            ch.year="2026";ch.about="Örnek film · Demonstration";channels.append(ch)
        }
        for (i,name) in ["Kıyı","Yolcular","Gündönümü"].enumerated() {
            var ch=Channel(name,"Yerli Diziler",URL(string:"demo://sample/series/\(i)")!,kind:.series)
            ch.year="2026";ch.about="Örnek dizi · Demonstration";channels.append(ch)
        }
        return Catalog(channels)
    }()
}
enum ListReader {
    static func http(_ raw: String, relativeTo base: URL? = nil) -> URL? {
        guard let u=URL(string:raw.trimmingCharacters(in:.whitespacesAndNewlines),relativeTo:base)?.absoluteURL,
              ["http","https"].contains(u.scheme?.lowercased() ?? ""), u.host?.isEmpty == false else { return nil }
        return u
    }
    static func artwork(_ raw:String,relativeTo base:URL?=nil)->URL? {
        let value=raw.trimmingCharacters(in:.whitespacesAndNewlines)
        guard !value.isEmpty,!["null","undefined","none"].contains(value.lowercased()),!value.hasPrefix("#"),!value.hasPrefix("?") else{return nil}
        return http(value,relativeTo:base)
    }
    // Network stream URLs only. Playlists, artwork, guides and provider endpoints still require HTTP(S).
    static func stream(_ raw:String, relativeTo base:URL?=nil)->URL? {
        guard let u=URL(string:raw.trimmingCharacters(in:.whitespacesAndNewlines),relativeTo:base)?.absoluteURL,
              ["http","https","rtmp","rtsp"].contains(u.scheme?.lowercased() ?? ""), u.host?.isEmpty == false else{return nil}
        return u
    }
    static func parse(_ data: Data, base: URL? = nil) throws -> Catalog {
        guard data.count <= 64*1024*1024 else {throw CatalogError.tooLarge}
        guard let text=String(data:data,encoding:.utf8) ?? String(data:data,encoding:.isoLatin1) else {throw CatalogError.empty}
        if let base, text.contains("#EXT-X-STREAM-INF") || text.contains("#EXT-X-TARGETDURATION") {
            return Catalog([Channel("Canlı Yayın","Genel",base)])
        }
        let pattern = try NSRegularExpression(pattern:#"([a-zA-Z0-9_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^,\s]+))"#)
        var items: [Channel]=[], seen=Set<String>(), sources=Set<String>()
        var name="", group="", fallback="", epgID="", logo: URL?
        for slice in text.split(whereSeparator: { $0.isNewline }) {
            let line = String(slice).trimmingCharacters(in:.whitespaces.union(.init(charactersIn:"\u{feff}")))
            if line.isEmpty {continue}
            if line.hasPrefix("#EXTINF:") {
                var attrs=[String:String]()
                var quote: Character?
                var comma: String.Index?
                for idx in line.indices {
                    let c=line[idx]
                    if c == "\"" || c == "'" {
                        if quote == c {quote=nil}
                        else if quote == nil && idx != line.startIndex && line[line.index(before:idx)] == "=" {quote=c}
                    } else if c == "," && quote == nil { comma=idx;break }
                }
                let head = comma.map {String(line[..<$0])} ?? line
                for m in pattern.matches(in:head,range:NSRange(head.startIndex...,in:head)) {
                    guard let key=Range(m.range(at:1),in:head) else {continue}
                    for i in 2...4 {
                        if let range=Range(m.range(at:i),in:head) {
                            attrs[head[key].lowercased()]=String(head[range]).trimmingCharacters(in:.whitespaces)
                            break
                        }
                    }
                }
                name=comma.map {String(line[line.index(after:$0)...]).trimmingCharacters(in:.whitespaces)} ?? ""
                if name.isEmpty {name=attrs["tvg-name"] ?? ""}
                group=attrs["group-title"] ?? ""
                epgID=attrs["tvg-id"] ?? ""
                logo=attrs["tvg-logo"].flatMap {artwork($0,relativeTo:base)}
            } else if line.hasPrefix("#EXTGRP:") {
                fallback=String(line.dropFirst(8)).trimmingCharacters(in:.whitespaces)
            } else if !line.hasPrefix("#") {
                defer {name="";group="";fallback="";logo=nil;epgID=""}
                let address=String(line.prefix(while:{$0 != "|"}))
                guard address.contains("://") || (!name.isEmpty && !address.contains(" ")),
                      let url=stream(address,relativeTo:base) else {continue}
                var item=Channel(name.isEmpty ? "Kanal \(items.count+1)" : name,
                    !group.isEmpty ? group : (fallback.isEmpty ? "Genel" : fallback),url,logo:logo,epgID:epgID)
                if sources.insert(item.id+"|"+item.stream.absoluteString).inserted, item.reserveIdentity(in:&seen) {items.append(item)}
                if items.count>350000 {throw CatalogError.tooLarge}
            }
        }
        guard !items.isEmpty else {throw CatalogError.empty}
        return Catalog(Provider.foldEpisodes(items))
    }
}

extension Channel {
    var favoriteOrderKey:String {kind.rawValue+"|"+stationKey}
    var stationKey:String {"station:"+Data(SHA256.hash(data:Data(stream.absoluteString.utf8))).base64EncodedString()}
}



// Auto-advance only within this series, in forward season/episode order.
func nextSeriesIndex(_ list:[Channel],current:Int)->Int? {
    guard list.indices.contains(current),list[current].kind == .series,
          let parent=list[current].parentID,let season=list[current].season,let episode=list[current].episode else{return nil}
    let next=current+1
    guard list.indices.contains(next),list[next].kind == .series,list[next].parentID==parent,
          list[next].stream != list[current].stream,let ns=list[next].season,let ne=list[next].episode,
          (ns,ne)>(season,episode) else{return nil}
    return next
}
