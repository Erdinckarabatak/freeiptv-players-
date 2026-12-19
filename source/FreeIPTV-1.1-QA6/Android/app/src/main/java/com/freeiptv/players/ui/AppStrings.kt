package com.freeiptv.players.ui

import com.freeiptv.players.data.AppLang
import com.freeiptv.players.data.AspectMode
import com.freeiptv.players.data.BackgroundMode
import com.freeiptv.players.data.SortMode
import com.freeiptv.players.data.SubtitleColor
import com.freeiptv.players.data.SubtitleSize

data class AppStrings(
    val liveTv: String,
    val movies: String,
    val series: String,
    val favorites: String,
    val recent: String,
    val dvr: String,
    val add: String,
    val settings: String,
    val all: String,
    val searchHint: String,
    val noPlaylistHint: String,
    val daysLeft: (Long) -> String,
    val emptyPlayerSub: String,
    val welcomeSub: String,
    val welcomeFeatures: String,
    val prev: String,
    val next: String,
    val sleep: String,
    val expand: String,
    val showList: String,
    val stop: String,
    val rec: String,
    val loading: String,
    val livePrefix: String,
    val bgPrefix: String,
    val audioSubTitle: String,
    val audioChannels: String,
    val defaultAudio: String,
    val subtitles: String,
    val off: String,
    val close: String,
    val watchNow: String,
    val inFavorites: String,
    val addFavorite: String,
    val season: (Int) -> String,
    val episode: (Int, String) -> String,
    val addPaneTitle: String,
    val deviceIdLabel: String,
    val scanWithPhone: String,
    val listName: String,
    val serverUrl: String,
    val username: String,
    val password: String,
    val macAddress: String,
    val xmltvOptional: String,
    val saveAndLoad: String,
    val savedPlaylists: String,
    val active: String,
    val syncing: String,
    val syncedCount: (Int) -> String,
    val errorPrefix: String,
    val recentTitle: String,
    val noHistory: String,
    val dvrTitle: String,
    val scheduleRec: String,
    val addReminder: String,
    val selectChannelFirst: String,
    val delete: String,
    val langTitle: String,
    val langSub: String,
    val bgTitle: String,
    val bgSub: String,
    val afrTitle: String,
    val afrSub: String,
    val decoderTitle: String,
    val decoderSub: String,
    val hwDecoder: String,
    val swDecoder: String,
    val aspectTitle: String,
    val aspectSub: String,
    val sleepTitle: String,
    val sleepSub: String,
    val speedTitle: String,
    val speedSub: String,
    val subSizeTitle: String,
    val subSizeSub: String,
    val subColorTitle: String,
    val subColorSub: String,
    val subBgTitle: String,
    val subBgSub: String,
    val autoRefreshTitle: String,
    val autoRefreshSub: String,
    val clearCacheTitle: String,
    val clearCacheSub: String,
    val clear: String,
    val cacheCleared: (String) -> String,
    val on: String,
    val bgLabel: (BackgroundMode) -> String,
    val aspectLabel: (AspectMode) -> String,
    val sortLabel: (SortMode) -> String,
    val subSizeLabel: (SubtitleSize) -> String,
    val subColorLabel: (SubtitleColor) -> String
)

