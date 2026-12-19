package com.freeiptv.players.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.asImageBitmap
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import com.freeiptv.players.BuildConfig
import com.freeiptv.players.data.*
import com.freeiptv.players.service.PlaybackUiState
import com.freeiptv.players.service.SharedPlayerHolder

@Composable
internal fun CategoryManagerDialog(
    settings: PlayerSettings,
    currentKind: MediaKind,
    playlistId: Long,
    selectedGroup: String,
    prefs: AppPrefs,
    onResetSelectedGroup: () -> Unit,
    onDismiss: () -> Unit
) {
    val isEn = settings.language == AppLang.EN
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as com.freeiptv.players.FreeIptvApp
    var section by remember(currentKind) { mutableStateOf(currentKind) }
    val counts = key(section,playlistId) {
        val data by remember { app.db.channelDao().observeGroupCounts(playlistId,section) }.collectAsState(initial=emptyList())
        remember(data) { data.associate { it.groupName to it.cnt } }
    }
    val allGroups = remember(counts) { counts.keys.toList() }
    val hiddenForKind = remember(settings.hiddenGroups,section,allGroups) {
        allGroups.filterTo(mutableSetOf()) { "${section.name}:$it" in settings.hiddenGroups }
    }
    var catSearch by remember(section) { mutableStateOf("") }
    val filteredCats = remember(allGroups, catSearch) {
        val q = foldSearch(catSearch.trim())
        if (q.isEmpty()) allGroups else allGroups.filter { foldSearch(it).contains(q) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GeminiColors.CardBg,
        title = {
            Text(
                (if(isEn) "Categories" else "Kategoriler") + " · ${allGroups.size-hiddenForKind.size} / ${allGroups.size}",
                color = GeminiColors.TextMain,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = catSearch,
                    onValueChange = { catSearch = it },
                    placeholder = { Text(if (isEn) "Search country or category (e.g. US, CA, TR, IN)..." else "Ülke veya kategori ara (örn: US, CA, TR, IN)...", fontSize = 12.sp, color = GeminiColors.Faint) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                )
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                    MediaKind.entries.forEach { kind ->
                        val title=when(kind){
                            MediaKind.LIVE -> if(isEn) "TV" else "TV"
                            MediaKind.MOVIE -> if(isEn) "Movies" else "Film"
                            MediaKind.SERIES -> if(isEn) "Series" else "Dizi"
                        }
                        TextButton(onClick={section=kind}) {
                            Text(if(section==kind) "✓ $title" else title,fontSize=12.sp,
                                color=if(section==kind) GeminiColors.GeminiBlue else GeminiColors.TextMain)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                    val filter=catSearch.isNotBlank()
                    TextButton(onClick={prefs.setAllGroupsHidden(section,filteredCats,false)}) {
                        Text(if(filter) (if(isEn) "Show results" else "Sonuçları aç") else (if(isEn) "Show all" else "Tümünü göster"),fontSize=11.sp,color=GeminiColors.GeminiBlue)
                    }
                    TextButton(onClick={
                        prefs.setAllGroupsHidden(section,filteredCats,true)
                        if(section==currentKind && selectedGroup in filteredCats) onResetSelectedGroup()
                    }) {
                        Text(if(filter) (if(isEn) "Hide results" else "Sonuçları gizle") else (if(isEn) "Hide all" else "Tümünü gizle"),fontSize=11.sp,color=GeminiColors.LiveRose)
                    }
                }
                if(filteredCats.isEmpty()) Text(if(isEn) "No categories found" else "Kategori bulunamadı", color=GeminiColors.Muted)
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    items(filteredCats, key = { it }) { g ->
                        val isHidden = g in hiddenForKind
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isHidden) GeminiColors.Ink else GeminiColors.Raised)
                                .border(1.dp, if (isHidden) GeminiColors.Line.copy(alpha = 0.4f) else GeminiColors.GeminiBlue, RoundedCornerShape(10.dp))
                                .clickable {
                                    prefs.toggleHiddenGroup(section, g)
                                    if (section==currentKind && selectedGroup == g) onResetSelectedGroup()
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                g,
                                color = if (isHidden) GeminiColors.Faint else GeminiColors.TextMain,
                                fontSize = 12.sp,
                                fontWeight = if (isHidden) FontWeight.Normal else FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "${counts[g] ?: 0}  " + if (isHidden) (if (isEn) "✕ Hidden" else "✕ Gizli") else (if (isEn) "✓ Visible" else "✓ Görünür"),
                                color = if (isHidden) GeminiColors.LiveRose else GeminiColors.GeminiBlue,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isEn) "Done" else "Tamam", color = GeminiColors.GeminiBlue, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
internal fun ProfileSwitcherDialog(
    allowAddProfile: Boolean,
    settings: PlayerSettings,
    prefs: AppPrefs,
    playlists: List<PlaylistEntity>,
    onAdd: (withQr: Boolean) -> Unit,
    onWatch: (PlaylistEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val en = settings.language == AppLang.EN
    var choosingList by remember { mutableStateOf(false) }
    var addingProfile by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var locked by remember { mutableStateOf<String?>(null) }
    var pin by remember { mutableStateOf("") }
    var pinChoice by remember { mutableStateOf(false) }
    var wrongPin by remember { mutableStateOf(false) }
    val profiles = settings.editableProfileNames()
    var renaming by remember { mutableStateOf(false) }
    if (renaming) {
        RenameProfilesDialog(settings, prefs) { renaming = false }
        return
    }
    val preferred = prefs.viewingList(settings.activeProfile)
    val choices = playlists.sortedWith(compareBy<PlaylistEntity> { it.id != preferred }.thenBy { !it.isActive }.thenBy { it.name })
    val back = {
        when {
            locked != null -> { locked = null; pin = ""; wrongPin = false }
            addingProfile -> addingProfile = false
            choosingList -> choosingList = false
            else -> onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = back,
        containerColor = GeminiColors.CardBg,
        title = {
            if (locked != null || addingProfile || choosingList) Text(when {
                locked != null -> locked.orEmpty()
                addingProfile -> if (en) "Add profile" else "Profil ekle"
                choosingList -> if (en) "Which list would you like to watch?" else "Hangi listeden izlemek istersin?"
                else -> ""
            }, color = GeminiColors.TextMain)
        },
        text = {
            if (addingProfile || locked != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (addingProfile) {
                        OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true,
                            label = { Text(if (en) "Profile name" else "Profil adı") })
                        Text(if (en) "Use a PIN for this profile?" else "Bu profile PIN koymak ister misin?")
                        ActionPill(if (pinChoice) (if (en) "PIN enabled" else "PIN açık") else (if (en) "No PIN" else "PIN yok")) {
                            pinChoice = !pinChoice; pin = ""
                        }
                        if (settings.savedProfiles.any { it.equals(name.trim(), true) })
                            Text(if (en) "Name already in use" else "Bu profil adı zaten var.")
                    }
                    if (locked != null || pinChoice) {
                        OutlinedTextField(value = pin, onValueChange = { pin = it.filter { c -> c in '0'..'9' }.take(4); wrongPin = false },
                            singleLine = true, label = { Text(if (en) "4-digit PIN" else "4 haneli PIN") },
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword))
                    }
                    if (wrongPin) Text(if (en) "Incorrect PIN" else "PIN yanlış.")
                }
            } else {
                val requester = remember(choosingList) { FocusRequester() }
                val labels = if (choosingList) choices.map { it.name } else profiles
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (choosingList) Text(settings.activeProfile, color = GeminiColors.Muted)
                    LazyColumn(Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(labels.size) { i ->
                            var focused by remember { mutableStateOf(false) }
                            val label = labels[i]
                            Button(
                                colors = ButtonDefaults.buttonColors(containerColor = if (focused) Color(0xFF111827) else GeminiColors.Raised, contentColor = Color.White),
                                border = androidx.compose.foundation.BorderStroke(if (focused) 3.dp else 1.dp, if (focused) Color(0xFFFFD166) else GeminiColors.Line),
                                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus }
                                    .then(if (i == 0) Modifier.focusRequester(requester) else Modifier),
                                onClick = {
                                    if (choosingList) onWatch(choices[i])
                                    else if (prefs.hasProfilePin(label)) {
                                        pin = ""
                                        wrongPin = false
                                        locked = label
                                    } else {
                                        prefs.setActiveProfile(label, false)
                                        choosingList = true
                                    }
                                }
                            ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            if (i == 0) LaunchedEffect(requester) { requester.requestFocus() }
                        }
                    }
                    if (!choosingList && profiles.isNotEmpty()) {
                        ActionPill(if (en) "Rename profile" else "Profil adını değiştir") { renaming = true }
                    }
                    if ((choosingList && choices.isEmpty()) || (!choosingList && playlists.isEmpty() && settings.savedProfiles.isEmpty())) {
                        Text(if (en) "Add your playlist to start watching." else "İzlemeye başlamak için listenizi ekleyin.", color = GeminiColors.Muted)
                        val member=(androidx.compose.ui.platform.LocalContext.current.applicationContext as com.freeiptv.players.FreeIptvApp).cloud
                        ActionPill(if (en) "FreeIPTV account · optional" else "FreeIPTV hesabı · isteğe bağlı") { member.visible.value=true }
                        ActionPill(if (en) "Add with QR" else "QR ile ekle", gradient = true) { onAdd(true) }
                        ActionPill(if (en) "Add manually" else "Elle ekle") { onAdd(false) }
                    } else if (choosingList) {
                        ActionPill(if (en) "+ Add playlist" else "＋ Liste ekle") { onAdd(true) }
                    } else if (allowAddProfile) {
                        ActionPill(if (en) "+ Add profile" else "＋ Profil ekle") { name = ""; pin = ""; pinChoice = false; addingProfile = true }
                    }
                }
            }
        },
        confirmButton = {
            if (locked != null) TextButton(enabled = pin.length == 4, onClick = {
                val selected = locked ?: return@TextButton
                if (prefs.matchesProfilePin(selected, pin)) {
                    locked = null
                    pin = ""
                    prefs.setActiveProfile(selected, false)
                    choosingList = true
                } else { pin = ""; wrongPin = true }
            }) { Text(if (en) "Enter" else "Giriş") }
            else if (addingProfile) TextButton(enabled = name.isNotBlank() && !name.trim().equals("Kids", true) &&
                settings.savedProfiles.none { it.equals(name.trim(), true) } && (!pinChoice || pin.length == 4), onClick = {
                prefs.addProfile(name.trim(), if (pinChoice) pin else null)
                pin = ""
                addingProfile = false
                choosingList = true
            }) { Text(if (en) "Continue" else "Devam") }
        },
        dismissButton = { TextButton(onClick = back) {
            Text(if (choosingList || addingProfile || locked != null) (if (en) "Back" else "Geri") else (if (en) "Close" else "Kapat"))
        } }
    )
}

@Composable
internal fun RenameProfilesDialog(settings: PlayerSettings, prefs: AppPrefs, onDismiss: () -> Unit) {
    val en = settings.language == AppLang.EN
    val profiles = settings.editableProfileNames()
    var selectedProfile by remember { mutableStateOf(profiles.singleOrNull()) }
    val profile = selectedProfile
    var name by remember(profile) { mutableStateOf(profile.orEmpty()) }
    var pin by remember(profile) { mutableStateOf("") }
    var wrongPin by remember(profile) { mutableStateOf(false) }
    var pinVerified by remember(profile) { mutableStateOf(false) }
    val needsPin = profile != null && prefs.hasProfilePin(profile) && !pinVerified
    val trimmedName = name.trim()
    var saveFailed by remember(profile) { mutableStateOf(false) }
    val nameUnavailable = profiles.any { it != profile && it.equals(trimmedName, ignoreCase = true) } ||
        trimmedName.equals("Kids", ignoreCase = true) || trimmedName.equals("Profil Ekle", ignoreCase = true)
    val close = {
        if (profile != null && profiles.size > 1) selectedProfile = null else onDismiss()
    }
    AlertDialog(
        onDismissRequest = close,
        containerColor = GeminiColors.CardBg,
        title = { Text(if (en) "Rename profile" else "Profil adını değiştir", color = GeminiColors.TextMain) },
        text = {
            when {
                profile == null -> {
                    val firstProfile = remember { FocusRequester() }
                    LazyColumn(Modifier.heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(profiles.size) { index ->
                            val label = profiles[index]
                            var focused by remember { mutableStateOf(false) }
                            Button(
                                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus }
                                    .then(if (index == 0) Modifier.focusRequester(firstProfile) else Modifier),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (focused) Color(0xFF111827) else GeminiColors.Raised,
                                    contentColor = Color.White
                                ),
                                border = androidx.compose.foundation.BorderStroke(
                                    if (focused) 3.dp else 1.dp,
                                    if (focused) Color(0xFFFFD166) else GeminiColors.Line
                                ),
                                onClick = { selectedProfile = label }
                            ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            if (index == 0) LaunchedEffect(firstProfile) { firstProfile.requestFocus() }
                        }
                    }
                }
                needsPin -> OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter { c -> c in '0'..'9' }.take(4); wrongPin = false },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(if (en) "4-digit PIN" else "4 haneli PIN") },
                    isError = wrongPin,
                    supportingText = { if (wrongPin) Text(if (en) "Incorrect PIN" else "PIN yanlış.") },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword
                    )
                )
                else -> OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60); saveFailed = false },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(if (en) "Profile name" else "Profil adı") },
                    isError = nameUnavailable || saveFailed,
                    supportingText = {
                        if (nameUnavailable) Text(if (en) "Choose a different name" else "Farklı bir profil adı gir.")
                        else if (saveFailed) Text(if (en) "Name could not be saved. Try again." else "Ad kaydedilemedi. Tekrar dene.")
                    }
                )
            }
        },
        confirmButton = {
            if (profile != null && needsPin) {
                TextButton(enabled = pin.length == 4, onClick = {
                    pinVerified = prefs.matchesProfilePin(profile, pin)
                    wrongPin = !pinVerified
                    pin = ""
                }) { Text(if (en) "Enter" else "Giriş") }
            } else if (profile != null) {
                TextButton(enabled = trimmedName.isNotBlank() && !nameUnavailable, onClick = {
                    if (prefs.renameProfile(profile, trimmedName)) onDismiss() else saveFailed = true
                }) { Text(if (en) "Save" else "Kaydet") }
            }
        },
        dismissButton = { TextButton(onClick = close) {
            Text(if (profile != null && profiles.size > 1) {
                if (en) "Back" else "Geri"
            } else {
                if (en) "Cancel" else "İptal"
            })
        } }
    )
}


