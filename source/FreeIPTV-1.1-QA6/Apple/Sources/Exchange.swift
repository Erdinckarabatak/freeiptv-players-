import Foundation
import zlib
enum Exchange {
    static func compress(_ bytes:Data)throws->Data{
        guard bytes.count<420_000_000 else{throw SyncError.tooLarge}
        var z=z_stream()
        guard deflateInit2_(&z,6,Z_DEFLATED,31,8,Z_DEFAULT_STRATEGY,ZLIB_VERSION,Int32(MemoryLayout<z_stream>.size))==Z_OK else{throw SyncError.invalid}
        defer{deflateEnd(&z)}
        return try bytes.withUnsafeBytes{input in
            z.next_in=UnsafeMutablePointer(mutating:input.bindMemory(to:UInt8.self).baseAddress)
            z.avail_in=uInt(bytes.count)
            var packed=AndroidImport.plain,buf=[UInt8](repeating:0,count:65536)
            repeat{
                let result=buf.withUnsafeMutableBytes{out->Int32 in
                    z.next_out=out.bindMemory(to:UInt8.self).baseAddress;z.avail_out=65536
                    return deflate(&z,Z_FINISH)
                }
                guard result==Z_OK || result==Z_STREAM_END else{throw SyncError.invalid}
                packed.append(contentsOf:buf.prefix(65536-Int(z.avail_out)))
                guard packed.count<=7_864_250 else {throw SyncError.tooLarge}
                if result==Z_STREAM_END{return packed}
            }while packed.count<=7864250
            throw SyncError.tooLarge
        }
    }
    static func group(_ key:String)->String{
        guard let i=key.firstIndex(of:"|"),Kind(rawValue:String(key[..<i])) != nil else{return key}
        return key[..<i].uppercased()+":"+key[key.index(after:i)...]
    }
    static func export(_ snapshot:LibraryBackup,omitArtwork:Bool=false,rebuildCatalog:Bool=false)throws->Data{
        _=try snapshot.validated(allowEmpty:true)
        let state=snapshot.state,v=state.current,p=v.prefs
        var data=Data()
        func row(_ value:Any)throws{
            data.append(try JSONSerialization.data(withJSONObject:value,options:[.sortedKeys,.withoutEscapingSlashes]))
            data.append(10)
        }
        func encode(_ value:Any)throws->String {String(decoding:try JSONSerialization.data(withJSONObject:value,options:[.sortedKeys]),as:UTF8.self)}
        func ms(_ value:Double)->Int64{Int64(max(-9e18,min(value*1000,9e18)))}
        let listIds=Dictionary(uniqueKeysWithValues:state.accounts.enumerated().map{($0.element.id,$0.offset+1)})
        var pins=[String:String](),owners=[String:String](),extras=Object()
        let ids=Dictionary(uniqueKeysWithValues:state.accounts.map{($0.id.uuidString,listIds[$0.id]!)})
        let allStars=Set(state.viewers.flatMap{Array($0.favorites)})
        var starRefs=[String:[[Any]]]()
        // Carry portable URLs too: Android uses numeric row IDs, not Apple's
        // hashed catalog IDs. Inactive profiles must keep their personal VOD.
        for a in state.accounts {
            let prefix=a.id.uuidString+"|"
            for c in snapshot.data[a.id.uuidString] ?? [] where allStars.contains(prefix+c.id) {
                starRefs[prefix+c.id]=(c.episodes ?? [c]).map{[listIds[a.id]!, $0.kind.rawValue.uppercased(), $0.stream.absoluteString] as [Any]}
            }
        }
        for view in state.viewers{
            if let pin=view.pin,pin != state.androidGroupPin {pins[view.name]=pin}
            if let owner=view.historyOwner,!owner.isEmpty {owners[view.name]=owner}
            var e:Object=["kids":view.kids ?? false,"hidden":view.hidden.sorted(),"locked":view.locked.sorted(),"group":view.group ?? "","options":try JSONSerialization.jsonObject(with:JSONEncoder().encode(view.prefs))]
            if let id=view.list{e["list"]=listIds[id]}
            e["stars"]=view.favorites.compactMap{x->String? in
                guard let i=x.firstIndex(of:"|"),let n=ids[String(x[..<i])] else{return nil}
                return String(n)+x[i...]
            }.sorted()
            e["starRefs"]=view.favorites.sorted().flatMap{starRefs[$0] ?? []}
            extras[view.name]=e
        }
        // Android may retain old display names as history keys. A new viewer who reuses
        // such a name must have a distinct history owner.
        var occupied=Set(owners.values)
        for view in state.viewers where owners[view.name]==nil {
            if !occupied.insert(view.name).inserted {owners[view.name]=view.id.uuidString}
        }
        var orders=[String:[String]]()
        var folders=[String:[String:[String]]]()
        for view in state.viewers{
            if let order=view.favoriteOrder{orders[owners[view.name] ?? view.name]=order}
            if let saved=view.favoriteFolders{
                folders[owners[view.name] ?? view.name]=saved.mapValues{$0.sorted()}
            }
        }
        var settings:Object=[
          "app_lang":p.english ? "EN":"TR","active_profile":v.name,"saved_profiles":state.viewers.map(\.name),
          "profile_pins":try encode(pins),"profile_owners":try encode(owners),"sync_profiles":try encode(extras),
          "favorite_folders":try encode(folders),"favorite_orders":try encode(orders),
          "hidden_groups":v.hidden.map(group).sorted(),"locked_groups":v.locked.map(group).sorted(),
          "is_kids_profile":v.kids ?? false,"history_on":p.history,"expire_history":p.expire,"quiet_preview":p.quiet,
          "auto_next":p.autoplay,"auto_refresh":p.autoRefresh,"refresh_hours":String(p.refreshHours),
          "sw_decoder":p.decoder=="software","afr_enabled":p.afr,"decoder":p.decoder,"live_format":p.format,
          "buffer":["normal","large","xl"][p.buffer],"poster_style":["grid","large","list"][p.poster],
          "aspect_mode":["FIT","FILL","ZOOM","RATIO_4_3"][p.aspect],"sort_mode":["DEFAULT","NAME_ASC","NAME_DESC","NEWEST"][p.sort],
          "sub_size":["SMALL","MEDIUM","LARGE","XLARGE"][p.subSize],"sub_color":p.yellow ? "YELLOW":"WHITE","sub_bg":p.subBG,
          "bg_mode":["OFF","AUDIO_ONLY","PIP_ONLY","AUDIO_AND_PIP"][p.background],"vod_speed":p.speed]
        if let pin=state.androidGroupPin {settings["pin_hash"]=pin}
        if omitArtwork || snapshot.artworkOmitted==true {settings["sync_omit_artwork"]=true}
        if rebuildCatalog {settings["sync_rebuild_catalog"]=true}
        try row(settings)
        try row(["id","name","type","url","username","password","macAddress","xmltvUrl","isActive","lastSyncMs","expiryDateMs","maxConnections"])
        for a in state.accounts{
            let type=a.mode=="stalker" ? "STALKER_MAC":a.mode.uppercased()
            let entry:[Any]=[listIds[a.id]!,a.name,type,a.address,a.user,a.password,a.mac,a.guide,v.list==a.id ? 1:0,ms(rebuildCatalog && a.base != nil ? 0:a.synced),ms(a.expires),a.connections]
            try row(entry)
        }
        data.append(Data("END\n".utf8))
        try row(["id","playlistId","kind","streamId","name","searchName","groupName","streamUrl","logoUrl","epgId","isFavorite","hasArchive","archiveDays","rating","year","catalogTimeMs"])
        var next=0,lookup=[String:Int](),needed=Set<String>()
        let favorites=allStars
        for view in state.viewers {
            for (key,record) in view.recent {
                guard let delim=key.firstIndex(of:"|") else{continue}
                let prefix=String(key[...delim])
                needed.insert(prefix+record.channel.stream.absoluteString)
                needed.insert(prefix+(record.channel.parentID ?? record.channel.id))
            }
        }
        for a in state.accounts{
            let prefix=a.id.uuidString+"|"
            for c in snapshot.data[a.id.uuidString] ?? []{
                // A file-only playlist has no server from which it can be rebuilt.
                // Keep all its rows. Keep all live channels and the personal VOD
                // references needed to resolve favorites and exact resume positions.
                if rebuildCatalog,a.base != nil,c.kind != .live,
                   !favorites.contains(prefix+c.id),
                   !needed.contains(prefix+c.id),!needed.contains(prefix+c.stream.absoluteString),
                   !(c.episodes ?? []).contains(where:{favorites.contains(prefix+$0.id) || needed.contains(prefix+$0.id) || needed.contains(prefix+$0.stream.absoluteString)}) {continue}
                for item in c.episodes ?? [c]{
                    next+=1
                    let url=item.stream.absoluteString
                    if !needed.isEmpty {
                        for id in [item.id,url,c.id] where needed.contains(prefix+id) {lookup[prefix+id]=next}
                    }
                    let normalized=item.name.folding(options:[.diacriticInsensitive,.caseInsensitive],locale:Locale(identifier:"tr_TR")).lowercased().replacingOccurrences(of:"ı",with:"i")
                    let logo=omitArtwork ? "":(item.logo?.absoluteString ?? "")
                    let available=item.archiveAvailable ?? ((item.archiveDays ?? 0)>0)
                    let streamID=item.sourceStreamID ?? item.remoteID ?? item.id
                    let channel:[Any]=[next,listIds[a.id]!,item.kind.rawValue.uppercased(),streamID,item.name,normalized,item.group,url,logo,item.epg ?? "",v.favorites.contains(prefix+c.id) ? 1:0,available ? 1:0,item.archiveDays ?? 0,item.rating ?? "",item.year ?? "",ms(item.date ?? 0)]
                    try row(channel)
                }
            }
        }
        data.append(Data("END\n".utf8))
        try row(["profile","streamUrl","channelId","name","kind","logoUrl","groupName","positionMs","durationMs","watchedAtMs"])
        for view in state.viewers{
            var written=Set<String>()
            for (k,seen) in view.recent.sorted(by:{$0.value.date>$1.value.date}){
                let c=seen.channel,url=c.stream.absoluteString
                guard let sep=k.firstIndex(of:"|") else{continue}
                let prefix=String(k[...sep])
                let id=lookup[prefix+url] ?? lookup[prefix+(c.parentID ?? c.id)]
                // An exact provider URL can still resolve on import when a previously
                // watched item has left the catalog. Keep its history, not a fake row.
                guard (id != nil || rebuildCatalog),written.insert(url).inserted else{continue}
                let logo=omitArtwork ? "":(c.logo?.absoluteString ?? "")
                let history:[Any]=[owners[view.name] ?? view.name,url,id ?? 0,c.name,c.kind.rawValue.uppercased(),logo,c.group,ms(seen.position),ms(seen.duration),ms(seen.date.timeIntervalSince1970)]
                try row(history)
            }
        }
        data.append(Data("END\nDONE\n".utf8))
        return try compress(data)
    }
}