fun stringsFor(lang: AppLang): AppStrings = when (lang) {
    AppLang.TR -> AppStrings(
        liveTv = "Canlı TV", movies = "Filmler", series = "Diziler", favorites = "Favoriler",
        recent = "Son", dvr = "DVR", add = "Ekle", settings = "Ayarlar",
        all = "Tümü", searchHint = "Kanal, film veya dizi ara...",
        noPlaylistHint = "Liste yok · Ekle'den yükleyin",
        daysLeft = { "Kalan: $it gün" },
        emptyPlayerSub = "Soldan bir kanal veya film seçin · Ekle ile M3U / Xtream / Stalker ekleyin",
        welcomeSub = "Hızlı & Sade Canlı TV · Film · Dizi Oynatıcı",
        welcomeFeatures = "Arka Plan Oynatma • AFR • DVR • 0-9 Zapping • M3U / Xtream / Stalker",
        prev = "▲ Önceki", next = "▼ Sonraki", sleep = "⏱ Uyku", expand = "⛶ Büyüt", showList = "↙ Liste",
        stop = "■ Durdur", rec = "● REC", loading = "Yükleniyor...", livePrefix = "● Canlı", bgPrefix = "Arka Plan",
        audioSubTitle = "🎧 Ses & Altyazı Seçimi", audioChannels = "Ses Kanalları", defaultAudio = "Varsayılan ses akışı",
        subtitles = "Altyazılar", off = "Kapalı", close = "Kapat",
        watchNow = "▶ Şimdi İzle", inFavorites = "★ Favoride", addFavorite = "☆ Favori Ekle",
        season = { "Sezon $it" }, episode = { n, t -> "Bölüm $n · $t" },
        addPaneTitle = "📱 Liste Ekle (QR / Cihaz ID / Manuel)", deviceIdLabel = "Cihaz ID / Aktivasyon Kodu",
        scanWithPhone = "Telefon Kamerasıyla Okutun", listName = "Liste Adı", serverUrl = "Sunucu / M3U URL",
        username = "Kullanıcı Adı", password = "Şifre", macAddress = "MAC Adresi (00:1A:79:...)",
        xmltvOptional = "Harici XMLTV EPG URL (İsteğe bağlı)", saveAndLoad = "✓ Kaydet ve Yükle",
        savedPlaylists = "Kayıtlı Listeler", active = "Aktif", syncing = "Senkronize ediliyor...",
        syncedCount = { "✓ $it kanal/içerik yüklendi" }, errorPrefix = "Hata",
        recentTitle = "🕒 Son İzlenenler & Devam Et", noHistory = "Henüz izleme geçmişi yok.",
        dvrTitle = "⏰ Zamanlı DVR & Hatırlatıcı", scheduleRec = "● +1dk DVR Kayıt Planla",
        addReminder = "🔔 Hatırlatıcı Ekle", selectChannelFirst = "Planlamak için önce bir kanal seçin.",
        delete = "Sil",
        langTitle = "Dil / Language", langSub = "Türkçe veya English arayüz dili",
        bgTitle = "Arka Planda Çalışma", bgSub = "Uygulamadan çıkınca yayın devam eder",
        afrTitle = "AFR (Otomatik Kare Hızı)", afrSub = "24/50/60 FPS spor/sinema akıcılığı",
        decoderTitle = "Video Çözücü", decoderSub = "Donanım (HW) / Yazılım (SW) seçimi",
        hwDecoder = "Donanım (HW)", swDecoder = "Yazılım (SW)",
        aspectTitle = "En-Boy Oranı", aspectSub = "Fit / Tam Ekran / Zoom / 4:3",
        sleepTitle = "Uyku Zamanlayıcı", sleepSub = "Süre dolunca oynatmayı durdurur",
        speedTitle = "VOD Oynatma Hızı", speedSub = "Film ve dizilerde oynatma hızı",
        subSizeTitle = "Altyazı Boyutu", subSizeSub = "TV'den rahat okuma boyutu",
        subColorTitle = "Altyazı Rengi", subColorSub = "Beyaz veya Sarı yüksek kontrast",
        subBgTitle = "Altyazı Arka Planı", subBgSub = "Altyazı arkasına yarı saydam koyu şerit",
        autoRefreshTitle = "Otomatik Yenileme", autoRefreshSub = "Açılışta listeyi arka planda güncelle",
        clearCacheTitle = "Önbelleği Temizle", clearCacheSub = "Logo ve geçici verileri silerek hızlandır",
        clear = "Temizle", cacheCleared = { "✓ Önbellek temizlendi ($it)" }, on = "AÇIK",
        bgLabel = { it.label },
        aspectLabel = { it.label },
        sortLabel = { it.label },
        subSizeLabel = { it.label },
        subColorLabel = { it.label }
    )
    AppLang.EN -> AppStrings(
        liveTv = "Live TV", movies = "Movies", series = "Series", favorites = "Favorites",
        recent = "Recent", dvr = "DVR", add = "Add", settings = "Settings",
        all = "All", searchHint = "Search channels, movies or series...",
        noPlaylistHint = "No playlist · Tap Add to load",
        daysLeft = { "Expires: ${it}d" },
        emptyPlayerSub = "Select a channel or movie on the left · Tap Add for M3U / Xtream / Stalker",
        welcomeSub = "Fast & Simple Live TV · Movies · Series Player",
        welcomeFeatures = "Background Playback • AFR • DVR • 0-9 Zapping • M3U / Xtream / Stalker",
        prev = "▲ Prev", next = "▼ Next", sleep = "⏱ Sleep", expand = "⛶ Full", showList = "↙ List",
        stop = "■ Stop", rec = "● REC", loading = "Loading...", livePrefix = "● Live", bgPrefix = "Background",
        audioSubTitle = "🎧 Audio & Subtitles", audioChannels = "Audio Tracks", defaultAudio = "Default audio track",
        subtitles = "Subtitles", off = "Off", close = "Close",
        watchNow = "▶ Watch Now", inFavorites = "★ Favorited", addFavorite = "☆ Add Favorite",
        season = { "Season $it" }, episode = { n, t -> "Episode $n · $t" },
        addPaneTitle = "📱 Add Playlist (QR / Device ID / Manual)", deviceIdLabel = "Device ID / Activation Code",
        scanWithPhone = "Scan with Phone Camera", listName = "Playlist Name", serverUrl = "Server / M3U URL",
        username = "Username", password = "Password", macAddress = "MAC Address (00:1A:79:...)",
        xmltvOptional = "External XMLTV EPG URL (Optional)", saveAndLoad = "✓ Save & Sync",
        savedPlaylists = "Saved Playlists", active = "Active", syncing = "Syncing...",
        syncedCount = { "✓ Loaded $it items" }, errorPrefix = "Error",
        recentTitle = "🕒 Recent & Continue Watching", noHistory = "No watch history yet.",
        dvrTitle = "⏰ Scheduled DVR & Reminders", scheduleRec = "● Schedule +1m DVR",
        addReminder = "🔔 Add Reminder", selectChannelFirst = "Select a channel first to schedule.",
        delete = "Delete",
        langTitle = "Language / Dil", langSub = "Switch between English and Türkçe",
        bgTitle = "Background Playback", bgSub = "Keep playing when leaving the app",
        afrTitle = "AFR (Auto Frame Rate)", afrSub = "Smooth 24/50/60 FPS sports & movies",
        decoderTitle = "Video Decoder", decoderSub = "Hardware (HW) / Software (SW)",
        hwDecoder = "Hardware (HW)", swDecoder = "Software (SW)",
        aspectTitle = "Aspect Ratio", aspectSub = "Fit / Fill / Zoom / 4:3",
        sleepTitle = "Sleep Timer", sleepSub = "Stop playback automatically after timer",
        speedTitle = "VOD Playback Speed", speedSub = "Speed for movies and series",
        subSizeTitle = "Subtitle Size", subSizeSub = "Easy reading size for TV",
        subColorTitle = "Subtitle Color", subColorSub = "High contrast White or Yellow",
        subBgTitle = "Subtitle Background", subBgSub = "Semi-transparent dark bar behind text",
        autoRefreshTitle = "Auto-Refresh", autoRefreshSub = "Refresh playlist automatically on startup",
        clearCacheTitle = "Clear Cache", clearCacheSub = "Clear logos & temp files to speed up",
        clear = "Clear", cacheCleared = { "✓ Cache cleared ($it)" }, on = "ON",
        bgLabel = {
            when (it) {
                BackgroundMode.AUDIO_AND_PIP -> "Audio + PiP"
                BackgroundMode.AUDIO_ONLY -> "Audio Only"
                BackgroundMode.PIP_ONLY -> "PiP Only"
                BackgroundMode.OFF -> "Off"
            }
        },
        aspectLabel = {
            when (it) {
                AspectMode.FIT -> "16:9 Fit"
                AspectMode.FILL -> "Fill"
                AspectMode.ZOOM -> "Zoom"
                AspectMode.RATIO_4_3 -> "4:3"
            }
        },
        sortLabel = {
            when (it) {
                SortMode.DEFAULT -> "Default"
                SortMode.NAME_ASC -> "A-Z"
                SortMode.NAME_DESC -> "Z-A"
                SortMode.NEWEST -> "Newest"
            }
        },
        subSizeLabel = {
            when (it) {
                SubtitleSize.SMALL -> "Small"
                SubtitleSize.MEDIUM -> "Medium"
                SubtitleSize.LARGE -> "Large"
                SubtitleSize.XLARGE -> "Extra Large"
            }
        },
        subColorLabel = {
            when (it) {
                SubtitleColor.WHITE -> "White"
                SubtitleColor.YELLOW -> "Yellow"
            }
        }
    )
}
