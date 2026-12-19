package com.freeiptv.players.ui

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.freeiptv.players.BuildConfig
import com.freeiptv.players.FreeIptvApp
import com.freeiptv.players.service.UpdateChecker
import com.freeiptv.players.service.ReleaseMessages
import com.freeiptv.players.service.MessageStatus
import com.freeiptv.players.service.UpdateInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

private const val INTERVAL = 6 * 60 * 60 * 1000L
private object UpdateAction {
    var manual by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var message by mutableStateOf("")
}

@Composable
private fun updatePreference(key: String, default: Boolean): Boolean {
    val prefs = LocalContext.current.getSharedPreferences("update_checks", 0)
    var current by remember(key) { mutableStateOf(prefs.getBoolean(key, default)) }
    DisposableEffect(prefs, key) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, name ->
            if (name == key) current = p.getBoolean(key, default)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return current
}

@Composable
internal fun UpdateSettings(en: Boolean) {
    fun t(tr: String, eng: String) = if (en) eng else tr
    val ctx = LocalContext.current
    val status by ReleaseMessages.status.collectAsState()
    val blocked = status == MessageStatus.BLOCKED
    val description = when(status) {
        MessageStatus.BLOCKED -> t("Android bildirim izni için seç", "Select to allow notifications in Android")
        MessageStatus.GITHUB, MessageStatus.NO_PLAY_SERVICES ->
            t("Duyuruları GitHub’dan düzenli olarak kontrol et", "Check GitHub periodically for announcements")
        MessageStatus.LOCAL -> t("Yerel test · Firebase bağlı değil", "Local test · Firebase disconnected")
        MessageStatus.ACTIVE -> t("Yeni sürüm ve özellik duyuruları", "Release and feature announcements")
        MessageStatus.RETRY -> t("Bağlantı kurulamadı. Yeniden açınca tekrar denenir.", "Connection failed. Will retry on next launch.")
        MessageStatus.CONNECTING -> t("Bildirim kaydı yapılıyor…", "Registering for notifications…")
        MessageStatus.OFF -> t("Yeni sürümleri duyur", "Notify me about new versions")
    }
    SettingRow(t("Uygulama güncellemesi","Check for updates"),
        UpdateAction.message.ifBlank { "v" + BuildConfig.VERSION_NAME + " · GitHub" },
        if (UpdateAction.busy) "…" else t("Kontrol et","Check")) {
        if (!UpdateAction.busy) UpdateAction.manual = true
    }
    SettingRow(t("Sürüm bildirimleri","Release notifications"), description,
        checked = status != MessageStatus.OFF && !blocked) {
        if (!ReleaseMessages.permitted(ctx)) {
            ReleaseMessages.enable(ctx,true)
            val fallback = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:" + ctx.packageName))
            val intent = if (android.os.Build.VERSION.SDK_INT >= 26) {
                val channelOnly = androidx.core.app.NotificationManagerCompat.from(ctx).areNotificationsEnabled()
                android.content.Intent(if (channelOnly) android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
                    else android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,ctx.packageName)
                    .apply { if (channelOnly) putExtra(android.provider.Settings.EXTRA_CHANNEL_ID,"freeiptv_releases") }
            } else fallback
            runCatching { ctx.startActivity(intent) }.onFailure { runCatching { ctx.startActivity(fallback) } }
        } else ReleaseMessages.enable(ctx,!ReleaseMessages.wanted(ctx))
    }
    val prefs = LocalContext.current.getSharedPreferences("update_checks", 0)
    val enabled = updatePreference("enabled", true)
    val download = updatePreference("download", true)
    SettingRow(t("Otomatik güncelleme","Automatic updates"),
        t("Uygulama açıkken yeni sürümü 6 saatte bir kontrol et", "Check GitHub every 6 hours while running"), checked = enabled) {
        prefs.edit().putBoolean("enabled", !enabled).remove("success").apply()
    }
    if (enabled) SettingRow(t("Otomatik indir","Auto-download"),
        t("Kotasız bağlantıda otomatik indir. Android kurulumu onaylatır.", "Download on unmetered networks. Ask before installing."), checked = download) {
        prefs.edit().putBoolean("download", !download).remove("success").apply()
    }
}

