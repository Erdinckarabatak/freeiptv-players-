import Foundation

@main struct SeriesResume {
    static func run()throws {
        var data=Data()
        func row(_ value:Any)throws {
            data.append(try JSONSerialization.data(withJSONObject:value))
            data.append(10)
        }
        func end(){data.append(Data("END\n".utf8))}
        let base="https://example.invalid"
        let parent=base+"/series/demo/qa/73.mp4"
        let episode=base+"/series/demo/qa/731.mp4"
        try row(["active_profile":"Misafir","saved_profiles":["Misafir"],"history_on":true,"auto_refresh":false] as [String:Any])
        try row(["id","name","type","url","username","password","macAddress","xmltvUrl","isActive","lastSyncMs","expiryDateMs","maxConnections"])
        try row([1,"QA katalog","XTREAM",base,"demo","qa","","",1,1,0,1] as [Any]);end()
        try row(["id","playlistId","kind","streamId","name","searchName","groupName","streamUrl","logoUrl","epgId","isFavorite","hasArchive","archiveDays","rating","year","catalogTimeMs"])
        try row([102,1,"SERIES","73","QA Dizi","qa dizi","Diziler",parent,"","",1,0,0,"","",0] as [Any]);end()
        try row(["profile","streamUrl","channelId","name","kind","logoUrl","groupName","positionMs","durationMs","watchedAtMs"])
        try row(["Misafir",episode,102,"QA Dizi · S2 B3","SERIES","","Diziler",73000,300000,1000] as [Any]);end()
        data.append(Data("DONE\n".utf8))
        let bytes=try Exchange.compress(data)
        let initial=try AndroidImport.restore(bytes,password:"").validated()
        func verify(_ backup:LibraryBackup) {
            let viewer=backup.state.current, row=backup.data[backup.state.account!.id.uuidString]!.first!
            let seen=viewer.recent.values.first!
            precondition(seen.position==73 && seen.channel.season==2 && seen.channel.episode==3)
            precondition(seen.channel.stream.absoluteString==episode && seen.channel.parentID==row.id)
            precondition(viewer.favorites.contains(viewer.prefixed(row.id)))
        }
        verify(initial)
        let round=try AndroidImport.restore(Exchange.export(initial),password:"").validated()
        verify(round)
        print("PASS Android separate episode URL -> iOS S2 B3 at 73s -> Android-format export -> iOS exact round trip")
    }
    static func main()throws {try run()}
}

