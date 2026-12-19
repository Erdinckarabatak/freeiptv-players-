import Foundation
import Security
import CryptoKit
import CommonCrypto

struct OptionsState:Codable,Equatable,Sendable {
    var english=false, history=true, expire=false, autoplay=true, quiet=false, afr=true, autoHide=true, autoRefresh=true, subBG=true, yellow=false, announcements=true,autoUpdate=true
    var buffer=0,quality=0,aspect=0,sort=0,poster=0,subSize=1,refreshHours=6,background=3
    var speed=1.0
    var format="auto",decoder="auto"
    var allowsBackgroundAudio:Bool {background==1 || background==3}
}
struct Seen:Codable,Sendable {
    var channel:Channel
    var position:Double
    var duration:Double
    var date:Date
    var finished:Bool {duration>0 && position/duration>=0.97}
    var resume:Double {finished || channel.kind == .live ? 0:position}
}
struct Viewer:Identifiable,Codable,Sendable {
    var id=UUID()
    var name:String
    var historyOwner:String?
    var pin:String?
    var kids:Bool?
    var list:UUID?
    var hidden=Set<String>(),locked=Set<String>(),favorites=Set<String>()
    var favoriteFolders:[String:Set<String>]?
    var favoriteOrder:[String]?
    func orderedFavorites(_ rows:[Channel])->[Channel] {
        guard let order=favoriteOrder,!order.isEmpty else{return rows}
        var ranks=[String:Int]()
        for (i,key) in order.enumerated() where ranks[key]==nil {ranks[key]=i}
        return rows.enumerated().map{($0.offset,$0.element,ranks[$0.element.favoriteOrderKey] ?? Int.max)}
            .sorted{($0.2,$0.0)<($1.2,$1.0)}.map{$0.1}
    }
    var recent=[String:Seen]()
    var group:String?
    var prefs=OptionsState()
    func prefixed(_ id:String)->String {(list?.uuidString ?? "guest")+"|"+id}
    func allowed(_ ch:Channel)->Bool {
        let key=ch.lockKey
        guard !hidden.contains(key),!locked.contains(key),!locked.contains(ch.group) else{return false}
        if kids==true {return (ch.name+" "+ch.group).range(of:#"(?i)18\+|\+18|adult|xxx|erotik|yetişkin|yetiskin"#,options:.regularExpression)==nil}
        return true
    }
    func seen(_ channel:Channel)->Seen? {
        guard prefs.history else {return nil}
        return recent[prefixed(channel.id)]
    }
    mutating func note(_ ch:Channel,_ position:Double,_ duration:Double){
        guard prefs.history,position.isFinite,duration.isFinite else {return}
        let now=Date()
        recent[prefixed(ch.id)]=Seen(channel:ch,position:max(0,position),duration:max(0,duration),date:now)
        if recent.count>1500 {for k in recent.sorted(by:{$0.value.date > $1.value.date}).dropFirst(1500).map(\.key) {recent.removeValue(forKey:k)}}
    }
    mutating func prune(){
        if prefs.expire {recent=recent.filter{Date().timeIntervalSince($0.value.date)<2592000}}
    }
}
struct DirectoryState:Codable,Sendable {
    var viewers=[Viewer(name:"Misafir")]
    var androidGroupPin:String?
    var active=0
    var accounts=[Account]()
    var plans=[Plan]()
    var current:Viewer {get{viewers[active]}set{viewers[active]=newValue}}
    var account:Account? {guard let id=current.list else{return nil};return accounts.first{$0.id==id}}
    func validate()throws {
        guard viewers.indices.contains(active),Set(viewers.map(\.id)).count==viewers.count,Set(accounts.map(\.id)).count==accounts.count,viewers.count<=100,accounts.count<=100 else {throw CatalogError.backup}
        for a in accounts {
            guard (a.address.isEmpty || a.base != nil),["m3u","xtream","stalker"].contains(a.mode),a.guide.isEmpty || ListReader.http(a.guide) != nil else {throw CatalogError.backup}
        }
        for v in viewers {
            let p=v.prefs
            guard !v.name.isEmpty,(0...3).contains(p.background),(0...3).contains(p.aspect),(0...3).contains(p.subSize),(0...3).contains(p.sort),(0...2).contains(p.buffer),(0...2).contains(p.poster),(0...3).contains(p.quality),p.speed>=0.25,p.speed<=3,[6,24].contains(p.refreshHours),
                  v.list==nil || accounts.contains(where:{$0.id==v.list}) else {throw CatalogError.backup}
            for value in v.recent.values {try LibraryBackup.valid(value.channel)}
        }
        for plan in plans {try LibraryBackup.valid(plan.channel)}
    }
}
struct LibraryBackup:Codable,Sendable {
    var version=2
    var artworkOmitted:Bool?
    // Cloud transfers contain the live list and personal VOD references, not the entire provider VOD catalog.
    var catalogRebuild:Bool?
    var state:DirectoryState
    var data:[String:[Channel]]
    static func valid(_ c:Channel)throws {
        // Already parsed URLs can be checked in place. Keep the same scheme and
        // host restrictions as ListReader without reparsing every URL on each save.
        guard !c.group.isEmpty,!c.name.isEmpty,!c.id.isEmpty,
              ["http","https","rtmp","rtsp"].contains(c.stream.scheme?.lowercased() ?? ""),c.stream.host?.isEmpty==false,
              c.logo.map({["http","https"].contains($0.scheme?.lowercased() ?? "") && $0.host?.isEmpty==false}) ?? true else {throw CatalogError.backup}
        if let eps=c.episodes {
            for ep in eps {guard ep.episodes==nil else {throw CatalogError.backup};try valid(ep)}
        }
    }
    func validated(allowEmpty:Bool=false)throws->Self {
        try state.validate()
        guard version==2,(allowEmpty || !state.accounts.isEmpty),data.count==state.accounts.count else {throw CatalogError.backup}
        for a in state.accounts {
            guard let rows=data[a.id.uuidString],(!rows.isEmpty || a.base != nil),rows.count<=350000 else {throw CatalogError.backup}
            var ids=Set<String>();ids.reserveCapacity(rows.count)
            for c in rows {
                guard ids.insert(c.id).inserted else{throw CatalogError.backup}
                try Self.valid(c)
            }
        }
        return self
    }
    static func legacy(_ list:SavedList)->Self {
        var state=DirectoryState()
        let a=Account(legacy:list.address)
        state.accounts=[a];state.current.list=a.id;state.current.group=list.activeGroup
        state.current.favorites=Set(list.favorites.map{state.current.prefixed($0)})
        return Self(state:state,data:[a.id.uuidString:Provider.foldEpisodes(list.items)])
    }
    func export(password:String)throws->Data {
        let plain=try JSONEncoder().encode(self)
        if password.isEmpty {return plain}
        let salt=try Secret.random(16)
        let key=try Secret.derive(password,salt:salt)
        let box=try AES.GCM.seal(plain,using:key,authenticating:Secret.header)
        guard let sealed=box.combined else {throw CatalogError.storage}
        return Secret.header+salt+sealed
    }
    static func restore(_ data:Data,password:String,progress:(@Sendable (Int)->Void)?=nil)throws->Self {
        guard data.count<500_000_000 else {throw CatalogError.tooLarge}
        var plain=data
        if data.starts(with:Secret.header) {
            let start=Secret.header.count
            guard !password.isEmpty, data.count>start+44 else {throw CatalogError.backup}
            let key=try Secret.derive(password,salt:Data(data[start..<start+16]))
            plain=try AES.GCM.open(.init(combined:data.dropFirst(start+16)),using:key,authenticating:Secret.header)
        } else if data.starts(with:Data("FreeIPTV-Android-".utf8)) {
            return try AndroidImport.restore(data,password:password,progress:progress).validated()
        }
        if let b=try? JSONDecoder().decode(Self.self,from:plain) {return try b.validated()}
        return try legacy(ListStorage.decode(plain)).validated()
    }
}
enum Secret {
    static let header=Data("FreeIPTV-Apple-2\n".utf8)
    static func random(_ length:Int)throws->Data {
        var bytes=[UInt8](repeating:0,count:length)
        guard SecRandomCopyBytes(kSecRandomDefault,length,&bytes)==errSecSuccess else {throw CatalogError.storage}
        return Data(bytes)
    }
    static func derive(_ password:String,salt:Data,iterations:UInt32=280000,sha1:Bool=false)throws->SymmetricKey {
        var key=[UInt8](repeating:0,count:32)
        let bytes=[UInt8](salt)
        let result=password.withCString{ ptr in CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2),ptr,password.utf8.count,bytes,bytes.count,CCPseudoRandomAlgorithm(sha1 ? kCCPRFHmacAlgSHA1:kCCPRFHmacAlgSHA256),iterations,&key,32)}
        guard result==kCCSuccess else {throw CatalogError.storage}
        return SymmetricKey(data:key)
    }
    static func pin(_ text:String)throws->String {
        let salt=try random(16)
        let key=try derive(text,salt:salt,iterations:120000)
        return ["v2",salt.base64EncodedString(),key.withUnsafeBytes{Data($0).base64EncodedString()}].joined(separator:":")
    }
    static func verify(_ pin:String,_ digest:String?)->Bool {
        guard let digest else {return true}
        let parts=digest.components(separatedBy:":")
        if parts.count==1 {
            return SHA256.hash(data:Data(("freeiptv-players:"+pin).utf8)).map{String(format:"%02x",$0)}.joined()==digest
        }
        guard (parts.count==2 || (parts.count==3 && parts.first=="v2")),let salt=Data(base64Encoded:parts[parts.count-2]),let expected=Data(base64Encoded:parts.last!),let key=try? derive(pin,salt:salt,iterations:parts.count==3 ? 120000:60000,sha1:parts.count==2) else{return false}
        return SymmetricKey(data:expected)==key
    }
}
// Only small secrets live in Keychain. The device key seals credentials, history and cached streams.
actor Vault {
    static let shared=Vault()
    private var deviceKey:SymmetricKey?
    private var generation=0
    private func key()throws->SymmetricKey {
        if let deviceKey{return deviceKey}
        var query=ListStorage.key("library-key-2")
        var v:CFTypeRef?
        query[kSecReturnData as String]=true
        let rc=SecItemCopyMatching(query as CFDictionary,&v)
        if rc==errSecSuccess,let bytes=v as? Data {let k=SymmetricKey(data:bytes);deviceKey=k;return k}
        guard rc==errSecItemNotFound else {throw CatalogError.storage}
        query.removeValue(forKey:kSecReturnData as String)
        let bytes=try Secret.random(32)
        query[kSecValueData as String]=bytes
        query[kSecAttrAccessible as String]=kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        guard SecItemAdd(query as CFDictionary,nil)==errSecSuccess else {throw CatalogError.storage}
        let k=SymmetricKey(data:bytes);deviceKey=k;return k
    }
    private func seal<T:Encodable>(_ value:T,_ slot:String)throws {
        let bytes=try JSONEncoder().encode(value)
        guard let data=try AES.GCM.seal(bytes,using:key(),authenticating:Data(slot.utf8)).combined else {throw CatalogError.storage}
        let url=try ListStorage.location(slot)
        #if os(iOS)
        try data.write(to:url,options:[.atomic,.completeFileProtection])
        #else
        try data.write(to:url,options:.atomic)
        #endif
    }
    private func unseal<T:Decodable>(_ slot:String)throws->T {
        let box=try AES.GCM.SealedBox(combined:Data(contentsOf:ListStorage.location(slot)))
        return try JSONDecoder().decode(T.self,from:AES.GCM.open(box,using:key(),authenticating:Data(slot.utf8)))
    }
    func load() throws->DirectoryState? {
        let url=try ListStorage.location("directory2")
        guard FileManager.default.fileExists(atPath:url.path) else{
            #if os(tvOS)
            var query=ListStorage.key("account-recovery-2")
            query[kSecReturnData as String]=true
            var v:CFTypeRef?
            let rc=SecItemCopyMatching(query as CFDictionary,&v)
            if rc==errSecItemNotFound{return nil}
            guard rc==errSecSuccess,let data=v as? Data else{throw CatalogError.storage}
            let d=try JSONDecoder().decode(DirectoryState.self,from:data)
            try d.validate()
            return d
            #else
            return nil
            #endif
        }
        let d:DirectoryState=try unseal("directory2");try d.validate();return d
    }
    func save(_ state:DirectoryState,_ revision:Int)throws {
        guard revision>=generation else{return}
        try state.validate()
        #if os(tvOS)
        // tvOS may reclaim the cache. Preserve account sign-in, profile locks and preferences in Keychain.
        var recovery=state
        recovery.plans=[]
        for i in recovery.viewers.indices {recovery.viewers[i].recent=[:];recovery.viewers[i].favorites=[]}
        let value=try JSONEncoder().encode(recovery)
        let query=ListStorage.key("account-recovery-2")
        let fields:[String:Any]=[kSecValueData as String:value,kSecAttrAccessible as String:kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]
        var rc=SecItemUpdate(query as CFDictionary,fields as CFDictionary)
        if rc==errSecItemNotFound {rc=SecItemAdd(query.merging(fields){_,new in new} as CFDictionary,nil)}
        guard rc==errSecSuccess else {throw CatalogError.storage}
        #endif
        try seal(state,"directory2");generation=revision
    }
    // Small and legacy catalogs use their original single encrypted array.
    // Large lists use the same sealed storage per page to bound JSON/AES scratch
    // space. The encrypted manifest is the final, atomic commit for this slot.
    private struct Pages:Codable {
        let version:Int
        let batch:UUID
        let total:Int
        static let width=8192
        var count:Int {(total-1)/Self.width+1}
        func name(_ slot:String,_ index:Int)->String {slot+"-"+batch.uuidString+"-"+String(index)}
    }
    private func pages(_ slot:String)->Pages? {
        // Skip the extra decode for large pre-upgrade single files.
        guard let url=try? ListStorage.location(slot),
              let info=try? url.resourceValues(forKeys:[.fileSizeKey]),
              let size=info.fileSize,size<1024,
              let value:Pages=try? unseal(slot),value.version==1,value.total>Pages.width,value.total<=1_000_000 else{return nil}
        return value
    }
    private func removePages(_ pages:Pages,_ slot:String) {
        for i in 0..<pages.count {
            if let path=try? ListStorage.location(pages.name(slot,i)){try? FileManager.default.removeItem(at:path)}
        }
    }
    func put(_ rows:[Channel],for id:UUID)throws {
        let slot=id.uuidString,previous=pages(id.uuidString)
        if rows.count<=Pages.width {
            try seal(rows,slot)
        }else{
            guard rows.count<=1_000_000 else{throw CatalogError.tooLarge}
            let next=Pages(version:1,batch:UUID(),total:rows.count)
            do {
                for i in 0..<next.count {
                    let start=i*Pages.width,end=min(start+Pages.width,rows.count)
                    try autoreleasepool {try seal(Array(rows[start..<end]),next.name(slot,i))}
                }
                try seal(next,slot)
            }catch{
                removePages(next,slot)
                throw error
            }
        }
        if let previous {removePages(previous,slot)}
    }
    func rows(_ id:UUID)throws->[Channel] {
        let slot=id.uuidString
        guard let index=pages(slot) else{return try unseal(slot)}
        var result=[Channel]();result.reserveCapacity(index.total)
        for i in 0..<index.count {
            try autoreleasepool {
                let part:[Channel]=try unseal(index.name(slot,i))
                guard part.count==min(Pages.width,index.total-result.count) else{throw CatalogError.storage}
                result.append(contentsOf:part)
            }
        }
        guard result.count==index.total else{throw CatalogError.storage}
        return result
    }
    func discard(_ id:UUID) {
        let slot=id.uuidString
        let index=pages(slot)
        guard let dest=try? ListStorage.location(slot) else{return}
        do{try FileManager.default.removeItem(at:dest)}catch{return}
        if let index{removePages(index,slot)}
    }
    func snapshot(_ state:DirectoryState,allowEmpty:Bool=false)throws->LibraryBackup {
        var lists=[String:[Channel]]()
        for a in state.accounts {lists[a.id.uuidString]=try rows(a.id)}
        return try LibraryBackup(state:state,data:lists).validated(allowEmpty:allowEmpty)
    }
    // In compact mode logos are absent on the wire. Reuse them only in the same
    // signed-in library, for a matching provider, playlist and exact stream URL.
    func retainingArtwork(_ backup:LibraryBackup,from previous:DirectoryState)throws->LibraryBackup {
        guard backup.artworkOmitted == true else{return backup}
        var result=backup
        for current in backup.state.accounts {
            guard let prior=previous.accounts.first(where:{
                $0.mode==current.mode && $0.address==current.address && $0.user==current.user &&
                $0.mac==current.mac && (!$0.address.isEmpty || $0.name==current.name)
            }), let cache=try? rows(prior.id), var entries=backup.data[current.id.uuidString] else{continue}
            result.data[current.id.uuidString]=Self.fillingArtwork(&entries,from:cache)
        }
        return result
    }
    // Cache belongs to this account only after an established session. Match the
    // exact subscription including its secret; never borrow another login's catalog.
    func retainingCatalog(_ backup:LibraryBackup,from previous:DirectoryState)throws->LibraryBackup {
        guard backup.catalogRebuild == true else{return backup}
        var result=backup
        for index in result.state.accounts.indices {
            let current=result.state.accounts[index]
            guard current.base != nil else{continue}
            let matches=previous.accounts.filter {
                $0.mode==current.mode && $0.address==current.address && $0.user==current.user &&
                $0.password==current.password && $0.mac==current.mac
            }
            guard matches.count==1,let prior=matches.first,let cache=try? rows(prior.id),
                  var entries=result.data[current.id.uuidString] else{continue}
            // Favorited/watched rows on the wire take priority. Keep the local
            // VOD catalog for offline use; remote profile state remains authoritative.
            var ids=Set(entries.map(\.id))
            var urls=Set(entries.map{$0.kind.rawValue+"|"+$0.stream.absoluteString})
            for item in cache where item.kind != .live {
                let key=item.kind.rawValue+"|"+item.stream.absoluteString
                if !ids.contains(item.id),urls.insert(key).inserted {ids.insert(item.id);entries.append(item)}
            }
            result.data[current.id.uuidString]=entries
            result.state.accounts[index].synced=prior.synced
        }
        return try result.validated(allowEmpty:true)
    }
    nonisolated static func fillingArtwork(_ entries:inout [Channel],from cache:[Channel])->[Channel] {
        var logos=[String:URL]()
        func key(_ row:Channel)->String {row.kind.rawValue+"|"+row.stream.absoluteString}
        for row in cache {
            if let logo=row.logo {logos[key(row)]=logo}
            for episode in row.episodes ?? [] {if let logo=episode.logo{logos[key(episode)]=logo}}
        }
        for i in entries.indices {
            if entries[i].logo==nil {entries[i].logo=logos[key(entries[i])]}
            if var episodes=entries[i].episodes {
                for j in episodes.indices where episodes[j].logo==nil {episodes[j].logo=logos[key(episodes[j])]}
                entries[i].episodes=episodes
            }
        }
        return entries
    }
    func park(_ s:DirectoryState)throws{
        try s.validate()
        var stored=LibraryBackup(state:s,data:[:])
        if !s.accounts.isEmpty{stored=try snapshot(s)}
        try seal(stored,"guest-before-login")
    }
    func guest()throws->DirectoryState{
        guard FileManager.default.fileExists(atPath:try ListStorage.location("guest-before-login").path) else{return DirectoryState()}
        let saved:LibraryBackup=try unseal("guest-before-login")
        try saved.state.validate()
        for a in saved.state.accounts{
            guard let list=saved.data[a.id.uuidString] else{throw CatalogError.backup}
            try put(list,for:a.id)
        }
        return saved.state
    }
    func parkConflict(_ s:DirectoryState)throws{try seal(snapshot(s,allowEmpty:true),"pending-conflict-1")}
    func localBackup(_ state:DirectoryState)throws {try seal(snapshot(state),"backup2")}
    func localRestore()throws->LibraryBackup {
        if FileManager.default.fileExists(atPath:try ListStorage.location("backup2").path) {
            let b:LibraryBackup=try unseal("backup2");return try b.validated()
        }
        return try LibraryBackup.legacy(ListStorage.read(ListStorage.backup)).validated()
    }
    func hasTransferRecovery()->Bool {
        guard let path=try? ListStorage.location("before-transfer-1") else{return false}
        return FileManager.default.fileExists(atPath:path.path)
    }
    func transferRecovery()throws->LibraryBackup {
        let b:LibraryBackup=try unseal("before-transfer-1")
        return try b.validated(allowEmpty:true)
    }
    func replace(_ b:LibraryBackup,revision:Int,allowEmpty:Bool=false,preserving previous:DirectoryState?=nil)throws->DirectoryState {
        _=try b.validated(allowEmpty:allowEmpty)
        guard generation<=revision else{throw CatalogError.storage}
        // Save a separate encrypted recovery copy before any directory replacement.
        if let previous {try autoreleasepool {try seal(snapshot(previous,allowEmpty:true),"before-transfer-1")}}
        var d=b.state
        var staged=[UUID](),committed=false
        defer{if !committed {for id in staged{discard(id)}}}
        // Stage new files under unique identifiers. Swap the directory only after all writes succeed.
        for i in d.accounts.indices {
            let old=d.accounts[i].id,new=UUID()
            guard let items=b.data[old.uuidString] else {throw CatalogError.backup}
            try autoreleasepool {try put(items,for:new)}
            staged.append(new);d.accounts[i].id=new
            for n in d.viewers.indices {
                if d.viewers[n].list==old {d.viewers[n].list=new}
                d.viewers[n].favorites=Set(d.viewers[n].favorites.map{$0.replacingOccurrences(of:old.uuidString,with:new.uuidString)})
                var mapped=[String:Seen]()
                for (k,v) in d.viewers[n].recent {mapped[k.replacingOccurrences(of:old.uuidString,with:new.uuidString)]=v}
                d.viewers[n].recent=mapped
            }
        }
        guard generation<=revision else {throw CatalogError.storage}
        try save(d,revision)
        committed=true
        return d
    }
}

