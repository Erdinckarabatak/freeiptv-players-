import Foundation
import CryptoKit
import zlib

enum AndroidImport {
    static let encrypted=Data("FreeIPTV-Android-1\n".utf8),plain=Data("FreeIPTV-Android-2\n".utf8)
    static func unpack(_ data:Data,password:String)throws->Data {
        if data.starts(with:plain){return Data(data.dropFirst(plain.count))}
        let offset=encrypted.count
        guard !password.isEmpty,data.starts(with:encrypted),data.count>offset+72 else {throw CatalogError.backup}
        let master=try Secret.derive(password,salt:Data(data[offset..<offset+16]),iterations:210000,sha1:true)
        let raw=data.dropFirst(offset+16),start=offset+16
        guard raw.first==40 else {throw CatalogError.backup}
        let k=HKDF<SHA256>.deriveKey(inputKeyMaterial:master,salt:raw[(start+1)..<(start+33)],info:encrypted,outputByteCount:32)
        var bytes=Data(capacity:raw.count),cursor=start+40,seq:UInt32=0
        while cursor<raw.endIndex {
            try Task.checkCancellation()
            let end=min(raw.endIndex,start+Int(seq+1)*65536)
            guard end>=cursor+16 else {throw CatalogError.backup}
            var nonce=Data(raw[(start+33)..<(start+40)]);var be=seq.bigEndian
            withUnsafeBytes(of:&be){nonce.append(contentsOf:$0)}
            nonce.append(end==raw.endIndex ? 1:0)
            let box=try AES.GCM.SealedBox(nonce:AES.GCM.Nonce(data:nonce),ciphertext:raw[cursor..<end-16],tag:raw[end-16..<end])
            bytes.append(try AES.GCM.open(box,using:k));seq+=1;cursor=end
        }
        return bytes
    }
    // Process the gzip stream in bounded chunks. In particular, avoid retaining
    // the expanded Android tables while building the in-memory channel catalog.
    private static func withInflatedChunks<T>(_ data:Data,_ consume:(_ next:()throws->Data?)throws->T)throws->T {
        var z=z_stream()
        guard data.count<500_000_000,inflateInit2_(&z,31,ZLIB_VERSION,Int32(MemoryLayout<z_stream>.size))==Z_OK else {throw CatalogError.backup}
        defer{inflateEnd(&z)}
        return try data.withUnsafeBytes{ ptr in
            z.next_in=UnsafeMutablePointer(mutating:ptr.bindMemory(to:UInt8.self).baseAddress);z.avail_in=uInt(data.count)
            var finished=false,buffer=[UInt8](repeating:0,count:65536)
            func nextChunk()throws->Data? {
                while !finished {
                    try Task.checkCancellation()
                    let result=buffer.withUnsafeMutableBytes{bytes ->Int32 in
                        z.next_out=bytes.bindMemory(to:UInt8.self).baseAddress;z.avail_out=65536
                        return inflate(&z,Z_NO_FLUSH)
                    }
                    guard result==Z_OK || result==Z_STREAM_END else{throw CatalogError.backup}
                    guard z.total_out<=420_000_000 else{throw CatalogError.tooLarge}
                    if result==Z_STREAM_END {guard z.avail_in==0 else{throw CatalogError.backup};finished=true}
                    let count=65536-Int(z.avail_out)
                    if count>0{return Data(buffer.prefix(count))}
                }
                return nil
            }
            return try consume(nextChunk)
        }
    }
    static func gzip(_ data:Data)throws->Data {
        try withInflatedChunks(data){next in
            var output=Data()
            while let chunk=try next(){output.append(chunk)}
            return output
        }
    }
    static func restore(_ data:Data,password:String,progress:(@Sendable (Int)->Void)?=nil)throws->LibraryBackup {
        let bytes=try unpack(data,password:password)
        return try withInflatedChunks(bytes){read in
            var chunk=Data(),offset=0
            func next()throws->Data {
                var line=Data()
                while true {
                    if offset==chunk.endIndex {
                        guard let block=try read() else {
                            if !line.isEmpty{return line}
                            throw CatalogError.backup
                        }
                        chunk=block;offset=chunk.startIndex
                    }
                    if let end=chunk[offset...].firstIndex(of:10) {
                        defer{offset=end+1}
                        if line.isEmpty{return Data(chunk[offset..<end])}
                        line.append(chunk[offset..<end]);return line
                    }
                    line.append(chunk[offset...]);offset=chunk.endIndex
                }
            }
            let library=try parse(next,progress:progress)
            // Also require a complete, verified gzip trailer and reject trailing input.
            guard offset==chunk.endIndex,try read()==nil else{throw CatalogError.backup}
            return library
        }
    }
    private static func parse(_ next:()throws->Data,progress:(@Sendable (Int)->Void)?)throws->LibraryBackup {
        guard let p=try JSONSerialization.jsonObject(with:next()) as? Object else {throw CatalogError.backup}
        func table(_ required:Set<String>,_ consume:(Object)throws->Void)throws {
            guard let keys=try JSONSerialization.jsonObject(with:next()) as? [String], Set(keys).count==keys.count,required.isSubset(of:Set(keys)) else {throw CatalogError.backup}
            while true {
                let line=try next()
                if line==Data("END".utf8){return}
                // A busy provider can supply hundreds of thousands of JSON arrays.
                // Release temporary Foundation objects at the row boundary.
                try autoreleasepool {
                    guard let values=try JSONSerialization.jsonObject(with:line) as? [Any],values.count==keys.count else{throw CatalogError.backup}
                    try consume(Dictionary(uniqueKeysWithValues:zip(keys,values)))
                }
            }
        }
        func config(_ key:String)throws->Object {
            let s=p.str(key)
            if s.isEmpty{return [:]}
            guard let result=try JSONSerialization.jsonObject(with:Data(s.utf8)) as? Object else {throw CatalogError.backup}
            return result
        }
        var state=DirectoryState(),map=[String:Account](),rows=[String:[Channel]]()
        var byId=[String:(String,Int)](),active:UUID?,stars=Set<String>()
        var firstRows=[String:[String:Int]](),rowCount=0
        state.androidGroupPin=(p["pin_hash"] as? String).flatMap{$0.isEmpty ? nil:$0}
        try table(["id","name","url","type"]){r in
            var a=Account();a.name=r.str("name");a.address=r.str("url")
            if !a.address.isEmpty && !a.address.contains("://"){a.address="http://"+a.address}
            a.mode=["XTREAM":"xtream","STALKER_MAC":"stalker","M3U":"m3u"][r.str("type")] ?? ""
            a.user=r["username"] as? String ?? "";a.password=r["password"] as? String ?? "";a.mac=r.str("macAddress");a.guide=r.str("xmltvUrl")
            a.synced=(Double(r.str("lastSyncMs")) ?? 0)/1000
            a.expires=(Double(r.str("expiryDateMs")) ?? 0)/1000;a.connections=Int(r.str("maxConnections")) ?? 0
            if r.str("isActive")=="1"{active=a.id}
            let key=r.str("id")
            guard !key.isEmpty,map[key]==nil,state.accounts.count<100 else{throw CatalogError.backup}
            map[key]=a;state.accounts.append(a)
            rows[a.id.uuidString]=[]
        }
        let originalIDs=Set(state.accounts.map(\.id))
        var listKeys=map.mapValues{$0.id.uuidString}
        var recovered=0
        try table(["id","playlistId","name","streamUrl","kind","groupName"]){r in
            rowCount+=1
            if rowCount % 2000 == 0 {progress?(rowCount)}
            let list=r.str("playlistId")
            guard !list.isEmpty,let k=Kind(rawValue:r.str("kind").lowercased()) else {throw CatalogError.backup}
            // Old Android backups can retain a channel table after a provider
            // row has disappeared. Keep each such list local, without guessing
            // credentials, changing the active account or contacting its server.
            if map[list] == nil {
                guard !state.accounts.isEmpty,state.accounts.count<100,
                      ListReader.stream(r.str("streamUrl")) != nil else{throw CatalogError.backup}
                recovered+=1
                var saved=Account()
                saved.name=(p.str("app_lang")=="EN" ? "Recovered playlist ":"Kurtarılan liste ")+String(recovered)
                state.accounts.append(saved)
                map[list]=saved
                listKeys[list]=saved.id.uuidString
                rows[saved.id.uuidString]=[]
            }
            guard let a=map[list],let key=listKeys[list] else {throw CatalogError.backup}
            let id=r.str("streamId"), ext=k == .live ? "m3u8":"mp4"
            let source=r.str("streamUrl")
            guard let u=ListReader.stream(source) ?? (source.isEmpty && a.mode=="xtream" ? try? a.media(k,id,ext):nil) else {throw CatalogError.backup}
            let name=r.str("name"), remote=a.mode=="m3u" || id.isEmpty ? nil:id
            var c=Channel(name.isEmpty ? "Kanal "+r.str("id"):name,r.str("groupName").isEmpty ? "Genel":r.str("groupName"),u,logo:r.image(["logoUrl"]),epgID:r.str("epgId"),kind:k,remote:remote)
            if a.mode=="m3u",!id.isEmpty {c.sourceStreamID=id}
            if r["hasArchive"] != nil {c.archiveAvailable=r.str("hasArchive")=="1"}
            c.archiveDays=Int(r.str("archiveDays"));c.year=r.str("year");c.rating=r.str("rating");c.date=(Double(r.str("catalogTimeMs")) ?? 0)/1000
            let channelId=r.str("id")
            guard !channelId.isEmpty, byId[channelId]==nil else{throw CatalogError.backup}
            // Resolve stream aliases through the existing index. A full scan per
            // repeated alias becomes quadratic on grouped provider catalogs.
            if let first=firstRows[key]?[c.id],rows[key]?[first].stream != c.stream {
                c.disambiguateIdentity()
            }
            let index:Int
            if let existing=firstRows[key]?[c.id] {
                guard rows[key]?[existing].stream==c.stream else{throw CatalogError.backup}
                index=existing
            } else {
                index=rows[key]?.count ?? 0
                guard index<350000 else{throw CatalogError.tooLarge}
                firstRows[key,default:[:]][c.id]=index
                rows[key,default:[]].append(c)
            }
            byId[channelId]=(list,index)
            if r.str("isFavorite")=="1",let item=rows[key]?[index] {stars.insert(key+"|"+item.id)}
        }
        firstRows.removeAll()
        progress?(rowCount)
        // Keep only small integer references for history until the last table has been read.
        var pending=[Object]()
        try table(["channelId","streamUrl","positionMs","durationMs"]){r in pending.append(r)}
        guard try next()==Data("DONE".utf8) else {throw CatalogError.backup}
        var watched=[String:(Account,Channel)]()
        let wantedURLs=Set(pending.compactMap{ListReader.stream($0.str("streamUrl"))?.absoluteString})
        for entry in pending {
            let id=entry.str("channelId")
            if let (list,index)=byId[id],let a=map[list],let c=rows[a.id.uuidString]?[index] {watched[id]=(a,c)}
        }
        byId.removeAll()
        // Rebuild IDs can change. Keep only URL hits required by history, and
        // prefer an actual playlist over a duplicate in a recovered local copy.
        typealias Source=(Account,Channel)
        var streams=[String:Source](),differentLists=Set<String>(),differentGroups=Set<String>()
        var exact=[String:Source](),ambiguous=Set<String>()
        func signature(_ url:String,_ kind:Kind,_ group:String,_ title:String)->String {
            [url,kind.rawValue,group,title].joined(separator:"\u{1f}")
        }
        let seriesNames=Set(pending.filter{$0.str("kind")=="SERIES"}.compactMap{$0.str("name").components(separatedBy:" · S").first})
        var seriesParents=[String:Channel](),duplicateParents=Set<String>()
        if !wantedURLs.isEmpty {
            for account in state.accounts {
                let real=originalIDs.contains(account.id)
                for channel in rows[account.id.uuidString] ?? [] {
                    if real,account.mode=="xtream",channel.kind == .series,seriesNames.contains(channel.name) {
                        let key=signature(account.id.uuidString,.series,channel.group,channel.name)
                        if seriesParents[key] != nil{duplicateParents.insert(key)}
                        seriesParents[key]=channel
                    }
                    let address=channel.stream.absoluteString
                    guard wantedURLs.contains(address) else{continue}
                    if real {
                        let key=signature(address,channel.kind,channel.group,channel.name)
                        if let other=exact[key],other.0.id != account.id {ambiguous.insert(key)}
                        else{exact[key]=(account,channel)}
                    }
                    if let previous=streams[address] {
                        let priorReal=originalIDs.contains(previous.0.id)
                        if real==priorReal {
                            if previous.0.id != account.id {differentLists.insert(address)}
                            if previous.1.group != channel.group || previous.1.kind != channel.kind {differentGroups.insert(address)}
                            continue
                        }
                        if priorReal {continue}
                    }
                    streams[address]=(account,channel)
                    differentLists.remove(address);differentGroups.remove(address)
                }
            }
        }
        // Episodes have their own URL, whereas the channel table holds the
        // series. Only accept an exact URL generated by one stored subscription.
        func fromSubscription(_ row:Object,_ url:URL,_ kind:Kind)->Source? {
            let ext=url.pathExtension
            let id=url.deletingPathExtension().lastPathComponent
            guard !ext.isEmpty,!id.isEmpty,id.allSatisfy({$0.isNumber}) else{return nil}
            let candidates=state.accounts.filter{a in
                guard a.mode=="xtream",let check=try? a.media(kind,id,ext) else{return false}
                return check.absoluteString==url.absoluteString
            }
            let title=row.str("name"),group=row.str("groupName")
            guard candidates.count==1,let account=candidates.first,!title.isEmpty,!group.isEmpty else{return nil}
            if kind == .series,let name=title.components(separatedBy:" · S").first {
                // Parent IDs from Android are valid only after the episode URL was
                // verified against this exact subscription. Avoid cross-list matches.
                if let direct=watched[row.str("channelId")],direct.0.id==account.id,direct.1.kind == .series,direct.1.name==name {
                    return direct
                }
                let key=signature(account.id.uuidString,kind,group,name)
                if !duplicateParents.contains(key),let parent=seriesParents[key]{return (account,parent)}
            }
            // A previously watched movie may have left the catalog. Preserve the
            // history row for its verified owner only, without creating a playlist entry.
            return (account,Channel(title,group,url,logo:row.image(["logoUrl"]),kind:kind))
        }
        func source(_ row:Object,_ url:URL)->Source? {
            let address=url.absoluteString
            let kind=Kind(rawValue:row.str("kind").lowercased())
            if let direct=watched[row.str("channelId")],direct.1.stream.absoluteString==address,
               (kind==nil || direct.1.kind==kind),originalIDs.contains(direct.0.id) {return direct}
            if let kind {
                let key=signature(address,kind,row.str("groupName"),row.str("name"))
                if !ambiguous.contains(key),let hit=exact[key]{return hit}
            }
            if !differentLists.contains(address),!differentGroups.contains(address),let unique=streams[address],
               (kind==nil || unique.1.kind==kind) {return unique}
            guard let kind else{return nil}
            return fromSubscription(row,url,kind)
        }
        // Resolve watched M3U episodes once, without scanning all channels for each history item.
        var episodeMatches=[String:Channel]()
        for a in state.accounts where a.mode=="m3u" {
            let key=a.id.uuidString
            guard rows[key]?.contains(where:{$0.kind == .series})==true else{continue}
            let items=Provider.foldEpisodes(rows[key] ?? [])
            for item in items {
                for episode in item.episodes ?? [] {
                    if stars.contains(key+"|"+episode.id){stars.insert(key+"|"+item.id)}
                    if !wantedURLs.isEmpty,wantedURLs.contains(episode.stream.absoluteString) {
                        let k=key+"|"+episode.stream.absoluteString
                        if episodeMatches[k]==nil {episodeMatches[k]=episode}
                    }
                }
            }
            rows[key]=items
        }
        var settings=OptionsState()
        func pref(_ key:String,_ values:[String],_ fallback:Int=0)->Int {values.firstIndex(of:p.str(key)) ?? fallback}
        settings.english=p.str("app_lang")=="EN";settings.format=p.str("live_format").isEmpty ? "auto":p.str("live_format")
        settings.history=p["history_on"] as? Bool ?? true;settings.expire=p["expire_history"] as? Bool ?? false
        settings.autoplay=p["auto_next"] as? Bool ?? true;settings.quiet=p["quiet_preview"] as? Bool ?? false
        settings.autoRefresh=p["auto_refresh"] as? Bool ?? true;settings.refreshHours=p.str("refresh_hours")=="24" ? 24:6
        settings.afr=p["afr_enabled"] as? Bool ?? true;settings.subBG=p["sub_bg"] as? Bool ?? true
        settings.speed=Double(p.str("vod_speed")) ?? 1;settings.yellow=p.str("sub_color")=="YELLOW"
        settings.background=pref("bg_mode",["OFF","AUDIO_ONLY","PIP_ONLY","AUDIO_AND_PIP"],3)
        settings.aspect=pref("aspect_mode",["FIT","FILL","ZOOM","RATIO_4_3"])
        settings.subSize=pref("sub_size",["SMALL","MEDIUM","LARGE","XLARGE"],1)
        settings.sort=pref("sort_mode",["DEFAULT","NAME_ASC","NAME_DESC","NEWEST"])
        settings.buffer=pref("buffer",["normal","large","xl"]);settings.poster=pref("poster_style",["grid","large","list"])
        settings.decoder=p.str("decoder").isEmpty ? ((p["sw_decoder"] as? Bool)==true ? "software":"auto"):p.str("decoder")
        func keys(_ entries:[String])->Set<String> {Set(entries.map{x in
            guard let i=x.firstIndex(of:":"),let kind=Kind(rawValue:x[..<i].lowercased()) else{return x}
            return kind.rawValue+"|"+String(x[x.index(after:i)...])
        })}
        let pins=try config("profile_pins"),owners=try config("profile_owners"),extras=try config("sync_profiles")
        let folderData=(try? config("favorite_folders")) ?? [:]
        let orderData=(try? config("favorite_orders")) ?? [:]
        var names=(p["saved_profiles"] as? [String] ?? []).filter{!$0.isEmpty && $0 != "Profil Ekle"}
        let requested=p.str("active_profile")
        let fallback=settings.english ? "Guest":"Misafir"
        let label=requested.isEmpty || requested=="Profil Ekle" ? (names.first ?? fallback):requested
        if !names.contains(label){names.append(label)}
        guard names.count<=100,Set(names).count==names.count else{throw CatalogError.backup}
        let hidden=keys(p["hidden_groups"] as? [String] ?? []),locked=keys(p["locked_groups"] as? [String] ?? [])
        state.viewers=names.map{ name in
            var v=Viewer(name:name);v.list=active ?? state.accounts.first?.id;v.prefs=settings
            v.favorites=stars;v.hidden=hidden;v.locked=locked
            v.historyOwner=owners[name] as? String
            if let order=orderData[v.historyOwner ?? name] as? [String] {
                var unique=Set<String>()
                v.favoriteOrder=Array(order.prefix(350000)).filter{($0.hasPrefix("live|station:") || $0.hasPrefix("movie|station:") || $0.hasPrefix("series|station:")) && $0.count<80 && unique.insert($0).inserted}
            }
            if let stored=folderData[v.historyOwner ?? name] as? [String:[String]] {
                v.favoriteFolders=stored.mapValues{Set($0.filter{$0.hasPrefix("station:")})}
            }
            v.kids=name==label && (p["is_kids_profile"] as? Bool)==true
            if let ext=extras[name] as? Object{
                let own=label==name
                if (!own || active==nil),let id=map[ext.str("list")]?.id{v.list=id}
                if !own{
                    if let k=ext["kids"] as? Bool{v.kids=k}
                    if let h=ext["hidden"] as? [String]{v.hidden=keys(h)}
                    if let l=ext["locked"] as? [String]{v.locked=keys(l)}
                    if let fav=ext["stars"] as? [String]{v.favorites=Set(fav.compactMap{s in
                        guard let i=s.firstIndex(of:"|"),let a=map[String(s[..<i])] else{return nil}
                        return a.id.uuidString+s[i...]
                    })}
                }
                if !ext.str("group").isEmpty {v.group=ext.str("group")}
                if let source=ext["options"] as? Object,let pref=try? JSONDecoder().decode(OptionsState.self,from:JSONSerialization.data(withJSONObject:source)){
                    if own {v.prefs.quality=pref.quality;v.prefs.autoHide=pref.autoHide;v.prefs.announcements=pref.announcements;v.prefs.autoUpdate=pref.autoUpdate}
                    else{v.prefs=pref}
                }
            }
            v.pin=(pins[name] as? String) ?? state.androidGroupPin
            return v
        }
        state.active=names.firstIndex(of:label) ?? 0
        for r in pending {
            // Match a single exact Android history owner, including after a rename.
            // A missing profile must never fall through to the active viewer.
            let n:Int
            if let owner=r["profile"] as? String,!owner.isEmpty {
                let matches=state.viewers.indices.filter{(state.viewers[$0].historyOwner ?? state.viewers[$0].name)==owner}
                guard matches.count==1,let index=matches.first else{continue}
                n=index
            }else if r["profile"]==nil,state.viewers.count==1 {n=0}
            else {continue}
            guard let url=ListReader.stream(r.str("streamUrl")),let (a,ch)=source(r,url) else{continue}
            var item=ch
            if ch.kind == .series {
                let title=r.str("name")
                item=Channel(title.isEmpty ? ch.name:title,ch.group,url,logo:ch.logo,kind:.series)
                if ch.stream != url {item.parentID=ch.id}
                // Both mobile platforms write the episode label as " · S2 B3".
                // Recover the exact season/episode instead of assigning season 1.
                // 0 represents unknown metadata, not an invented season.
                item.season=0
                if let range=title.range(of:#"(?i) · S[0-9]+\s*[BE][0-9]+$"#,options:.regularExpression) {
                    let suffix=String(title[range])
                    let values=suffix.split(whereSeparator:{!$0.isNumber}).compactMap{Int($0)}
                    if values.count==2,values[0]>0,values[1]>0 {item.season=values[0];item.episode=values[1]}
                }
                if a.mode=="m3u",let matched=episodeMatches[a.id.uuidString+"|"+url.absoluteString] {item=matched}
            }
            let seen=Seen(channel:item,position:(Double(r.str("positionMs")) ?? 0)/1000,duration:(Double(r.str("durationMs")) ?? 0)/1000,date:Date(timeIntervalSince1970:(Double(r.str("watchedAtMs")) ?? 0)/1000))
            let key=a.id.uuidString+"|"+item.id
            if let prior=state.viewers[n].recent[key],prior.date>=seen.date{continue}
            state.viewers[n].recent[key]=seen
        }
        return LibraryBackup(artworkOmitted:p["sync_omit_artwork"] as? Bool,catalogRebuild:p["sync_rebuild_catalog"] as? Bool,state:state,data:rows)
    }
}
