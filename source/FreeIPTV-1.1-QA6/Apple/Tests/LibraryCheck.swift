import Foundation
@main struct LibraryCheck {
 static func main()throws {
   let bytes=try Data(contentsOf:URL(fileURLWithPath:"Tests/fixture.fiptv"))
   let old=try LibraryBackup.restore(bytes,password:"demo72")
   let v=old.state.current
   precondition(old.state.accounts.count==1 && old.state.account?.user=="user+1" && old.state.account?.password=="test&2")
   precondition(v.name=="Deneme" && v.hidden.contains("live|Gizli") && v.favorites.count==1 && v.recent.values.first?.resume==87 && old.state.viewers.count==2)
   precondition(Secret.verify("2097",v.pin) && !Secret.verify("0000",v.pin))
   precondition((try? LibraryBackup.restore(bytes,password:"bad"))==nil)
   print("PASS Android encrypted streaming backup, user, password, profile, PIN, preferences, history, wrong key")
   let encrypted=try old.export(password:"deneme")
   precondition(encrypted.range(of:Data("user+1".utf8))==nil)
   var corrupt=encrypted;corrupt[corrupt.count-1] ^= 1
   precondition((try? LibraryBackup.restore(corrupt,password:"deneme"))==nil)
   let copy=try LibraryBackup.restore(encrypted,password:"deneme")
   precondition(copy.data.values.first?.count==2200 && copy.state.current.favorites==v.favorites)
   print("PASS Apple backup and corrupt data rejection")
   let guide=try XMLGuide().parse(Data(#"<tv><programme channel="test" start="20261218122000 -0500" stop="20261218140000 -0500"><title>Haberler</title></programme></tv>"#.utf8))
   precondition(guide["test"]?.first?.title=="Haberler")
   let first=Channel("Film","Film",URL(string:"https://example.invalid/movie/11.mp4")!)
   let list=SavedList(format:1,address:"https://example.invalid/get.php?username=a%2Bb&password=p%2Bq",items:[first],favorites:[first.id],activeGroup:"Film")
   let legacy=try LibraryBackup.restore(JSONEncoder().encode(list),password:"")
   precondition(legacy.state.account?.user=="a+b" && legacy.state.account?.password=="p+q" && legacy.state.current.favorites.count==1)
   print("PASS XMLTV and migration of version 1 credentials")
 }
}
