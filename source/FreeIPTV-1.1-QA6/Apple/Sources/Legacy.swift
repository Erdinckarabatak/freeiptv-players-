import Foundation
import SwiftUI
import Security

struct PlayerSession: Identifiable {
    let id=UUID()
    let list:[Channel]
    let start:String
    var position:Double=0
}
struct SavedList: Codable {
    let format:Int
    let address:String?
    let items:[Channel]
    let favorites:Set<String>
    let activeGroup:String?
}
enum ListStorage {
    // The provider URL may contain account information. Keep the TV URL in the device keychain.
    static let saved = "catalog"
    static let backup = "snapshot"
    static func key(_ slot:String) -> [String:Any] {
        [kSecClass as String:kSecClassGenericPassword, kSecAttrService as String:"com.erdinckarabatak.freeiptvplayers",
         kSecAttrAccount as String:slot]
    }
    static func location(_ name:String) throws -> URL {
        #if os(tvOS)
        let dir: FileManager.SearchPathDirectory = .cachesDirectory
        #else
        let dir: FileManager.SearchPathDirectory = .applicationSupportDirectory
        #endif
        var folder=try FileManager.default.url(for:dir,in:.userDomainMask,appropriateFor:nil,create:true).appendingPathComponent("ChannelLists")
        try FileManager.default.createDirectory(at:folder,withIntermediateDirectories:true)
        var settings=URLResourceValues()
        settings.isExcludedFromBackup=true
        try? folder.setResourceValues(settings)
        return folder.appendingPathComponent(name+".fiptv")
    }
    static func read(_ name:String) throws -> SavedList {
        let data=try Data(contentsOf:location(name))
        return try decode(data)
    }
    static func decode(_ data:Data) throws -> SavedList {
        guard data.count<=128*1024*1024,let model=try? JSONDecoder().decode(SavedList.self,from:data),
              model.format==1,!model.items.isEmpty,model.items.count<=125000,
              model.address.map({ListReader.http($0) != nil}) ?? true else {throw CatalogError.backup}
        var unique=Set<String>()
        for channel in model.items {
            guard !channel.group.isEmpty,!channel.name.isEmpty,unique.insert(channel.id).inserted,
                  ListReader.http(channel.stream.absoluteString) != nil,
                  channel.logo.map({ListReader.http($0.absoluteString) != nil}) ?? true else {throw CatalogError.backup}
        }
        return model
    }
    static func write(_ state:SavedList,slot:String) throws {
        let data=try JSONEncoder().encode(state)
        let url=try location(slot)
        #if os(iOS)
        try data.write(to:url,options:[.atomic,.completeFileProtection])
        #else
        try data.write(to:url,options:.atomic)
        #endif
        if slot==saved {
            let query=key(slot)
            if let address=state.address {
                let data=Data(address.utf8)
                let fields=[kSecValueData as String:data as Any,kSecAttrAccessible as String:kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]
                if SecItemUpdate(query as CFDictionary,fields as CFDictionary)==errSecItemNotFound {
                    _=SecItemAdd(query.merging(fields){_,new in new} as CFDictionary,nil)
                }
            } else {SecItemDelete(query as CFDictionary)}
        }
    }
    static func address() -> String? {
        var query=key(saved); query[kSecReturnData as String]=true
        var result:CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary,&result)==errSecSuccess,let bytes=result as? Data else {return nil}
        return String(data:bytes,encoding:.utf8)
    }
}