@Composable
internal fun AutomaticUpdateNotice(app: FreeIptvApp, english: Boolean, playing: Boolean) {
    val context = LocalContext.current
    val prefs = app.getSharedPreferences("update_checks", 0)
    val enabled = updatePreference("enabled", true)
    val automatic = updatePreference("download", true)
    var available by remember { mutableStateOf<UpdateInfo?>(null) }
    var ready by remember { mutableStateOf<File?>(null) }
    var manualPrompt by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var fetching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun t(tr: String, eng: String) = if (english) eng else tr

    fun fetch(info: UpdateInfo) {
        if (fetching) return
        fetching = true
        note = ""
        scope.launch {
            try {
                val file = UpdateChecker.download(app, info)
                if (available == info) ready = file
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                note = t("Paket indirilemedi veya doğrulanamadı. Tekrar dene.", "Download or verification failed. Try again.")
            } finally { fetching = false }
        }
    }

    val manual = UpdateAction.manual
    LaunchedEffect(enabled, automatic, manual) {
        if (!enabled && !manual) {
            if (!manualPrompt) available = null
            return@LaunchedEffect
        }
        try {
            while (true) {
                val elapsed = System.currentTimeMillis() - prefs.getLong("success",0L)
                if (!manual && elapsed in 0L until INTERVAL) delay(INTERVAL - elapsed)
                UpdateAction.busy = true
                try {
                    val info = UpdateChecker.checkForUpdate()
                    prefs.edit().putLong("success",System.currentTimeMillis()).apply()
                    UpdateAction.message = if (info == null) t("En güncel sürüm", "Up to date") + " · v" + BuildConfig.VERSION_NAME
                                           else t("Yeni sürüm","New version") + " · " + info.versionName
                    if (info != available) { ready = null; note = "" }
                    available = info
                    manualPrompt = manual
                    if (info != null && enabled && automatic && !manual &&
                        !app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) fetch(info)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    UpdateAction.message = t("Güncelleme kontrolü başarısız. Tekrar dene.", "Check failed. Try again.")
                } finally { UpdateAction.busy = false }
                if (manual) break
                delay(INTERVAL)
            }
        } finally {
            if (manual) UpdateAction.manual = false
        }
    }
    if (playing && !manualPrompt) return
    val message by ReleaseMessages.pending.collectAsState()
    if (available == null) {
        message?.let { item ->
            AlertDialog(
                onDismissRequest = { ReleaseMessages.clear(context) },
                containerColor = GeminiColors.CardBg,
                title = { Text(item.title, color = GeminiColors.TextMain) },
                text = { Text(item.body, color = GeminiColors.TextMain) },
                confirmButton = {
                    val ok = remember { FocusRequester() }
                    if (tvMode) {
                        // Keep the first OK press usable even if the previous action was a touch.
                        Box(Modifier.focusRequester(ok).onPreviewKeyEvent { event ->
                            val key = event.nativeKeyEvent
                            when (key.keyCode) {
                                android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                                android.view.KeyEvent.KEYCODE_ENTER,
                                android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
                                android.view.KeyEvent.KEYCODE_BUTTON_A -> {
                                    if (key.action == android.view.KeyEvent.ACTION_UP) ReleaseMessages.clear(context)
                                    true
                                }
                                else -> false
                            }
                        }.focusable()) {
                            Button(onClick = { ReleaseMessages.clear(context) }, border = BorderStroke(2.dp, focusGold),
                                colors = ButtonDefaults.buttonColors(containerColor = focusBlue,
                                    contentColor = androidx.compose.ui.graphics.Color.White)) { Text(t("Tamam","OK")) }
                        }
                        LaunchedEffect(item) { withFrameNanos { }; ok.requestFocus() }
                    } else {
                        TextButton(onClick = { ReleaseMessages.clear(context) }) { Text(t("Tamam","OK")) }
                    }
                }
            )
        }
        return
    }
    val info = available ?: return
    fun close() { available = null; manualPrompt = false }
    AlertDialog(onDismissRequest = ::close, containerColor = GeminiColors.CardBg,
        title = { Text("FreeIPTV " + info.versionName, color = GeminiColors.TextMain) },
        text = {
            Text(when {
                fetching -> t("Paket indiriliyor ve doğrulanıyor…","Downloading and verifying…")
                note.isNotBlank() -> note
                ready != null -> t("Paket doğrulandı. Kurulumu Android’de onayla.", "Package verified. Confirm installation in Android.")
                else -> t("Yeni sürüm hazır", "Update available") + " · " + BuildConfig.PLATFORM_LABEL +
                    " · " + (info.size / 1_000_000) + " MB"
            }, color = GeminiColors.TextMain)
        },
        confirmButton = {
            Button(enabled = !fetching, onClick = {
                val file = ready
                if (file == null || !file.exists()) {
                    ready = null
                    fetch(info)
                } else try {
                    if (UpdateChecker.requestInstall(context, file)) close()
                    else note = t("Android’de yükleme izni verdikten sonra buraya dönüp Yükle’ye bas.",
                        "After granting install permission in Android, return here and select Install.")
                } catch (_: Exception) {
                    note = t("Android yükleyicisi açılamadı. GitHub’ı kullanabilirsin.","Installer unavailable. You can use GitHub.")
                }
            }) { Text(if (ready != null) t("Yükle", "Install") else t("İndir", "Download")) }
        },
        dismissButton = {
            androidx.compose.foundation.layout.Row {
                TextButton(onClick = {
                    runCatching { UpdateChecker.openRelease(context) }.onFailure {
                        note = t("Tarayıcı bulunamadı. Telefonunda bu adresi aç", "No browser. On your phone, open") +
                            "\nhttps://erdinckarabatak.github.io/freeiptv-players-/indir/"
                    }
                }) { Text("GitHub") }
                TextButton(onClick = ::close) { Text(t("Sonra", "Later")) }
            }
        })
}
