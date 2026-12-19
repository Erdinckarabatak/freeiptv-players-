import Foundation

// Local-only Android Room rows. No network, account secrets, keychain or production data.
@main struct AccountRoundtrip {
    static func sample(_ link:String="rtsp://example.invalid/feed/1",label:String="Ayşe",withArchive:Bool=false,threeUsers:Bool=false)throws->Data {
        var bytes=Data()
        func row(_ object:Any)throws{
            bytes.append(try JSONSerialization.data(withJSONObject:object))
            bytes.append(10)
        }
        func end(){bytes.append(Data("END\n".utf8))}
        let settings:Object=[
            "app_lang":"EN","active_profile":label,"saved_profiles":["Ali","Ayşe"],
            "profile_owners":#"{"Ayşe":"Ali","Ali":"fresh-owner"}"#,
            "sync_profiles":#"{"Ali":{"list":44,"group":"My Group","hidden":["movie|Other"],"locked":["TR: Sport"]},"Ayşe":{"list":12}}"#,
            "hidden_groups":["LIVE:TR: Hidden","station:r8goej+1pn33X02JyAQyDEn5bQ2bAZY21tMTHEmhosQ="], "locked_groups":["TR: Sport","MOVIE:Late"],
            "pin_hash":String(repeating:"a",count:64),
            "profile_pins":#"{"Ayşe":"test:pin"}"#,
            "auto_next":false,"auto_refresh":false,"quiet_preview":true,"sub_color":"YELLOW",
            "buffer":"large","aspect_mode":"ZOOM","refresh_hours":"24","sort_mode":"NAME_DESC"
        ]
        try row(settings)
        try row(["id","name","type","url","username","password","macAddress","xmltvUrl","isActive","lastSyncMs","expiryDateMs","maxConnections"])
        try row([44,"Pending","XTREAM","https://example.invalid","fixture","demo+name","","",0,0,0,1] as [Any])
        try row([12,"Local","M3U","https://example.invalid/list","","","","",1,0,0,1] as [Any])
        if threeUsers {
            for num in [51,52] {
                try row([num,"Test "+String(num),"XTREAM","https://example.invalid","fixture"+String(num),"demo+sample","","",0,0,0,1] as [Any])
            }
        }
        end()
        try row(["id","playlistId","kind","streamId","name","searchName","groupName","streamUrl","logoUrl","epgId","isFavorite","hasArchive","archiveDays","rating","year","catalogTimeMs"])
        for (i,url) in [link,"rtmp://example.invalid/feed/1","https://example.invalid/channel/1"].enumerated(){
            let entry:[Any]=[i+1,12,"LIVE","m3u_\(i)","One","one","News",url,"https://example.invalid/\(i).png","",i==1 ? 1:0,1,0,"","",0]
            try row(entry)
        }
        if withArchive {
            try row([91,90,"LIVE","live1","One","one","News",link,"","",0,0,0,"","",0] as [Any])
        }
        end()
        try row(["profile","streamUrl","channelId","name","kind","logoUrl","groupName","positionMs","durationMs","watchedAtMs"])
        try row(["Ali",link,1,"One","LIVE","","News",135000,3600000,1] as [Any])
        try row(["fresh-owner",link,999,"One","LIVE","","News",9000,3600000,2] as [Any])
        end()
        bytes.append(Data("DONE\n".utf8))
        return try Exchange.compress(bytes)
    }
    static func check(_ b:LibraryBackup,art:Bool) {
        let s=b.state,v=s.current
        precondition(s.accounts.count==2 && s.viewers.count==2 && s.account?.name=="Local")
        precondition(s.accounts.first?.user=="fixture" && s.accounts.first?.password=="demo+name")
        precondition(s.viewers[0].list==s.accounts[0].id && s.viewers[0].group=="My Group")
        precondition(v.name=="Ayşe" && v.prefs.english && v.prefs.quiet && !v.prefs.autoplay && !v.prefs.autoRefresh)
        precondition(v.prefs.yellow && v.prefs.buffer==1 && v.prefs.sort==2 && v.prefs.aspect==2 && v.prefs.refreshHours==24)
        precondition(v.hidden.contains("station:r8goej+1pn33X02JyAQyDEn5bQ2bAZY21tMTHEmhosQ="))
        precondition(v.hidden.contains("live|TR: Hidden") && v.locked.contains("TR: Sport") && v.locked.contains("movie|Late"))
        precondition(s.viewers[0].hidden.contains("movie|Other"))
        precondition(s.androidGroupPin==String(repeating:"a",count:64) && v.pin=="test:pin")
        precondition(v.recent.values.first?.position==135 && s.viewers[0].recent.values.first?.position==9)
        let channels=b.data[s.account!.id.uuidString]!
        precondition(channels.count==3 && Set(channels.map(\.id)).count==3)
        precondition(channels[1].sourceStreamID=="m3u_1" && channels[1].archiveAvailable==true)
        precondition(v.favorites.contains(v.prefixed(channels[1].id)) && v.favorites.count==1)
        precondition(channels.allSatisfy { ($0.logo != nil)==art })
    }
    static func main()throws {
        let b=try AndroidImport.restore(sample(),password:"").validated(allowEmpty:true)
        check(b,art:true)
        let kept=try LibraryBackup.restore(sample(withArchive:true),password:"")
        precondition(kept.state.accounts.count==3 && kept.state.accounts.last?.address=="")
        precondition(kept.data.values.map{$0.count}.sorted()==[0,1,3])
        precondition(kept.state.current.recent.count==1 && kept.state.current.favorites.count==1)
        let trio=try LibraryBackup.restore(sample(threeUsers:true),password:"")
        let users=trio.state.accounts.filter{!$0.user.isEmpty && !$0.password.isEmpty}
        precondition(users.count==3 && Set(users.map(\.user)).count==3)
        let sealed=try trio.export(password:"test-only123")
        let reopened=try LibraryBackup.restore(sealed,password:"test-only123")
        precondition(reopened.state.accounts==trio.state.accounts)
        print("PASS separate archived rows, three distinct provider logins and encrypted readback")
        let full=try Exchange.export(b)
        let roundtrip=try AndroidImport.restore(full,password:"").validated(allowEmpty:true)
        check(roundtrip,art:true)
        let reduced=try Exchange.export(roundtrip,omitArtwork:true)
        let compact=try AndroidImport.restore(reduced,password:"").validated(allowEmpty:true)
        check(compact,art:false)
        precondition(compact.artworkOmitted==true)
        let cache=b.data[b.state.account!.id.uuidString]!
        var entries=compact.data[compact.state.account!.id.uuidString]!
        let recovered=Vault.fillingArtwork(&entries,from:cache)
        precondition(recovered.map(\.logo)==cache.map(\.logo))
        let bad=try sample("file:///tmp/a.local")
        precondition((try? AndroidImport.restore(bad,password:""))==nil)
        let guest=try Exchange.export(LibraryBackup(state:DirectoryState(),data:[:]))
        let empty=try AndroidImport.restore(guest,password:"").validated(allowEmpty:true)
        precondition(empty.state.accounts.isEmpty && (try? LibraryBackup.restore(guest,password:""))==nil)
        if CommandLine.arguments.count>1 {
            let file=URL(fileURLWithPath:CommandLine.arguments[1])
            let old=try LibraryBackup.restore(Data(contentsOf:file),password:"demo72")
            let check=try AndroidImport.restore(Exchange.export(old),password:"").validated()
            let v=check.state.current
            precondition(v.name=="Deneme" && check.state.account?.user=="user+1" && v.favorites.count==1 && v.recent.values.first?.resume==87 && Secret.verify("2097",v.pin))
            precondition(check.data.values.first?.count==2200)
            print("PASS 2,200-channel encrypted Android test file → iOS → Android exchange → iOS")
        }
        print("PASS profiles, remembered lists, accounts without cached rows, renamed owners, PINs, preferences, duplicate filenames, RTSP/RTMP, hidden/locked groups, artwork retention, local URL rejection and empty cloud snapshot")
    }
}