// A first-import snapshot stays independent of the current library and manual backup.
// The account owner is checked by the caller and never used directly in a filename.
extension Vault {
    private func accountSlot(_ owner:String) throws ->String {
        guard !owner.isEmpty else {throw CatalogError.storage}
        return "first-sync-"+SHA256.hash(data:Data(owner.utf8)).map{String(format:"%02x",$0)}.joined()
    }
    func accountBackupDate(_ owner:String) ->Date? {
        guard let slot=try? accountSlot(owner),let url=try? ListStorage.location(slot) else{return nil}
        return try? url.resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate
    }
    func saveFirstImport(_ state:DirectoryState, owner:String)throws {
        guard !state.accounts.isEmpty else{return}
        let slot=try accountSlot(owner)
        guard !FileManager.default.fileExists(atPath:try ListStorage.location(slot).path) else{return}
        try seal(snapshot(state),slot)
    }
    private func cloudRecoverySlot(_ owner:String)throws->String {
        guard !owner.isEmpty else {throw CatalogError.storage}
        return "cloud-restore-"+SHA256.hash(data:Data(owner.utf8)).map{String(format:"%02x",$0)}.joined()
    }
    func cloudRecoveryDate(_ owner:String)->Date? {
        guard let slot=try? cloudRecoverySlot(owner),let url=try? ListStorage.location(slot) else{return nil}
        return try? url.resourceValues(forKeys:[.contentModificationDateKey]).contentModificationDate
    }
    func saveCloudRecovery(_ state:DirectoryState,owner:String)throws {
        try seal(snapshot(state,allowEmpty:true),cloudRecoverySlot(owner))
    }
    func cloudRecovery(_ owner:String)throws->LibraryBackup {
        let copy:LibraryBackup=try unseal(cloudRecoverySlot(owner))
        return try copy.validated(allowEmpty:true)
    }
    func firstImport(_ owner:String)throws ->LibraryBackup {
        let copy:LibraryBackup=try unseal(accountSlot(owner))
        return try copy.validated()
    }
}