@Composable
internal fun FullscreenChannelDialog(
    channels: List<ChannelEntity>,
    currentChannelId: Long,
    isEnglish: Boolean,
    onPlay: (ChannelEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val start = channels.indexOfFirst { it.id == currentChannelId }.coerceAtLeast(0)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = start)
    val initialFocus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GeminiColors.CardBg,
        title = { Text(if (isEnglish) "Channels" else "Kanallar") },
        text = {
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(channels, key = { it.id }) { channel ->
                    val playing = channel.id == currentChannelId
                    var focused by remember { mutableStateOf(false) }
                    val initial = channel.id == channels.getOrNull(start)?.id
                    val borderColor = if (focused) Color(0xFFFFD166) else Color.Transparent
                    Button(
                        onClick = { onPlay(channel) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (playing) Color(0xFF263751) else GeminiColors.Raised,
                            contentColor = Color.White
                        ),
                        border = androidx.compose.foundation.BorderStroke(if (focused) 3.dp else 1.dp, borderColor),
                        modifier = Modifier.fillMaxWidth()
                            .then(if (initial) Modifier.focusRequester(initialFocus) else Modifier)
                            .onFocusChanged { focused = it.isFocused }
                    ) {
                        Text(if (playing) "✓ " + channel.name else channel.name,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (initial) LaunchedEffect(initialFocus) { initialFocus.requestFocus() }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(if (isEnglish) "Close" else "Kapat") }
        }
    )
}

@Composable
internal fun ResumePromptDialog(
    title: String,
    savedMs: Long,
    onResume: () -> Unit,
    onStartOver: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GeminiColors.CardBg,
        title = { Text("▶ Kaldığın Yerden Devam Et?", color = Color(0xFFF5C76B), fontWeight = FontWeight.Bold) },
        text = {
            Text(
                "$title için kayıtlı süre: ${formatDuration(savedMs)}. Kaldığın yerden mi devam etmek istersin yoksa baştan mı?",
                color = GeminiColors.Muted,
                fontSize = 13.sp
            )
        },
        confirmButton = { ActionPill("▶ Devam Et (${formatDuration(savedMs)})", gradient = true, onClick = onResume) },
        dismissButton = { ActionPill("↺ Baştan Başla", onClick = onStartOver) }
    )
}

