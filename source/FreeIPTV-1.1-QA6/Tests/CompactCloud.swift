import Foundation
@main struct CompactCloud {
    static func main() async throws {
        var state=DirectoryState()
        var remote=Account();remote.name="Lab";remote.mode="xtream";remote.address="https://example.invalid";remote.user="qa";remote.password="secret";remote.synced=100
        var file=Account();file.name="Local file"
        state.accounts=[remote,file];state.current.list=remote.id
        func item(_ i:Int,_ kind:Kind)->Channel {
            Channel("Item \(i)","Group",try! remote.media(kind,String(i),kind == .live ? "m3u8":"mp4"),
                    logo:URL(string:"https://example.invalid/art/\(i)"),kind:kind,remote:String(i))
        }
        let live=item(1,.live), favorite=item(2,.movie), movie=item(3,.movie), series=item(4,.series), fileMovie=item(5,.movie)
        var episode=Channel("Item 4 · S2 B3","Group",try remote.media(.series,"73","mp4"),kind:.series)
        episode.parentID=series.id;episode.season=2;episode.episode=3
        state.current.favorites=[state.current.prefixed(favorite.id)]
        state.current.note(movie,88,400);state.current.note(episode,73,300)
        var second=Viewer(name:"Other");second.list=remote.id;let inactive=item(7,.movie)
        second.favorites=[second.prefixed(inactive.id)];state.viewers.append(second)
        let large=(10..<30010).map{item($0,.movie)}
        let original=LibraryBackup(state:state,data:[remote.id.uuidString:[live,favorite,movie,series,inactive]+large,file.id.uuidString:[fileMovie]])
        let full=try Exchange.export(original)
        let compact=try Exchange.export(original,rebuildCatalog:true)
        let model=try AndroidImport.restore(compact,password:"").validated()
        precondition(compact.count<full.count/10)
        precondition(model.catalogRebuild==true && model.state.accounts[0].synced==0)
        precondition(model.state.account?.password=="secret")
        precondition(model.data[model.state.accounts[0].id.uuidString]?.count==5)
        precondition(model.data[model.state.accounts[1].id.uuidString]?.count==1)
        precondition(model.state.current.favorites.count==1 && model.state.viewers[1].favorites.count==1)
        let positions=Set(model.state.current.recent.values.map(\.position))
        precondition(positions==[88,73])
        precondition(original.data[remote.id.uuidString]?.count==30005)
        // Old full cloud format still parses as full.
        let legacy=try AndroidImport.restore(full,password:"")
        precondition(legacy.catalogRebuild != true && legacy.data[legacy.state.accounts[0].id.uuidString]?.count==30005)
        print("PASS full \(full.count) bytes -> compact \(compact.count) bytes; live, file, all profiles, progress and credentials")
    }
}
