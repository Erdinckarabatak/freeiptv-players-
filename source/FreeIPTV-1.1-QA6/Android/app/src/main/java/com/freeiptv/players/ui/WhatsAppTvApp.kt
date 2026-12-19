package com.freeiptv.players.ui

import android.view.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import coil.compose.AsyncImage
import com.freeiptv.players.BuildConfig
import com.freeiptv.players.FreeIptvApp
import com.freeiptv.players.data.*
import com.freeiptv.players.service.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun Modifier.scrollingMediaTitle(): Modifier = basicMarquee(
    iterations = Int.MAX_VALUE,
    initialDelayMillis = 1_200,
    repeatDelayMillis = 1_200,
    velocity = 32.dp
)

enum class NavTab(val icon: ImageVector, val label: String) {
    HOME(Icons.Rounded.Home, "Ana Sayfa"),
    LIVE(Icons.Rounded.LiveTv, "Canlı TV"),
    GUIDE(Icons.Rounded.ViewTimeline, "Rehber"),
    SPORTS(Icons.Rounded.EmojiEvents, "Spor"),
    MOVIES(Icons.Rounded.Theaters, "Filmler"),
    SERIES(Icons.Rounded.Subscriptions, "Diziler"),
    FAVORITES(Icons.Rounded.Star, "Favoriler"),
    RECENT(Icons.Rounded.History, "Son"),
    QR_ADD(Icons.Rounded.QrCode2, "Ekle"),
    SETTINGS(Icons.Rounded.Settings, "Ayarlar")
}

internal val SPORTS_REGEX = Regex("(bein\\s*sport|s\\s*sport|tivibu\\s*spor|trt\\s*spor|exxen\\s*spor|eurosport|sky\\s*sport|\\bspor\\b|\\bsports?\\b|\\bma[çc]\\b|\\bnba\\b|\\bufc\\b|\\bf1\\b|\\bdazn\\b|premier\\s*league|bundesliga|laliga|futbol|football)", RegexOption.IGNORE_CASE)

