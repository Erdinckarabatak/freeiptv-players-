package com.freeiptv.players
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.freeiptv.players.data.*
import com.freeiptv.players.service.adjacentLiveIndex
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File
class DeckCheck93:ComponentActivity(){
 override fun onCreate(state:Bundle?){
  super.onCreate(state)
  check(BuildConfig.DEBUG && BuildConfig.SYNC_LAB && BuildConfig.APPLICATION_ID.endsWith(".lab91"))
  val app=application as FreeIptvApp
  val log=File(filesDir,"qa93");log.writeText("")
  lifecycleScope.launch{
   try{
    val base="http://10.0.2.2:18991/lists/main.m3u"
    check(artworkUrl("logos/provider.png",base)=="http://10.0.2.2:18991/lists/logos/provider.png")
    check(artworkUrl("/provider.png",base)=="http://10.0.2.2:18991/provider.png")
    check(artworkUrl("//10.0.2.2:18991/provider.png",base)=="http://10.0.2.2:18991/provider.png")
    check(artworkUrl("file:///private/logo.png",base)=="" && artworkUrl("null",base)=="")
    log.appendText("PASS artwork valid URLs and neutral fallback inputs\n")
    check(adjacentLiveIndex(0,-1,3)==2 && adjacentLiveIndex(2,1,3)==0)
    log.appendText("PASS manual channel navigation wraparound\n")
    withContext(Dispatchers.IO){
      val dao=app.db.channelDao()
      app.db.playlistDao().insert(PlaylistEntity(id=1,name="QA93",type=SourceType.M3U,url=base,isActive=true,lastSyncMs=System.currentTimeMillis()))
      val rows=(1..805).map{i->ChannelEntity(id=i.toLong(),playlistId=1,kind=MediaKind.LIVE,streamId=i.toString(),name="QA "+i.toString().padStart(4,'0'),searchName="qa $i",groupName="Local",streamUrl="http://10.0.2.2:18992/test.mkv?channel=$i",isFavorite=true)}
      dao.insertAll(rows)
      check(dao.observeFavorites(1).first().size==805)
      val reverse=rows.reversed()
      val raw=FavoriteOrder.update(FavoriteOrder.update("{}","Other",rows.take(2)),"Misafir",reverse)
      val prefs=app.getSharedPreferences("freeiptv_prefs",0)
      prefs.edit().putString("favorite_orders",raw).commit()
      check(FavoriteOrder.sort(rows,FavoriteOrder.read(raw,"Misafir")).map{it.id}==reverse.map{it.id})
      check(FavoriteOrder.read(raw,"Other")==rows.take(2).map(FavoriteOrder::key))
      val file=File(cacheDir,"qa93.fiptv")
      val uri=android.net.Uri.fromFile(file)
      PersonalBackup.write(app,uri,"QA93-only-test")
      prefs.edit().remove("favorite_orders").commit()
      PersonalBackup.restore(app,uri,"QA93-only-test")
      val restored=prefs.getString("favorite_orders","{}")!!
      check(FavoriteOrder.read(restored,"Misafir")==reverse.map(FavoriteOrder::key))
      check(FavoriteOrder.read(restored,"Other")==rows.take(2).map(FavoriteOrder::key))
      check(dao.observeFavorites(1).first().size==805)
      file.delete()
    }
    log.appendText("PASS 805 favorites no truncation, portable encrypted backup order restored, profile isolation\nFINISHED\n")
   }catch(t:Throwable){log.appendText("FAIL "+t.javaClass.simpleName+" "+t.stackTrace.filter{it.className.contains("com.freeiptv")}.take(4).joinToString{it.fileName+":"+it.lineNumber})}
   finish()
  }
 }
}
