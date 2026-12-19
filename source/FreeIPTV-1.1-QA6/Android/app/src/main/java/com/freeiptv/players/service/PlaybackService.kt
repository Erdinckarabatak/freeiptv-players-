package com.freeiptv.players.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.freeiptv.players.FreeIptvApp
import com.freeiptv.players.MainActivity
import com.freeiptv.players.data.BackgroundMode
import com.freeiptv.players.data.WatchHistoryEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class TrackItem(
    val label: String,
    val groupIndex: Int,
    val trackIndex: Int,
    val isSelected: Boolean,
    val language: String?,
    val supported: Boolean,
    val group: androidx.media3.common.TrackGroup
)

data class PlaybackUiState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val currentUrl: String = "",
    val currentTitle: String = "",
    val error: String? = null,
    val retryMessage: String = "",
    val audioTracks: List<TrackItem> = emptyList(),
    val subtitleTracks: List<TrackItem> = emptyList(),
    val videoQualityBadge: String = "",
    val audioCodecBadge: String = ""
)

/**
 * Persistent Media3 MediaSessionService that keeps IPTV playback alive
 * in the background (with foreground notification & remote media keys).
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = SharedPlayerHolder.getOrCreate(applicationContext)
        val sessionIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionIntent)
            .build()
        SharedPlayerHolder.onNewPlayer = { replacement -> mediaSession?.setPlayer(replacement) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val bgMode = (application as? FreeIptvApp)?.prefs?.settings?.value?.backgroundMode
        val shouldKeep = bgMode == BackgroundMode.AUDIO_AND_PIP || bgMode == BackgroundMode.AUDIO_ONLY
        if (!shouldKeep || !SharedPlayerHolder.uiState.value.let { it.isPlaying || it.isBuffering }) {
            SharedPlayerHolder.stopAndRelease()
            stopSelf()
        }
    }

    override fun onDestroy() {
        SharedPlayerHolder.onNewPlayer = null
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }
}

@OptIn(UnstableApi::class)
object SharedPlayerHolder {
    @Volatile private var player: ExoPlayer? = null
    internal var onNewPlayer: ((ExoPlayer) -> Unit)? = null
    private var builtFor = ""
    private var trackPrefs:android.content.SharedPreferences?=null
    private var alternate: String? = null
    var lastErrorCode: Int? = null
        private set
    private val progress = LiveProgress()
    private var isLive = false
    private var generation = 0L
    private var pendingTask: Runnable? = null
    private var stabilityTask: Runnable? = null
    private var recovering = false
    // Playback lives beyond the Compose UI. The bookmark must too.
    private val historyScope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var bookmarkApp:FreeIptvApp?=null
    private var bookmark:WatchHistoryEntity?=null
    private var bookmarkTask:Runnable?=null
    private var bookmarkStarted=false
    private var lastBookmarkAt=0L
    private fun stopBookmarkTimer(){
        bookmarkTask?.let { handler.removeCallbacks(it) }
        bookmarkTask=null
    }
    private fun saveBookmark(finished:Boolean=false){
        val app=bookmarkApp ?: return
        val entry=bookmark ?: return
        val exo=player ?: return
        if(!bookmarkStarted || !app.prefs.settings.value.keepHistory || _uiState.value.currentUrl!=entry.streamUrl)return
        val duration=exo.duration.takeIf{it>0} ?: 0L
        val position=if(finished && duration>0)duration else exo.currentPosition.coerceAtLeast(0)
        if(duration<=0 || (exo.playbackState==Player.STATE_BUFFERING && !finished))return
        val at=maxOf(System.currentTimeMillis(),lastBookmarkAt+1)
        lastBookmarkAt=at
        val next=entry.copy(positionMs=position,durationMs=duration,watchedAtMs=at)
        historyScope.launch {
            runCatching { app.db.watchHistoryDao().saveIfNewer(next) }
        }
    }
    private fun startBookmarkTimer(exo:ExoPlayer){
        stopBookmarkTimer()
        if(bookmark==null || player!==exo)return
        bookmarkStarted=true
        val token=generation
        val task=object:Runnable {
            override fun run(){
                if(token!=generation || player!==exo || bookmarkTask!==this || !exo.isPlaying)return
                saveBookmark()
                handler.postDelayed(this,5_000L)
            }
        }
        bookmarkTask=task
        handler.postDelayed(task,5_000L)
    }
    private fun endBookmark(){
        saveBookmark();stopBookmarkTimer();bookmarkStarted=false;bookmark=null;bookmarkApp=null
    }
    private fun cancelStability() {
        stabilityTask?.let { handler.removeCallbacks(it) }
        stabilityTask = null
    }
    private fun watchStablePlayback(exo: ExoPlayer) {
        cancelStability()
        if (!isLive) return
        val token = generation
        progress.start(SystemClock.elapsedRealtime(), exo.currentPosition)
        val task = object : Runnable {
            override fun run() {
                if (token != generation || player !== exo || !exo.isPlaying || stabilityTask !== this) return
                if (progress.stalled(SystemClock.elapsedRealtime(), exo.currentPosition)) {
                    recover(exo, "Canlı yayın durdu. Yenile ile tekrar deneyin.", timedOut = true)
                } else {
                    handler.postDelayed(this, 1_000L)
                }
            }
        }
        stabilityTask = task
        handler.postDelayed(task, 1_000L)
    }
    private val handler = Handler(Looper.getMainLooper())

    private fun cancelPending() {
        pendingTask?.let { handler.removeCallbacks(it) }
        pendingTask = null
    }

    private fun schedule(exo: ExoPlayer, delayMs: Long, action: () -> Unit) {
        cancelPending()
        val token = generation
        val task = Runnable {
            pendingTask = null
            if (player === exo && token == generation && _uiState.value.currentUrl.isNotBlank()) action()
        }
        pendingTask = task
        handler.postDelayed(task, delayMs)
    }

    private fun watchBuffering(exo: ExoPlayer) {
        if (!exo.playWhenReady || exo.playbackState != Player.STATE_BUFFERING) return
        val buffered = exo.totalBufferedDuration
        schedule(exo, if (isLive) LiveProgress.STALL_MS else 15_000L) {
            if (exo.playWhenReady && exo.playbackState == Player.STATE_BUFFERING) {
                // Large playback buffers can still be filling successfully at five seconds.
                if (isLive && exo.totalBufferedDuration > buffered) {
                    watchBuffering(exo)
                    return@schedule
                }
                recover(exo, "Yayın zamanında açılamadı. Bağlantınızı kontrol edin.", timedOut = true)
            }
        }
    }

    private fun recover(exo: ExoPlayer, message: String, timedOut: Boolean = false) {
        if (recovering || _uiState.value.currentUrl.isBlank() || !exo.playWhenReady) return
        cancelPending()
        cancelStability()
        recovering = true
        val attempt = if (isLive) progress.nextAttempt() else null
        if (attempt != null) {
            val retryUrl = alternate
            _uiState.value = _uiState.value.copy(isPlaying = false, isBuffering = true, error = null,
                retryMessage = "Yeniden bağlanılıyor ($attempt/${LiveProgress.MAX_RETRIES})")
            schedule(exo, if (timedOut) 0L else attempt * 1_000L) {
                recovering = false
                if (exo.playWhenReady) {
                    if (retryUrl != null) alternate = exo.currentMediaItem?.localConfiguration?.uri?.toString()
                    reloadLive(exo, retryUrl)
                }
            }
        } else {
            exo.stop()
            recovering = false
            _uiState.value = _uiState.value.copy(isPlaying = false, isBuffering = false, error = message, retryMessage = "")
            Log.i("FreeIPTVPlayback", "Playback failed; retry limit reached")
        }
    }

    private fun reloadLive(exo: ExoPlayer, url: String? = null) {
        val item = exo.currentMediaItem ?: return
        // Recreate the live source even when the manifest URL is unchanged.
        exo.stop()
        exo.setMediaItem(if (url == null) item else item.buildUpon().setUri(url).build())
        exo.prepare()
        exo.play()
        watchBuffering(exo)
    }

    fun retry() {
        val exo = player ?: return
        if (_uiState.value.currentUrl.isBlank()) return
        generation++
        cancelPending()
        cancelStability()
        recovering = false
        progress.reset()
        _uiState.value = _uiState.value.copy(error = null, retryMessage = "", isBuffering = true)
        if (isLive) return reloadLive(exo)
        exo.prepare()
        exo.play()
        watchBuffering(exo)
    }

    private val _uiState = MutableStateFlow(PlaybackUiState())
    val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()

    fun getOrCreate(context: Context): ExoPlayer {
        player?.let { return it }
        synchronized(this) {
            player?.let { return it }
            val appCtx = context.applicationContext
            val app = appCtx as? FreeIptvApp
            val httpClient = app?.syncEngine?.httpClient ?: okhttp3.OkHttpClient()
            val prefs = app?.prefs?.settings?.value

            val dataSourceFactory = OkHttpDataSource.Factory(httpClient)
                .setUserAgent("VLC/3.0.20 LibVLC/3.0.20")
            val extractors = DefaultExtractorsFactory()
                .setConstantBitrateSeekingEnabled(true)
                .setTsExtractorTimestampSearchBytes(1500 * 188)
            val mediaSourceFactory = DefaultMediaSourceFactory(appCtx, extractors)
                .setDataSourceFactory(dataSourceFactory)

            val mode = prefs?.decoder ?: "auto"
            val cache = prefs?.buffer ?: "normal"
            builtFor = "$mode-$cache"
            val times = PlaybackOptions.timings(cache)
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(times[0], times[1], times[2], times[3])
                .build()

            val renderersFactory = DefaultRenderersFactory(appCtx).apply {
                setEnableDecoderFallback(true)
                setMediaCodecSelector { mime, secure, tunnel ->
                    val codecs = androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunnel)
                    if (!mime.startsWith("video/")) codecs else when (mode) {
                        "software" -> codecs.sortedByDescending { it.softwareOnly }
                        "hardware" -> codecs.sortedByDescending { it.hardwareAccelerated }
                        else -> codecs
                    }
                }
                setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            }

            val mediaAudioAttrs = AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.CONTENT_TYPE_MOVIE)
                .build()

            val exo = ExoPlayer.Builder(appCtx, renderersFactory)
                .setMediaSourceFactory(mediaSourceFactory)
                .setLoadControl(loadControl)
                .setAudioAttributes(mediaAudioAttrs, true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build()

            exo.videoChangeFrameRateStrategy = if (prefs?.afrEnabled != false) {
                C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
            } else {
                C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
            }
            exo.playWhenReady = true

            exo.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (isPlaying) {
                        cancelPending()
                        recovering = false
                        watchStablePlayback(exo)
                        startBookmarkTimer(exo)
                        _uiState.value = _uiState.value.copy(isPlaying = true, isBuffering = false, error = null, retryMessage = "")
                    } else {
                        cancelStability()
                        saveBookmark();stopBookmarkTimer()
                        _uiState.value = _uiState.value.copy(isPlaying = false)
                    }
                }
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (_uiState.value.currentUrl.isBlank()) return
                    when (playbackState) {
                        Player.STATE_BUFFERING -> {
                            _uiState.value = _uiState.value.copy(isBuffering = true)
                            cancelStability()
                            if (!recovering) watchBuffering(exo)
                        }
                        Player.STATE_READY -> {
                            cancelPending()
                            _uiState.value = _uiState.value.copy(isBuffering = false, retryMessage = "")
                        }
                        Player.STATE_ENDED -> {
                            saveBookmark(finished=true);stopBookmarkTimer()
                            cancelPending()
                            cancelStability()
                            if (isLive && exo.playWhenReady) recover(exo, "Canlı yayın sona erdi. Kanalı tekrar deneyin.")
                            else _uiState.value = _uiState.value.copy(isBuffering = false, retryMessage = "")
                        }
                        else -> Unit
                    }
                }
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!playWhenReady) {
                        if (isLive && recovering) {
                            _uiState.value = _uiState.value.copy(isBuffering = false, retryMessage = "")
                        }
                        cancelPending()
                        cancelStability()
                        recovering = false
                    } else if (exo.playbackState == Player.STATE_BUFFERING && !recovering) {
                        watchBuffering(exo)
                    } else if (isLive && exo.currentMediaItem != null &&
                        exo.playbackState in listOf(Player.STATE_IDLE, Player.STATE_ENDED) && !recovering) {
                        retry()
                    }
                }
                override fun onTracksChanged(tracks: Tracks) {
                    refreshTracks(tracks)
                }
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    lastErrorCode = error.errorCode
                    // Do not expose the original exception; it can contain credential-bearing URLs.
                    recover(exo, when (error.errorCode) {
                        androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                        androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED -> "Video çözücü bu yayını açamadı. Başka bir kalite deneyin."
                        else -> "Yayın açılamadı. İnternet bağlantısını veya yayın kaynağını kontrol edin."
                    })
                }
            })

            player = exo
            return exo
        }
    }

    fun play(context: Context, url: String, title: String, startPositionMs: Long = 0L, live: Boolean = false, xtream: Boolean = false, history:WatchHistoryEntity?=null) {
        endBookmark()
        generation++
        cancelPending()
        cancelStability()
        recovering = false
        isLive = live
        progress.reset()
        lastErrorCode = null
        val options = (context.applicationContext as FreeIptvApp).prefs.settings.value
        trackPrefs=context.applicationContext.getSharedPreferences("track_preferences",0)
        val sources = PlaybackOptions.sources(url,live && xtream,options.liveFormat)
        alternate = sources.second
        val old = player?.takeIf { builtFor != "${options.decoder}-${options.buffer}" }
        if (old != null) { old.stop(); player = null }
        val exo = getOrCreate(context)
        if (old != null) {
            exo.volume = old.volume
            onNewPlayer?.invoke(exo)
            old.release()
        }
        // Ensure foreground PlaybackService is started so background playback stays alive
        runCatching {
            context.startService(Intent(context, PlaybackService::class.java))
        }
        val item = MediaItem.Builder()
            .setUri(sources.first)
            .setMediaId(java.util.UUID.randomUUID().toString())
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
            .build()
        exo.stop()
        exo.clearMediaItems()
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .clearOverrides()
            .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setPreferredAudioLanguages(*context.getSharedPreferences("track_preferences",0).getString("audio","tr,tur,en").orEmpty().split(",").toTypedArray())
            .setPreferredTextLanguage(context.getSharedPreferences("track_preferences",0).getString("subtitle",null))
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT,context.getSharedPreferences("track_preferences",0).getBoolean("subtitle_off",false))
            .build()
        if(!live && history!=null) {
            bookmarkApp=context.applicationContext as FreeIptvApp
            bookmark=history.takeIf{it.streamUrl==url}
        }
        _uiState.value = PlaybackUiState(currentUrl = url, currentTitle = title, isBuffering = true)
        exo.setMediaItem(item, startPositionMs)
        exo.prepare()
        exo.play()
        watchBuffering(exo)
    }

    fun setAfr(enabled: Boolean) {
        player?.videoChangeFrameRateStrategy = if (enabled) {
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
        } else {
            C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        player?.playbackParameters = PlaybackParameters(speed.coerceIn(0.5f, 2.0f))
    }

    fun selectTrack(type: Int, item: TrackItem?): Boolean {
        val exo = player ?: return false
        val builder = exo.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
        if (item != null) {
            // A manifest can change while the menu is open. Never use a stale group index.
            val group = exo.currentTracks.groups.firstOrNull {
                it.type == type && it.mediaTrackGroup == item.group
            } ?: return false
            if (item.trackIndex !in 0 until group.length || !group.isTrackSupported(item.trackIndex, true)) return false
            builder.setTrackTypeDisabled(type, false)
            builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, item.trackIndex))
        } else {
            builder.setTrackTypeDisabled(type, type == C.TRACK_TYPE_TEXT)
        }
        exo.trackSelectionParameters = builder.build()
        val prefs = trackPrefs
        if(type==C.TRACK_TYPE_AUDIO && !item?.language.isNullOrBlank())prefs?.edit()?.putString("audio",item!!.language)?.apply()
        if(type==C.TRACK_TYPE_TEXT) prefs?.edit()?.putBoolean("subtitle_off",item==null)?.apply {
            if(item==null)remove("subtitle") else if(!item.language.isNullOrBlank())putString("subtitle",item.language)
        }?.apply()
        return true
    }

    fun togglePlayPause() {
        val exo = player ?: return
        if (_uiState.value.error != null) retry()
        else if (exo.playWhenReady) exo.pause() else exo.play()
    }

    fun seekBy(deltaMs: Long) {
        val exo = player ?: return
        val dur = exo.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (exo.currentPosition + deltaMs).coerceIn(0L, dur)
        exo.seekTo(target)
    }

    fun currentPositionMs(): Long = player?.currentPosition?.coerceAtLeast(0L) ?: 0L

    fun durationMs(): Long = player?.duration?.takeIf { it > 0L } ?: 0L

    fun stopPlayback() {
        endBookmark()
        generation++
        cancelPending()
        cancelStability()
        recovering = false
        alternate = null
        _uiState.value = PlaybackUiState()
        player?.stop()
        player?.clearMediaItems()
        _uiState.value = _uiState.value.copy(isPlaying = false, isBuffering = false, currentUrl = "", error = null)
    }

    fun stopAndRelease() {
        endBookmark()
        generation++
        cancelPending()
        cancelStability()
        recovering = false
        alternate = null
        _uiState.value = PlaybackUiState()
        player?.stop()
        player?.release()
        player = null
        _uiState.value = PlaybackUiState()
    }

    private fun refreshTracks(tracks: Tracks) {
        val audio = mutableListOf<TrackItem>()
        val subs = mutableListOf<TrackItem>()
        var vBadge = ""
        var aBadge = ""
        tracks.groups.forEachIndexed { gIdx, group ->
            for (tIdx in 0 until group.length) {
                val fmt = group.getTrackFormat(tIdx)
                val label = fmt.label.orEmpty().trim()
                val selected = group.isTrackSelected(tIdx)
                if (group.type == C.TRACK_TYPE_VIDEO && selected && fmt.height > 0) {
                    val res = when {
                        fmt.height >= 2100 -> "4K"
                        fmt.height >= 1000 -> "1080p"
                        fmt.height >= 700 -> "720p"
                        else -> "${fmt.height}p"
                    }
                    val fps = if (fmt.frameRate > 1f) " ${fmt.frameRate.toInt()}fps" else ""
                    vBadge = "$res$fps"
                } else if (group.type == C.TRACK_TYPE_AUDIO) {
                    val ch = when {
                        fmt.channelCount == 6 -> " 5.1"
                        fmt.channelCount == 8 -> " 7.1"
                        fmt.channelCount > 2 -> " ${fmt.channelCount}ch"
                        else -> ""
                    }
                    audio.add(TrackItem("$label$ch".trim(), gIdx, tIdx, selected, fmt.language,
                        group.isTrackSupported(tIdx, true), group.mediaTrackGroup))
                    if (selected) {
                        val codec = when {
                            fmt.sampleMimeType?.contains("eac3") == true -> "DD+"
                            fmt.sampleMimeType?.contains("ac3") == true -> "AC3"
                            fmt.sampleMimeType?.contains("mp4a") == true -> "AAC"
                            else -> "Audio"
                        }
                        aBadge = "$codec$ch"
                    }
                } else if (group.type == C.TRACK_TYPE_TEXT) {
                    subs.add(TrackItem(label, gIdx, tIdx, selected, fmt.language,
                        group.isTrackSupported(tIdx, true), group.mediaTrackGroup))
                }
            }
        }
        _uiState.value = _uiState.value.copy(
            audioTracks = audio,
            subtitleTracks = subs,
            videoQualityBadge = vBadge,
            audioCodecBadge = aBadge
        )
    }
}
