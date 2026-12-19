package com.freeiptv.players.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.freeiptv.players.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun EpgGridScreen(
    modifier: Modifier = Modifier,
    playlistId: Long,
    activePlaylist: PlaylistEntity?,
    channelDao: ChannelDao,
    syncEngine: PlaylistSyncEngine,
    isCompactPhone: Boolean,
    hiddenForLive: Set<String>,
    suppressed:Set<String>,
    onPlayChannel: (ChannelEntity) -> Unit
) {
    var selectedGroup by remember { mutableStateOf("Tümü") }
    var search by remember { mutableStateOf("") }
    var refreshTick by remember { mutableStateOf(0) }
    val epgCache = remember(playlistId, refreshTick) { mutableStateMapOf<String, List<Triple<String, String, String>>>() }
    val loadingKeys = remember(playlistId, refreshTick) { mutableStateMapOf<String, Boolean>() }

    val rawGroups by remember(playlistId) {
        if (playlistId > 0L) channelDao.observeGroups(playlistId, MediaKind.LIVE)
        else kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(initial = emptyList())

    val groups = remember(rawGroups, hiddenForLive) {
        listOf("Tümü") + rawGroups.filter { it !in hiddenForLive }
    }

    val rawChannels by remember(playlistId, selectedGroup, search) {
        val q = foldSearch(search.trim())
        when {
            playlistId <= 0L -> kotlinx.coroutines.flow.flowOf(emptyList())
            q.isNotEmpty() -> channelDao.searchByKind(playlistId, MediaKind.LIVE, q)
            selectedGroup == "Tümü" -> channelDao.observeByKind(playlistId, MediaKind.LIVE)
            else -> channelDao.observeByKindAndGroup(playlistId, MediaKind.LIVE, selectedGroup)
        }
    }.collectAsState(initial = emptyList())

    val channels = remember(rawChannels, hiddenForLive,suppressed) {
        rawChannels.filter { it.groupName !in hiddenForLive && !it.stationHidden(suppressed) }.take(120)
    }

    val nowLabel = remember(refreshTick) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    }

    Column(
        modifier = modifier
            .background(GeminiColors.Ink)
            .padding(horizontal = if (isCompactPhone) 10.dp else 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("📅 TV Rehberi (Grid EPG)", color = Color(0xFFF5C76B), fontSize = if (isCompactPhone) 15.sp else 18.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    "🕒 $nowLabel · ${channels.size} kanal",
                    color = GeminiColors.Muted,
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(GeminiColors.CardBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            ActionPill("🔄 Yenile", highlighted = true) { refreshTick++ }
        }

        if (tvMode) {
            var searching by remember { mutableStateOf(false) }
            ActionPill(if (search.isEmpty()) "Rehberde ara" else "Ara · $search") { searching = true }
            if (searching) TvSearchDialog(search, "Rehber", false,
                submit = { search = it; searching = false }, close = { searching = false })
        } else OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            singleLine = true,
            placeholder = { Text("Rehberde kanal ara...", color = GeminiColors.Faint, fontSize = 12.sp) },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(12.dp)
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(groups, key = { it }) { g ->
                ActionPill(g, highlighted = selectedGroup == g) {
                    selectedGroup = g
                    search = ""
                }
            }
        }

        if (channels.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Canlı TV kanalı bulunamadı. Önce listenizi ekleyin.", color = GeminiColors.Muted, fontSize = 13.sp)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(channels, key = { it.id }) { ch ->
                    val cacheKey = ch.streamId.ifBlank { ch.epgId.ifBlank { ch.id.toString() } }
                    LaunchedEffect(cacheKey, activePlaylist?.id, refreshTick) {
                        if (epgCache.containsKey(cacheKey) || loadingKeys[cacheKey] == true) return@LaunchedEffect
                        loadingKeys[cacheKey] = true
                        val items = withContext(Dispatchers.IO) {
                            val xmlKey = ch.epgId.ifBlank { ch.streamId }
                            val xmlList = syncEngine.getCachedEpg(xmlKey)
                            if (xmlList.isNotEmpty()) {
                                val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
                                val nowMs = System.currentTimeMillis()
                                xmlList.filter { it.endMs >= nowMs }.take(6).map {
                                    Triple("${fmt.format(Date(it.startMs))} – ${fmt.format(Date(it.endMs))}", it.title, it.description)
                                }
                            } else if (activePlaylist != null && activePlaylist.type == SourceType.XTREAM && ch.streamId.isNotBlank()) {
                                syncEngine.fetchXtreamShortEpg(activePlaylist, ch.streamId).take(6)
                            } else emptyList()
                        }
                        epgCache[cacheKey] = items
                        loadingKeys.remove(cacheKey)
                    }

                    EpgGridRow(
                        channel = ch,
                        programs = epgCache[cacheKey],
                        isLoading = loadingKeys[cacheKey] == true,
                        isCompactPhone = isCompactPhone,
                        onClick = { onPlayChannel(ch) }
                    )
                }
            }
        }
    }
}

@Composable
private fun EpgGridRow(
    channel: ChannelEntity,
    programs: List<Triple<String, String, String>>?,
    isLoading: Boolean,
    isCompactPhone: Boolean,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isCompactPhone) 74.dp else 80.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(GeminiColors.Panel)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) Color(0xFFF5C76B) else GeminiColors.Line,
                shape = RoundedCornerShape(12.dp)
            )
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() },
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left Channel Column
        Row(
            modifier = Modifier
                .width(if (isCompactPhone) 136.dp else 196.dp)
                .fillMaxHeight()
                .background(GeminiColors.CardBg)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MediaArtwork(channel.logoUrl,channel.kind,Modifier.size(if(isCompactPhone)28.dp else 34.dp).clip(RoundedCornerShape(6.dp)))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    channel.name,
                    modifier = Modifier.scrollingMediaTitle(),
                    color = GeminiColors.TextMain,
                    fontSize = if (isCompactPhone) 11.5.sp else 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    channel.groupName,
                    color = GeminiColors.Muted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Right Timeline Cells
        Box(modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = 6.dp, vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
            when {
                isLoading || programs == null -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(start = 8.dp)) {
                        CircularProgressIndicator(color = Color(0xFFF5C76B), modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text("Yayın akışı yükleniyor...", color = GeminiColors.Faint, fontSize = 11.sp)
                    }
                }
                programs.isEmpty() -> {
                    Text(
                        "EPG verisi yok · İzlemek için tıklayın ▶",
                        color = GeminiColors.Faint,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                else -> {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
                        items(programs.indices.toList()) { idx ->
                            val (time, title, _) = programs[idx]
                            val isNow = idx == 0
                            Column(
                                modifier = Modifier
                                    .width(if (isNow) 210.dp else 175.dp)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (isNow) Color(0xFFF5C76B).copy(alpha = 0.14f) else GeminiColors.CardBg)
                                    .border(1.dp, if (isNow) Color(0xFFF5C76B).copy(alpha = 0.55f) else GeminiColors.Line, RoundedCornerShape(9.dp))
                                    .clickable { onClick() }
                                    .padding(horizontal = 9.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Text(time, color = if (isNow) Color(0xFFF5C76B) else GeminiColors.GeminiBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    if (isNow) {
                                        Text(
                                            "CANLI",
                                            color = GeminiColors.AccentInk,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(99.dp))
                                                .background(Color(0xFFF5C76B))
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                Text(
                                    title,
                                    modifier = Modifier.scrollingMediaTitle(),
                                    color = GeminiColors.TextMain,
                                    fontSize = 12.sp,
                                    fontWeight = if (isNow) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
