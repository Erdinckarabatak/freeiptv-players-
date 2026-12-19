package com.freeiptv.players
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.freeiptv.players.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File

class CompactCloudCheck96:ComponentActivity(){
 override fun onCreate(state:Bundle?){
  super.onCreate(state)
  check(BuildConfig.DEBUG && BuildConfig.SYNC_LAB && BuildConfig.APPLICATION_ID.endsWith(".lab91"))
  val app=application as FreeIptvApp
  val out=File(filesDir,"compact96")
  out.writeText("")
  fun note(s:String){out.appendText(s+"\n")}
  lifecycleScope.launch(Dispatchers.IO){
   try{
    check(!app.cloud.status.value.signed)
    val db=app.db.openHelper.writableDatabase
    fun count(table:String):Int=db.query("SELECT COUNT(*) FROM "+table).use{it.moveToFirst();it.getInt(0)}
    check(count("playlists")==0)
    val id=app.db.playlistDao().insert(PlaylistEntity(id=1,name="Lab",type=SourceType.XTREAM,url="https://example.invalid",username="demo",password="qa-test",isActive=true,lastSyncMs=1234))
    val file=app.db.playlistDao().insert(PlaylistEntity(id=2,name="File",type=SourceType.M3U,url="",lastSyncMs=1234))
    val reload=app.db.playlistDao().insert(PlaylistEntity(id=3,name="Reload",type=SourceType.M3U,url="http://10.0.2.2:18996/playlist.m3u",lastSyncMs=1234))
    fun row(i:Int,kind:MediaKind,star:Boolean=false,list:Long=id)=ChannelEntity(id=i.toLong(),playlistId=list,kind=kind,streamId=i.toString(),name="Item "+i,searchName="item "+i,groupName="Group",streamUrl="https://example.invalid/"+kind.name.lowercase()+"/demo/qa/"+i+".mp4",logoUrl="https://example.invalid/logo/"+i,isFavorite=star)
    val live=row(1,MediaKind.LIVE);val fav=row(2,MediaKind.MOVIE,true);val movie=row(3,MediaKind.MOVIE);val series=row(4,MediaKind.SERIES)
    val fileMovie=row(5,MediaKind.MOVIE,list=file)
    val secondFavorite=row(6,MediaKind.MOVIE)
    val cachedLive=row(7,MediaKind.LIVE,list=reload).copy(streamUrl="http://10.0.2.2:18996/live/1.m3u8")
    val profileExtras=org.json.JSONObject().put("Other",org.json.JSONObject().put("list",id).put("starRefs",org.json.JSONArray().put(org.json.JSONArray().put(id).put("MOVIE").put(secondFavorite.streamUrl))))
    app.getSharedPreferences("freeiptv_prefs",android.content.Context.MODE_PRIVATE).edit().putString("sync_profiles",profileExtras.toString()).commit()
    val all=listOf(live,fav,movie,series,fileMovie,secondFavorite,cachedLive)+(10..5009).map{row(it,MediaKind.MOVIE)}
    for(batch in all.chunked(300))app.db.channelDao().insertAll(batch)
    app.db.watchHistoryDao().upsert(WatchHistoryEntity("Misafir",movie.streamUrl,movie.id,movie.name,movie.kind,positionMs=88000))
    app.db.watchHistoryDao().upsert(WatchHistoryEntity("Misafir","https://example.invalid/series/demo/qa/73.mp4",series.id,"Item 4 · S2 B3",series.kind,positionMs=73000))
    app.prefs.setAutoRefresh(false)
    val full=PersonalBackup.snapshot(app)
    val compact=PersonalBackup.snapshot(app,rebuildCatalog=true)
    check(compact.size<full.size/10)
    check(PersonalBackup.cloudInfo(compact).compact)
    check(count("channels")==all.size)
    PersonalBackup.loadSnapshot(app,compact,preserveArtwork=true)
    check(count("channels")==all.size)
    check(app.db.playlistDao().getById(id)?.lastSyncMs==1234L)
    note("PASS existing device reload preserves local full catalog")
    db.execSQL("DELETE FROM watch_history");db.execSQL("DELETE FROM channels");db.execSQL("DELETE FROM playlists")
    PersonalBackup.loadSnapshot(app,compact,preserveArtwork=false)
    check(count("channels")==7 && count("playlists")==3)
    check(app.db.playlistDao().getById(id)?.password=="qa-test" && app.db.playlistDao().getById(id)?.lastSyncMs==0L)
    check(app.db.channelDao().getFavoriteUrls(id)==listOf(fav.streamUrl))
    check(app.db.watchHistoryDao().forProfile("Misafir").first().map{it.positionMs}.toSet()==setOf(88000L,73000L))
    note("PASS new device: 3 lists, offline movie, live, active/inactive stars, 88/73-second progress and provider credentials")
    check(app.db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM channels WHERE id=6").use{it.moveToFirst();it.getInt(0)}==1)
    val source=app.db.playlistDao().getById(reload)!!
    check(source.lastSyncMs==0L)
    check(app.syncEngine.syncPlaylist(source).getOrThrow()==2)
    check(app.db.playlistDao().getById(reload)!!.lastSyncMs>0L)
    check(count("channels")==8)
    note("PASS provider refresh reconstructs omitted movie after cloud restore")
    PersonalBackup.restoreLocalGuest(app,full)
    check(count("channels")==all.size)
    note("PASS legacy full device backup; full bytes="+full.size+" compact bytes="+compact.size)
    note("FINISHED")
   }catch(t:Throwable){note("FAIL "+t.javaClass.simpleName+" "+t.message+" "+t.stackTrace.filter{it.className.contains("com.freeiptv")}.take(5).joinToString{it.fileName+":"+it.lineNumber})}
  }
 }
}
