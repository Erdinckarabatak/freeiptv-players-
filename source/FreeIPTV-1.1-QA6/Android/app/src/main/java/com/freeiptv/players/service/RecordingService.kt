package com.freeiptv.players.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import com.freeiptv.players.FreeIptvApp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RecordingStatus(
    val isRecording: Boolean = false,
    val channelName: String = "",
    val bytesWritten: Long = 0L,
    val message: String = ""
)

class RecordingService : Service() {
    companion object {
        const val ACTION_START = "com.freeiptv.players.REC_START"
        const val ACTION_STOP = "com.freeiptv.players.REC_STOP"
        const val EXTRA_URL = "url"
        const val EXTRA_NAME = "name"
        const val EXTRA_DURATION_MIN = "duration_min"
        private const val CHANNEL_ID = "freeiptv_recording"
        private const val NOTIF_ID = 4021

        private val _status = MutableStateFlow(RecordingStatus())
        val status: StateFlow<RecordingStatus> = _status.asStateFlow()

        fun start(context: Context, url: String, name: String, durationMin: Int = 0) {
            val intent = Intent(context, RecordingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_DURATION_MIN, durationMin)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, RecordingService::class.java).setAction(ACTION_STOP))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var currentCall: Call? = null
    @Volatile private var stopRequested = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRequested = true
                currentCall?.cancel()
                _status.value = _status.value.copy(isRecording = false, message = "Kayıt durduruluyor...")
            }
            ACTION_START -> {
                if (job?.isActive == true) return START_STICKY
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                val name = intent.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "Yayın" }
                val durMin = intent.getIntExtra(EXTRA_DURATION_MIN, 0)
                createChannel()
                startForeground(NOTIF_ID, buildNotif(name, 0L))
                if (url.isBlank()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                stopRequested = false
                job = scope.launch { recordStream(url, name, durMin) }
            }
        }
        return START_STICKY
    }

    private suspend fun recordStream(url: String, name: String, durationMin: Int) {
        val client = (application as? FreeIptvApp)?.syncEngine?.httpClient ?: okhttp3.OkHttpClient()
        val safeName = name.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(40)
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "${safeName}_$ts.ts"
        var mediaUri: Uri? = null
        var out: OutputStream? = null

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp2t")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/FreeIPTVPlayers")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                mediaUri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                out = mediaUri?.let { contentResolver.openOutputStream(it) }
                if (out == null) {
                    mediaUri?.let { contentResolver.delete(it, null, null) }
                    error("Kayıt dosyası açılamadı")
                }
            } else {
                val dir = File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), "FreeIPTVPlayers").apply { mkdirs() }
                out = FileOutputStream(File(dir, fileName))
            }

            _status.value = RecordingStatus(true, name, 0L, "Kaydediliyor...")
            val endAtMs = if (durationMin > 0) System.currentTimeMillis() + durationMin * 60_000L else Long.MAX_VALUE
            var total = 0L
            var retries = 0
            val buf = ByteArray(64 * 1024)

            val isHlsUrl = url.substringBefore("?").endsWith(".m3u8", ignoreCase = true)
            if (isHlsUrl) {
                total = recordHlsStream(client, url, name, out, endAtMs, buf)
            } else {
                while (!stopRequested && System.currentTimeMillis() < endAtMs && retries < 5) {
                    try {
                        val call = client.newCall(Request.Builder().url(url).build())
                        currentCall = call
                        call.execute().use { resp ->
                            if (!resp.isSuccessful) error("HTTP ${resp.code}")
                            val ct = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                            if (ct.contains("mpegurl")) {
                                total += recordHlsStream(client, resp.request.url.toString(), name, out, endAtMs, buf)
                                return@use
                            }
                            val input = resp.body?.byteStream() ?: error("Boş akış")
                            retries = 0
                            var lastUpdate = System.currentTimeMillis()
                            while (!stopRequested && System.currentTimeMillis() < endAtMs) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                total += n
                                val now = System.currentTimeMillis()
                                if (now - lastUpdate >= 1000L) {
                                    lastUpdate = now
                                    _status.value = RecordingStatus(true, name, total, "Kaydediliyor...")
                                    val nm = getSystemService(NotificationManager::class.java)
                                    nm.notify(NOTIF_ID, buildNotif(name, total))
                                }
                            }
                        }
                        if (isHlsUrl) break
                    } catch (_: Exception) {
                        if (stopRequested) break
                        retries++
                        delay(2000L)
                    }
                }
            }
            out.flush()
            out.close()
            out = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaUri != null) {
                val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                contentResolver.update(mediaUri, done, null, null)
            }
            _status.value = RecordingStatus(false, name, total, "Kaydedildi: Movies/FreeIPTVPlayers/$fileName")
        } catch (e: Exception) {
            runCatching { out?.close() }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaUri != null) {
                if (stopRequested) {
                    val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                    runCatching { contentResolver.update(mediaUri, done, null, null) }
                } else {
                    runCatching { contentResolver.delete(mediaUri, null, null) }
                }
            }
            _status.value = if (stopRequested) {
                RecordingStatus(false, name, 0L, "Kayıt durduruldu")
            } else {
                RecordingStatus(false, name, 0L, "Kayıt hatası: ${e.message}")
            }
        } finally {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private suspend fun recordHlsStream(
        client: OkHttpClient,
        playlistUrl: String,
        name: String,
        out: OutputStream,
        endAtMs: Long,
        buf: ByteArray
    ): Long {
        var activeUrl = playlistUrl
        var total = 0L
        var retries = 0
        var lastUpdate = System.currentTimeMillis()
        val seenSegments = LinkedHashSet<String>()

        while (!stopRequested && System.currentTimeMillis() < endAtMs && retries < 6) {
            try {
                val req = Request.Builder().url(activeUrl).build()
                val call = client.newCall(req)
                currentCall = call
                val (finalUrl, bodyText) = call.execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    resp.request.url to resp.body?.string().orEmpty()
                }
                retries = 0
                val lines = bodyText.lines().map { it.trim() }.filter { it.isNotEmpty() }

                // Master playlist: pick first variant stream
                if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
                    val variantLine = lines.firstOrNull { !it.startsWith("#") }
                    if (variantLine != null) {
                        val resolved = finalUrl.resolve(variantLine)?.toString()
                        if (resolved != null) {
                            activeUrl = resolved
                            continue
                        }
                    }
                }

                var targetSec = 3L
                val segments = mutableListOf<String>()
                for (line in lines) {
                    if (line.startsWith("#EXT-X-TARGETDURATION:")) {
                        targetSec = line.substringAfter(":").toDoubleOrNull()?.toLong()?.coerceIn(1L, 10L) ?: 3L
                    } else if (!line.startsWith("#")) {
                        val segUrl = finalUrl.resolve(line)?.toString() ?: continue
                        if (segUrl !in seenSegments) {
                            segments.add(segUrl)
                        }
                    }
                }

                var downloadedAny = false
                for (segUrl in segments) {
                    if (stopRequested || System.currentTimeMillis() >= endAtMs) break
                    val segCall = client.newCall(Request.Builder().url(segUrl).build())
                    currentCall = segCall
                    segCall.execute().use { segResp ->
                        if (segResp.isSuccessful) {
                            val input = segResp.body?.byteStream() ?: return@use
                            while (!stopRequested && System.currentTimeMillis() < endAtMs) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                total += n
                                val now = System.currentTimeMillis()
                                if (now - lastUpdate >= 1000L) {
                                    lastUpdate = now
                                    _status.value = RecordingStatus(true, name, total, "HLS kaydediliyor...")
                                    getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotif(name, total))
                                }
                            }
                            downloadedAny = true
                        }
                    }
                    seenSegments.add(segUrl)
                    while (seenSegments.size > 200) {
                        seenSegments.remove(seenSegments.first())
                    }
                }

                if (lines.any { it.startsWith("#EXT-X-ENDLIST") }) break
                delay(if (downloadedAny) (targetSec * 500L).coerceIn(1000L, 4000L) else 1500L)
            } catch (_: Exception) {
                if (stopRequested) break
                retries++
                delay(2000L)
            }
        }
        return total
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "FreeIPTV Kayıt", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotif(name: String, bytes: Long): Notification {
        val mb = bytes / (1024.0 * 1024.0)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("FreeIPTV Players · Kayıt")
            .setContentText("$name · ${String.format(Locale.US, "%.1f MB", mb)}")
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        stopRequested = true
        currentCall?.cancel()
        scope.cancel()
        super.onDestroy()
    }
}