@Composable
fun WhatsAppTvApp(
    isInPipMode: Boolean,
    digitOverlay: String = "",
    jumpToChannelNumber: Int? = null,
    onChannelJumpHandled: () -> Unit = {},
    channelStepEvent: Pair<Long, Int>? = null,
    onChannelStepHandled: () -> Unit = {},
    onRequestPip: () -> Unit,
    onFullscreenChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val app = context.applicationContext as FreeIptvApp
    val scope = rememberCoroutineScope()

    val settings by app.prefs.settings.collectAsState()
    val playbackState by SharedPlayerHolder.uiState.collectAsState()
    val recordingState by RecordingService.status.collectAsState()
    val activePlaylist by app.db.playlistDao().observeActive().collectAsState(initial = null)
    val appliedLibrary by app.cloud.libraryChange.collectAsState()
    val allPlaylists by app.db.playlistDao().observeAll().collectAsState(initial = emptyList())
    val historyDao = app.db.watchHistoryDao()
    val owner = app.prefs.profileOwner(settings.activeProfile.takeUnless { it=="Profil Ekle" || it.isBlank() } ?: if(settings.language==AppLang.EN) "Guest" else "Misafir")
    val suppressed=remember(settings.hiddenGroups){settings.hiddenGroups.filter{it.startsWith("station:")}.toSet()}
    val recentHistory = key(owner, settings.keepHistory) {
        if (!settings.keepHistory) emptyList() else {
            val entries by remember(owner) { historyDao.forProfile(owner) }.collectAsState(initial = emptyList())
            remember(entries,settings.hiddenGroups) { entries.filterNot { "${it.kind.name}:${it.groupName}" in settings.hiddenGroups || (it.kind==MediaKind.LIVE && suppressed.isNotEmpty() && visibilityKey(it.streamUrl) in suppressed) } }
        }
    }
    val scheduledTasks by app.db.scheduledTaskDao().observeAll().collectAsState(initial = emptyList())

    var activeTab by remember { mutableStateOf(NavTab.HOME) }
    val liveGrid = rememberLazyGridState()
    val tvFocus = remember(owner) { TvBrowseFocus() }
    var searching by remember { mutableStateOf(false) }
    val vodSurface = remember { FocusRequester() }
    var searchQuery by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf("Tümü") }
    var fullscreen by remember { mutableStateOf(false) }
    var showFullscreenChannels by remember { mutableStateOf(false) }
    var startAddWithQr by remember { mutableStateOf(true) }
    LaunchedEffect(fullscreen) {
        onFullscreenChanged(fullscreen)
        if (!fullscreen) showFullscreenChannels = false
    }
    var showTracksDialog by remember { mutableStateOf(false) }
    var tracksDialogTab by remember { mutableStateOf("AUDIO") }
    var isGlobalMuted by remember { mutableStateOf(false) }
    var manageProfiles by remember { mutableStateOf(false) }
    var showProfileDialog by remember { mutableStateOf(true) }
    var selectedQualityLabel by remember { mutableStateOf("Oto") }
    var showQualityDialog by remember { mutableStateOf(false) }
    var showScreenShareDialog by remember { mutableStateOf(false) }
    var showEpgDialog by remember { mutableStateOf(false) }
    var epgItems by remember { mutableStateOf<List<Triple<String, String, String>>>(emptyList()) }
    var epgLoading by remember { mutableStateOf(false) } // "AUDIO" or "SUB"
    var showCategoryManager by remember { mutableStateOf(false) }
    var showVideoOverlay by remember { mutableStateOf(true) }
    var overlayNonce by remember { mutableIntStateOf(0) }
    var syncStatus by remember { mutableStateOf<String?>(null) }

    var currentChannel by remember { mutableStateOf<ChannelEntity?>(null) }
    val isLive = currentChannel?.kind == MediaKind.LIVE
    AutomaticUpdateNotice(app, settings.language == AppLang.EN, fullscreen || showProfileDialog || playbackState.isPlaying || playbackState.isBuffering)
    fun wakeControls() {
        showVideoOverlay = true
        overlayNonce++
    }

    var focusAudio by remember { mutableStateOf(false) }
    val audioButton = remember { FocusRequester() }
    val trackButtons: @Composable () -> Unit = {
        val english = settings.language == AppLang.EN
        Box(Modifier.focusRequester(audioButton)) {
            ActionPill((if (english) "Audio" else "Ses") + " · ${playbackState.audioTracks.size}") {
                tracksDialogTab = "AUDIO"
                showTracksDialog = true
            }
        }
        LaunchedEffect(focusAudio) {
            if (focusAudio) {
                withFrameNanos { }
                audioButton.requestFocus()
                focusAudio = false
            }
        }
        ActionPill((if (english) "CC Subtitles" else "CC Altyazı") + " · ${playbackState.subtitleTracks.size}") {
            tracksDialogTab = "SUB"
            showTracksDialog = true
        }
    }

    LaunchedEffect(overlayNonce, showTracksDialog, if (isLive) true else playbackState.isPlaying, isLive, fullscreen) {
        if (showTracksDialog) return@LaunchedEffect
        if (isLive) {
            showVideoOverlay = true
            delay(5_000L)
            showVideoOverlay = false
        } else if (playbackState.isPlaying) {
            delay(3500L)
            showVideoOverlay = false
        } else {
            showVideoOverlay = true
        }
    }

    var previousChannel by remember { mutableStateOf<ChannelEntity?>(null) }
    var detailChannel by remember { mutableStateOf<ChannelEntity?>(null) }
    var seriesEpisodes by remember { mutableStateOf<List<EpisodeItem>>(emptyList()) }
    var cacheMessage by remember { mutableStateOf<String?>(null) }

    val playlistId = activePlaylist?.id ?: -1L
    LaunchedEffect(playlistId) {
        if (playlistId > 0L) {
            withContext(Dispatchers.IO) {
                runCatching { app.db.channelDao().healMisclassifiedMovies() }
            }
        }
    }
    val moviesRaw by remember(playlistId) {
        app.db.channelDao().observeLatestByKind(playlistId, MediaKind.MOVIE, 160)
    }.collectAsState(initial = emptyList())
    val seriesRaw by remember(playlistId) {
        app.db.channelDao().observeLatestByKind(playlistId, MediaKind.SERIES, 160)
    }.collectAsState(initial = emptyList())
    val hiddenLiveGroups = remember(settings.hiddenGroups) {
        settings.hiddenGroups.filter { it.startsWith("LIVE:") }.map { it.removePrefix("LIVE:") }.toSet()
    }
    val homeSports by remember(playlistId, hiddenLiveGroups) {
        val dao = app.db.channelDao()
        if (hiddenLiveGroups.size <= 900) {
            dao.observeSports(playlistId, hiddenLiveGroups.toList(), 1500)
        } else {
            dao.observeSports(playlistId, emptyList(), Int.MAX_VALUE)
                .map { channels -> channels.asSequence().filterNot { it.groupName in hiddenLiveGroups }.take(1500).toList() }
        }
    }.collectAsState(initial = emptyList())
    val visibleSports = remember(homeSports, hiddenLiveGroups,suppressed) {
        homeSports.filterNot { it.groupName in hiddenLiveGroups || it.stationHidden(suppressed) }
    }
    fun visible(items:List<ChannelEntity>) = items.filterNot { "${it.kind.name}:${it.groupName}" in settings.hiddenGroups || it.stationHidden(suppressed) }
    val homeMovies = remember(moviesRaw,settings.hiddenGroups){visible(moviesRaw)}
    val homeSeries = remember(seriesRaw,settings.hiddenGroups){visible(seriesRaw)}
    val continueWatching = remember(recentHistory) {
        recentHistory.asSequence().filter { it.kind != MediaKind.LIVE && it.positionMs > 0 && !it.finished() }.take(30).toList()
    }
    val currentKind = when (activeTab) {
        NavTab.MOVIES -> MediaKind.MOVIE
        NavTab.SERIES -> MediaKind.SERIES
        else -> MediaKind.LIVE
    }

    val allGroups by remember(playlistId, currentKind) {
        app.db.channelDao().observeGroups(playlistId, currentKind)
    }.collectAsState(initial = emptyList())

    val hiddenForKind = remember(settings.hiddenGroups, currentKind) {
        val prefix = "${currentKind.name}:"
        settings.hiddenGroups.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toHashSet()
    }

    val groups = remember(allGroups, hiddenForKind) {
        allGroups.filter { it !in hiddenForKind }
    }

    val rawChannels by remember(playlistId, activeTab, selectedGroup, searchQuery, groups.isEmpty(), hiddenForKind) {
        val folded = foldSearch(searchQuery.trim())
        when {
            folded.isNotEmpty() -> app.db.channelDao().searchAll(playlistId, folded)
            activeTab == NavTab.FAVORITES -> app.db.channelDao().observeFavorites(playlistId)
            selectedGroup != "Tümü" -> app.db.channelDao().observeByKindAndGroup(playlistId, currentKind, selectedGroup)

            hiddenForKind.isNotEmpty() && groups.isEmpty() -> kotlinx.coroutines.flow.flowOf(emptyList())
            else -> app.db.channelDao().observeByKind(playlistId, currentKind)
        }
    }.collectAsState(initial = emptyList())

    val channels = remember(rawChannels, settings.sortMode, settings.hiddenGroups, activeTab) {
        val visible = visible(when (activeTab) {
            NavTab.FAVORITES -> rawChannels
            NavTab.SPORTS -> rawChannels.filter { SPORTS_REGEX.containsMatchIn("${it.name} ${it.groupName}") }
            else -> rawChannels
        })
        when (settings.sortMode) {
            SortMode.NAME_ASC -> visible.sortedBy { it.searchName }
            SortMode.NAME_DESC -> visible.sortedByDescending { it.searchName }
            SortMode.NEWEST -> visible.sortedByDescending { it.id }
            SortMode.DEFAULT -> visible
        }
    }

    // Startup stays clean & silent; user chooses which Live channel to open.

    var mainPlayer by remember { mutableStateOf(SharedPlayerHolder.getOrCreate(context)) }
    LaunchedEffect(suppressed) {
        if(currentChannel?.stationHidden(suppressed)==true){SharedPlayerHolder.stopPlayback();currentChannel=null;fullscreen=false}
        if(previousChannel?.stationHidden(suppressed)==true) previousChannel=null
    }
    var mediaOwner by remember { mutableStateOf(owner) }
    var previewAudible by remember(currentChannel?.streamUrl,fullscreen) { mutableStateOf(false) }
    LaunchedEffect(owner) {
        if (mediaOwner != owner) {
            SharedPlayerHolder.stopPlayback()
            currentChannel = null
            previousChannel = null
            seriesEpisodes = emptyList()
            detailChannel = null
            fullscreen = false
            mediaOwner = owner
        }
    }
    LaunchedEffect(owner, settings.expireHistory, showProfileDialog) {
        if (settings.expireHistory && !showProfileDialog) {
            while (true) {
                historyDao.expire(owner, System.currentTimeMillis() - 30L * 86400000L)
                delay(3600000L)
            }
        }
    }
    val previewMuted = settings.quietPreview && !previewAudible && currentChannel?.kind == MediaKind.LIVE && !fullscreen && !isInPipMode
    LaunchedEffect(mainPlayer, previewMuted, isGlobalMuted) {
        mainPlayer.volume = if (isGlobalMuted || previewMuted) 0f else 1f
    }

    LaunchedEffect(fullscreen, isLive, showVideoOverlay) {
        if (tvMode && fullscreen && !isLive && !isInPipMode) vodSurface.requestFocus()
    }

    var pendingResumePrompt by remember { mutableStateOf<Triple<ChannelEntity, String, Long>?>(null) }
    var pendingResumeTitle by remember { mutableStateOf("") }

    fun launchPlaybackNow(ch: ChannelEntity, overrideUrl: String, overrideTitle: String, startPosMs: Long) {
        detailChannel = null
        if (currentChannel != null && currentChannel?.id != ch.id) {
            previousChannel = currentChannel
        }
        currentChannel = ch.copy(name = overrideTitle, streamUrl = overrideUrl)
        mediaOwner = owner
        if (tvMode) fullscreen = true
        if (tvMode || ch.kind == MediaKind.LIVE) wakeControls()
        SharedPlayerHolder.play(context, overrideUrl, overrideTitle, startPosMs, live = ch.kind == MediaKind.LIVE,
            xtream = activePlaylist?.type == SourceType.XTREAM,
            history = if(settings.keepHistory && ch.kind!=MediaKind.LIVE) WatchHistoryEntity(owner,overrideUrl,ch.id,overrideTitle,ch.kind,ch.logoUrl,ch.groupName) else null)
        mainPlayer = SharedPlayerHolder.getOrCreate(context)
        mainPlayer.volume = if (isGlobalMuted || (settings.quietPreview && ch.kind == MediaKind.LIVE && !fullscreen && !isInPipMode)) 0f else 1f
        if (settings.keepHistory && ch.kind == MediaKind.LIVE) scope.launch(Dispatchers.IO) {
            app.db.watchHistoryDao().upsert(
                WatchHistoryEntity(profile = owner,
                    streamUrl = overrideUrl,
                    channelId = ch.id,
                    name = overrideTitle,
                    kind = ch.kind,
                    logoUrl = ch.logoUrl,
                    groupName = ch.groupName,
                    positionMs = startPosMs,
                    watchedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    fun playChannel(ch: ChannelEntity, overrideUrl: String = ch.streamUrl, overrideTitle: String = ch.name, startPosMs: Long = -1L) {
        if (ch.kind != MediaKind.LIVE && startPosMs < 0L) {
            val savedMs = recentHistory.firstOrNull { it.streamUrl == overrideUrl && !it.finished() }?.positionMs ?: 0L
            if (savedMs > 10_000L) {
                pendingResumeTitle = overrideTitle
                pendingResumePrompt = Triple(ch, overrideUrl, savedMs)
                return
            }
        }
        launchPlaybackNow(ch, overrideUrl, overrideTitle, if (startPosMs > 0L) startPosMs else 0L)
    }

    var seriesLoading by remember { mutableStateOf(false) }
    var detailPlot by remember { mutableStateOf("") }

    fun startSeries(ch: ChannelEntity, episodes: List<EpisodeItem>) {
        val byUrl = episodes.associateBy { it.streamUrl }
        val last = recentHistory.firstOrNull { it.streamUrl in byUrl }
        val recent = last?.let { byUrl[it.streamUrl] }
        val firstEp = if (last?.finished() == true && recent != null) {
            episodes.getOrNull(episodes.indexOf(recent) + 1) ?: recent
        } else recent ?: episodes.first()
        playChannel(ch, firstEp.streamUrl, "${ch.name} · S${firstEp.season} B${firstEp.episodeNum}")
    }

    var seriesRequest by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun openChannelOrDetail(ch: ChannelEntity, detailsOnly: Boolean = false) {
        seriesRequest?.cancel()
        val direct = tvMode && !detailsOnly
        val needsEpisodes = ch.kind == MediaKind.SERIES && activePlaylist?.type == SourceType.XTREAM &&
            !ch.streamUrl.contains("/movie/")
        if (direct && ch.kind != MediaKind.LIVE && !needsEpisodes) {
            seriesEpisodes = emptyList()
            playChannel(ch)
            return
        }
        if (ch.kind == MediaKind.LIVE) {
            playChannel(ch)
        } else {
            SharedPlayerHolder.stopPlayback()
            currentChannel = null
            detailChannel = ch
            detailPlot = ""
            seriesEpisodes = emptyList()
            val source = activePlaylist
            seriesLoading = false
            if (source != null && !direct) {
                scope.launch {
                    val result = app.syncEngine.fetchXtreamPlot(source, ch.kind, ch.streamId)
                    if (detailChannel?.id == ch.id) detailPlot = result
                }
            }
            if (needsEpisodes && source != null) {
                seriesLoading = true
                seriesRequest = scope.launch {
                    val episodes = app.syncEngine.fetchXtreamSeriesEpisodes(source, ch.streamId)
                    if (detailChannel?.id != ch.id || activePlaylist?.id != source.id) return@launch
                    seriesEpisodes = episodes
                    seriesLoading = false
                    if (direct && episodes.isNotEmpty()) startSeries(ch, episodes)
                }
            }
        }
    }

    // Preserve the exact order shown in search, sports and favorites in fullscreen.
    var visibleLive by remember(owner, playlistId, activeTab, selectedGroup, searchQuery, settings.sortMode, hiddenForKind) {
        mutableStateOf<List<ChannelEntity>?>(null)
    }
    val liveQueue = remember(visibleLive, channels, hiddenForKind,suppressed) {
        (visibleLive ?: channels).filter { it.kind == MediaKind.LIVE && it.groupName !in hiddenForKind && !it.stationHidden(suppressed) }
    }
    fun stepChannel(delta: Int) {
        val queue = if (isLive || activeTab in listOf(NavTab.SPORTS, NavTab.LIVE, NavTab.FAVORITES)) liveQueue else channels
        val idx = queue.indexOfFirst { it.id == currentChannel?.id }
        val next = adjacentLiveIndex(idx, delta, queue.size) ?: return
        playChannel(queue[next])
    }
    val playingLive = currentChannel?.takeIf { it.kind == MediaKind.LIVE }
    val fullscreenQueue = remember(liveQueue, playingLive) {
        if (playingLive != null && liveQueue.none { it.id == playingLive.id }) listOf(playingLive) + liveQueue
        else liveQueue
    }
    val liveControls: @Composable BoxScope.() -> Unit = {
        if (isLive && !isInPipMode) {
            LiveControls(
                visible = showVideoOverlay,
                fullscreen = fullscreen,
                canStep = liveQueue.any { it.id != currentChannel?.id },
                onWake = { wakeControls() },
                onToggle = { if (fullscreen) SharedPlayerHolder.togglePlayPause() else fullscreen = true },
                onReload = { SharedPlayerHolder.retry() },
                onStep = { stepChannel(it) },
                channelDialogOpen = showFullscreenChannels,
                onOpenChannels = if (fullscreen && fullscreenQueue.isNotEmpty()) {
                    { showFullscreenChannels = true }
                } else null
            )
        }
    }

    fun openHistory(h:WatchHistoryEntity) {
        if (h.profile != owner || !settings.keepHistory) return
        activeTab = when(h.kind) {
            MediaKind.LIVE -> NavTab.LIVE
            MediaKind.MOVIE -> NavTab.MOVIES
            MediaKind.SERIES -> NavTab.SERIES
        }
        val ch = ChannelEntity(id=h.channelId, playlistId=playlistId, kind=h.kind, streamId="", name=h.name,
            searchName=foldSearch(h.name), groupName=h.groupName, streamUrl=h.streamUrl,logoUrl=h.logoUrl)
        seriesEpisodes = emptyList()
        playChannel(ch,startPosMs=if (h.finished()) 0L else h.positionMs)
        if (h.kind == MediaKind.SERIES) {
            val list=activePlaylist ?: return
            scope.launch {
                val id=app.db.channelDao().seriesId(list.id,h.channelId,h.name.substringBeforeLast(" · S")) ?: return@launch
                val parts=app.syncEngine.fetchXtreamSeriesEpisodes(list,id)
                if (currentChannel?.streamUrl==h.streamUrl && parts.any { it.streamUrl==h.streamUrl }) seriesEpisodes=parts
            }
        }
    }

    DisposableEffect(mainPlayer, currentChannel?.streamUrl, seriesEpisodes, settings.nextEpisode, owner, settings.keepHistory) {
        val ch = currentChannel
        val observing = mainPlayer
        val mediaId=observing.currentMediaItem?.mediaId
        val listener=EpisodeEndListener(observing,mediaId) ended@{
            if(ch==null || ch.kind==MediaKind.LIVE || ch.streamUrl!=currentChannel?.streamUrl ||
                SharedPlayerHolder.uiState.value.currentUrl!=ch.streamUrl || mediaOwner!=owner)return@ended
            val end=observing.duration.takeIf{it>0} ?: observing.currentPosition.coerceAtLeast(1)
            if(settings.keepHistory)scope.launch {
                historyDao.saveIfNewer(WatchHistoryEntity(owner,ch.streamUrl,ch.id,ch.name,ch.kind,ch.logoUrl,ch.groupName,end,end))
            }
            if(ch.kind!=MediaKind.SERIES || !settings.nextEpisode)return@ended
            val next=nextSeriesEpisode(seriesEpisodes,ch.streamUrl)
            if(next==null){
                if(seriesEpisodes.any{it.streamUrl==ch.streamUrl})
                    android.widget.Toast.makeText(context,if(settings.language==AppLang.EN)"Series complete" else "Dizi tamamlandı",android.widget.Toast.LENGTH_LONG).show()
            }else scope.launch {
                kotlinx.coroutines.yield()
                if(settings.nextEpisode && ch.streamUrl==currentChannel?.streamUrl &&
                    SharedPlayerHolder.uiState.value.currentUrl==ch.streamUrl && mediaOwner==owner &&
                    observing.currentMediaItem?.mediaId==mediaId &&
                    observing.playbackState==androidx.media3.common.Player.STATE_ENDED)
                    playChannel(ch,next.streamUrl,"${ch.name.substringBeforeLast(" · S")} · S${next.season} B${next.episodeNum}",0L)
            }
        }
        observing.addListener(listener)
        onDispose { observing.removeListener(listener) }
    }

    // Remote 0-9 channel jump handler
    LaunchedEffect(jumpToChannelNumber) {
        val num = jumpToChannelNumber ?: return@LaunchedEffect
        if (num in 1..channels.size) {
            playChannel(channels[num - 1])
        }
        onChannelJumpHandled()
    }

    // Remote CH+ / CH- handler
    LaunchedEffect(channelStepEvent) {
        val ev = channelStepEvent ?: return@LaunchedEffect
        stepChannel(ev.second)
        onChannelStepHandled()
    }

    // Auto-refresh active playlist on startup at the selected interval
    LaunchedEffect(activePlaylist?.id, activePlaylist?.lastSyncMs, settings.autoRefresh, settings.refreshHours, showProfileDialog, appliedLibrary) {
        if (showProfileDialog) return@LaunchedEffect
        val pl = activePlaylist ?: return@LaunchedEffect
        if (pl.url.isNotBlank() && (pl.lastSyncMs==0L || (settings.autoRefresh && System.currentTimeMillis() - pl.lastSyncMs >= settings.refreshHours * 3_600_000L))) {
            app.cloud.status.first { !it.busy }
            app.syncEngine.syncPlaylist(pl)
        }
    }

    // Poll player position/duration & periodically persist watch progress for Continue Watching
    var playerPosMs by remember { mutableLongStateOf(0L) }
    var scrubFraction by remember(currentChannel?.streamUrl) { mutableStateOf<Float?>(null) }
    var playerDurMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(currentChannel?.streamUrl, playbackState.isPlaying, owner, settings.keepHistory, mainPlayer) {
        if (currentChannel == null || isLive) {
            playerPosMs = 0L
            playerDurMs = 0L
            return@LaunchedEffect
        }
        while (true) {
            playerPosMs = SharedPlayerHolder.currentPositionMs()
            playerDurMs = SharedPlayerHolder.durationMs()
            delay(1000L)
        }
    }

    fun leavePlayer() {
        focusAudio = false
        fullscreen = false
        if (!tvMode) return
        val channel = currentChannel ?: return
        if (activeTab in searchableTabs) tvFocus.enter(channel.id)
        if (channel.kind != MediaKind.LIVE) {
            SharedPlayerHolder.stopPlayback()
            currentChannel = null
        }
    }

    fun closeDetail() {
        seriesRequest?.cancel()
        tvFocus.enter(detailChannel?.id)
        detailChannel = null
    }

    // TV Remote BackHandler: close dialog -> exit fullscreen -> close detail -> close player -> return to Home
    BackHandler(enabled = showCategoryManager || showTracksDialog || fullscreen || detailChannel != null || currentChannel != null || activeTab != NavTab.HOME) {
        when {
            showCategoryManager -> showCategoryManager = false
            showTracksDialog -> showTracksDialog = false
            fullscreen -> leavePlayer()
            detailChannel != null -> closeDetail()
            currentChannel != null -> {
                SharedPlayerHolder.stopPlayback()
                currentChannel = null
            }
            tvMode && searchQuery.isNotBlank() -> {
                searchQuery = ""
                tvFocus.enter()
            }
            activeTab != NavTab.HOME -> activeTab = NavTab.HOME
        }
    }

    var syncInProgress by remember { mutableStateOf(false) }
    fun saveAndSyncPlaylist(pl: PlaylistEntity, fromSettings: Boolean = false) {
        if (syncInProgress) return
        syncInProgress = true
        scope.launch(Dispatchers.Main) {
            try {
                syncStatus = "Senkronize ediliyor..."
                val old = withContext(Dispatchers.IO) { app.db.playlistDao().getActive() }
                val existing = if (pl.id != 0L) withContext(Dispatchers.IO) { app.db.playlistDao().getById(pl.id) } else null
                val id = withContext(Dispatchers.IO) { app.db.playlistDao().insert(pl.copy(isActive = existing?.isActive == true)) }
                val res = app.syncEngine.syncPlaylist(pl.copy(id = id, isActive = existing?.isActive == true))
                if (res.isSuccess) {
                    if (!fromSettings || existing?.isActive == true) withContext(Dispatchers.IO) { app.db.playlistDao().setActive(id) }
                    syncStatus = "✓ ${res.getOrThrow()} kanal/içerik yüklendi"
                    if (!fromSettings) activeTab = NavTab.HOME
                } else {
                    withContext(Dispatchers.IO) {
                        if (existing == null) app.db.playlistDao().deleteById(id)
                        else app.db.playlistDao().insert(existing)
                        old?.let { app.db.playlistDao().setActive(it.id) }
                    }
                    syncStatus = "Liste yüklenemedi. ${playlistFailureReason(res.exceptionOrNull())}"
                }
            } finally { syncInProgress = false }
        }
    }

    // In Android Picture-in-Picture mode, render ONLY the clean video surface!
    if (isInPipMode) {
        SinglePlayerSurface(
            player = mainPlayer,
            aspectMode = settings.aspectMode,
            subtitleSize = settings.subtitleSize,
            subtitleColor = settings.subtitleColor,
            subtitleBackground = settings.subtitleBackground,
            modifier = Modifier.fillMaxSize()
        )
        return
    }

    // Main Netflix × TiviMate × UHF Gold Standard Layout
    val isCompactPhone = !tvMode && LocalConfiguration.current.screenWidthDp < 600

    fun switchMainTab(tab: NavTab, initialGroup: String? = null) {
        if (tab !in listOf(NavTab.LIVE, NavTab.SPORTS, NavTab.FAVORITES) || (currentChannel != null && currentChannel!!.kind != MediaKind.LIVE)) {
            SharedPlayerHolder.stopPlayback()
            currentChannel = null
        }
        seriesRequest?.cancel()
        tvFocus.cancel()
        if (tab in searchableTabs) tvFocus.enter(currentChannel?.id)
        activeTab = tab
        selectedGroup = initialGroup ?: if (tab == NavTab.MOVIES || tab == NavTab.SERIES) "🔥 Son Eklenenler" else "Tümü"
        searchQuery = ""
        detailChannel = null
    }

    if (searching) {
        TvSearchDialog(
            query = searchQuery,
            label = navLabel(activeTab, stringsFor(settings.language)),
            en = settings.language == AppLang.EN,
            submit = {
                searchQuery = it
                tvFocus.enter()
                searching = false
            },
            close = { searching = false }
        )
    }

    PlaybackContent {
    val remote = if (!tvMode) Modifier else Modifier.onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (!fullscreen && key.keyCode == KeyEvent.KEYCODE_SEARCH && activeTab in searchableTabs && detailChannel == null) {
            if (key.action == KeyEvent.ACTION_UP) searching = true
            true
        } else if (fullscreen && !showVideoOverlay && key.action == KeyEvent.ACTION_DOWN &&
            key.keyCode == (if (isLive) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN)) {
            wakeControls()
            focusAudio = true
            true
        } else if (fullscreen && currentChannel != null && key.keyCode in listOf(
                KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK, KeyEvent.KEYCODE_MENU
        )) {
            if (key.action == KeyEvent.ACTION_UP) {
                tracksDialogTab = if (key.keyCode == KeyEvent.KEYCODE_CAPTIONS) "SUB" else "AUDIO"
                showTracksDialog = true
            }
            true
        } else {
            if (fullscreen && key.action == KeyEvent.ACTION_DOWN && key.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) wakeControls()
            false
        }
    }
    Column(modifier = Modifier.fillMaxSize().background(GeminiColors.Ink).then(remote).then(if (fullscreen) Modifier else Modifier.safeDrawingPadding())) {
        PlaybackContent {
        if (!fullscreen && tvMode) {
            TvTopBar(
                activeTab, settings, tvFocus,
                canFocus = !showProfileDialog && detailChannel == null && !searching,
                muted = isGlobalMuted || previewMuted,
                canSearch = activeTab in searchableTabs && detailChannel == null,
                select = { switchMainTab(it) },
                search = { searching = true },
                sound = {
                    if (previewMuted) {
                        previewAudible = true
                        isGlobalMuted = false
                    } else isGlobalMuted = !isGlobalMuted
                },
                profile = {
                    manageProfiles = true
                    showProfileDialog = true
                }
            )
        } else if (!fullscreen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0E111B))
                    .border(width = 1.dp, color = GeminiColors.Line.copy(alpha = 0.45f))
                    .padding(horizontal = if (isCompactPhone) 10.dp else 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "✦ FreeIPTV",
                        color = Color(0xFFF5C76B),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(end = 8.dp).clickable { switchMainTab(NavTab.HOME) }
                    )
                    if (!isCompactPhone) {
                        val topTabs = listOf(
                            NavTab.HOME to "Ana Sayfa",
                            NavTab.LIVE to "Canlı TV",
                            NavTab.GUIDE to "Rehber",
                            NavTab.SPORTS to "Spor",
                            NavTab.MOVIES to "Filmler",
                            NavTab.SERIES to "Diziler",
                            NavTab.FAVORITES to "Favori"
                        )
                        topTabs.forEach { (tab, label) ->
                            val selected = activeTab == tab
                            ActionPill(
                                text = label,
                                icon=tab.icon,
                                highlighted = selected,
                                textColor = if (tab == NavTab.FAVORITES) Color(0xFFF5C76B) else null
                            ) { switchMainTab(tab) }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isGlobalMuted || previewMuted) Color(0xFFE96D9A).copy(alpha = 0.24f) else Color(0xFF38BDF8).copy(alpha = 0.18f))
                            .border(1.dp, if (isGlobalMuted || previewMuted) Color(0xFFE96D9A) else Color(0xFF38BDF8).copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                            .clickable {
                                if (previewMuted) { previewAudible=true; isGlobalMuted=false }
                                else isGlobalMuted = !isGlobalMuted
                            }
                            .padding(horizontal = if (isCompactPhone) 8.dp else 10.dp, vertical = 6.dp)
                    ) {
                        val muted=isGlobalMuted || previewMuted
                        Icon(if(muted)Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                            contentDescription=if(muted)"Sesi aç" else "Sesi kapat",
                            tint=if(muted)Color(0xFFF9A8D4) else Color(0xFF7DD3FC),modifier=Modifier.size(18.dp))
                    }
                    ActionPill(if (isCompactPhone) "" else "Ekle", highlighted = activeTab == NavTab.QR_ADD,icon=Icons.Rounded.Add,iconLabel="Liste ekle") { switchMainTab(NavTab.QR_ADD) }
                    val profileChipText = if (isCompactPhone) {
                        if (settings.activeProfile == "Profil Ekle") "" else settings.activeProfile.take(6)
                    } else {
                        settings.activeProfile.take(10)
                    }
                    ActionPill(profileChipText,icon=Icons.Rounded.AccountCircle,iconLabel="Profil") { manageProfiles = true; showProfileDialog = true }
                    ActionPill("", highlighted = activeTab == NavTab.SETTINGS,icon=Icons.Rounded.Settings,iconLabel="Ayarlar") { switchMainTab(NavTab.SETTINGS) }
                }
            }
        }

        // Compact phone navigation directly below the header
        if (isCompactPhone && !fullscreen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0B0E17))
                    .border(width = 1.dp, color = Color(0xFFF5C76B).copy(alpha = 0.22f))
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val phoneTabs = listOf(
                    NavTab.HOME to "Ana Sayfa",
                    NavTab.LIVE to "Canlı TV",
                    NavTab.GUIDE to "Rehber",
                    NavTab.SPORTS to "Spor",
                    NavTab.MOVIES to "Filmler",
                    NavTab.SERIES to "Diziler",
                    NavTab.FAVORITES to "Favori"
                )
                phoneTabs.forEach { (tab, lbl) ->
                    val sel = activeTab == tab
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (sel) Color(0xFFF5C76B).copy(alpha = 0.16f) else Color.Transparent)
                            .clickable { switchMainTab(tab) }
                            .weight(1f).heightIn(min = 44.dp).padding(horizontal = 1.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val tabColor = if (sel || tab == NavTab.FAVORITES) Color(0xFFF5C76B) else GeminiColors.Muted
                        Icon(tab.icon,contentDescription=null,tint=tabColor,modifier=Modifier.size(16.dp))
                        Text(lbl, maxLines = 1, overflow = TextOverflow.Ellipsis, color = tabColor, fontSize = 10.sp, fontWeight = if (sel || tab == NavTab.FAVORITES) FontWeight.ExtraBold else FontWeight.Medium)
                    }
                }
            }
        }

        }
        if (activeTab == NavTab.HOME && !fullscreen && detailChannel == null && currentChannel == null) {
            if (activePlaylist == null && allPlaylists.isEmpty()) {
                Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val english = settings.language == AppLang.EN
                    ActionPill(if (english) "Sign in" else "Giriş yap") { app.cloud.visible.value=true }
                    ActionPill(if (english) "Add with QR" else "QR ile ekle", gradient = true) {
                        startAddWithQr = true
                        switchMainTab(NavTab.QR_ADD)
                    }
                    ActionPill(if (english) "Add manually" else "Elle ekle") {
                        startAddWithQr = false
                        switchMainTab(NavTab.QR_ADD)
                    }
                }
                BackupControls()
            }
            NetflixHomeSection(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                isCompactPhone = isCompactPhone,
                playlistId = playlistId,
                activePlaylistName = activePlaylist?.name,
                homeMovies = homeMovies,
                homeSeries = homeSeries,
                homeSports = visibleSports,
                recentHistory = continueWatching,
                onSwitchTab = { tab, grp -> switchMainTab(tab, grp) },
                onOpenVodDetail = { ch ->
                    activeTab = if (ch.kind == MediaKind.SERIES) NavTab.SERIES else NavTab.MOVIES
                    openChannelOrDetail(ch)
                },
                onPlaySport = { sp ->
                    activeTab = NavTab.SPORTS
                    playChannel(sp)
                },
                onResumeHistory = { h -> openHistory(h) }
            )
        } else if (!fullscreen && detailChannel == null && currentChannel == null && activeTab == NavTab.GUIDE) {
            EpgGridScreen(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                playlistId = playlistId,
                activePlaylist = activePlaylist,
                channelDao = app.db.channelDao(),
                syncEngine = app.syncEngine,
                isCompactPhone = isCompactPhone,
                hiddenForLive = hiddenForKind, suppressed=suppressed,
                onPlayChannel = { ch ->
                    activeTab = NavTab.LIVE
                    selectedGroup = ch.groupName
                    playChannel(ch)
                }
            )
        } else if (!fullscreen && detailChannel == null && currentChannel == null && (activeTab == NavTab.MOVIES || activeTab == NavTab.SERIES)) {
            GoldStandardVodSection(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                playlistId = playlistId,
                channelDao = app.db.channelDao(),
                posterStyle = settings.posterStyle,
                isMovies = activeTab == NavTab.MOVIES,
                isCompactPhone = isCompactPhone,
                latestItems = if (activeTab == NavTab.MOVIES) homeMovies else homeSeries,
                profileOwner = owner,
                historyEnabled = settings.keepHistory,
                onResumeHistory = { openHistory(it) },
                hiddenForKind = hiddenForKind,
                selectedGroup = selectedGroup,
                onSelectGroup = {
                    selectedGroup = it
                    searchQuery = ""
                    tvFocus.enter()
                },
                browse = tvFocus,
                searchQuery = searchQuery,
                onSearchChange = { searchQuery = it },
                sortMode = settings.sortMode,
                onCycleSort = {
                    val next = when (settings.sortMode) {
                        SortMode.DEFAULT -> SortMode.NEWEST
                        SortMode.NEWEST -> SortMode.NAME_ASC
                        SortMode.NAME_ASC -> SortMode.NAME_DESC
                        SortMode.NAME_DESC -> SortMode.DEFAULT
                    }
                    app.prefs.setSortMode(next)
                },
                onOpenCategoryManager = { showCategoryManager = true },
                onDetails = { openChannelOrDetail(it, detailsOnly = true) },
                onSelectItem = { openChannelOrDetail(it) }
            )
        } else if (!fullscreen && detailChannel == null && (currentChannel == null || currentChannel?.kind == MediaKind.LIVE) && activeTab in listOf(NavTab.LIVE, NavTab.SPORTS, NavTab.FAVORITES)) {
            val epgNowTitle = remember(currentChannel?.epgId, currentChannel?.streamId) {
                val ch = currentChannel ?: return@remember null
                app.syncEngine.getCurrentEpg(ch.epgId.ifBlank { ch.streamId })?.title
            }
            GoldStandardLiveSection(
                history = recentHistory, 
                exitPreview = { SharedPlayerHolder.stopPlayback(); currentChannel=null },
                gridState = liveGrid,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                playlistId = playlistId,
                channelDao = app.db.channelDao(),
                activeTab = activeTab,
                isCompactPhone = isCompactPhone,
                homeSports = visibleSports,
                hiddenForKind = hiddenForKind,
                selectedGroup = selectedGroup,
                onSelectGroup = {
                    selectedGroup = it
                    searchQuery = ""
                    tvFocus.enter()
                },
                browse = tvFocus,
                searchQuery = searchQuery,
                onSearchChange = { searchQuery = it },
                sortMode = settings.sortMode,
                currentChannel = currentChannel,
                previousChannel = previousChannel,
                mainPlayer = mainPlayer,
                settings = settings,
                playbackState = playbackState,
                epgNowTitle = epgNowTitle,
                digitOverlay = digitOverlay,
                onOpenChannel = { openChannelOrDetail(it) },
                onDetails = { openChannelOrDetail(it, detailsOnly = true) },
                onToggleFav = { ch ->
                    scope.launch(Dispatchers.IO) { app.db.channelDao().toggleFavorite(ch.id) }
                    if (currentChannel?.id == ch.id) currentChannel = ch.copy(isFavorite = !ch.isFavorite)
                },
                onPlayPrev = { previousChannel?.let { playChannel(it) } },
                onOpenEpg = {
                    val ch = currentChannel ?: return@GoldStandardLiveSection
                    showEpgDialog = true
                    epgItems = emptyList()
                    if (activePlaylist != null) {
                        epgLoading = true
                        scope.launch {
                            epgItems = app.syncEngine.fetchXtreamShortEpg(activePlaylist!!, ch.streamId)
                            epgLoading = false
                        }
                    }
                },
                onOpenShare = { showScreenShareDialog = true },
                onEnterFullscreen = { fullscreen = true },
                onOpenCategoryManager = { showCategoryManager = true },
                onCycleAspect = {
                    val vals = AspectMode.entries
                    app.prefs.setAspectMode(vals[(vals.indexOf(settings.aspectMode) + 1) % vals.size])
                },
                onLiveList = { visibleLive = it },
                liveControls = liveControls
            )
        } else if (!fullscreen && detailChannel == null && currentChannel == null && activeTab in listOf(NavTab.SETTINGS, NavTab.QR_ADD, NavTab.RECENT)) {
            // Centered Full-Page Panel for Settings, Add Playlist, and Recent History (Identical to MacBook!)
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().background(GeminiColors.Ink).padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxWidth()
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF10141F))
                        .border(1.dp, GeminiColors.Line.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                ) {
                    when (activeTab) {
                        NavTab.SETTINGS -> SettingsPane(
                            playlists = allPlaylists,
                            onSaveList = { saveAndSyncPlaylist(it, fromSettings = true) },
                            settings = settings,
                            appPrefs = app.prefs,
                            activePlaylist = activePlaylist,
                            syncStatus = syncStatus.orEmpty(),
                            cacheMessage = cacheMessage,
                            onClearCache = {
                                scope.launch(Dispatchers.IO) {
                                    val bytes = context.cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                                    context.cacheDir.deleteRecursively()
                                    val mb = String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
                                    cacheMessage = "✓ Önbellek temizlendi ($mb)"
                                }
                            },
                            onAfrChange = { SharedPlayerHolder.setAfr(it) },
                            onSpeedChange = { SharedPlayerHolder.setPlaybackSpeed(it) },
                            onRefreshChannels = { activePlaylist?.let { saveAndSyncPlaylist(it) } }
                        )
                        NavTab.QR_ADD -> PlaylistAddPane(
                            deviceId = settings.deviceId,
                            startWithQr = startAddWithQr,
                            playlists = allPlaylists,
                            syncStatus = syncStatus.orEmpty(),
                            onSavePlaylist = { saveAndSyncPlaylist(it) },
                            onSelectPlaylist = { pl ->
                                scope.launch(Dispatchers.IO) { app.db.playlistDao().setActive(pl.id) }
                            },
                            onRefreshPlaylist = { pl -> saveAndSyncPlaylist(pl) },
                            onDeletePlaylist = { pl ->
                                scope.launch(Dispatchers.IO) {
                                    app.db.channelDao().deleteByPlaylist(pl.id)
                                    app.db.playlistDao().deleteById(pl.id)
                                }
                            }
                        )
                        else -> RecentHistoryPane(
                            history = recentHistory,
                            onOpen = { h ->
                                openHistory(h)
                            }
                        )
                    }
                }
            }
        } else {
        val phoneVod = isCompactPhone && !fullscreen && detailChannel == null &&
            currentChannel != null && !isLive
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
        if (!fullscreen) {
            // 2. Categories Column (hidden when Movie/Series detail card is open so detail gets full width!)
            if (!phoneVod && detailChannel == null && (activeTab == NavTab.LIVE || activeTab == NavTab.MOVIES || activeTab == NavTab.SERIES)) {
                Column(
                    modifier = Modifier
                        .width(175.dp)
                        .fillMaxHeight()
                        .background(GeminiColors.Panel)
                        .border(width = 1.dp, color = GeminiColors.Line.copy(alpha = 0.4f))
                        .padding(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (settings.language == AppLang.EN) "COUNTRIES" else "ÜLKE / KAT",
                            color = Color(0xFFF5C76B),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        ActionPill(if (tvMode) "Seç" else "🗂 Seç") { showCategoryManager = true }
                    }
                    val ottGroups = listOf("Tümü") + groups
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        items(ottGroups) { g ->
                            val isSel = g == selectedGroup
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSel) GeminiColors.GeminiBlue.copy(alpha = 0.22f) else Color.Transparent)
                                    .border(
                                        1.dp,
                                        if (isSel) GeminiColors.GeminiBlue.copy(alpha = 0.65f) else Color.Transparent,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable { selectedGroup = g }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = g,
                                    color = if (isSel) GeminiColors.TextMain else GeminiColors.Muted,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // 3. Channel / Settings / Add List Pane (hidden when Movie/Series detail card or VOD player is open!)
            if (detailChannel == null && (currentChannel == null || currentChannel?.kind == MediaKind.LIVE)) {
            Box(
                modifier = Modifier
                    .then(
                        if (isCompactPhone && activeTab in listOf(NavTab.SETTINGS, NavTab.QR_ADD, NavTab.RECENT)) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier.width(
                                when (activeTab) {
                                    NavTab.MOVIES, NavTab.SERIES -> 440.dp
                                    NavTab.LIVE, NavTab.SPORTS -> 250.dp
                                    else -> 360.dp
                                }
                            )
                        }
                    )
                    .fillMaxHeight()
                    .background(Color(0xFF10141F))
                    .border(width = 1.dp, color = GeminiColors.Line.copy(alpha = 0.45f))
            ) {
                when (activeTab) {
                    NavTab.SETTINGS -> SettingsPane(
                        playlists = allPlaylists,
                        onSaveList = { saveAndSyncPlaylist(it, fromSettings = true) },
                        settings = settings,
                        appPrefs = app.prefs,
                        activePlaylist = activePlaylist,
                        syncStatus = syncStatus.orEmpty(),
                        cacheMessage = cacheMessage,
                        onClearCache = {
                            scope.launch(Dispatchers.IO) {
                                val bytes = context.cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                                context.cacheDir.deleteRecursively()
                                val mb = String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
                                cacheMessage = "✓ Önbellek temizlendi ($mb)"
                            }
                        },
                        onAfrChange = { SharedPlayerHolder.setAfr(it) },
                        onSpeedChange = { SharedPlayerHolder.setPlaybackSpeed(it) },
                        onRefreshChannels = { activePlaylist?.let { saveAndSyncPlaylist(it) } }
                    )
                    NavTab.QR_ADD -> PlaylistAddPane(
                        deviceId = settings.deviceId,
                        startWithQr = startAddWithQr,
                        playlists = allPlaylists,
                        syncStatus = syncStatus.orEmpty(),
                        onSavePlaylist = { saveAndSyncPlaylist(it) },
                        onSelectPlaylist = { pl ->
                            scope.launch(Dispatchers.IO) { app.db.playlistDao().setActive(pl.id) }
                        },
                        onRefreshPlaylist = { pl -> saveAndSyncPlaylist(pl) },
                        onDeletePlaylist = { pl ->
                            scope.launch(Dispatchers.IO) {
                                app.db.channelDao().deleteByPlaylist(pl.id)
                                app.db.playlistDao().deleteById(pl.id)
                            }
                        }
                    )
                    NavTab.RECENT -> RecentHistoryPane(
                        history = recentHistory,
                        onOpen = { h ->
                            openHistory(h)
                        }
                    )
                    else -> ChannelListPane(
                        title = navLabel(activeTab, stringsFor(settings.language)),
                        activePlaylist = activePlaylist,
                        allPlaylists = allPlaylists,
                        onCyclePlaylist = {
                            if (allPlaylists.size > 1) {
                                val idx = allPlaylists.indexOfFirst { it.id == activePlaylist?.id }
                                val next = allPlaylists[(idx + 1) % allPlaylists.size]
                                scope.launch(Dispatchers.IO) { app.db.playlistDao().setActive(next.id) }
                            }
                        },
                        sortMode = settings.sortMode,
                        onCycleSort = {
                            val vals = SortMode.entries
                            app.prefs.setSortMode(vals[(vals.indexOf(settings.sortMode) + 1) % vals.size])
                        },
                        onOpenCategoryManager = null,
                        hiddenCount = hiddenForKind.size,
                        isEnglish = settings.language == AppLang.EN,
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        groups = listOf("Tümü") + groups,
                        selectedGroup = selectedGroup,
                        onSelectGroup = { selectedGroup = it },
                        channels = channels,
                        selectedChannelId = (detailChannel ?: currentChannel)?.id,
                        onSelectChannel = { openChannelOrDetail(it) },
                        onToggleFavorite = { ch ->
                            scope.launch(Dispatchers.IO) { app.db.channelDao().toggleFavorite(ch.id) }
                        }
                    )
                }
            }
            }
        }

        if (!(isCompactPhone && detailChannel == null && currentChannel == null && activeTab in listOf(NavTab.SETTINGS, NavTab.QR_ADD, NavTab.RECENT))) {
        // 3. Right Main Pane (Active Window -> Full Video Player & Detail Card)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .background(GeminiColors.Ink)
                .then(if (phoneVod) Modifier.verticalScroll(rememberScrollState()) else Modifier)
        ) {
            // Top Header Bar (auto-hides in fullscreen when overlay times out!)
            if (!fullscreen || showVideoOverlay) {
            val heading: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val isEn = settings.language == AppLang.EN
                    ActionPill(if (isEn) "← Back" else "← Geri", highlighted = true) {
                        when {
                            showCategoryManager -> showCategoryManager = false
                            showTracksDialog -> showTracksDialog = false
                            fullscreen -> leavePlayer()
                            detailChannel != null -> closeDetail()
                            currentChannel != null -> {
                                SharedPlayerHolder.stopPlayback()
                                currentChannel = null
                            }
                            activeTab != NavTab.HOME -> switchMainTab(NavTab.HOME)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(GeminiColors.Gradient),
                        contentAlignment = Alignment.Center
                    ) {
                        MediaArtwork(currentChannel?.logoUrl.orEmpty(),currentChannel?.kind ?: MediaKind.LIVE,Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            currentChannel?.name ?: "FreeIPTV Players",
                            modifier=Modifier.fillMaxWidth().scrollingMediaTitle(),
                            softWrap=false,
                            color = if (currentChannel == null) Color(0xFFF5C76B) else GeminiColors.TextMain,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val epgNow = remember(currentChannel?.epgId, currentChannel?.streamId) {
                            val ch = currentChannel ?: return@remember null
                            app.syncEngine.getCurrentEpg(ch.epgId.ifBlank { ch.streamId })
                        }
                        Text(
                            when {
                                recordingState.isRecording -> "● KAYIT: ${recordingState.channelName}"
                                playbackState.error != null -> "⚠ ${playbackState.error}"
                                playbackState.isBuffering -> "Yükleniyor..."
                                epgNow != null -> "● ${epgNow.title} · ${currentChannel?.groupName.orEmpty()}"
                                currentChannel != null && !isLive -> currentChannel!!.groupName
                                currentChannel != null -> "● Canlı · ${currentChannel!!.groupName} · Arka Plan: ${settings.backgroundMode.label}"
                                else -> "Soldan bir kanal veya film seçin · Ekle ile M3U / Xtream / Stalker ekleyin"
                            },
                            color = if (recordingState.isRecording) GeminiColors.LiveRose else GeminiColors.Muted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

            }
            val actions: @Composable () -> Unit = {
                PlayerActions(phoneVod, 6.dp) {
                    if (isLive) trackButtons()
                    if (playbackState.videoQualityBadge.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(GeminiColors.GeminiBlue.copy(alpha = 0.2f))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                listOf(playbackState.videoQualityBadge, playbackState.audioCodecBadge)
                                    .filter { it.isNotBlank() }.joinToString(" · "),
                                color = GeminiColors.GeminiBlue,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    currentChannel?.let { ch ->
                        ActionPill(if (ch.isFavorite) "★" else "☆", highlighted = ch.isFavorite) {
                            scope.launch(Dispatchers.IO) { app.db.channelDao().toggleFavorite(ch.id) }
                            currentChannel = ch.copy(isFavorite = !ch.isFavorite)
                        }
                    }
                    if (previousChannel != null) {
                        ActionPill("↩ Önceki") { playChannel(previousChannel!!) }
                    }
                    if (currentChannel != null && currentChannel!!.kind == MediaKind.LIVE) {
                        ActionPill("📅 EPG") {
                            showEpgDialog = true
                            epgItems = emptyList()
                            if (activePlaylist != null) {
                                epgLoading = true
                                scope.launch {
                                    epgItems = app.syncEngine.fetchXtreamShortEpg(activePlaylist!!, currentChannel!!.streamId)
                                    epgLoading = false
                                }
                            }
                        }
                    }
                    ActionPill(if (isCompactPhone) "📺" else "Paylaş", highlighted = true) { showScreenShareDialog = true }
                    if (settings.backgroundMode == BackgroundMode.AUDIO_AND_PIP || settings.backgroundMode == BackgroundMode.PIP_ONLY) {
                        ActionPill("⧉ PiP") { onRequestPip() }
                    }
                }
            }
            val bar = Modifier.fillMaxWidth().background(GeminiColors.Panel)
                .padding(horizontal = if (isCompactPhone) 10.dp else 16.dp, vertical = 9.dp)
            if (phoneVod) {
                Column(bar, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    heading()
                    actions()
                }
            } else {
                Row(bar, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { heading() }
                    actions()
                }
            }
            }

            // Video Player Area OR Movie/Series Detail Card
            Box(
                modifier = Modifier.fillMaxWidth()
                    .then(if (phoneVod) Modifier.aspectRatio(16f / 9f) else Modifier.weight(1f))
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                if (detailChannel != null) {
                    MovieSeriesDetailPane(
                        item = detailChannel!!,
                        plot = detailPlot,
                        episodes = seriesEpisodes,
                        isLoadingEpisodes = seriesLoading,
                        requiresEpisode = activePlaylist?.type == SourceType.XTREAM &&
                            detailChannel?.kind == MediaKind.SERIES && !detailChannel!!.streamUrl.contains("/movie/"),
                        historyMap = recentHistory.associateBy { it.streamUrl },
                        onPlay = {
                            val ch = detailChannel!!
                            if (ch.kind == MediaKind.SERIES && seriesEpisodes.isNotEmpty()) {
                                startSeries(ch, seriesEpisodes)
                            } else {
                                playChannel(ch)
                            }
                        },
                        onPlayEpisode = { ep -> playChannel(detailChannel!!, ep.streamUrl, "${detailChannel!!.name} · S${ep.season} B${ep.episodeNum}") },
                        onToggleFav = {
                            val ch = detailChannel!!
                            scope.launch(Dispatchers.IO) { app.db.channelDao().toggleFavorite(ch.id) }
                            detailChannel = ch.copy(isFavorite = !ch.isFavorite)
                        },
                        onClose = { closeDetail() }
                    )
                } else {
                    SinglePlayerSurface(
                        player = mainPlayer,
                        aspectMode = settings.aspectMode,
                        subtitleSize = settings.subtitleSize,
                        subtitleColor = settings.subtitleColor,
                        subtitleBackground = settings.subtitleBackground,
                        modifier = if (isLive) Modifier.fillMaxSize() else Modifier
                            .fillMaxSize()
                            .focusRequester(vodSurface)
                            .clickable(enabled = currentChannel != null) {
                                if (!showVideoOverlay) {
                                    showVideoOverlay = true
                                    overlayNonce++
                                } else {
                                    SharedPlayerHolder.togglePlayPause()
                                    overlayNonce++
                                }
                            }
                    )
                    liveControls()
                    if (currentChannel != null && showVideoOverlay) {
                        Row(
                            modifier = Modifier
                                .align(if (isLive) Alignment.TopEnd else Alignment.BottomEnd)
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(GeminiColors.GeminiBlue.copy(alpha = 0.28f))
                                    .border(1.dp, GeminiColors.GeminiBlue, RoundedCornerShape(8.dp))
                                    .clickable {
                                        val vals = AspectMode.entries
                                        app.prefs.setAspectMode(vals[(vals.indexOf(settings.aspectMode) + 1) % vals.size])
                                        showVideoOverlay = true
                                        overlayNonce++
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(settings.aspectMode.label, color = GeminiColors.TextMain, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(GeminiColors.Ink.copy(alpha = 0.72f))
                                    .border(1.dp, GeminiColors.TextMain.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                                    .clickable {
                                        if (fullscreen) leavePlayer() else fullscreen = true
                                        showVideoOverlay = true
                                        overlayNonce++
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (fullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                                    contentDescription = "Fullscreen",
                                    tint = GeminiColors.TextMain,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                    if (currentChannel != null && !playbackState.isPlaying && !playbackState.isBuffering && playbackState.error == null) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(CircleShape)
                                .background(GeminiColors.Ink.copy(alpha = 0.72f))
                                .border(2.dp, GeminiColors.GeminiBlue, CircleShape)
                                .clickable { SharedPlayerHolder.togglePlayPause() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Play",
                                tint = GeminiColors.TextMain,
                                modifier = Modifier.size(40.dp)
                            )
                        }
                    }
                    if (currentChannel == null) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("FreeIPTV Players", color = Color(0xFFF5C76B), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Hızlı & Sade Canlı TV · Film · Dizi Oynatıcı",
                                color = GeminiColors.GeminiBlue,
                                fontSize = 13.sp
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                "Arka Plan Oynatma • AFR • DVR • 0-9 Zapping • M3U / Xtream / Stalker",
                                color = GeminiColors.Muted,
                                fontSize = 12.sp
                            )
                        }
                    }
                    if (currentChannel != null) PlaybackStatusOverlay(playbackState)
                }

                // Remote 0-9 Channel Number OSD Badge
                if (digitOverlay.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(20.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(GeminiColors.Gradient)
                            .padding(horizontal = 22.dp, vertical = 12.dp)
                    ) {
                        Text(
                            "CH $digitOverlay",
                            color = GeminiColors.AccentInk,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Clean Bottom Control Bar — ONLY shown for Movies & Series (auto-hides in fullscreen when overlay times out!)
            if (currentChannel != null && currentChannel!!.kind != MediaKind.LIVE && (!fullscreen || showVideoOverlay)) {
                val isEn = settings.language == AppLang.EN
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(GeminiColors.Panel)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (playerDurMs > 0L) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(formatDuration(scrubFraction?.let { (it * playerDurMs).toLong() } ?: playerPosMs), color = GeminiColors.GeminiBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Slider(
                                value = scrubFraction ?: (playerPosMs.toFloat() / playerDurMs.toFloat()).coerceIn(0f, 1f),
                                onValueChange = { frac ->
                                    scrubFraction = frac
                                    showVideoOverlay = true
                                    overlayNonce++
                                },
                                onValueChangeFinished = {
                                    scrubFraction?.let { fraction ->
                                        playerPosMs = (fraction * playerDurMs).toLong()
                                        mainPlayer.seekTo(playerPosMs)
                                    }
                                    scrubFraction = null
                                },
                                modifier = Modifier.weight(1f).height(24.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(0xFFF5C76B),
                                    activeTrackColor = GeminiColors.GeminiBlue,
                                    inactiveTrackColor = GeminiColors.Line
                                )
                            )
                            Text(formatDuration(playerDurMs), color = GeminiColors.Muted, fontSize = 10.sp)
                        }
                    }
                    PlayerActions(phoneVod, 8.dp) {
                        if (isCompactPhone && !phoneVod) trackButtons()
                        ActionPill("↺ 15s") { SharedPlayerHolder.seekBy(-15_000L); overlayNonce++ }
                        ActionPill(
                            text = if (playbackState.isPlaying) (if (isEn) "⏸ Pause" else "⏸ Durdur") else (if (isEn) "▶ Resume" else "▶ Devam Et"),
                            highlighted = true
                        ) { SharedPlayerHolder.togglePlayPause(); overlayNonce++ }
                        ActionPill("15s ↻") { SharedPlayerHolder.seekBy(15_000L); overlayNonce++ }
                        if (!isCompactPhone || phoneVod) trackButtons()
                        ActionPill("✦ $selectedQualityLabel") { showQualityDialog = true }
                        ActionPill(if (fullscreen) "✕ Küçült" else "⛶ Tam Ekran", gradient = !fullscreen) {
                            if (fullscreen) leavePlayer() else fullscreen = true
                            showVideoOverlay = true
                            overlayNonce++
                        }
                        if (currentChannel?.kind == MediaKind.SERIES && seriesEpisodes.isNotEmpty()) {
                            val curIdx = seriesEpisodes.indexOfFirst { it.streamUrl == currentChannel?.streamUrl }
                            if (curIdx > 0) {
                                val prevEp = seriesEpisodes[curIdx - 1]
                                ActionPill("◀ Önceki Bölüm") {
                                    playChannel(currentChannel!!, prevEp.streamUrl, "${currentChannel!!.name.substringBefore(" · ")} · S${prevEp.season} B${prevEp.episodeNum}")
                                }
                            }
                            if (curIdx >= 0 && curIdx + 1 < seriesEpisodes.size) {
                                val nextEp = seriesEpisodes[curIdx + 1]
                                ActionPill("Sonraki Bölüm ▶", highlighted = true) {
                                    playChannel(currentChannel!!, nextEp.streamUrl, "${currentChannel!!.name.substringBefore(" · ")} · S${nextEp.season} B${nextEp.episodeNum}")
                                }
                            }
                        }
                    }
                }
            }
        }
        }
        }
        }
        if (!fullscreen) {
            AppVersionFooterBar()
        }
    }

    }

    if (showCategoryManager) {
        CategoryManagerDialog(
            settings = settings,
            currentKind = currentKind,
            playlistId = playlistId,
            selectedGroup = selectedGroup,
            prefs = app.prefs,
            onResetSelectedGroup = { selectedGroup = "Tümü" },
            onDismiss = { showCategoryManager = false }
        )
    }

    if (showFullscreenChannels && fullscreen && playingLive != null && !isInPipMode) {
        FullscreenChannelDialog(
            channels = fullscreenQueue,
            currentChannelId = playingLive.id,
            isEnglish = settings.language == AppLang.EN,
            onPlay = { channel ->
                showFullscreenChannels = false
                if (channel.id != playingLive.id) playChannel(channel)
                wakeControls()
            },
            onDismiss = {
                showFullscreenChannels = false
                wakeControls()
            }
        )
    }

    LaunchedEffect(appliedLibrary) {
        if(appliedLibrary>0){
            SharedPlayerHolder.stopPlayback()
            currentChannel=null
            previousChannel=null
            detailChannel=null
            fullscreen=false
            manageProfiles=false
            val updated=app.prefs.settings.value
            showProfileDialog=updated.savedProfiles.size>1 || app.prefs.hasProfilePin(updated.activeProfile)
            switchMainTab(NavTab.HOME)
        }
    }
    val accountPanel by app.cloud.visible.collectAsState()
    if (showProfileDialog && !accountPanel) {
        ProfileSwitcherDialog(
            allowAddProfile = manageProfiles,
            settings = settings,
            prefs = app.prefs,
            playlists = allPlaylists,
            onAdd = { withQr ->
                startAddWithQr = withQr
                showProfileDialog = false
                switchMainTab(NavTab.QR_ADD)
            },
            onWatch = { list ->
                scope.launch {
                    if (list.id != activePlaylist?.id) {
                        SharedPlayerHolder.stopPlayback()
                        currentChannel = null
                        previousChannel = null
                        app.db.playlistDao().setActive(list.id)
                    }
                    app.prefs.rememberViewingList(settings.activeProfile, list.id)
                    switchMainTab(NavTab.LIVE)
                    showProfileDialog = false
                }
            },
            onDismiss = { if (manageProfiles || !app.prefs.hasProfilePin(settings.activeProfile)) showProfileDialog = false else (context as? android.app.Activity)?.finish() }
        )
    }

    pendingResumePrompt?.let { (ch, url, savedMs) ->
        ResumePromptDialog(
            title = pendingResumeTitle,
            savedMs = savedMs,
            onResume = {
                pendingResumePrompt = null
                launchPlaybackNow(ch, url, pendingResumeTitle, savedMs)
            },
            onStartOver = {
                pendingResumePrompt = null
                launchPlaybackNow(ch, url, pendingResumeTitle, 0L)
            },
            onDismiss = { pendingResumePrompt = null }
        )
    }

    if (showEpgDialog) {
        EpgChannelDialog(
            isEn = settings.language == AppLang.EN,
            channelName = currentChannel?.name ?: "EPG",
            epgLoading = epgLoading,
            epgItems = epgItems,
            onDismiss = { showEpgDialog = false }
        )
    }

    if (showScreenShareDialog) {
        ScreenShareDialog(
            isEn = settings.language == AppLang.EN,
            context = context,
            onDismiss = { showScreenShareDialog = false }
        )
    }

    if (showQualityDialog) {
        VideoQualityDialog(
            isEn = settings.language == AppLang.EN,
            selectedQualityLabel = selectedQualityLabel,
            mainPlayer = mainPlayer,
            onSelect = { selectedQualityLabel = it },
            onDismiss = { showQualityDialog = false }
        )
    }

    if (showTracksDialog) {
        TracksPickerDialog(
            isEn = settings.language == AppLang.EN,
            tracksDialogTab = tracksDialogTab,
            playbackState = playbackState,
            onDismiss = { showTracksDialog = false; wakeControls() }
        )
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Modifier.mediaClick(details: (() -> Unit)?, open: () -> Unit): Modifier {
    if (details == null) return clickable(onClick = open)
    var held by remember { mutableStateOf(false) }
    return onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (key.keyCode !in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A)) return@onPreviewKeyEvent false
        if (key.action == KeyEvent.ACTION_DOWN) {
            if (key.repeatCount == 0) held = false
            if (key.isLongPress) held = true
        } else if (key.action == KeyEvent.ACTION_UP && !key.isCanceled) {
            val longPress = held || key.eventTime - key.downTime >= android.view.ViewConfiguration.getLongPressTimeout()
            held = false
            if (longPress) details() else open()
        }
        true
    }.combinedClickable(onLongClick = details, onLongClickLabel = "Ayrıntılar", onClick = open)
}

@Composable
private fun VodGridPosterCard(
    item: ChannelEntity,
    isMovies: Boolean,
    posterSize: Dp = Dp.Unspecified,
    focus: Modifier = Modifier,
    details: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val cardWidth = Modifier
    var focused by remember { mutableStateOf(false) }
    Box {
    Column(
        modifier = cardWidth.then(focus)
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .onFocusChanged { focused = it.isFocused }
            .background(if (focused && tvMode) focusBlue else GeminiColors.CardBg)
            .border(
                width = if (focused) 4.dp else 1.dp,
                color = if (focused) Color(0xFFF5C76B) else GeminiColors.Line,
                shape = RoundedCornerShape(13.dp)
            )
            .mediaClick(details, onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f/3f)
                .background(GeminiColors.Raised),
            contentAlignment = Alignment.Center
        ) {
            MediaArtwork(item.logoUrl,item.kind,Modifier.fillMaxSize())
            if (item.rating.isNotBlank()) {
                Text(
                    "★ ${item.rating}",
                    color = Color(0xFFF5C76B),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        Column(modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp)) {
            Text(
                item.name,
                modifier = Modifier.fillMaxWidth().scrollingMediaTitle(),
                color = GeminiColors.TextMain,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip
            )
            Text(
                listOf(item.year,item.groupName).filter{it.isNotBlank()}.joinToString(" · "),
                color = GeminiColors.Muted,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
    MediaStar(item,Modifier.align(Alignment.TopEnd).padding(3.dp))
    }
}

@Composable
private fun MediaStar(item:ChannelEntity,modifier:Modifier=Modifier){
    val context=LocalContext.current
    val app=context.applicationContext as FreeIptvApp
    val scope=rememberCoroutineScope()
    Box(modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha=.72f))
        .tvOutline().clickable{
            scope.launch(Dispatchers.IO) {app.db.channelDao().toggleFavorite(item.id)}
        },contentAlignment=Alignment.Center){
        Icon(if(item.isFavorite)Icons.Rounded.Star else Icons.Rounded.StarBorder,
            (if(app.prefs.settings.value.language==AppLang.EN)"Favorite " else "Favori ")+item.name,
            tint=if(item.isFavorite)focusGold else Color.White,modifier=Modifier.size(21.dp))
    }
}

@Composable
private fun NetflixHomeSection(
    modifier: Modifier,
    isCompactPhone: Boolean = false,
    playlistId: Long,
    activePlaylistName: String?,
    homeMovies: List<ChannelEntity>,
    homeSeries: List<ChannelEntity>,
    homeSports: List<ChannelEntity>,
    recentHistory: List<WatchHistoryEntity>,
    onSwitchTab: (NavTab, String?) -> Unit,
    onOpenVodDetail: (ChannelEntity) -> Unit,
    onPlaySport: (ChannelEntity) -> Unit,
    onResumeHistory: (WatchHistoryEntity) -> Unit
) {
    val latestMovies = remember(homeMovies) { homeMovies.take(20) }
    val latestSeries = remember(homeSeries) { homeSeries.take(20) }
    val liveSports = remember(homeSports) {
        homeSports
            .filter { SPORTS_REGEX.containsMatchIn("${it.name} ${it.groupName}") }
            .sortedBy { ch ->
                if (ch.name.startsWith("TR", ignoreCase = true) || ch.groupName.startsWith("TR", ignoreCase = true) ||
                    ch.name.contains("BEIN", ignoreCase = true) || ch.name.contains("TRT SPOR", ignoreCase = true) ||
                    ch.name.contains("S SPORT", ignoreCase = true)
                ) 0 else 1
            }
            .take(24)
    }
    val heroItem = latestSeries.firstOrNull() ?: latestMovies.firstOrNull()

    LazyColumn(
        modifier = modifier.padding(horizontal = if (isCompactPhone) 12.dp else 20.dp, vertical = if (isCompactPhone) 10.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (isCompactPhone) 14.dp else 18.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                            listOf(Color(0xFF141B34), Color(0xFF261D4A), Color(0xFF0E121E))
                        )
                    )
                    .border(1.dp, Color(0xFFF5C76B).copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                    .padding(if (isCompactPhone) 14.dp else 20.dp),
                horizontalArrangement = Arrangement.spacedBy(if (isCompactPhone) 12.dp else 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!isCompactPhone && heroItem != null && heroItem.logoUrl.isNotBlank()) {
                    AsyncImage(
                        model = heroItem.logoUrl,
                        contentDescription = heroItem.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(105.dp)
                            .height(150.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.5.dp, Color(0xFFF5C76B), RoundedCornerShape(12.dp))
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(
                        if (heroItem != null) "✦ ÖNE ÇIKAN · ${if (heroItem.kind == MediaKind.SERIES) "DİZİ" else "FİLM"} · ${heroItem.groupName}"
                        else "✦ ÖNE ÇIKAN · FREEIPTV PLAYERS",
                        color = Color(0xFFF5C76B),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        heroItem?.name ?: (activePlaylistName ?: "FreeIPTV Players'a Hoş Geldin"),
                        color = GeminiColors.TextMain,
                        fontSize = if (isCompactPhone) 19.sp else 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "Canlı TV, Spor, 4K Filmler ve Sezonlu Diziler — tek dokunuşla izlemeye başla.",
                        color = GeminiColors.Muted,
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (heroItem != null) {
                            ActionPill(if (heroItem.kind == MediaKind.SERIES) "▶ Sezonları Gör & İzle" else "▶ Hemen İzle", gradient = true) {
                                onOpenVodDetail(heroItem)
                            }
                        }
                        ActionPill("📡 Canlı TV'ye Geç", highlighted = true) { onSwitchTab(NavTab.LIVE, null) }
                        ActionPill("⚽ Spor") { onSwitchTab(NavTab.SPORTS, null) }
                    }
                }
            }
        }
        val vodHistory = recentHistory.filter { it.kind != MediaKind.LIVE && !it.finished() && it.positionMs>0 }
        if (vodHistory.isNotEmpty()) {
            item {
                Text("▶ Kaldığın Yerden Devam Et  ›", modifier=Modifier.tvOutline().clickable { onSwitchTab(NavTab.RECENT,null) }, color = Color(0xFFF5C76B), fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    vodHistory.take(15).forEach { h ->
                        Column(
                            modifier = Modifier
                                .width(155.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(GeminiColors.CardBg)
                                .border(1.dp, GeminiColors.Line, RoundedCornerShape(12.dp))
                                .tvOutline().clickable { onResumeHistory(h) }
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth().height(95.dp).background(GeminiColors.Raised),
                                contentAlignment = Alignment.Center
                            ) {
                                MediaArtwork(h.logoUrl,h.kind,Modifier.fillMaxSize())
                            }
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(h.name, modifier = Modifier.scrollingMediaTitle(), maxLines = 1, softWrap = false, color = GeminiColors.TextMain, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                if(h.durationMs>0) LinearProgressIndicator(progress={ (h.positionMs.toFloat()/h.durationMs).coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth().height(3.dp),color=GeminiColors.GeminiBlue)
                                Text("▶ ${formatDuration(h.positionMs)}", color = Color(0xFFF5C76B), fontSize = 10.5.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
        if (vodHistory.isEmpty()) {
            item {
                Text("▶ Kaldığın Yerden Devam Et  ›", modifier=Modifier.tvOutline().clickable { onSwitchTab(NavTab.RECENT,null) }, color = Color(0xFFF5C76B), fontWeight = FontWeight.Bold)
                Text("Yarım bıraktığın filmler ve bölümler burada görünür.", color = GeminiColors.Muted, fontSize = 12.sp)
            }
        }
        if (latestSeries.isNotEmpty()) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(if(latestSeries.any{it.catalogTimeMs>0})"Son Eklenen Diziler" else "Diziler", color = GeminiColors.TextMain, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                    Text("Tümünü Gör →", color = Color(0xFFF5C76B), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.tvOutline().clickable { onSwitchTab(NavTab.SERIES, "🔥 Son Eklenenler") })
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    latestSeries.forEach { s ->
                        Column(
                            modifier = Modifier
                                .width(if (isCompactPhone) 108.dp else 132.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(GeminiColors.CardBg)
                                .border(1.dp, GeminiColors.Line, RoundedCornerShape(12.dp))
                                .tvOutline().clickable { onOpenVodDetail(s) }
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth().height(if (isCompactPhone) 139.dp else 175.dp).background(GeminiColors.Raised),
                                contentAlignment = Alignment.Center
                            ) {
                                MediaArtwork(s.logoUrl,s.kind,Modifier.fillMaxSize())
                            }
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(s.name, modifier = Modifier.scrollingMediaTitle(), maxLines = 1, softWrap = false, color = GeminiColors.TextMain, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(s.groupName, color = GeminiColors.Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (latestMovies.isNotEmpty()) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(if(latestMovies.any{it.catalogTimeMs>0})"Son Eklenen Filmler" else "Filmler", color = GeminiColors.TextMain, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                    Text("Tümünü Gör →", color = Color(0xFFF5C76B), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.tvOutline().clickable { onSwitchTab(NavTab.MOVIES, "🔥 Son Eklenenler") })
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    latestMovies.forEach { m ->
                        Column(
                            modifier = Modifier
                                .width(if (isCompactPhone) 108.dp else 132.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(GeminiColors.CardBg)
                                .border(1.dp, GeminiColors.Line, RoundedCornerShape(12.dp))
                                .tvOutline().clickable { onOpenVodDetail(m) }
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth().height(if (isCompactPhone) 139.dp else 175.dp).background(GeminiColors.Raised),
                                contentAlignment = Alignment.Center
                            ) {
                                MediaArtwork(m.logoUrl,m.kind,Modifier.fillMaxSize())
                            }
                            Column(modifier = Modifier.padding(8.dp)) {
                                Text(m.name, modifier = Modifier.scrollingMediaTitle(), maxLines = 1, softWrap = false, color = GeminiColors.TextMain, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(m.groupName, color = GeminiColors.Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (liveSports.isNotEmpty()) {
            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("⚽ Canlı Maç & Spor Kanalları", color = GeminiColors.TextMain, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                    Text("Tümünü Gör →", color = Color(0xFFF5C76B), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.tvOutline().clickable { onSwitchTab(NavTab.SPORTS, null) })
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    liveSports.forEach { sp ->
                        ActionPill("📺 ${sp.name}") { onPlaySport(sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneCategoryRail(title: String, categories: List<String>, selected: String,
                              select: (String) -> Unit, edit: (() -> Unit)?) {
    Column(modifier = Modifier.width(108.dp).fillMaxHeight().background(GeminiColors.Panel).padding(4.dp)) {
        Text(title, color = Color(0xFFF5C76B), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(4.dp))
        if (edit != null) Text("Düzenle", color = Color(0xFF75D9AD), fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().clickable(onClick = edit).padding(8.dp))
        LazyColumn {
            items(categories) { cat ->
                val active = cat == selected
                Text(cat, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 11.sp,
                    color = if (active) Color(0xFFF5C76B) else GeminiColors.TextMain,
                    modifier = Modifier.fillMaxWidth().background(if (active) GeminiColors.Raised else Color.Transparent,
                        RoundedCornerShape(8.dp)).clickable { select(cat) }.padding(horizontal = 5.dp, vertical = 10.dp))
            }
        }
    }
}

@Composable
private fun GoldStandardVodSection(
    posterStyle:String,
    modifier: Modifier,
    playlistId: Long,
    channelDao: ChannelDao,
    isMovies: Boolean,
    isCompactPhone: Boolean,
    latestItems: List<ChannelEntity>,
    profileOwner: String,
    historyEnabled: Boolean,
    onResumeHistory: (WatchHistoryEntity) -> Unit,
    hiddenForKind: Set<String>,
    selectedGroup: String,
    onSelectGroup: (String) -> Unit,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    sortMode: SortMode,
    onCycleSort: () -> Unit,
    onOpenCategoryManager: () -> Unit,
    browse: TvBrowseFocus,
    onDetails: (ChannelEntity) -> Unit,
    onSelectItem: (ChannelEntity) -> Unit
) {
    val kind = if (isMovies) MediaKind.MOVIE else MediaKind.SERIES
    val rawGroupCounts by remember(playlistId, kind) {
        channelDao.observeGroupCounts(playlistId, kind)
    }.collectAsState(initial = emptyList())

    val vodGroupCounts = remember(rawGroupCounts, hiddenForKind) {
        val map = LinkedHashMap<String, Int>()
        rawGroupCounts.forEach { gc ->
            val g = gc.groupName.ifBlank { "Genel" }
            if (g !in hiddenForKind) map[g] = (map[g] ?: 0) + gc.cnt
        }
        map
    }
    val totalVodCount = remember(vodGroupCounts) { vodGroupCounts.values.sum() }
    val vodCats = remember(vodGroupCounts) {
        listOf("🔥 Son Eklenenler", "Tümü") + vodGroupCounts.keys.sorted()
    }
    val activeVodCat = if (selectedGroup in vodCats || (tvMode && vodGroupCounts.isEmpty())) selectedGroup else "🔥 Son Eklenenler"

    var year by remember(playlistId,kind){mutableStateOf("")}
    var rating by remember(playlistId,kind){mutableIntStateOf(0)}
    var filters by remember{mutableStateOf(false)}
    val years by remember(playlistId,kind){channelDao.vodYears(playlistId,kind)}.collectAsState(initial=emptyList())
    val history by remember(playlistId,profileOwner,kind){channelDao.vodHistory(playlistId,profileOwner,kind)}.collectAsState(initial=emptyList())
    val unseenHistory=remember(history,hiddenForKind){history.filter{it.groupName !in hiddenForKind && it.positionMs>0 && !it.finished()}.take(12)}
    val newest=activeVodCat=="🔥 Son Eklenenler"
    val ordering=if(newest && searchQuery.isBlank()) "NEWEST" else sortMode.name
    var limit by remember(playlistId,kind,activeVodCat,searchQuery,ordering,year,rating,hiddenForKind){mutableIntStateOf(180)}
    val vodFiltered by key(playlistId,kind,activeVodCat,searchQuery,ordering,year,rating,hiddenForKind){
        remember(limit){channelDao.browseVod(playlistId,kind,hiddenForKind.toList().ifEmpty{listOf("\u0000")},
            activeVodCat.takeUnless{it=="Tümü" || newest || searchQuery.isNotBlank()},foldSearch(searchQuery.trim()),
            year,rating,ordering,limit)}.collectAsState(initial=emptyList())
    }

    val app=LocalContext.current.applicationContext as FreeIptvApp
    val en=app.prefs.settings.value.language==AppLang.EN
    val grid=rememberLazyGridState()
    val tabs=rememberLazyListState()
    val target=browse.target(vodFiltered){grid.scrollToItem(it)}
    LaunchedEffect(activeVodCat,vodCats){
        val i=vodCats.indexOf(activeVodCat)
        if(i>=0)tabs.scrollToItem(i)
    }
    LaunchedEffect(activeVodCat,searchQuery,sortMode,year,rating){if(browse.pending==null)grid.scrollToItem(0)}
    LaunchedEffect(grid,vodFiltered.size,limit){
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.collect { last ->
            if(vodFiltered.size>=limit && last>=vodFiltered.size-18)limit+=180
        }
    }
    if(filters) AlertDialog(onDismissRequest={filters=false},containerColor=GeminiColors.Panel,
        title={Text(if(en)"Filter movies and series" else "Film ve dizi filtreleri")},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(if(en)"Year" else "Yıl")
            LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                items(listOf("")+years){y->ActionPill(y.ifBlank{if(en)"All" else "Tümü"},highlighted=year==y){year=y}}
            }
            Text(if(en)"Minimum provider rating" else "En düşük sağlayıcı puanı")
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                listOf(0,5,7,8).forEach{p->ActionPill(if(p==0)"—" else "$p+",highlighted=rating==p){rating=p}}
            }
        }},
        confirmButton={TextButton(onClick={filters=false}){Text(if(en)"Done" else "Tamam")}},
        dismissButton={TextButton(onClick={year="";rating=0}){Text(if(en)"Reset" else "Sıfırla")}})

    var dialog by remember{mutableStateOf(false)}
    fun title(g:String)=when(g){
        "🔥 Son Eklenenler"->if(en)"Recently added" else "Son eklenenler"
        "Tümü"->if(en)"All" else g
        else->g
    }
    if(dialog){
        var filter by remember{mutableStateOf("")}
        AlertDialog(onDismissRequest={dialog=false},containerColor=GeminiColors.Panel,
            title={Text(if(en)"Genres" else "Türler",color=focusGold)},
            text={Column{
                OutlinedTextField(filter,{filter=it},singleLine=true,placeholder={Text(if(en)"Find genre" else "Tür ara")})
                LazyColumn(Modifier.heightIn(max=340.dp)){
                    items(vodCats.filter{foldSearch(title(it)).contains(foldSearch(filter))}){g->
                        Text(title(g),Modifier.fillMaxWidth().tvOutline().clickable{dialog=false;onSelectGroup(g)}.padding(13.dp),color=if(activeVodCat==g)focusGold else Color.White)
                    }
                }
            }},confirmButton={TextButton(onClick={dialog=false}){Text(if(en)"Close" else "Kapat")}},
              dismissButton={TextButton(onClick={dialog=false;onOpenCategoryManager()}){Text(if(en)"Edit" else "Düzenle")}})
    }
    Column(modifier.padding(horizontal=12.dp,vertical=7.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
        val label=if(isMovies)(if(en)"Movies" else "Filmler") else (if(en)"Series" else "Diziler")
        if(!tvMode) OutlinedTextField(searchQuery,onSearchChange,Modifier.fillMaxWidth(),singleLine=true,
            placeholder={Text(if(en)"Search" else if(isMovies)"Film ara" else "Dizi ara",color=GeminiColors.Muted)},
            leadingIcon={Icon(Icons.Rounded.Search,null,tint=GeminiColors.Muted)},
            shape=RoundedCornerShape(13.dp),textStyle=LocalTextStyle.current.copy(color=Color.White,fontSize=14.sp),
            colors=OutlinedTextFieldDefaults.colors(focusedBorderColor=focusGold,unfocusedBorderColor=GeminiColors.Line,focusedContainerColor=GeminiColors.CardBg,unfocusedContainerColor=GeminiColors.CardBg))
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Text(if(tvMode && searchQuery.isNotBlank())searchQuery else label,Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.Bold,color=Color.White,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(vodFiltered.size.toString(),color=GeminiColors.Muted,fontSize=12.sp)
            ActionPill(if(en)"Genres" else "Türler"){dialog=true}
            ActionPill(if(en)"Filter" else "Filtre",highlighted=year.isNotBlank() || rating>0){filters=true}
            ActionPill(when(sortMode){ SortMode.NAME_ASC->"A–Z";SortMode.NAME_DESC->"Z–A";SortMode.NEWEST->if(en)"New" else "Yeni";else->"⇅" }){onCycleSort()}
        }
        LazyRow(state=tabs,horizontalArrangement=Arrangement.spacedBy(7.dp)){
            items(vodCats){g->
                val active=g==activeVodCat
                Text(title(g),Modifier.clip(RoundedCornerShape(18.dp)).background(if(active)focusGold else GeminiColors.CardBg)
                    .tvOutline().clickable{onSelectGroup(g)}.padding(horizontal=14.dp,vertical=9.dp),fontWeight=FontWeight.SemiBold,fontSize=13.sp,color=if(active)GeminiColors.Ink else Color.White,maxLines=1)
            }
        }
        if(historyEnabled && newest && searchQuery.isBlank() && year.isBlank() && rating==0 && unseenHistory.isNotEmpty()){
            Text(if(en)"Continue watching" else "Kaldığın yerden devam et",color=GeminiColors.TextMain,fontWeight=FontWeight.Bold)
            LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                items(unseenHistory,key={it.streamUrl}){h->
                    Column(Modifier.width(if(tvMode)190.dp else 146.dp).clip(RoundedCornerShape(10.dp)).background(GeminiColors.CardBg)
                        .tvOutline().clickable{onResumeHistory(h)}.padding(8.dp)){
                        Text(h.name,Modifier.fillMaxWidth().scrollingMediaTitle(),color=Color.White,maxLines=1,softWrap=false,overflow=TextOverflow.Clip,fontSize=12.sp)
                        LinearProgressIndicator(progress={if(h.durationMs>0)(h.positionMs.toFloat()/h.durationMs).coerceIn(0f,1f) else 0f},
                            modifier=Modifier.fillMaxWidth().padding(top=6.dp),color=focusGold)
                    }
                }
            }
        }
        if(newest && searchQuery.isBlank())Text(if(en)if(isMovies)"Recently added movies" else "Recently added series" else if(isMovies)"Son eklenen filmler" else "Son eklenen diziler",fontWeight=FontWeight.Bold,color=GeminiColors.TextMain)
        if(vodFiltered.isEmpty())Text(if(en)"No matches" else "Sonuç bulunamadı",color=GeminiColors.Muted)
        val min=if(tvMode){if(posterStyle=="large")195.dp else 141.dp}else if(posterStyle=="large")148.dp else 102.dp
        LazyVerticalGrid(state=grid,columns=if(posterStyle=="list")GridCells.Fixed(1) else GridCells.Adaptive(min),
            modifier=Modifier.weight(1f).fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
            items(vodFiltered,key={it.id}){item->
                val focus=browse.item(item.id,target,false)
                val details:(()->Unit)?=if(tvMode)({onDetails(item)})else null
                if(posterStyle=="list") PosterListEntry(item,focus,details){onSelectItem(item)}
                else VodGridPosterCard(item,isMovies,min,focus,details){onSelectItem(item)}
            }
        }
    }
}

@Composable
private fun GoldStandardLiveSection(
    history: List<WatchHistoryEntity>,
    exitPreview: () -> Unit,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    modifier: Modifier,
    playlistId: Long,
    channelDao: ChannelDao,
    activeTab: NavTab,
    isCompactPhone: Boolean,
    homeSports: List<ChannelEntity>,
    hiddenForKind: Set<String>,
    selectedGroup: String,
    onSelectGroup: (String) -> Unit,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    sortMode: SortMode,
    currentChannel: ChannelEntity?,
    previousChannel: ChannelEntity?,
    mainPlayer: androidx.media3.exoplayer.ExoPlayer,
    settings: PlayerSettings,
    playbackState: PlaybackUiState,
    epgNowTitle: String?,
    digitOverlay: String,
    browse: TvBrowseFocus,
    onDetails: (ChannelEntity) -> Unit,
    onOpenChannel: (ChannelEntity) -> Unit,
    onToggleFav: (ChannelEntity) -> Unit,
    onPlayPrev: () -> Unit,
    onOpenEpg: () -> Unit,
    onOpenShare: () -> Unit,
    onEnterFullscreen: () -> Unit,
    onOpenCategoryManager: () -> Unit,
    onCycleAspect: () -> Unit,
    onLiveList: (List<ChannelEntity>) -> Unit,
    liveControls: @Composable BoxScope.() -> Unit
) {
    val rawLiveGroupCounts by remember(playlistId, activeTab) {
        if (activeTab == NavTab.LIVE) channelDao.observeGroupCounts(playlistId, MediaKind.LIVE)
        else kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    val favRaw by remember(playlistId, activeTab) {
        if (activeTab == NavTab.FAVORITES) channelDao.observeFavorites(playlistId)
        else kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(initial = emptyList())

    val suppressed=remember(settings.hiddenGroups){settings.hiddenGroups.filter{it.startsWith("station:")}.toSet()}
    var editing by remember(playlistId,activeTab){mutableStateOf(false)}
    if(editing) EditStations88(channelDao,playlistId,settings,activeTab==NavTab.SPORTS){editing=false}
    val folderApp=LocalContext.current.applicationContext as FreeIptvApp
    val folderOwner=folderApp.prefs.profileOwner(settings.activeProfile.takeUnless { it=="Profil Ekle" || it.isBlank() } ?: if(settings.language==AppLang.EN) "Guest" else "Misafir")
    val folderPrefs=remember{folderApp.getSharedPreferences("freeiptv_prefs",0)}
    var foldersJson by remember{mutableStateOf(folderPrefs.getString("favorite_folders","{}") ?: "{}")}
    var orderJson by remember{mutableStateOf(folderPrefs.getString("favorite_orders","{}") ?: "{}")}
    var editOrder by remember(playlistId,folderOwner){mutableStateOf(false)}
    DisposableEffect(folderPrefs){
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{prefs,key->
            if(key=="favorite_folders")foldersJson=prefs.getString(key,"{}") ?: "{}"
            if(key=="favorite_orders")orderJson=prefs.getString(key,"{}") ?: "{}"
        }
        folderPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose{folderPrefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    val folders=remember(foldersJson,folderOwner){readFavoriteFolders(foldersJson,folderOwner)}
    var editFolders by remember{mutableStateOf(false)}
    val order=remember(orderJson,folderOwner){FavoriteOrder.read(orderJson,folderOwner)}
    val favChannels = remember(favRaw,settings.hiddenGroups,order) {
        FavoriteOrder.sort(favRaw.filterNot { "${it.kind.name}:${it.groupName}" in settings.hiddenGroups || it.stationHidden(suppressed) },order)
    }
    if(editOrder) FavoriteOrderDialog(favChannels,settings.language==AppLang.EN,
        save={rows->
            orderJson=FavoriteOrder.update(folderPrefs.getString("favorite_orders","{}") ?: "{}",folderOwner,rows)
            folderPrefs.edit().putString("favorite_orders",orderJson).apply();editOrder=false
        },close={editOrder=false})
    if(editFolders)FavoriteFoldersDialog(folders,favChannels,settings.language==AppLang.EN,
        save={next->
            val root=runCatching{org.json.JSONObject(foldersJson)}.getOrElse{org.json.JSONObject()}
            val local=org.json.JSONObject()
            next.forEach{(name,ids)->local.put(name,org.json.JSONArray(ids.toList()))}
            root.put(folderOwner,local)
            foldersJson=root.toString()
            folderPrefs.edit().putString("favorite_folders",foldersJson).apply()
            editFolders=false
        },close={editFolders=false})
    val pureSports = remember(homeSports, activeTab) {
        if (activeTab != NavTab.SPORTS) emptyList() else homeSports.filter { SPORTS_REGEX.containsMatchIn("${it.name} ${it.groupName}") }
    }

    val liveGroupCounts = remember(activeTab, rawLiveGroupCounts, pureSports, favChannels, hiddenForKind,folders) {
        val map = LinkedHashMap<String, Int>()
        when (activeTab) {
            NavTab.SPORTS -> pureSports.forEach {
                val g = it.groupName.ifBlank { "Spor" }
                map[g] = (map[g] ?: 0) + 1
            }
            NavTab.FAVORITES -> favChannels.forEach {
                val type = when(it.kind){MediaKind.LIVE->"Canlı TV";MediaKind.MOVIE->"Filmler";MediaKind.SERIES->"Diziler"}
                val g = it.groupName.ifBlank { "Favoriler" }
                map["★ "+type]=(map["★ "+type] ?: 0)+1
                map[g] = (map[g] ?: 0) + 1
            }
            else -> rawLiveGroupCounts.forEach { gc ->
                val g = gc.groupName.ifBlank { "Genel" }
                if (g !in hiddenForKind) map[g] = (map[g] ?: 0) + gc.cnt
            }
        }
        map
    }
    val totalLiveCount = if(activeTab==NavTab.FAVORITES)favChannels.size else liveGroupCounts.values.sum()
    val liveCats = remember(liveGroupCounts,folders,activeTab) {
        listOf("Tümü") + (if(activeTab==NavTab.FAVORITES)folders.keys.sorted().map{"📁 "+it} else emptyList()) + liveGroupCounts.keys.sorted()
    }
    val activeLiveCat = if (selectedGroup in liveCats || (tvMode && liveGroupCounts.isEmpty())) selectedGroup else "Tümü"

    val dbLiveItems by key(playlistId, activeTab, activeLiveCat, searchQuery) {
        remember {
            val q = foldSearch(searchQuery.trim())
            when {
                activeTab == NavTab.SPORTS || activeTab == NavTab.FAVORITES -> kotlinx.coroutines.flow.flowOf(emptyList())
                q.isNotEmpty() -> channelDao.searchByKind(playlistId, MediaKind.LIVE, q)
                activeLiveCat != "Tümü" -> channelDao.observeByKindAndGroup(playlistId, MediaKind.LIVE, activeLiveCat)
                else -> channelDao.observeByKind(playlistId, MediaKind.LIVE)
            }
        }.collectAsState(initial = emptyList())
    }

    val liveFiltered = remember(activeTab, dbLiveItems, pureSports, favChannels, activeLiveCat, searchQuery, hiddenForKind, sortMode,suppressed,folders,order) {
        val q = foldSearch(searchQuery.trim())
        val base = when (activeTab) {
            NavTab.SPORTS -> pureSports.filter {
                (q.isEmpty() || it.searchName.contains(q) || foldSearch(it.groupName).contains(q)) &&
                (q.isNotEmpty() || activeLiveCat == "Tümü" || it.groupName.ifBlank { "Spor" } == activeLiveCat)
            }
            NavTab.FAVORITES -> favChannels.filter {
                (q.isEmpty() || it.searchName.contains(q) || foldSearch(it.groupName).contains(q)) &&
                (q.isNotEmpty() || activeLiveCat == "Tümü" || it.groupName.ifBlank { "Favoriler" } == activeLiveCat ||
                    activeLiveCat == "★ "+when(it.kind){MediaKind.LIVE->"Canlı TV";MediaKind.MOVIE->"Filmler";MediaKind.SERIES->"Diziler"} ||
                    (activeLiveCat.startsWith("📁 ") && visibilityKey(it.streamUrl) in folders[activeLiveCat.removePrefix("📁 ")].orEmpty()))
            }
            else -> dbLiveItems.filter { it.groupName !in hiddenForKind && !it.stationHidden(suppressed) }
        }
        if(activeTab==NavTab.FAVORITES && order.isNotEmpty())base else when (sortMode) {
            SortMode.NAME_ASC -> base.sortedBy { it.searchName }
            SortMode.NAME_DESC -> base.sortedByDescending { it.searchName }
            SortMode.NEWEST -> base.sortedByDescending { it.id }
            SortMode.DEFAULT -> base
        }
    }

    LaunchedEffect(liveFiltered, activeTab, selectedGroup, searchQuery, sortMode, hiddenForKind) {
        onLiveList(liveFiltered)
    }

    if (activeTab in listOf(NavTab.LIVE,NavTab.SPORTS) && (isCompactPhone || currentChannel == null)) {
        LiveDeck87(modifier,liveCats,activeLiveCat,onSelectGroup,searchQuery,onSearchChange,
            liveFiltered,history,currentChannel,browse,gridState,settings.language==AppLang.EN,
            onOpenChannel,onToggleFav,onOpenCategoryManager,onEnterFullscreen,edit={editing=true},sports=activeTab==NavTab.SPORTS) {
            if (currentChannel != null) {
                SinglePlayerSurface(player=mainPlayer,aspectMode=settings.aspectMode,subtitleSize=settings.subtitleSize,
                    subtitleColor=settings.subtitleColor,subtitleBackground=settings.subtitleBackground,modifier=Modifier.fillMaxSize())
                liveControls()
                Row(Modifier.align(Alignment.TopStart).padding(7.dp).background(Color.Black.copy(alpha=.65f),RoundedCornerShape(9.dp)).padding(7.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(if(settings.language==AppLang.EN) "● LIVE" else "● CANLI",fontSize=11.sp,color=Color(0xFFFF6767),fontWeight=FontWeight.Bold)
                    Text(playbackState.videoQualityBadge,color=Color.White,fontSize=11.sp)
                }
                Row(Modifier.align(Alignment.TopEnd).padding(6.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    ActionPill("📺"){onOpenShare()}
                    ActionPill("⛶"){onEnterFullscreen()}
                    ActionPill("✕"){exitPreview()}
                }
                PlaybackStatusOverlay(playbackState)
            }
        }
        return
    }

    if (isCompactPhone) {
        Column(modifier = modifier) {
            if(activeTab==NavTab.FAVORITES)ActionPill(if(settings.language==AppLang.EN)"Order" else "Sırala"){editOrder=true}
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(195.dp)
                    .background(Color.Black)
                    .border(1.dp, Color(0xFFF5C76B).copy(alpha = 0.35f)),
                contentAlignment = Alignment.Center
            ) {
                SinglePlayerSurface(
                    player = mainPlayer,
                    aspectMode = settings.aspectMode,
                    subtitleSize = settings.subtitleSize,
                    subtitleColor = settings.subtitleColor,
                    subtitleBackground = settings.subtitleBackground,
                    modifier = Modifier.fillMaxSize()
                )
                liveControls()
                if (currentChannel == null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("📡 Canlı Yayın", color = Color(0xFFF5C76B), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                        Text("Aşağıdan kategori ve kanal seçin", color = GeminiColors.Muted, fontSize = 11.5.sp)
                    }
                } else {
                    Row(
                        modifier = Modifier.align(Alignment.TopStart).padding(start=8.dp, top=8.dp, end=114.dp)
                            .clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.65f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("● CANLI", color = Color(0xFFEF4444), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                        Text(currentChannel.name, modifier = Modifier.scrollingMediaTitle(), maxLines = 1, softWrap = false, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ActionPill("📺") { onOpenShare() }
                        ActionPill("⛶", gradient = true) { onEnterFullscreen() }
                    }
                }
                if (currentChannel != null) PlaybackStatusOverlay(playbackState)
            }

            Row(Modifier.fillMaxSize()) {
                PhoneCategoryRail("KATEGORİLER", liveCats, activeLiveCat, onSelectGroup, if (activeTab == NavTab.LIVE) onOpenCategoryManager else if(activeTab==NavTab.FAVORITES)({editFolders=true}) else null)
                Column(Modifier.weight(1f).fillMaxHeight().padding(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        singleLine = true,
                        placeholder = { Text("🔍 Kanal ara...", color = GeminiColors.Muted, fontSize = 12.sp) },
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                        shape = RoundedCornerShape(10.dp),
                        textStyle = LocalTextStyle.current.copy(color = GeminiColors.TextMain, fontSize = 12.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFFF5C76B),
                            unfocusedBorderColor = GeminiColors.Line,
                            focusedContainerColor = GeminiColors.CardBg,
                            unfocusedContainerColor = GeminiColors.CardBg
                        )
                    )

                }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                items(liveFiltered, key = { it.id }) { ch ->
                    val isAct = currentChannel?.id == ch.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .background(if (isAct) Color(0xFFF5C76B).copy(alpha = 0.16f) else GeminiColors.CardBg.copy(alpha = 0.7f))
                            .border(1.dp, if (isAct) Color(0xFFF5C76B) else GeminiColors.Line.copy(alpha = 0.5f), RoundedCornerShape(11.dp))
                            .clickable { if (isAct && ch.kind==MediaKind.LIVE) onEnterFullscreen() else onOpenChannel(ch) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(GeminiColors.Raised),
                            contentAlignment = Alignment.Center
                        ) {
                            MediaArtwork(ch.logoUrl,ch.kind,Modifier.fillMaxSize())
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ch.name, modifier = Modifier.scrollingMediaTitle(), maxLines = 1, softWrap = false, color = GeminiColors.TextMain, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                            Text(ch.groupName, color = GeminiColors.Muted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            if (ch.isFavorite) "★" else "☆",
                            color = if (ch.isFavorite) Color(0xFFF5C76B) else GeminiColors.Muted,
                            fontSize = 16.sp,
                            modifier = Modifier.tvOutline().clickable { onToggleFav(ch) }.padding(4.dp)
                        )
                    }
                }
            }
        }
            }
        }
    } else {
        Row(modifier = modifier) {
            Column(
                modifier = Modifier
                    .width((LocalConfiguration.current.screenWidthDp * 0.18f).coerceIn(118f,190f).dp)
                    .fillMaxHeight()
                    .background(GeminiColors.Panel)
                    .border(width = 1.dp, color = GeminiColors.Line.copy(alpha = 0.4f))
                    .padding(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("KATEGORİLER", color = Color(0xFFF5C76B), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                    if (activeTab == NavTab.LIVE) {
                        ActionPill(if (tvMode) "Seç" else "🗂 Seç") { onOpenCategoryManager() }
                    } else if(activeTab==NavTab.FAVORITES) {
                        ActionPill("📁"){editFolders=true}
                    }
                }
                Spacer(Modifier.height(4.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(liveCats) { cat ->
                        val isSel = cat == activeLiveCat
                        var catFocused by remember { mutableStateOf(false) }
                        val cnt = if (cat == "Tümü") totalLiveCount else if(cat.startsWith("📁 ")) favChannels.count{visibilityKey(it.streamUrl) in folders[cat.removePrefix("📁 ")].orEmpty()} else (liveGroupCounts[cat] ?: 0)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .onFocusChanged { catFocused = it.isFocused }
                                .background(
                                    when {
                                        catFocused -> focusBlue
                                        isSel -> Color(0xFFF5C76B).copy(alpha = 0.20f)
                                        else -> Color.Transparent
                                    }
                                )
                                .border(
                                    if (catFocused) 3.dp else 1.dp,
                                    when {
                                        catFocused -> focusGold
                                        isSel -> Color(0xFFF5C76B).copy(alpha = 0.85f)
                                        else -> Color.Transparent
                                    },
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { onSelectGroup(cat) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = cat,
                                color = if (isSel) Color(0xFFF5C76B) else GeminiColors.TextMain,
                                fontSize = 12.sp,
                                fontWeight = if (isSel || catFocused) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("$cnt", color = if (isSel) Color(0xFFF5C76B) else GeminiColors.Muted, fontSize = 10.5.sp)
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .width((LocalConfiguration.current.screenWidthDp * 0.26f).coerceIn(160f,290f).dp)
                    .fillMaxHeight()
                    .background(Color(0xFF10141F))
                    .border(width = 1.dp, color = GeminiColors.Line.copy(alpha = 0.4f))
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (activeTab != NavTab.FAVORITES) ActionPill(if(settings.language==AppLang.EN)"Edit channels" else "Kanalları düzenle"){editing=true}
                else ActionPill(if(settings.language==AppLang.EN)"Order" else "Sırala"){editOrder=true}
                if (tvMode) {
                    Text(
                        if (searchQuery.isBlank()) "Kanallar · ${liveFiltered.size}" else "Ara · $searchQuery",
                        color = GeminiColors.TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(5.dp)
                    )
                } else {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchChange,
                        singleLine = true,
                        placeholder = { Text("🔍 Kanal ara...", color = GeminiColors.Muted, fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(10.dp),
                        textStyle = LocalTextStyle.current.copy(color = GeminiColors.TextMain, fontSize = 12.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color(0xFFF5C76B),
                            unfocusedBorderColor = GeminiColors.Line,
                            focusedContainerColor = GeminiColors.CardBg,
                            unfocusedContainerColor = GeminiColors.CardBg
                        )
                    )
                }
                val list = rememberLazyListState()
                val target = browse.target(liveFiltered) { list.scrollToItem(it) }
                if (tvMode && liveFiltered.isEmpty() && searchQuery.isNotBlank()) {
                    Text("Sonuç yok. Geri ile aramayı temizle.", color = GeminiColors.Muted)
                }
                LazyColumn(
                    state = list,
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    items(liveFiltered, key = { it.id }) { ch ->
                        val isAct = currentChannel?.id == ch.id
                        var rowFocused by remember { mutableStateOf(false) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(11.dp))
                                .then(browse.item(ch.id, target, ch.id == liveFiltered.firstOrNull()?.id))
                                .onFocusChanged { rowFocused = it.isFocused }
                                .background(
                                    when {
                                        rowFocused -> focusBlue
                                        isAct -> Color(0xFFF5C76B).copy(alpha = 0.16f)
                                        else -> GeminiColors.CardBg.copy(alpha = 0.55f)
                                    }
                                )
                                .border(
                                    if (rowFocused) 3.dp else 1.dp,
                                    when {
                                        rowFocused -> Color(0xFFF5C76B)
                                        isAct -> Color(0xFFF5C76B).copy(alpha = 0.8f)
                                        else -> GeminiColors.Line.copy(alpha = 0.45f)
                                    },
                                    RoundedCornerShape(11.dp)
                                )
                                .mediaClick(
                                    details = if (tvMode && ch.kind != MediaKind.LIVE) ({ onDetails(ch) }) else null,
                                    open = { if (isAct && ch.kind == MediaKind.LIVE) onEnterFullscreen() else onOpenChannel(ch) }
                                )
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(GeminiColors.Raised),
                                contentAlignment = Alignment.Center
                            ) {
                                MediaArtwork(ch.logoUrl,ch.kind,Modifier.fillMaxSize())
                            }
                            Spacer(Modifier.width(9.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ch.name, modifier = if(rowFocused || !tvMode) Modifier.scrollingMediaTitle() else Modifier, maxLines = 1, softWrap = false, overflow=TextOverflow.Ellipsis, color = if(isAct) focusGold else GeminiColors.TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(ch.groupName, color = GeminiColors.Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            var starFocused by remember { mutableStateOf(false) }
                            Box(
                                Modifier.size(28.dp).clip(CircleShape)
                                    .onFocusChanged { starFocused = it.isFocused }
                                    .background(if (starFocused) focusGold else Color.Transparent)
                                    .clickable { onToggleFav(ch) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    if (ch.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                    contentDescription = "Favori",
                                    tint = if (starFocused) GeminiColors.Ink else if (ch.isFavorite) focusGold else GeminiColors.Muted,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(GeminiColors.Ink)
                    .padding(12.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.dp, Color(0xFFF5C76B).copy(alpha = 0.38f), RoundedCornerShape(18.dp))
                        .background(Color.Black)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GeminiColors.Panel.copy(alpha = 0.92f))
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "● CANLI YAYIN",
                                color = Color.White,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFFDC2626))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                            Text(
                                currentChannel?.name ?: "Kanal Seçilmedi",
                                color = GeminiColors.TextMain,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (playbackState.videoQualityBadge.isNotBlank()) {
                                Text(
                                    playbackState.videoQualityBadge,
                                    color = Color(0xFFF5C76B),
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            currentChannel?.let { ch ->
                                ActionPill(if (ch.isFavorite) "★ Favori" else "☆ Favori", highlighted = ch.isFavorite) {
                                    onToggleFav(ch)
                                }
                            }
                            if (previousChannel != null) {
                                ActionPill("↩ Önceki") { onPlayPrev() }
                            }
                            if (currentChannel != null) {
                                ActionPill("📅 EPG") { onOpenEpg() }
                            }
                            ActionPill("📺 Paylaş") { onOpenShare() }
                            if (currentChannel != null) {
                                ActionPill("⛶ Tam Ekran", gradient = true) { onEnterFullscreen() }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth().background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        SinglePlayerSurface(
                            player = mainPlayer,
                            aspectMode = settings.aspectMode,
                            subtitleSize = settings.subtitleSize,
                            subtitleColor = settings.subtitleColor,
                            subtitleBackground = settings.subtitleBackground,
                            modifier = Modifier.fillMaxSize()
                        )
                        liveControls()
                        if (currentChannel == null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("FreeIPTV Canlı Yayın", color = Color(0xFFF5C76B), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                                Spacer(Modifier.height(6.dp))
                                Text("Bir kanal seçip tam ekran için OK tuşuna basın.", color = GeminiColors.Muted, fontSize = 12.5.sp)
                            }
                        }
                        if (currentChannel != null) PlaybackStatusOverlay(playbackState)
                        if (digitOverlay.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(16.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(GeminiColors.Gradient)
                                    .padding(horizontal = 18.dp, vertical = 10.dp)
                            ) {
                                Text("CH $digitOverlay", color = GeminiColors.AccentInk, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GeminiColors.Panel.copy(alpha = 0.94f))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when {
                                playbackState.error != null -> "⚠ ${playbackState.error}"
                                !epgNowTitle.isNullOrBlank() -> "▶ $epgNowTitle"
                                currentChannel != null -> "▶ ${currentChannel.name}"
                                else -> "EPG Yayın Akışı Hazır"
                            },
                            color = GeminiColors.TextMain,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(currentChannel?.groupName.orEmpty(), color = GeminiColors.Muted, fontSize = 11.sp, maxLines = 1)
                            if (currentChannel != null) {
                                ActionPill(settings.aspectMode.label) { onCycleAspect() }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun navLabel(tab: NavTab, s: AppStrings): String = when (tab) {
    NavTab.HOME -> if (s.liveTv == "Live TV") "Home" else "Ana Sayfa"
    NavTab.LIVE -> s.liveTv
    NavTab.GUIDE -> if (s.liveTv == "Live TV") "TV Guide" else "Rehber"
    NavTab.SPORTS -> if (s.liveTv == "Live TV") "Sports" else "Spor"
    NavTab.MOVIES -> s.movies
    NavTab.SERIES -> s.series
    NavTab.FAVORITES -> s.favorites
    NavTab.RECENT -> s.recent
    NavTab.QR_ADD -> s.add
    NavTab.SETTINGS -> s.settings
}

@Composable
private fun BottomNavItem(tab: NavTab, label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .onFocusChanged { focused = it.isFocused }
            .then(
                when {
                    focused -> Modifier.background(Color(0xFF111827)).border(3.dp, Color(0xFFFFD166), RoundedCornerShape(16.dp))
                    selected -> Modifier
                        .background(GeminiColors.Gradient)
                        .then(if (focused) Modifier.border(2.dp, GeminiColors.TextMain, RoundedCornerShape(16.dp)) else Modifier)
                    else -> Modifier.background(Color.Transparent)
                }
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = tab.icon,
            contentDescription = label,
            tint = if (focused) Color.White else if (selected) GeminiColors.AccentInk else GeminiColors.Muted,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
            color = if (focused) Color.White else if (selected) GeminiColors.AccentInk else GeminiColors.Muted,
            maxLines = 1
        )
    }
}

@Composable
private fun RailIconButton(tab: NavTab, label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .width(74.dp)
            .clip(RoundedCornerShape(11.dp))
            .onFocusChanged { focused = it.isFocused }
            .then(
                when {
                    focused -> Modifier.background(Color(0xFF111827)).border(3.dp, Color(0xFFFFD166), RoundedCornerShape(11.dp))
                    selected -> Modifier
                        .background(GeminiColors.Gradient)
                        .border(if (focused) 2.5.dp else 1.5.dp, GeminiColors.TextMain, RoundedCornerShape(11.dp))
                    else -> Modifier
                        .background(GeminiColors.CardBg)
                        .border(1.dp, GeminiColors.Line, RoundedCornerShape(11.dp))
                }
            )
            .clickable { onClick() }
            .padding(vertical = 4.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Icon(
            imageVector = tab.icon,
            contentDescription = label,
            tint = if (focused) Color.White else if (selected) GeminiColors.AccentInk else GeminiColors.TextMain,
            modifier = Modifier.size(19.dp)
        )
        Text(
            text = label,
            fontSize = 9.5.sp,
            fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.SemiBold,
            color = if (focused) Color.White else if (selected) GeminiColors.AccentInk else GeminiColors.TextMain,
            maxLines = 1
        )
    }
}

@Composable
internal fun ActionPill(
    text: String,
    highlighted: Boolean = false,
    gradient: Boolean = false,
    textColor: Color? = null,
    icon:ImageVector?=null,
    iconLabel:String?=null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .onFocusChanged { focused = it.isFocused }
            .then(
                when {
                    focused -> Modifier.background(focusGold)
                    gradient -> Modifier
                        .background(GeminiColors.Gradient)
                        .then(if (focused) Modifier.border(2.dp, GeminiColors.TextMain, RoundedCornerShape(10.dp)) else Modifier)
                    highlighted -> Modifier
                        .background(GeminiColors.GeminiBlue.copy(alpha = 0.25f))
                        .border(if (focused) 2.dp else 1.dp, if (focused) GeminiColors.TextMain else GeminiColors.GeminiBlue, RoundedCornerShape(10.dp))
                    else -> Modifier
                        .background(if (focused) Color(0xFF111827) else GeminiColors.CardBg)
                        .border(if (focused) 2.dp else 1.dp, if (focused) GeminiColors.TextMain else GeminiColors.Line, RoundedCornerShape(10.dp))
                }
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        val ink=if (focused) GeminiColors.Ink else textColor ?: if (gradient) GeminiColors.AccentInk else GeminiColors.TextMain
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)){
            if(icon!=null)Icon(icon,contentDescription=iconLabel,tint=ink,modifier=Modifier.size(16.dp))
            if(text.isNotEmpty())Text(text,color=ink,fontSize=11.sp,
                fontWeight=if(gradient || highlighted || focused)FontWeight.Bold else FontWeight.Medium,maxLines=1)
        }
    }
}

internal fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(java.util.Locale.US, "%02d:%02d", m, s)
}

@Composable
private fun ChannelListPane(
    title: String,
    activePlaylist: PlaylistEntity?,
    allPlaylists: List<PlaylistEntity>,
    onCyclePlaylist: () -> Unit,
    sortMode: SortMode,
    onCycleSort: () -> Unit,
    onOpenCategoryManager: (() -> Unit)? = null,
    hiddenCount: Int = 0,
    isEnglish: Boolean = false,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    groups: List<String>,
    selectedGroup: String,
    onSelectGroup: (String) -> Unit,
    channels: List<ChannelEntity>,
    selectedChannelId: Long?,
    onSelectChannel: (ChannelEntity) -> Unit,
    onToggleFavorite: (ChannelEntity) -> Unit
) {
    val expiryText = remember(activePlaylist?.expiryDateMs) {
        val exp = activePlaylist?.expiryDateMs ?: 0L
        if (exp <= 0L) null else {
            val days = ((exp - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0L)
            if (isEnglish) "Expires: ${days}d" else "Kalan: $days gün"
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = GeminiColors.TextMain, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (onOpenCategoryManager != null) {
                        ActionPill(
                            text = if (isEnglish) "🗂 Filter" else "🗂 Ülke/Kat",
                            highlighted = hiddenCount > 0
                        ) { onOpenCategoryManager() }
                    }
                    ActionPill("⇅ ${sortMode.label}") { onCycleSort() }
                    Text("${channels.size}", color = GeminiColors.GeminiBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    (activePlaylist?.name ?: "Liste yok · Ekle'den yükleyin") + if (allPlaylists.size > 1) " ▾" else "",
                    color = GeminiColors.Muted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).clickable(enabled = allPlaylists.size > 1) { onCyclePlaylist() }
                )
                expiryText?.let {
                    Text(it, color = GeminiColors.GeminiBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Kanal, film veya dizi ara...", fontSize = 12.sp, color = GeminiColors.Faint) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = GeminiColors.GeminiBlue,
                    unfocusedBorderColor = GeminiColors.Line,
                    focusedTextColor = GeminiColors.TextMain,
                    unfocusedTextColor = GeminiColors.TextMain
                )
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                groups.take(25).forEach { g ->
                    val active = g == selectedGroup
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .then(if (active) Modifier.background(GeminiColors.Gradient) else Modifier.background(GeminiColors.CardBg))
                            .clickable { onSelectGroup(g) }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            g,
                            color = if (active) GeminiColors.AccentInk else GeminiColors.Muted,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = GeminiColors.Line.copy(alpha = 0.5f))
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(channels, key = { it.id }) { ch ->
                val active = ch.id == selectedChannelId
                var rowFocused by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { rowFocused = it.isFocused }
                        .background(if (active || rowFocused) GeminiColors.Raised else Color.Transparent)
                        .then(if (rowFocused) Modifier.border(2.dp, GeminiColors.TextMain) else Modifier)
                        .clickable { onSelectChannel(ch) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isVod = ch.kind != MediaKind.LIVE
                    val imgShape = if (isVod) RoundedCornerShape(10.dp) else CircleShape
                    Box(
                        modifier = Modifier
                            .then(if (isVod) Modifier.width(56.dp).height(82.dp) else Modifier.size(40.dp))
                            .clip(imgShape)
                            .background(GeminiColors.CardBg)
                            .border(1.5.dp, if (active) Color(0xFFF5C76B) else GeminiColors.Line, imgShape),
                        contentAlignment = Alignment.Center
                    ) {
                        MediaArtwork(ch.logoUrl,ch.kind,Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            ch.name,
                            modifier = Modifier.scrollingMediaTitle(),
                            color = GeminiColors.TextMain,
                            fontSize = if (isVod) 14.5.sp else 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        Text(
                            buildString {
                                append(ch.groupName)
                                if (ch.hasArchive) append(" · ⟲ Arşiv")
                                if (ch.rating.isNotBlank()) append(" · ★ ${ch.rating}")
                            },
                            color = GeminiColors.Muted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        if (ch.isFavorite) "★" else "☆",
                        color = if (ch.isFavorite) GeminiColors.GeminiBlue else GeminiColors.Faint,
                        fontSize = 16.sp,
                        modifier = Modifier.tvOutline().clickable { onToggleFavorite(ch) }.padding(6.dp)
                    )
                }
                HorizontalDivider(color = GeminiColors.Line.copy(alpha = 0.25f))
            }
        }
    }
}

@Composable
private fun MovieSeriesDetailPane(
    item: ChannelEntity,
    plot: String = "",
    episodes: List<EpisodeItem>,
    isLoadingEpisodes: Boolean = false,
    requiresEpisode: Boolean,
    historyMap: Map<String, WatchHistoryEntity> = emptyMap(),
    onPlay: () -> Unit,
    onPlayEpisode: (EpisodeItem) -> Unit,
    onToggleFav: () -> Unit,
    onClose: () -> Unit
) {
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(item.id, isLoadingEpisodes) {
        if (tvMode && !isLoadingEpisodes) playFocus.requestFocus()
    }
    val seasons = remember(episodes) { episodes.map { it.season }.distinct().sorted() }
    var selectedSeason by remember(seasons) { mutableIntStateOf(seasons.firstOrNull() ?: 1) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GeminiColors.Ink)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                modifier = Modifier
                    .width(96.dp)
                    .height(138.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(GeminiColors.CardBg)
                    .border(1.5.dp, Color(0xFFF5C76B), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                MediaArtwork(item.logoUrl,item.kind,Modifier.fillMaxSize())
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.name, modifier = Modifier.scrollingMediaTitle(), maxLines = 1, softWrap = false, color = GeminiColors.TextMain, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(
                    listOf(
                        item.groupName,
                        if (item.year.isNotBlank()) item.year else "",
                        if (item.rating.isNotBlank()) "★ ${item.rating}" else ""
                    ).filter { it.isNotBlank() }.joinToString(" · "),
                    color = GeminiColors.GeminiBlue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (plot.isNotBlank()) {
                    Text(
                        text = plot,
                        color = GeminiColors.Muted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!isLoadingEpisodes) {
                        Box(Modifier.focusRequester(playFocus)) {
                            if (requiresEpisode && episodes.isEmpty()) {
                                ActionPill("Bölüm bulunamadı · Geri") { onClose() }
                            } else ActionPill("▶ Şimdi İzle", gradient = true) { onPlay() }
                        }
                    }
                    ActionPill(if (item.isFavorite) "★ Favoride" else "☆ Favori", highlighted = item.isFavorite) { onToggleFav() }
                    ActionPill("✕ Kapat") { onClose() }
                }
            }
        }

        if (item.kind == MediaKind.SERIES && isLoadingEpisodes) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(color = Color(0xFFF5C76B), modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("Sezonlar ve bölümler yükleniyor...", color = GeminiColors.Muted, fontSize = 13.sp)
            }
        }
        if (item.kind == MediaKind.SERIES && episodes.isNotEmpty()) {
            Text("${seasons.size} Sezon · ${episodes.size} Bölüm", color = Color(0xFFF5C76B), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                seasons.forEach { s ->
                    ActionPill("Sezon $s", highlighted = s == selectedSeason) { selectedSeason = s }
                }
            }
            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(episodes.filter { it.season == selectedSeason }) { ep ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(GeminiColors.CardBg)
                            .tvOutline().clickable { onPlayEpisode(ep) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            val watched = historyMap[ep.streamUrl]
                            Text((if (watched?.finished()==true) "✓ " else "")+"Bölüm ${ep.episodeNum} · ${ep.title}", modifier = Modifier.scrollingMediaTitle(), maxLines = 1, softWrap = false, color = GeminiColors.TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            if (watched!=null && watched.durationMs>0L) {
                                LinearProgressIndicator(progress={ (watched.positionMs.toFloat()/watched.durationMs).coerceIn(0f,1f) },
                                    modifier=Modifier.fillMaxWidth().padding(vertical=3.dp).height(3.dp),color=GeminiColors.GeminiBlue)
                            }
                            if (ep.duration.isNotBlank()) Text(ep.duration, color = GeminiColors.Muted, fontSize = 11.sp)
                        }
                        Text("▶", color = GeminiColors.GeminiBlue, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackStatusOverlay(state: PlaybackUiState) {
    if (state.error != null) {
        Column(
            modifier = Modifier.padding(14.dp).clip(RoundedCornerShape(12.dp))
                .background(Color(0xEE10141F)).padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(state.error, color = Color.White, fontSize = 12.sp)
            ActionPill("Tekrar dene", gradient = true) { SharedPlayerHolder.retry() }
        }
    } else if (state.isBuffering) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CircularProgressIndicator(color = Color(0xFFF5C76B), modifier = Modifier.size(28.dp))
            Text(state.retryMessage.ifBlank { "Yayın yükleniyor..." }, color = Color.White, fontSize = 11.sp)
        }
    }
}

@Composable
private fun PlaylistAddPane(
    deviceId: String,
    startWithQr: Boolean = true,
    initialEdit: PlaylistEntity? = null,
    onEndEdit: () -> Unit = {},
    playlists: List<PlaylistEntity>,
    syncStatus: String?,
    onSavePlaylist: (PlaylistEntity) -> Unit,
    onSelectPlaylist: (PlaylistEntity) -> Unit,
    onRefreshPlaylist: (PlaylistEntity) -> Unit,
    onDeletePlaylist: (PlaylistEntity) -> Unit
) {
    val scope = rememberCoroutineScope()
    var serverUrl by remember { mutableStateOf<String?>(null) }
    var qrBmp by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var name by remember { mutableStateOf(initialEdit?.name.orEmpty()) }
    var type by remember { mutableStateOf(initialEdit?.type ?: SourceType.XTREAM) }
    var url by remember { mutableStateOf(initialEdit?.url.orEmpty()) }
    var user by remember { mutableStateOf(initialEdit?.username.orEmpty()) }
    var pass by remember { mutableStateOf(initialEdit?.password.orEmpty()) }
    var mac by remember { mutableStateOf(initialEdit?.macAddress.orEmpty()) }
    var xmltv by remember { mutableStateOf(initialEdit?.xmltvUrl.orEmpty()) }
    var showQr by remember(startWithQr) { mutableStateOf(initialEdit == null && startWithQr) }
    var editing by remember { mutableStateOf(initialEdit) }
    var showPass by remember(editing?.id) { mutableStateOf(false) }
    var pairKey by remember { mutableStateOf("") }
    var pairManualUrl by remember { mutableStateOf("") }
    var pendingPair by remember { mutableStateOf<PlaylistEntity?>(null) }
    var formError by remember { mutableStateOf("") }
    var allowHttp by remember { mutableStateOf(false) }

    DisposableEffect(showQr) {
        if (!showQr) {
            serverUrl = null
            qrBmp = null
            onDispose { }
        } else {
        val srv = PhoneAddServer(deviceId = deviceId, onPlaylistReceived = { p -> scope.launch(Dispatchers.Main) { pendingPair = p; showQr = false } })
        val u = srv.start(scope)
        serverUrl = u
        pairKey = srv.deviceKey
        pairManualUrl = srv.manualUrl.orEmpty()
        if (u != null) {
            scope.launch(Dispatchers.Default) { qrBmp = PhoneAddServer.generateQrBitmap(u) }
        } else formError = "Yerel Wi-Fi bağlantısı bulunamadı. Manuel giriş yapabilirsiniz." 
        val expiry = scope.launch { delay(300_000); showQr = false }
        onDispose { expiry.cancel(); srv.stop() }
        }
    }

    pendingPair?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingPair = null },
            title = { Text("Telefon listesini aktar?") },
            text = { Text(item.name + " · " + item.type.name + "\nListe aktarımı için onay verin.") },
            confirmButton = { TextButton(onClick = { pendingPair = null; onSavePlaylist(item) }) { Text("Onayla") } },
            dismissButton = { TextButton(onClick = { pendingPair = null }) { Text("Vazgeç") } }
        )
    }
    LazyColumn(modifier = Modifier.fillMaxSize().imePadding().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text(if (initialEdit == null) "📱 Liste Ekle (QR / Cihaz ID / Manuel)" else "Listeyi düzenle · ${initialEdit.name}", color = GeminiColors.TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            syncStatus?.let { Text(it, color = GeminiColors.GeminiBlue, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
        }
        if (initialEdit == null) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(GeminiColors.Raised)
                    .border(1.dp, GeminiColors.GeminiBlue.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("MAC Number / Cihaz ID", color = GeminiColors.Muted, fontSize = 10.sp)
                    Text(deviceId, color = GeminiColors.GeminiBlue, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                ActionPill(if (showQr) "Elle ekle" else "QR ile ekle") { showQr = !showQr }
            }
        }
        item {
            if (showQr && qrBmp != null && serverUrl != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(GeminiColors.CardBg)
                        .border(1.dp, GeminiColors.GeminiBlue.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .padding(10.dp)
                    ) {
                        Image(
                            bitmap = qrBmp!!.asImageBitmap(),
                            contentDescription = "QR",
                            modifier = Modifier.size(168.dp)
                        )
                    }
                    Text("Telefon Kamerasıyla Okutun", color = GeminiColors.TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("Yalnızca güvendiğiniz yerel ağda kullanın; QR bağlantısı HTTP kullanır.", color = GeminiColors.Muted, fontSize = 11.sp)
                    Text("Cihaz numarası: $deviceId", color = GeminiColors.GeminiBlue, fontSize = 12.sp)
                    Text("Device Key: $pairKey", color = Color(0xFFF5C76B), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(pairManualUrl, color = GeminiColors.GeminiBlue, fontSize = 12.sp)
                    Text("5 dakika · tek kullanımlık · cihaz onayı gerekli", color = GeminiColors.Muted, fontSize = 11.sp)
                    Text("Xtream Kullanıcı Adı · M3U · Stalker MAC · XMLTV", color = GeminiColors.Muted, fontSize = 10.sp)
                }
            }
        }
        if (playlists.isNotEmpty()) {
            item { Text("Kayıtlı Listeler", color = GeminiColors.Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            items(playlists) { pl ->
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(GeminiColors.CardBg).clickable { onSelectPlaylist(pl) }.padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(pl.name, color = GeminiColors.TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("${pl.type.name} ${if (pl.isActive) "• Aktif" else ""}", color = GeminiColors.GeminiBlue, fontSize = 11.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ActionPill(if (pl.isActive) "Aktif" else "Seç") { onSelectPlaylist(pl) }
                        ActionPill("Düzenle") {
                            editing = pl
                            name = pl.name
                            url = pl.url
                            type = pl.type
                            user = pl.username
                            pass = pl.password
                            mac = pl.macAddress
                            xmltv = pl.xmltvUrl
                            allowHttp = false
                            formError = ""
                        }
                        ActionPill("↻") { onRefreshPlaylist(pl) }
                        ActionPill("🗑") { onDeletePlaylist(pl) }
                    }
                }
            }
        }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SourceType.entries.forEach { st ->
                    ActionPill(st.name, highlighted = type == st) { type = st }
                }
            }
        }
        item {
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Liste Adı") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("Sunucu / M3U URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (type == SourceType.XTREAM) {
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = user, onValueChange = { user = it }, label = { Text("Kullanıcı Adı") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = pass, onValueChange = { pass = it }, label = { Text("Şifre") }, trailingIcon = { TextButton(onClick = { showPass = !showPass }) { Text(if (showPass) "Gizle" else "Göster") } }, visualTransformation = if (showPass) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            if (type == SourceType.STALKER_MAC) {
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = mac, onValueChange = { mac = it }, label = { Text("MAC Adresi (00:1A:79:...)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(value = xmltv, onValueChange = { xmltv = it }, label = { Text("Harici XMLTV EPG URL (İsteğe bağlı)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            if (url.trim().startsWith("http://", true)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = allowHttp, onCheckedChange = { allowHttp = it })
                    Text("Şifrelenmemiş HTTP bağlantısına izin ver", fontSize = 12.sp, color = GeminiColors.Muted)
                }
            }
            if (formError.isNotEmpty()) Text(formError, color = Color(0xFFFCA5A5), fontSize = 12.sp)
            if (editing != null) {
                ActionPill("Düzenlemeyi iptal et") {
                    if (initialEdit != null) { onEndEdit(); return@ActionPill }
                    editing = null
                    name = ""; url = ""; user = ""; pass = ""; mac = ""; xmltv = ""
                    formError = ""; allowHttp = false
                }
            }
            ActionPill(if (editing == null) "✓ Kaydet ve Yükle" else "✓ Değişiklikleri kaydet", gradient = true) {
                val raw = url.trim()
                val candidate = if (raw.contains("://")) raw else "https://$raw"
                val parsed = candidate.toHttpUrlOrNull()
                formError = when {
                    raw.isBlank() || parsed == null -> "Geçerli bir HTTP veya HTTPS adresi girin."
                    parsed.scheme == "http" && !allowHttp -> "HTTP için onay verin veya HTTPS kullanın."
                    type == SourceType.XTREAM && (user.isBlank() || pass.isBlank()) -> "Kullanıcı adı ve şifre gerekli."
                    type == SourceType.STALKER_MAC && mac.isBlank() -> "MAC adresi gerekli."
                    else -> ""
                }
                if (formError.isEmpty()) {
                    onSavePlaylist(PlaylistEntity(id = editing?.id ?: 0L, name = name.ifBlank { editing?.name ?: generateSequence(1) { it + 1 }.map { "IPTV $it" }.first { label -> playlists.none { it.name == label } } }, type = type, url = candidate, username = user.trim(), password = pass.trim(), macAddress = mac.trim(), xmltvUrl = xmltv.trim(), isActive = true))
                    if (initialEdit != null) onEndEdit()
                }
            }
        }

    }
}

@Composable
private fun SettingsPane(
    playlists: List<PlaylistEntity>,
    onSaveList: (PlaylistEntity) -> Unit,
    settings: PlayerSettings,
    appPrefs: AppPrefs,
    activePlaylist: PlaylistEntity? = null,
    syncStatus: String = "",
    cacheMessage: String?,
    onClearCache: () -> Unit,
    onAfrChange: (Boolean) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onRefreshChannels: () -> Unit = {}
) {
    var playerOptions by remember { mutableStateOf(false) }
    var useDetails by remember { mutableStateOf(false) }
    var renameProfiles by remember { mutableStateOf(false) }
    val hasProfiles = settings.editableProfileNames().isNotEmpty()
    if (renameProfiles && hasProfiles) RenameProfilesDialog(settings, appPrefs) { renameProfiles = false }
    if(playerOptions) PlayerOptions(appPrefs,settings) { playerOptions=false }
    if(useDetails) UseDetails(settings.language==AppLang.EN) { useDetails=false }
    var editingList by remember { mutableStateOf<PlaylistEntity?>(null) }
    editingList?.let { list ->
        androidx.activity.compose.BackHandler { editingList = null }
        PlaylistAddPane(deviceId = settings.deviceId, initialEdit = list, playlists = playlists,
            syncStatus = syncStatus, onSavePlaylist = onSaveList, onEndEdit = { editingList = null },
            onSelectPlaylist = {}, onRefreshPlaylist = {}, onDeletePlaylist = {})
        return
    }
    val en = settings.language == AppLang.EN
    fun t(tr: String, eng: String) = if (en) eng else tr
    var section by remember { mutableIntStateOf(0) }
    var historyOptions by remember { mutableStateOf(false) }
    if (historyOptions) HistoryOptions { historyOptions = false }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        SettingsTabs(en, section) { section = it }
        key(section) {
        LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        if (section == 0) {
        item {
            PreferenceHeading(t("Profil ve listeler", "Profile and playlists"))
            val membership=(LocalContext.current.applicationContext as FreeIptvApp).cloud
            val membershipStatus by membership.status.collectAsState()
            SettingRow(t("FreeIPTV hesabı","FreeIPTV account"),if(membershipStatus.signed)t("Çalma listelerini cihazlarında eşitle","Sync playlists across devices") else t("iPhone ile eşleştir veya giriş yap","Pair with iPhone or sign in"),if(membershipStatus.initializing)t("Giriş yapıldı","Signed in") else if(membershipStatus.signed)t("Bağlı","Connected") else t("İsteğe bağlı","Optional")){membership.visible.value=true}
            if (syncStatus.isNotBlank()) Text(syncStatus, color = focusGold, fontSize = 12.sp)
            cacheMessage?.let { Text(it, color = GeminiColors.GeminiBlue, fontSize = 12.sp) }
        }
        if (hasProfiles) {
            item {
                val en = settings.language == AppLang.EN
                SettingRow(
                    if (en) "Rename profile" else "Profil adını değiştir",
                    if (en) "Rename your profile, including Guest" else "Misafir dahil profil adını düzenle",
                    if (en) "Edit ›" else "Düzenle ›"
                ) { renameProfiles = true }
            }
        }
        if (playlists.isNotEmpty()) item { Text(t("Kayıtlı listeler","Saved playlists"), color = GeminiColors.TextMain, fontWeight = FontWeight.Bold) }
        items(playlists, key = { it.id }) { list ->
            ActionPill(list.name + (if (list.isActive) " · Aktif" else "") + " · Düzenle") { editingList = list }
        }
        item { BackupControls() }
        if (activePlaylist != null) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(GeminiColors.CardBg)
                        .border(1.dp, Color(0xFFF5C76B).copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text("✓ Aktif IPTV Hesabı (${activePlaylist.name})", color = Color(0xFFF5C76B), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("Sunucu: ${activePlaylist.url}", color = GeminiColors.GeminiBlue, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (activePlaylist.username.isNotBlank()) {
                        Text("Kullanıcı Adı: ${activePlaylist.username}", color = GeminiColors.TextMain, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text("Şifre: ••••••••", color = GeminiColors.Muted, fontSize = 11.sp)
                    }
                }
            }
        }
        item {
            SettingRow(t("Kanal listesini yenile","Refresh playlist"), t("Aktif listedeki kanalları güncelle","Update channels in the active playlist"), t("Yenile","Refresh")) {
                onRefreshChannels()
            }
        }
        item {
            Text("Gmail hesabı gerekmez. Listeler cihazda saklanır.", color = GeminiColors.Muted, fontSize = 12.sp)
        }
        item {
            val isEn = settings.language == AppLang.EN
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(GeminiColors.Ink)
                    .border(1.dp, GeminiColors.Line.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    .clickable { useDetails=true }
                    .padding(10.dp)
            ) {
                Text(
                    if (isEn) "Legal Disclaimer · Details ›" else "Yasal Uyarı · Ayrıntılar ›",
                    color = Color(0xFFF5C76B),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (isEn) "FreeIPTV Players is strictly a media player application. It does not provide, host, sell, or include any TV channels, movies, series, playlists, or copyrighted media content. Users must supply their own legal playlists."
                    else "FreeIPTV Players yalnızca bir medya oynatıcıdır. Uygulama içerisinde hiçbir televizyon kanalı, film, dizi, oynatma listesi veya telif hakkıyla korunan içerik barındırılmaz, sağlanmaz ve satılmaz. Kullanıcılar kendi yasal oynatma listelerinden bizzat sorumludur.",
                    color = GeminiColors.Faint,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
            }
        }
        item {
            val strings = stringsFor(settings.language)
            SettingRow(strings.langTitle, strings.langSub, settings.language.label) {
                appPrefs.setLanguage(if (en) AppLang.TR else AppLang.EN)
            }
        }
        }
        if (section == 0 || section == 1) {
            item { PreferenceHeading(t("Görüntü ve oynatma","Picture and playback")) }
            item {
                val strings = stringsFor(settings.language)
                ChoiceSetting(strings.bgTitle, strings.bgSub, BackgroundMode.entries.map { strings.bgLabel(it) },
                    settings.backgroundMode.ordinal, en) { appPrefs.setBackgroundMode(BackgroundMode.entries[it]) }
            }
            item {
                SettingRow(t("Otomatik kare hızı (AFR)", "Auto frame rate (AFR)"),
                    t("Ekran hızını yayına uyarla", "Match the screen refresh rate to the video"), checked = settings.afrEnabled) {
                    val enabled = !settings.afrEnabled
                    appPrefs.setAfrEnabled(enabled)
                    onAfrChange(enabled)
                }
            }
            item {
                ChoiceSetting(t("En-boy oranı","Aspect ratio"), t("Görüntünün ekrana nasıl sığacağını seç","Choose how video fits your screen"),
                    AspectMode.entries.map { it.label }, settings.aspectMode.ordinal, en) {
                    appPrefs.setAspectMode(AspectMode.entries[it])
                }
            }
            item {
                SettingRow(t("Oynatma tercihleri","Playback options"),
                    t("Video çözücü, tampon, yayın biçimi ve afişler","Decoder, buffer, live format and posters"),t("Ayarla ›","Open ›")) { playerOptions = true }
            }
            item {
                SettingRow(t("İzleme geçmişi","Viewing history"), t("Kaydetme ve otomatik silme","Saving and automatic removal"),t("Yönet ›","Manage ›")) { historyOptions = true }
            }
        }
        if (section == 0 || section == 2) {
            item { PreferenceHeading(t("Altyazı görünümü","Subtitle appearance")) }
            item {
                ChoiceSetting(t("Yazı boyutu","Text size"), t("Altyazının büyüklüğünü seç","Change subtitle size"),
                    SubtitleSize.entries.map { it.label }, settings.subtitleSize.ordinal, en) {
                    appPrefs.setSubtitleSize(SubtitleSize.entries[it])
                }
            }
            item {
                ChoiceSetting(t("Yazı rengi","Text color"), t("Beyaz veya sarı","White or yellow"),
                    SubtitleColor.entries.map { it.label }, settings.subtitleColor.ordinal, en) {
                    appPrefs.setSubtitleColor(SubtitleColor.entries[it])
                }
            }
            item {
                SettingRow(t("Altyazı arka planı","Subtitle background"),t("Yazının arkasına koyu şerit ekle","Add a dark background to subtitles"),
                    checked = settings.subtitleBackground) { appPrefs.setSubtitleBackground(!settings.subtitleBackground) }
            }
            item { Text(t("Dil seçmek için yayın sırasında Ses veya CC Altyazı düğmesine bas.","Choose Audio or CC Subtitles during playback to change the language."), color = GeminiColors.Muted, fontSize = 13.sp) }
        }
        if (section == 0 || section == 3) {
        item { PreferenceHeading(t("Sistem ve güncellemeler","System and updates")) }
        item { Column(verticalArrangement = Arrangement.spacedBy(7.dp)) { UpdateSettings(en) } }
        item {
            SettingRow(t("Otomatik liste yenileme","Auto refresh"),t("Uygulama açılınca eskiyen listeyi yenile","Refresh an outdated playlist on startup"),
                checked = settings.autoRefresh) { appPrefs.setAutoRefresh(!settings.autoRefresh) }
        }
        if (settings.autoRefresh) item {
            ChoiceSetting(t("Yenileme aralığı","Refresh interval"),t("Liste için bekleme süresi","Minimum playlist age"),
                listOf(t("6 saat","6 hours"), t("24 saat","24 hours")), if (settings.refreshHours == 6) 0 else 1, en) {
                appPrefs.playbackChoice("refresh_hours", if (it == 0) "6" else "24")
            }
        }
        item {
            SettingRow(t("Önbelleği temizle","Clear cache"), t("Logo ve geçici dosyaları sil","Remove cached logos and temporary files"), t("Temizle","Clear")) {
                onClearCache()
            }
        }
        item {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "✦ FreeIPTV Players · Yüklü Sürüm: ${com.freeiptv.players.BuildConfig.PLATFORM_LABEL} v${com.freeiptv.players.BuildConfig.VERSION_NAME}",
                    color = Color(0xFFF5C76B),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        }
        }
        }
    }
}

@Composable
private fun AppVersionFooterBar() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF080A10))
            .border(width = 0.5.dp, color = Color(0xFFF5C76B).copy(alpha = 0.18f))
            .padding(horizontal = 12.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "✦ FreeIPTV Players  ·  Yüklü Sürüm: ",
            color = GeminiColors.Muted,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            "${com.freeiptv.players.BuildConfig.PLATFORM_LABEL} v${com.freeiptv.players.BuildConfig.VERSION_NAME}",
            color = Color(0xFFF5C76B),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun RecentHistoryPane(history: List<WatchHistoryEntity>, onOpen: (WatchHistoryEntity) -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            val app=LocalContext.current.applicationContext as FreeIptvApp
            val config by app.prefs.settings.collectAsState()
            var manage by remember { mutableStateOf(false) }
            if(manage) HistoryOptions { manage=false }
            Text(if(config.language==AppLang.EN) "🕒 Recently played · Manage ›" else "🕒 Son İzlenenler & Devam Et · Yönet ›",
                modifier=Modifier.clickable { manage=true }.padding(vertical=8.dp),
                color = GeminiColors.TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
        if (history.isEmpty()) {
            item { Text("Henüz izleme geçmişi yok.", color = GeminiColors.Muted, fontSize = 12.sp) }
        } else {
            items(history) { h ->
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(GeminiColors.CardBg).tvOutline().clickable { onOpen(h) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(h.name, modifier = Modifier.scrollingMediaTitle(), maxLines = 1, softWrap = false, color = GeminiColors.TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("${h.kind.name} · ${h.groupName}", color = GeminiColors.Muted, fontSize = 11.sp)
                    }
                    val ctx=LocalContext.current
                    val removeScope=rememberCoroutineScope()
                    TextButton(onClick={removeScope.launch {
                        (ctx.applicationContext as FreeIptvApp).db.watchHistoryDao().removeOne(h.profile,h.streamUrl)
                    }}) { Text("×",color=GeminiColors.Muted,fontSize=18.sp) }
                    Text("▶", color = GeminiColors.GeminiBlue)
                }
            }
        }
    }
}

@Composable
private fun SchedulePane(
    tasks: List<ScheduledTaskEntity>,
    currentChannel: ChannelEntity?,
    onAddTask: (Boolean) -> Unit,
    onDeleteTask: (Long) -> Unit
) {
    LazyColumn(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("⏰ Zamanlı DVR & Hatırlatıcı", color = GeminiColors.TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionPill("● +1dk DVR Kayıt Planla", gradient = true) { onAddTask(true) }
                ActionPill("🔔 Hatırlatıcı Ekle") { onAddTask(false) }
            }
            if (currentChannel == null) {
                Text("Planlamak için önce bir kanal seçin.", color = GeminiColors.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
        items(tasks) { t ->
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(GeminiColors.CardBg).padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("${if (t.isRecording) "● DVR" else "🔔"} ${t.channelName}", color = GeminiColors.TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("${t.programTitle} · ${t.durationMin} dk", color = GeminiColors.Muted, fontSize = 11.sp)
                }
                ActionPill("Sil") { onDeleteTask(t.id) }
            }
        }
    }
}

internal fun WatchHistoryEntity.finished() = durationMs > 0 && positionMs >= durationMs * 0.97

@Composable
private fun PosterListEntry(
    item: ChannelEntity,
    focus: Modifier = Modifier,
    details: (() -> Unit)? = null,
    open: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box {
    Row(focus.fillMaxWidth().clip(RoundedCornerShape(10.dp)).onFocusChanged { focused = it.isFocused }
        .background(if (focused) focusBlue else GeminiColors.CardBg)
        .border(if (focused) 3.dp else 1.dp, if (focused) focusGold else GeminiColors.Line, RoundedCornerShape(10.dp))
        .mediaClick(details, open).padding(start=8.dp,end=52.dp,top=8.dp,bottom=8.dp),verticalAlignment=Alignment.CenterVertically){
        MediaArtwork(item.logoUrl,item.kind,Modifier.width(44.dp).height(66.dp).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f).padding(start=8.dp)) {
            Text(item.name,Modifier.fillMaxWidth().scrollingMediaTitle(),color=GeminiColors.TextMain,fontSize=13.sp,maxLines=1,softWrap=false,overflow=TextOverflow.Clip)
            Text(listOf(item.year,item.groupName).filter{it.isNotBlank()}.joinToString(" · "),color=GeminiColors.Muted,fontSize=11.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
    MediaStar(item,Modifier.align(Alignment.CenterEnd).padding(end=4.dp))
    }
}

// Keep the screen and its event handlers in separate generated methods on Android.
@Composable
private fun PlaybackContent(content:@Composable ()->Unit) { content() }



@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerActions(wrap: Boolean, gap: androidx.compose.ui.unit.Dp, buttons: @Composable () -> Unit) {
    if (wrap) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp)) { buttons() }
    } else {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically) { buttons() }
    }
}


private fun readFavoriteFolders(json:String,owner:String):Map<String,Set<String>> = runCatching{
    val entry=org.json.JSONObject(json).optJSONObject(owner) ?: org.json.JSONObject()
    entry.keys().asSequence().associateWith{name->
        val ids=entry.optJSONArray(name) ?: org.json.JSONArray()
        (0 until ids.length()).map{ids.getString(it)}.toSet()
    }
}.getOrDefault(emptyMap())

@Composable
private fun FavoriteFoldersDialog(original:Map<String,Set<String>>,favorites:List<ChannelEntity>,en:Boolean,
    save:(Map<String,Set<String>>)->Unit,close:()->Unit){
    fun t(tr:String,english:String)=if(en)english else tr
    var draft by remember{mutableStateOf(original)}
    var name by remember{mutableStateOf("")}
    var selected by remember{mutableStateOf(original.keys.firstOrNull().orEmpty())}
    var search by remember{mutableStateOf("")}
    val chosen=draft[selected].orEmpty()
    AlertDialog(onDismissRequest=close,containerColor=GeminiColors.Panel,
        title={Text(t("Favori klasörleri","Favorite folders"))},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically){
                OutlinedTextField(name,{name=it.take(45)},Modifier.weight(1f),singleLine=true,label={Text(t("Yeni klasör","New folder"))})
                ActionPill("+"){val n=name.trim();if(n.isNotEmpty()){if(n !in draft)draft=draft+(n to emptySet());selected=n;name=""}}
            }
            LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                items(draft.keys.sorted()){n->ActionPill(n,highlighted=n==selected){selected=n}}
            }
            if(selected.isNotBlank()){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(selected,Modifier.weight(1f),color=focusGold,maxLines=1)
                    TextButton(onClick={draft=draft-selected;selected=draft.keys.firstOrNull().orEmpty()}){Text(t("Klasörü kaldır","Remove folder"))}
                }
                OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),singleLine=true,label={Text(t("Favori ara","Find favorite"))})
                LazyColumn(Modifier.heightIn(max=240.dp)){
                    items(favorites.filter{foldSearch(it.name).contains(foldSearch(search))},key={it.id}){ch->
                        val key=visibilityKey(ch.streamUrl)
                        Row(Modifier.fillMaxWidth().clickable{
                            draft=draft+(selected to if(key in chosen)chosen-key else chosen+key)
                        },verticalAlignment=Alignment.CenterVertically){
                            Checkbox(key in chosen,onCheckedChange=null)
                            Text(ch.name,color=GeminiColors.TextMain,maxLines=2,modifier=Modifier.padding(8.dp))
                        }
                    }
                }
            }else Text(t("Klasör oluştur ve mevcut favorilerini seç.","Create a folder and select your existing favorites."))
        }},
        confirmButton={TextButton(onClick={save(draft)}){Text(t("Kaydet","Save"))}},
        dismissButton={TextButton(onClick=close){Text(t("İptal","Cancel"))}})
}

@Composable
private fun FavoriteOrderDialog(rows:List<ChannelEntity>,en:Boolean,save:(List<ChannelEntity>)->Unit,close:()->Unit){
    var draft by remember{mutableStateOf(rows)}
    fun move(from:Int,to:Int){if(to in draft.indices)draft=draft.toMutableList().apply{add(to,removeAt(from))}}
    AlertDialog(onDismissRequest=close,containerColor=GeminiColors.Panel,
        title={Text(if(en)"Favorite order" else "Favori sırası")},
        text={Column{
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                ActionPill("A–Z"){draft=draft.sortedBy{it.searchName}}
                ActionPill("Z–A"){draft=draft.sortedByDescending{it.searchName}}
            }
            LazyColumn(Modifier.heightIn(max=340.dp)){
                itemsIndexed(draft,key={_,c->c.id}){i,ch->
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Text(ch.name,Modifier.weight(1f).scrollingMediaTitle(),maxLines=1,softWrap=false,color=GeminiColors.TextMain)
                        IconButton(onClick={move(i,i-1)},enabled=i>0){Icon(Icons.Rounded.KeyboardArrowUp,if(en)"Move up" else "Yukarı taşı")}
                        IconButton(onClick={move(i,i+1)},enabled=i+1<draft.size){Icon(Icons.Rounded.KeyboardArrowDown,if(en)"Move down" else "Aşağı taşı")}
                    }
                }
            }
        }},
        confirmButton={TextButton(onClick={save(draft)}){Text(if(en)"Save" else "Kaydet")}},
        dismissButton={TextButton(onClick=close){Text(if(en)"Cancel" else "İptal")}})
}
