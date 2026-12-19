package com.freeiptv.players.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.freeiptv.players.BuildConfig
import com.freeiptv.players.data.*

internal val tvMode = BuildConfig.FLAVOR == "tv"
internal val focusGold = Color(0xFFFFD56A)
internal val focusBlue = Color(0xFF164B91)
internal val tvSections = listOf(
    NavTab.HOME, NavTab.LIVE, NavTab.GUIDE, NavTab.SPORTS,
    NavTab.MOVIES, NavTab.SERIES, NavTab.FAVORITES
)
internal val searchableTabs = setOf(NavTab.LIVE, NavTab.SPORTS, NavTab.FAVORITES, NavTab.MOVIES, NavTab.SERIES)

// A request belongs to one navigation action. Late database updates must not take focus back.
internal class TvBrowseFocus {
    class Request(val id: Long?)
    val activeTab = FocusRequester()
    var pending by mutableStateOf<Request?>(null)
        private set

    fun enter(id: Long? = null) {
        if (tvMode) pending = Request(id)
    }

    fun cancel() { pending = null }

    @Composable
    fun target(items: List<ChannelEntity>, scroll: suspend (Int) -> Unit): Long? {
        val request = pending ?: return null
        val index = remember(items, request) {
            if (request.id == null) 0 else items.indexOfFirst { it.id == request.id }.coerceAtLeast(0)
        }
        LaunchedEffect(request, index, items.isEmpty()) {
            if (items.isNotEmpty()) {
                scroll(index)
            } else {
                withFrameNanos { }
                if (pending === request) activeTab.requestFocus()
                kotlinx.coroutines.delay(1500)
                if (pending === request) cancel()
            }
        }
        return items.getOrNull(index)?.id
    }

    @Composable
    fun item(id: Long, target: Long?, first: Boolean): Modifier {
        if (!tvMode) return Modifier
        val up = if (first) Modifier.focusProperties { up = activeTab } else Modifier
        if (target != id) return up
        val requester = remember { FocusRequester() }
        val request = pending
        LaunchedEffect(request) {
            withFrameNanos { }
            if (pending === request) {
                requester.requestFocus()
                cancel()
            }
        }
        return up.focusRequester(requester)
    }
}

@Composable
internal fun TvTopBar(
    active: NavTab, settings: PlayerSettings, focus: TvBrowseFocus,
    canFocus: Boolean, muted: Boolean, canSearch: Boolean,
    select: (NavTab) -> Unit, search: () -> Unit, sound: () -> Unit, profile: () -> Unit
) {
    val en = settings.language == AppLang.EN
    val strings = stringsFor(settings.language)
    val compact = LocalConfiguration.current.screenWidthDp < 800
    val selectedTab = if (active == NavTab.RECENT) NavTab.HOME else active
    val profileLabel = settings.activeProfile.takeUnless { it == "Profil Ekle" || it.isBlank() }
        ?: if (en) "Profile" else "Profil"
    LaunchedEffect(canFocus, active) {
        if (canFocus && focus.pending == null) focus.activeTab.requestFocus()
    }
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF101726)).focusGroup()
            .padding(horizontal = if (compact) 8.dp else 18.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!compact) {
            Icon(Icons.Rounded.PlayCircle, null, tint = focusGold, modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(3.dp))
        }
        tvSections.forEach { tab ->
            TvTab(tab.icon, navLabel(tab, strings), selectedTab == tab, focus.activeTab, compact) { select(tab) }
        }
        Spacer(Modifier.width(if (compact) 1.dp else 8.dp))
        if (canSearch) {
            TvTab(Icons.Rounded.Search, if (en) "Search" else "Ara", false, focus.activeTab, compact, search)
        }
        TvTab(
            if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
            if (en) "Sound" else "Ses", false, focus.activeTab, compact, sound
        )
        TvTab(Icons.Rounded.AddCircleOutline, strings.add, active == NavTab.QR_ADD, focus.activeTab, compact) {
            select(NavTab.QR_ADD)
        }
        TvTab(Icons.Rounded.AccountCircle, profileLabel, false, focus.activeTab, compact, profile)
        TvTab(Icons.Rounded.Settings, strings.settings, active == NavTab.SETTINGS, focus.activeTab, compact) {
            select(NavTab.SETTINGS)
        }
    }
}

@Composable
private fun RowScope.TvTab(
    icon: ImageVector, label: String, active: Boolean, requester: FocusRequester, compact: Boolean,
    click: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val ink = if (focused) GeminiColors.Ink else if (active) Color.White else Color(0xFFCAD5EB)
    val fill = when {
        focused -> focusGold
        active -> Color(0xFF234977)
        else -> Color.Transparent
    }
    Column(
        Modifier.weight(1f).height(if (compact) 55.dp else 60.dp)
            .then(if (active) Modifier.focusRequester(requester) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(11.dp)).background(fill)
            .semantics { selected = active }.clickable(onClick = click),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(if (compact) 21.dp else 24.dp))
        Text(label, color = ink, fontSize = if (compact) 10.sp else 12.sp, lineHeight = 16.sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(3.dp))
        Box(Modifier.width(25.dp).height(3.dp).background(
            if (active) (if (focused) GeminiColors.Ink else Color(0xFF87DCFF)) else Color.Transparent,
            RoundedCornerShape(2.dp)
        ))
    }
}

@Composable
internal fun TvSearchDialog(
    query: String, label: String, en: Boolean, submit: (String) -> Unit, close: () -> Unit
) {
    var value by remember { mutableStateOf(query) }
    val field = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(label) },
        text = {
            OutlinedTextField(
                value = value, onValueChange = { value = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth().focusRequester(field),
                label = { Text(if (en) "Search" else "Ara") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit(value.trim()) })
            )
            LaunchedEffect(field) { field.requestFocus() }
        },
        confirmButton = { Button(onClick = { submit(value.trim()) }) { Text(if (en) "Search" else "Ara") } },
        dismissButton = {
            Row {
                if (value.isNotEmpty() || query.isNotEmpty()) {
                    TextButton(onClick = { submit("") }) { Text(if (en) "Clear" else "Temizle") }
                }
                TextButton(onClick = close) { Text(if (en) "Cancel" else "İptal") }
            }
        }
    )
}

@Composable
internal fun Modifier.tvOutline(): Modifier {
    if (!tvMode) return this
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(3.dp, focusGold, RoundedCornerShape(9.dp)) else Modifier)
}
