import Foundation
@main struct AndroidQA{
 static func main()throws {
    for name in ["phone","tv"]{
        let source=URL(fileURLWithPath:"../FreeIPTV-v82/"+name+"-local-v81.fiptv")
        guard FileManager.default.fileExists(atPath:source.path) else{continue}
        let data=try Data(contentsOf:source)
        precondition((try? LibraryBackup.restore(data,password:"WrongPass"))==nil)
        let decoded=try LibraryBackup.restore(data,password:"LocalTestV81")
        let s=decoded.state
        let all=decoded.data.values.flatMap{$0}
        let favorites=all.filter{s.current.favorites.contains(s.current.prefixed($0.id))}
        print(name,"lists",s.accounts.count,"channels",all.count,"favorites",favorites.count,"profiles",s.viewers.count)
        precondition(s.accounts.count==1 && all.count==54 && favorites.count==3)
        let migrated=try decoded.export(password:"synthetic-pass")
        let back=try LibraryBackup.restore(migrated,password:"synthetic-pass")
        precondition(s.accounts==back.state.accounts && back.state.current.favorites==s.current.favorites)
        print("PASS saved Android v81 to Apple 2 and back to Apple 2",name)
    }
 }
}
