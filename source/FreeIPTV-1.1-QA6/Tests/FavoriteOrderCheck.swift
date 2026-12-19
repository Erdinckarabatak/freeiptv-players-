import Foundation
@main struct FavoriteOrderCheck {
    static func main() throws {
        let base=URL(string:"https://example.invalid/lists/main.m3u")!
        let text="""
        #EXTM3U
        #EXTINF:-1 tvg-logo="logos/original.png" group-title="Local",Alpha
        https://example.invalid/live/alpha
        #EXTINF:-1 tvg-logo="/media/bravo.png" group-title="Local",Bravo
        https://example.invalid/live/bravo
        #EXTINF:-1 tvg-logo="null" group-title="Local",Charlie
        https://example.invalid/live/charlie
        """
        let rows=try ListReader.parse(Data(text.utf8),base:base).channels
        precondition(rows.count==3)
        precondition(rows[0].logo?.absoluteString=="https://example.invalid/lists/logos/original.png")
        precondition(rows[1].logo?.absoluteString=="https://example.invalid/media/bravo.png")
        precondition(rows[2].logo==nil)
        precondition(ListReader.artwork("//example.invalid/original.png",relativeTo:base)?.absoluteString=="https://example.invalid/original.png")
        precondition(ListReader.artwork("file:///private/logo.png",relativeTo:base)==nil)
        print("PASS provider artwork: relative/root-relative/protocol-relative; missing and file rejected")
        var account=Account();account.name="QA";account.address=base.absoluteString;account.mode="m3u"
        var viewer=Viewer(name:"QA");viewer.list=account.id;viewer.historyOwner="qa_owner"
        viewer.favorites=Set(rows.map{viewer.prefixed($0.id)})
        viewer.favoriteOrder=[rows[1].favoriteOrderKey,rows[0].favoriteOrderKey]
        var other=Viewer(name:"Other");other.list=account.id;other.favoriteOrder=[rows[2].favoriteOrderKey]
        var state=DirectoryState();state.accounts=[account];state.viewers=[viewer,other]
        let snap=LibraryBackup(state:state,data:[account.id.uuidString:rows])
        let decoded=try AndroidImport.restore(Exchange.export(snap),password:"").validated()
        for (i,name) in [(0,"Bravo"),(1,"Charlie")]{
            let v=decoded.state.viewers[i]
            precondition(v.orderedFavorites(decoded.data[v.list!.uuidString]!).first?.name==name)
        }
        precondition(decoded.state.viewers[0].favoriteOrder==viewer.favoriteOrder)
        precondition(decoded.state.viewers[0].favorites.count==3)
        precondition(Viewer(name:"Legacy").orderedFavorites(rows).map(\.name)==rows.map(\.name))
        print("PASS favorite order Android-format roundtrip, independent owners, membership unchanged, legacy compatibility")
    }
}
