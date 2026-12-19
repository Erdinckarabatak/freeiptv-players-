package com.freeiptv.players.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.freeiptv.players.FreeIptvApp
import com.freeiptv.players.data.*
import kotlinx.coroutines.launch

@Composable
internal fun PlayerOptions(prefs:AppPrefs, st:PlayerSettings, close:()->Unit) {
    val en = st.language==AppLang.EN
    fun t(tr:String,eng:String)=if(en) eng else tr
    AlertDialog(onDismissRequest=close,containerColor=GeminiColors.Panel,
        title={Text(t("Oynatma tercihleri","Playback options"),color=GeminiColors.TextMain,fontSize=18.sp)},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(t("Yayın ayarları sonraki açılışta uygulanır.","Playback changes apply to the next stream."),fontSize=12.sp,color=GeminiColors.Muted)
                val decoders = listOf("auto","hardware","software")
                ChoiceSetting(t("Video çözücü","Video decoder"), t("Cihazın desteklediği yöntem kullanılır.","Uses a supported decoder."),
                    listOf(t("Otomatik","Auto"), t("Donanım","Hardware"), t("Yazılım","Software")), decoders.indexOf(st.decoder),en) {
                    prefs.playbackChoice("decoder",decoders[it])
                }
                val sizes = listOf("normal","large","xl")
                ChoiceSetting(t("Bekleme belleği","Playback buffer"),t("Büyük tampon açılışı yavaşlatabilir.","Large buffers may slow startup."),
                    listOf("Normal",t("Büyük","Large"),t("Çok büyük","Largest")),sizes.indexOf(st.buffer),en) {
                    prefs.playbackChoice("buffer",sizes[it])
                }
                val formats = listOf("auto","ts","hls")
                ChoiceSetting(t("Canlı yayın","Live stream"),t("Xtream yayın biçimi","Xtream format"),
                    listOf(t("Otomatik","Auto"),"TS","HLS"),formats.indexOf(st.liveFormat),en) {
                    prefs.playbackChoice("live_format",formats[it])
                }
                SettingRow(t("Sessiz önizleme","Quiet preview"),t("Önizlemede sesi kapat.","Mute the live preview."),checked=st.quietPreview) {
                    prefs.setOption("quiet_preview",!st.quietPreview)
                }
                SettingRow(t("Sıradaki bölüm","Next episode"),t("Aynı sezonda otomatik oynat.","Autoplay within this season."),checked=st.nextEpisode) {
                    prefs.setOption("auto_next",!st.nextEpisode)
                }
                val posters = listOf("grid","large","list")
                ChoiceSetting(t("Afiş görünümü","Poster layout"),t("Film ve dizi katalogları","Movies and series"),
                    listOf(t("Izgara","Grid"),t("Büyük","Large"),t("Liste","List")),posters.indexOf(st.posterStyle),en) {
                    prefs.playbackChoice("poster_style",posters[it])
                }
            }
        },
        confirmButton={TextButton(onClick=close) { Text(t("Kapat","Close"),color=GeminiColors.GeminiBlue) }})
}

@Composable
internal fun HistoryOptions(close:()->Unit) {
    val app=LocalContext.current.applicationContext as FreeIptvApp
    val prefs=app.prefs
    val st by prefs.settings.collectAsState()
    val owner=st.activeProfile.takeUnless { it=="Profil Ekle" || it.isBlank() } ?: if(st.language==AppLang.EN) "Guest" else "Misafir"
    val historyOwner = app.prefs.profileOwner(owner)
    val scope=rememberCoroutineScope()
    var ask by remember(owner){ mutableStateOf(false) }
    val en=st.language==AppLang.EN
    fun t(tr:String,eng:String)=if(en) eng else tr
    fun status(on:Boolean)=if(on) t("Açık","On") else t("Kapalı","Off")
    AlertDialog(onDismissRequest=close,containerColor=GeminiColors.Panel,
        title={Text(t("İzleme geçmişi","Viewing history")+" · "+owner,color=GeminiColors.TextMain,fontSize=17.sp)},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if (ask) {
                    Text(t("Bu profilin son kanalları ve film/dizi ilerlemesi silinsin mi? Favoriler değişmez.","Remove this profile’s recent channels and viewing progress? Favourites will stay."),color=GeminiColors.TextMain)
                } else {
                    SettingRow(t("Geçmişi kaydet","Remember activity"),t("Kapatınca kayıt durur. Önceki kayıtlar gizlenir.","When off, entries are hidden and no new activity is saved."),checked=st.keepHistory){
                        prefs.setOption("history_on",!st.keepHistory)
                    }
                    SettingRow(t("30 gün sonra sil","Remove after 30 days"),t("Bu profilin eski kayıtları silinir.","Applies to older entries for this profile."),checked=st.expireHistory){
                        prefs.setOption("expire_history",!st.expireHistory)
                    }
                    TextButton(onClick={ask=true}){ Text(t("Bu profilin geçmişini temizle","Clear this profile’s history"),color=GeminiColors.LiveRose) }
                }
            }
        },
        confirmButton={TextButton(onClick={
            if (ask) scope.launch { app.db.watchHistoryDao().clearProfile(historyOwner); close() }
            else close()
        }) { Text(if(ask) t("Sil","Delete") else t("Kapat","Close"),color=if(ask) GeminiColors.LiveRose else GeminiColors.GeminiBlue) }},
        dismissButton={if(ask) TextButton(onClick={ask=false}) { Text(t("Vazgeç","Cancel")) }})
}

@Composable
internal fun UseDetails(en:Boolean,close:()->Unit){
    val info=if(en) listOf(
        "FreeIPTV Players plays media from playlists or accounts you add. No channels, subscriptions or recommendations are included.",
        "Use only content you are entitled to access. Check your provider’s terms before using recording or replay.",
        "Playback, programme information and video quality depend on your provider, connection and device. Contact the source for issues about a specific broadcast or its rights.",
        "Your saved lists, credentials, preferences and viewing history can be included in an encrypted backup. Keep the file private and store its password separately."
    ) else listOf(
        "FreeIPTV Players eklediğiniz hesap ve listelerdeki medyayı oynatır. Uygulama kanal veya abonelik sunmaz ve yayın sağlayıcısı önermez.",
        "Yalnızca erişim hakkınız olan içerikleri kullanın. Kayıt ve tekrar izleme için sağlayıcınızın izinlerini kontrol edin.",
        "Yayınların açılması, görüntü kalitesi ve program bilgileri kaynağa, bağlantınıza ve cihazınıza bağlıdır. Belirli bir yayına veya o yayının haklarına ilişkin başvuruları içerik sağlayıcısına iletin.",
        "Şifreli yedek, hesap ve liste bilgilerinizi, tercihlerinizi ve izleme geçmişinizi içerebilir. Dosyayı başkalarıyla paylaşmayın. Parolasını ayrı saklayın."
    )
    AlertDialog(onDismissRequest=close,containerColor=GeminiColors.Panel,
        title={Text(if(en) "Use and responsibilities" else "Kullanım ve sorumluluk",color=GeminiColors.TextMain,fontSize=18.sp)},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            info.forEach { Text(it,color=GeminiColors.TextMain,fontSize=14.sp) }
        }},confirmButton={TextButton(onClick=close){Text(if(en) "Close" else "Kapat",color=GeminiColors.GeminiBlue)}})
}
