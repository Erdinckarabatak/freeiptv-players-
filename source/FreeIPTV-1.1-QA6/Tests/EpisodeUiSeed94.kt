package com.freeiptv.players

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.freeiptv.players.data.*
import kotlinx.coroutines.*

/** Isolated emulator UI fixture. Never run against the production package. */
class EpisodeUiSeed94:ComponentActivity(){
 override fun onCreate(state:Bundle?){
  super.onCreate(state)
  check(BuildConfig.DEBUG && BuildConfig.SYNC_LAB && BuildConfig.APPLICATION_ID.endsWith(".lab91"))
  val app=application as FreeIptvApp
  lifecycleScope.launch{
   app.prefs.setAutoRefresh(false);app.prefs.setOption("auto_next",true)
   getSharedPreferences("notification_permission",MODE_PRIVATE).edit().putBoolean("checked",true).apply()
   val base="http://10.0.2.2:18994"
   withContext(Dispatchers.IO){
    app.db.playlistDao().insert(PlaylistEntity(id=1,name="QA94",type=SourceType.XTREAM,url=base,username="qa",password="local",isActive=true,lastSyncMs=System.currentTimeMillis()))
    app.db.channelDao().insertAll(listOf(
      ChannelEntity(id=1,playlistId=1,kind=MediaKind.SERIES,streamId="4",name="QA Dizi",searchName="qa dizi",groupName="QA",streamUrl="$base/series/qa/local/4"),
      ChannelEntity(id=2,playlistId=1,kind=MediaKind.LIVE,streamId="1",name="QA Kanal 1",searchName="qa kanal 1",groupName="QA",streamUrl="$base/live/1.mp4"),
      ChannelEntity(id=3,playlistId=1,kind=MediaKind.LIVE,streamId="2",name="QA Kanal 2",searchName="qa kanal 2",groupName="QA",streamUrl="$base/live/2.mp4")
    ))
   }
   startActivity(Intent(this@EpisodeUiSeed94,MainActivity::class.java));finish()
  }
 }
}
