package com.freeiptv.players.service

import androidx.media3.common.Player
import com.freeiptv.players.data.EpisodeItem

/** Only the next distinct, forward episode from the currently loaded series. */
internal fun nextSeriesEpisode(episodes:List<EpisodeItem>,url:String):EpisodeItem? {
    val current=episodes.indexOfFirst{it.streamUrl==url}
    if(current<0)return null
    val prev=episodes[current]
    return episodes.getOrNull(current+1)?.takeIf{
        it.streamUrl!=url && (it.season>prev.season || (it.season==prev.season && it.episodeNum>prev.episodeNum))
    }
}

/** Captures one media item; an ended event from an old item cannot advance a new one. */
internal class EpisodeEndListener(
    private val player:Player,
    val mediaId:String?,
    private val onEnd:()->Unit
):Player.Listener {
    private var handled=false
    override fun onPlaybackStateChanged(state:Int){
        if(handled || mediaId==null || state!=Player.STATE_ENDED || player.currentMediaItem?.mediaId!=mediaId)return
        if(player.playerError!=null)return
        handled=true
        onEnd()
    }
}