@Composable
internal fun EpgChannelDialog(
    isEn: Boolean,
    channelName: String,
    epgLoading: Boolean,
    epgItems: List<Triple<String, String, String>>,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GeminiColors.CardBg,
        title = {
            Text(
                "📅 $channelName · ${if (isEn) "TV Guide" else "Yayın Akışı"}",
                color = Color(0xFFF5C76B),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(modifier = Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (epgLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = Color(0xFFF5C76B), modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(if (isEn) "Loading TV guide..." else "Yayın akışı yükleniyor...", color = GeminiColors.Muted, fontSize = 12.sp)
                    }
                } else if (epgItems.isEmpty()) {
                    Text(
                        if (isEn) "No EPG guide data provided by your IPTV server for this channel."
                        else "IPTV sunucunuz bu kanal için yayın akışı (EPG) göndermiyor.",
                        color = GeminiColors.Muted,
                        fontSize = 12.sp
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(epgItems) { (time, title, desc) ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(GeminiColors.Ink)
                                    .padding(10.dp)
                            ) {
                                Text("$time  ·  $title", color = GeminiColors.TextMain, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                if (desc.isNotBlank()) {
                                    Text(desc, color = GeminiColors.Muted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isEn) "Close" else "Kapat", color = GeminiColors.GeminiBlue, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
internal fun ScreenShareDialog(
    isEn: Boolean,
    context: Context,
    onDismiss: () -> Unit
) {
    val link = "https://erdinckarabatak.github.io/freeiptv-players-/indir/"
    val message = "Free IPTV Player\n$link"
    val qr = remember { com.freeiptv.players.service.PhoneAddServer.generateQrBitmap(link) }
    fun toast(tr: String, en: String) = android.widget.Toast.makeText(context, if (isEn) en else tr, android.widget.Toast.LENGTH_SHORT).show()
    fun launch(intent: Intent) = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    fun copyLink() {
        runCatching {
            context.getSystemService(android.content.ClipboardManager::class.java)!!.setPrimaryClip(android.content.ClipData.newPlainText("Free IPTV Player", link))
        }.onSuccess { toast("Bağlantı kopyalandı", "Link copied") }
         .onFailure { toast("Kopyalanamadı. QR kodu okutun.", "Could not copy. Scan the QR code.") }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GeminiColors.CardBg,
        title = { Text(if (isEn) "Share Free IPTV" else "Free IPTV’yi paylaş", color = Color(0xFFF5C76B), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (isEn) "Only the app download link is shared." else "Yalnızca uygulamanın indirme bağlantısı paylaşılır.", color = GeminiColors.Muted, fontSize = 12.sp)
                ActionPill("WhatsApp", highlighted = true) {
                    fun send(pkg: String) = launch(Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(pkg).putExtra(Intent.EXTRA_TEXT, message))
                    if (!send("com.whatsapp") && !send("com.whatsapp.w4b")) toast("WhatsApp bulunamadı. QR kodu okutun veya bağlantıyı kopyalayın.", "WhatsApp unavailable. Scan the QR code or copy the link.")
                }
                ActionPill(if (isEn) "Messages" else "Mesajlar") {
                    if (!launch(Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:")).putExtra("sms_body", message)))
                        toast("Mesajlar bulunamadı. QR kodu okutun veya bağlantıyı kopyalayın.", "Messages unavailable. Scan the QR code or copy the link.")
                }
                ActionPill(if (isEn) "Copy link" else "Bağlantıyı kopyala") { copyLink() }
                if (qr != null) {
                    Text(if (isEn) "Scan with your phone" else "Telefonla okut", color = GeminiColors.Muted, fontSize = 12.sp)
                    androidx.compose.foundation.Image(qr.asImageBitmap(), "Free IPTV QR", Modifier.size(144.dp))
                }
                ActionPill(if (isEn) "Cast screen" else "Ekranı yansıt") {
                    if (launch(Intent(Settings.ACTION_CAST_SETTINGS))) onDismiss() else toast("Yansıtma kullanılamıyor", "Cast unavailable")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isEn) "Close" else "Kapat", color = GeminiColors.GeminiBlue, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
internal fun VideoQualityDialog(
    isEn: Boolean,
    selectedQualityLabel: String,
    mainPlayer: ExoPlayer,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val qualities = listOf(
        Triple(if (isEn) "Auto" else "Oto", Int.MAX_VALUE, Int.MAX_VALUE),
        Triple("4K UHD", 3840, 2160),
        Triple("1080p HD", 1920, 1080),
        Triple("720p", 1280, 720)
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GeminiColors.CardBg,
        title = { Text(if (isEn) "Video Quality" else "Görüntü Kalitesi", color = Color(0xFFF5C76B), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                qualities.forEach { (label, maxW, maxH) ->
                    ActionPill(
                        text = if (selectedQualityLabel == label) "✓ $label" else label,
                        highlighted = selectedQualityLabel == label
                    ) {
                        onSelect(label)
                        val builder = mainPlayer.trackSelectionParameters.buildUpon()
                        if (maxW == Int.MAX_VALUE) builder.clearVideoSizeConstraints()
                        else builder.setMaxVideoSize(maxW, maxH)
                        mainPlayer.trackSelectionParameters = builder.build()
                        onDismiss()
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isEn) "Close" else "Kapat", color = GeminiColors.GeminiBlue, fontWeight = FontWeight.Bold)
            }
        }
    )
}

private val isoLanguageCodes by lazy {
    java.util.Locale.getISOLanguages().associateBy { code ->
        runCatching { java.util.Locale(code).getISO3Language() }.getOrDefault(code)
    } + mapOf("ger" to "de", "fre" to "fr", "dut" to "nl", "chi" to "zh",
        "gre" to "el", "per" to "fa", "cze" to "cs", "rum" to "ro", "wel" to "cy")
}

private fun languageLabel(code: String?, label: String, en: Boolean): String {
    val tag = code.orEmpty().trim().replace('_', '-')
    val language = tag.substringBefore('-').lowercase()
    val name = if (language.isBlank() || language == "und") "" else {
        val locale = java.util.Locale.forLanguageTag((isoLanguageCodes[language] ?: language) + tag.drop(language.length))
        locale.getDisplayName(java.util.Locale(if (en) "en" else "tr")).ifBlank { tag }
    }
    return listOf(name, label).filter { it.isNotBlank() }.distinctBy { it.lowercase() }
        .joinToString(" · ").ifBlank { if (en) "Unlabeled" else "Dil belirtilmemiş" }
}

@Composable
private fun TrackOption(
    label: String, selected: Boolean, request: FocusRequester?, onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val ink = if (focused) GeminiColors.Ink else GeminiColors.TextMain
    Row(
        Modifier.fillMaxWidth()
            .then(if (request != null) Modifier.focusRequester(request) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(if (focused) focusGold else if (selected) focusBlue else GeminiColors.Raised)
            .clickable(onClick = onClick)
            .heightIn(min = 46.dp).padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = ink, modifier = Modifier.weight(1f), fontSize = 15.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (selected) Text("✓", fontWeight = FontWeight.Bold, color = ink, fontSize = 19.sp)
    }
}

@Composable
internal fun TracksPickerDialog(
    isEn: Boolean,
    tracksDialogTab: String,
    playbackState: PlaybackUiState,
    onDismiss: () -> Unit
) {
    val audio = tracksDialogTab == "AUDIO"
    val type = if (audio) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
    val entries = if (audio) playbackState.audioTracks else playbackState.subtitleTracks
    val title = if (audio) (if (isEn) "Audio" else "Ses dili") else (if (isEn) "Subtitles" else "Altyazı")
    val selected = entries.indexOfFirst { it.isSelected }
    val focus = remember { FocusRequester() }
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = (selected - 1).coerceAtLeast(0))
    var failed by remember { mutableStateOf(false) }
    fun select(track: com.freeiptv.players.service.TrackItem?) {
        if (SharedPlayerHolder.selectTrack(type, track)) onDismiss() else failed = true
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = GeminiColors.CardBg,
        title = { Text("$title · ${entries.size}", color = GeminiColors.TextMain, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                entries.getOrNull(selected)?.let { picked ->
                    val chosen = languageLabel(picked.language,picked.label,isEn)
                    Text((if(isEn) "Selected · " else "Seçili · ")+chosen,color=focusGold,fontSize=14.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                if (failed) Text(if (isEn) "Track unavailable on this device" else "Bu seçenek cihazda oynatılamıyor", color = focusGold)
                if (entries.isEmpty()) Text(
                    if (playbackState.isBuffering) (if (isEn) "Loading…" else "Yükleniyor…")
                    else if (isEn) "No tracks detected in this stream." else "Bu yayında seçenek bulunamadı.",
                    color = GeminiColors.Muted
                )
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 390.dp).weight(1f, fill = false),
                    state = scroll,
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    item {
                        val reset = if (audio) (if (isEn) "Automatic" else "Otomatik") else (if (isEn) "Off" else "Kapalı")
                        TrackOption(reset, !audio && selected == -1, focus.takeIf { selected == -1 }) { select(null) }
                    }
                    items(entries.size) { index ->
                        val track = entries[index]
                        val label = remember(track, isEn) {
                            val name = languageLabel(track.language, track.label, isEn)
                            val suffix = if (track.supported) "" else if (isEn) " · Unsupported" else " · Desteklenmiyor"
                            "${index + 1}   $name$suffix"
                        }
                        TrackOption(label, track.isSelected, focus.takeIf { index == selected }) { select(track) }
                    }
                }
                LaunchedEffect(type, entries.isEmpty(), selected) {
                    scroll.scrollToItem((selected - 1).coerceAtLeast(0))
                    if (tvMode) {
                        withFrameNanos { }
                        if (scroll.layoutInfo.visibleItemsInfo.any { it.index == selected + 1 }) focus.requestFocus()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(if (isEn) "Close" else "Kapat", color = GeminiColors.GeminiBlue) } }
    )
}
