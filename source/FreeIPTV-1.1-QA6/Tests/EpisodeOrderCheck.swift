import Foundation
@main struct EpisodeOrderCheck {
    static func main(){
        func ep(_ s:Int,_ e:Int,_ parent:String)->Channel{
            var c=Channel("S\(s) B\(e)","Series",URL(string:"https://example.invalid/series/\(parent)/\(s)-\(e).mp4")!,kind:.series)
            c.season=s;c.episode=e;c.parentID=parent;return c
        }
        let rows=[ep(1,1,"a"),ep(1,2,"a"),ep(2,1,"a"),ep(1,1,"b")]
        precondition(nextSeriesIndex(rows,current:0)==1)
        precondition(nextSeriesIndex(rows,current:1)==2)
        precondition(nextSeriesIndex(rows,current:2)==nil)
        precondition(nextSeriesIndex(rows,current:3)==nil)
        precondition(nextSeriesIndex(rows,current:-1)==nil)
        precondition(nextSeriesIndex([rows[0],rows[0]],current:0)==nil)
        precondition(nextSeriesIndex([rows[1],rows[0]],current:0)==nil)
        print("PASS forward episode order, next season, final episode, no other series, duplicate/invalid guard")
    }
}
