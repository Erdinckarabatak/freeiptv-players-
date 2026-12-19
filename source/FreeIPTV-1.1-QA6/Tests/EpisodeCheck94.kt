package com.freeiptv.players

import android.os.Bundle
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.freeiptv.players.data.EpisodeItem
import com.freeiptv.players.service.EpisodeEndListener
import com.freeiptv.players.service.nextSeriesEpisode
import kotlinx.coroutines.*
import java.io.File

class EpisodeCheck94:ComponentActivity(){
 override fun onCreate(state:Bundle?){
  super.onCreate(state)
  check(BuildConfig.DEBUG && BuildConfig.SYNC_LAB && BuildConfig.APPLICATION_ID.endsWith(".lab91"))
  val log=File(filesDir,"qa94");log.writeText("")
  lifecycleScope.launch{
   val exo=ExoPlayer.Builder(this@EpisodeCheck94).build()
   try{
    val file=File(cacheDir,"qa94-clip.mkv")
    assets.open("background-test.mkv").use{input->file.outputStream().use{input.copyTo(it)}}
    val uri=Uri.fromFile(file).toString()
    val episodes=listOf(EpisodeItem(1,1,"S1 B1","$uri?episode=1"),
        EpisodeItem(1,2,"S1 B2","$uri?episode=2"),EpisodeItem(2,1,"S2 B1","$uri?episode=3"))
    check(nextSeriesEpisode(episodes,episodes[0].streamUrl)==episodes[1])
    check(nextSeriesEpisode(episodes,episodes[1].streamUrl)==episodes[2])
    check(nextSeriesEpisode(episodes,episodes[2].streamUrl)==null)
    check(nextSeriesEpisode(episodes,"unknown")==null)
    check(nextSeriesEpisode(listOf(episodes[0],episodes[0]),episodes[0].streamUrl)==null)
    check(nextSeriesEpisode(episodes.reversed(),episodes[2].streamUrl)==null)
    log.appendText("PASS next episode, next season, final episode, duplicate and unknown URL guards\n")
    suspend fun ended(ep:EpisodeItem,enabled:Boolean):EpisodeItem?{
      var count=0;var next:EpisodeItem?=null
      val id=java.util.UUID.randomUUID().toString()
      // Each distinct MediaItem plays the same synthetic local clip with its own identity.
      exo.setMediaItem(MediaItem.Builder().setUri(uri).setMediaId(id).build())
      val listener=EpisodeEndListener(exo,id){
        count++
        if(enabled)next=nextSeriesEpisode(episodes,ep.streamUrl)
      }
      val stale=EpisodeEndListener(exo,"old-generation"){error("stale ended event")}
      exo.addListener(listener);exo.addListener(stale)
      try{
        exo.prepare();exo.play()
        withTimeout(20000){while(exo.duration<=0 || exo.playbackState!=Player.STATE_READY)delay(100)}
        exo.seekTo((exo.duration-1200).coerceAtLeast(0))
        withTimeout(12000){while(count==0)delay(100)}
        check(exo.playbackState==Player.STATE_ENDED)
        listener.onPlaybackStateChanged(Player.STATE_ENDED)
        check(count==1)
        return next
      }finally{exo.removeListener(listener);exo.removeListener(stale)}
    }
    check(ended(episodes[0],true)==episodes[1]);log.appendText("PASS real playback end: S1 B1 -> S1 B2\n")
    check(ended(episodes[1],true)==episodes[2]);log.appendText("PASS real playback end: S1 B2 -> S2 B1\n")
    check(ended(episodes[2],true)==null);log.appendText("PASS final episode stops\n")
    check(ended(episodes[0],false)==null);log.appendText("PASS autoplay OFF stops; duplicate/stale events ignored\nFINISHED\n")
   }catch(t:Throwable){log.appendText("FAIL "+t.javaClass.simpleName+" "+t.stackTrace.filter{it.className.contains("com.freeiptv")}.take(4).joinToString{it.fileName+":"+it.lineNumber})}
   finally{exo.release();finish()}
  }
 }
}
