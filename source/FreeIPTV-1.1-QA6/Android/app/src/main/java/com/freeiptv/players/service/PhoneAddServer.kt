package com.freeiptv.players.service

import android.graphics.Bitmap
import android.graphics.Color
import com.freeiptv.players.data.PlaylistEntity
import com.freeiptv.players.data.SourceType
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.*
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.URLDecoder
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class PhoneAddServer(
    private val port: Int = 0,
    private val deviceId: String,
    private val onPlaylistReceived: (PlaylistEntity) -> Unit
) {
    @Volatile private var serverSocket: ServerSocket? = null
    private val clients = java.util.Collections.synchronizedSet(mutableSetOf<java.net.Socket>())
    private var job: Job? = null
    private val random = java.security.SecureRandom()
    private val pairingLock = Any()
    private var token = ""
    private var attempts = 0
    private var deadline = 0L
    private var used = false
    var deviceKey = ""
        private set
    var manualUrl: String? = null
        private set

    fun start(scope: CoroutineScope): String? {
        val ip = getLocalIpv4() ?: return null
        stop()
        synchronized(pairingLock) {
            token = java.util.UUID.randomUUID().toString().replace("-", "") + java.util.UUID.randomUUID().toString().replace("-", "")
            deviceKey = (1..12).map { random.nextInt(10) }.joinToString("")
            attempts = 0
            deadline = android.os.SystemClock.elapsedRealtime() + 300_000
            used = false
        }
        val ss = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName(ip), port), 8)
            }
        }.getOrElse { stop(); return null }
        serverSocket = ss
        job = scope.launch(Dispatchers.IO) {
            try {
                while (isActive && !ss.isClosed) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    val accepted = synchronized(clients) {
                        if (clients.size >= 8) false else clients.add(client)
                    }
                    if (!accepted) { runCatching { client.close() }; continue }
                    launch {
                        try { handleClient(client) }
                        catch (_: Exception) {}
                        finally { clients.remove(client); runCatching { client.close() } }
                    }
                }
            } finally { runCatching { ss.close() } }
        }
        val base = "http://$ip:${ss.localPort}"
        manualUrl = "$base/device"
        return "$base/pair/$token"
    }

    fun stop() {
        synchronized(pairingLock) { used = true; deadline = 0L }
        runCatching { serverSocket?.close() }
        serverSocket = null
        synchronized(clients) {
            clients.forEach { runCatching { it.close() } }
            clients.clear()
        }
        job?.cancel()
        job = null
    }

    private fun readLineBounded(reader: BufferedReader, max: Int): String? {
        val out = StringBuilder()
        while (out.length <= max) {
            val ch = reader.read()
            if (ch == -1) return if (out.isEmpty()) null else out.toString()
            if (ch == 10) return out.toString().trimEnd(13.toChar())
            out.append(ch.toChar())
        }
        throw java.io.IOException("Header too large")
    }

    private fun handleClient(socket: java.net.Socket) {
        socket.use { s ->
            s.soTimeout = 10000
            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
            val reqLine = readLineBounded(reader, 4096) ?: return
            val parts = reqLine.split(" ")
            if (parts.size != 3) return
            val method = parts[0]
            val path = parts[1]
            val manual = path == "/device"
            if (synchronized(pairingLock) { used || android.os.SystemClock.elapsedRealtime() > deadline || (!manual && path != "/pair/$token") }) {
                writeHtml(s, "Geçersiz veya süresi dolmuş bağlantı.", "404 Not Found"); return
            }
            var contentLength = 0
            var lengthSeen = false
            var headerBytes = reqLine.length
            while (true) {
                val h = readLineBounded(reader, 4096) ?: return
                headerBytes += h.length
                if (headerBytes > 16384) { writeHtml(s, "Request too large", "413 Payload Too Large"); return }
                if (h.startsWith("Transfer-Encoding:", true)) { writeHtml(s, "Unsupported encoding", "400 Bad Request"); return }
                if (h.isEmpty()) break
                if (h.startsWith("Content-Length:", ignoreCase = true)) {
                    if (lengthSeen) { writeHtml(s, "Invalid length", "400 Bad Request"); return }
                    lengthSeen = true
                    contentLength = h.substringAfter(":").trim().toIntOrNull() ?: -1
                }
            }

            if (method == "POST") {
                if (contentLength !in 1..16384) { writeHtml(s, "Geçersiz istek", "400 Bad Request"); return }
                val chars = CharArray(contentLength.coerceAtMost(16384))
                var read = 0
                while (read < chars.size) {
                    val n = reader.read(chars, read, chars.size - read)
                    if (n <= 0) break
                    read += n
                }
                if (read != chars.size) { writeHtml(s, "Incomplete form", "400 Bad Request"); return }
                val params = parseForm(String(chars, 0, read))
                if (manual) {
                    val permitted = synchronized(pairingLock) {
                        if (used || attempts >= 5 || android.os.SystemClock.elapsedRealtime() > deadline) false
                        else if (params["device"].orEmpty().trim().uppercase() == deviceId && params["key"].orEmpty().trim() == deviceKey) true
                        else { attempts++; false }
                    }
                    if (!permitted) { writeHtml(s, "Cihaz numarası veya anahtar yanlış. Beş denemede kilitlenir.", "403 Forbidden"); return }
                    writeHtml(s, FORM_HTML.replace("<form method='POST'>", "<form action='/pair/$token' method='POST'>"))
                    return
                }
                val type = when (params["type"]) {
                    "M3U" -> SourceType.M3U
                    "STALKER_MAC" -> SourceType.STALKER_MAC
                    else -> SourceType.XTREAM
                }
                val url = params["url"].orEmpty().trim()
                val parsed = url.toHttpUrlOrNull()
                val valid = parsed != null && params["consent"] == "yes" &&
                    params["type"] in listOf("M3U", "XTREAM", "STALKER_MAC") &&
                    url.length <= 4096 && params["name"].orEmpty().length <= 100 &&
                    params["user"].orEmpty().length <= 256 && params["pass"].orEmpty().length <= 256 &&
                    params["epg"].orEmpty().length <= 4096 &&
                    (type != SourceType.XTREAM || (!params["user"].isNullOrBlank() && !params["pass"].isNullOrBlank())) &&
                    (type != SourceType.STALKER_MAC || !params["mac"].isNullOrBlank())
                if (valid && synchronized(pairingLock) {
                    if (used || android.os.SystemClock.elapsedRealtime() > deadline) false else { used = true; true }
                }) {
                    onPlaylistReceived(
                        PlaylistEntity(
                            name = params["name"].orEmpty().ifBlank { "FreeIPTV Listesi" },
                            type = type,
                            url = url,
                            username = params["user"].orEmpty().trim(),
                            password = params["pass"].orEmpty().trim(),
                            macAddress = params["mac"].orEmpty().trim(),
                            xmltvUrl = params["epg"].orEmpty().trim(),
                            isActive = true
                        )
                    )
                    writeHtml(s, SUCCESS_HTML)
                    runCatching { serverSocket?.close() }
                } else {
                    writeHtml(s, "Geçersiz form veya süresi dolmuş bağlantı.", "400 Bad Request")
                }
            } else if (method == "GET") {
                writeHtml(s, if (manual) MANUAL_HTML else FORM_HTML)
            } else writeHtml(s, "Method not allowed", "405 Method Not Allowed")
        }
    }

    private fun parseForm(body: String): Map<String, String> =
        body.split("&").mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else runCatching {
                URLDecoder.decode(pair.substring(0, idx), "UTF-8") to URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
            }.getOrNull()
        }.toMap()

    private fun writeHtml(socket: java.net.Socket, html: String, status: String = "200 OK") {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val out = socket.getOutputStream()
        out.write("HTTP/1.1 $status\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nContent-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'\r\nContent-Type: text/html; charset=UTF-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(bytes)
        out.flush()
    }

    companion object {
        fun generateQrBitmap(content: String, size: Int = 384): Bitmap? = runCatching {
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
            for (x in 0 until size) {
                for (y in 0 until size) {
                    bmp.setPixel(x, y, if (matrix[x, y]) Color.parseColor("#0B0D14") else Color.WHITE)
                }
            }
            bmp
        }.getOrNull()

        fun getEmulatorOverrideUrl(): String? = runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("getprop", "debug.freeiptv.host_url"))
            proc.inputStream.bufferedReader().readText().trim().ifBlank { null }
        }.getOrNull()

        fun getLocalIpv4(): String? = runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
            val preferred = ifaces.sortedBy {
                when {
                    it.name.startsWith("wlan") -> 0
                    it.name.startsWith("eth") -> 1
                    else -> 2
                }
            }
            preferred.flatMap { it.inetAddresses.toList() }
                .firstOrNull { !it.isLoopbackAddress && it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()

        private val MANUAL_HTML = """
            <!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>body{font:16px system-ui;background:#0b0d14;color:white;max-width:440px;margin:auto;padding:20px}input,button{box-sizing:border-box;width:100%;padding:12px;margin:6px 0 14px}</style>
            <h2>FreeIPTV cihaz girişi</h2><p>Aynı güvenilir Wi-Fi ağında 5 dakika geçerli kodu kullanın.</p>
            <form method="POST"><label>MAC Number<input name="device" required></label><label>Device Key<input name="key" type="password" inputmode="numeric" required></label><button>Devam et</button></form>
        """.trimIndent()
        private val SUCCESS_HTML = """
            <!DOCTYPE html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>
            <title>FreeIPTV Players</title>
            <style>body{background:#0B0D14;color:#F0F4F9;font-family:sans-serif;padding:32px;text-align:center}
            .card{background:#1A1E2B;border:1px solid #5B9BFF;border-radius:16px;padding:24px;max-width:420px;margin:40px auto}
            a{display:inline-block;margin-top:16px;padding:10px 20px;border-radius:10px;background:linear-gradient(135deg,#4E8BFF,#8B74FF);color:#070B14;text-decoration:none;font-weight:bold}</style></head>
            <body><div class='card'><h2 style='color:#6EA8FF'>✓ Liste Gönderildi!</h2>
            <p>Bilgiler alındı. FreeIPTV ekranında aktarımı onaylayın.</p>
</div></body></html>
        """.trimIndent()

        private val FORM_HTML = """
            <!DOCTYPE html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>
            <title>FreeIPTV Players — Liste Gönder</title>
            <style>
            body{background:#0B0D14;color:#F0F4F9;font-family:-apple-system,sans-serif;padding:20px;max-width:460px;margin:auto}
            h2{background:linear-gradient(90deg,#6EA8FF,#A68CFF,#E08CEB);-webkit-background-clip:text;-webkit-text-fill-color:transparent;margin-bottom:6px}
            .tabs{display:flex;gap:8px;margin:14px 0}
            .tab{flex:1;padding:10px;border-radius:10px;border:1px solid #30384D;background:#1A1E2B;color:#A8B2C8;font-weight:600;cursor:pointer;text-align:center}
            .tab.active{background:linear-gradient(135deg,#4E8BFF,#8B74FF);color:#070B14;border-color:#7DAEFF}
            label{font-size:12px;color:#A8B2C8;display:block;margin-top:10px}
            input{width:100%;padding:12px;margin-top:4px;border-radius:10px;border:1px solid #30384D;background:#1A1E2B;color:#F0F4F9;box-sizing:border-box;font-size:14px}
            button.submit{width:100%;padding:14px;margin-top:18px;border-radius:12px;background:linear-gradient(135deg,#4E8BFF,#8B74FF,#C678DD);color:#070B14;font-weight:bold;font-size:15px;border:none;cursor:pointer}
            .hidden{display:none}
            </style></head>
            <body>
            <h2>FreeIPTV Players</h2>
            <p style='color:#A8B2C8;font-size:13px;margin-top:0'>Kullanıcı adı, şifre veya M3U linkinizi TV'ye gönderin</p>
            <div class='tabs'>
              <div id='t-xtream' class='tab active' onclick="setType('XTREAM')">Xtream Giriş</div>
              <div id='t-m3u' class='tab' onclick="setType('M3U')">M3U Link</div>
              <div id='t-mac' class='tab' onclick="setType('STALKER_MAC')">Stalker MAC</div>
            </div>
            <form method='POST'>
              <input type='hidden' id='typeInput' name='type' value='XTREAM'/>
              <label>Liste Adı</label>
              <input name='name' placeholder='Örn: Ev TV' value='FreeIPTV' required/>
              <label id='urlLabel'>Sunucu Adresi (URL)</label>
              <input name='url' placeholder='http://sunucu.com:8080' required/>
              <div id='xtreamFields'>
                <label>Kullanıcı Adı</label>
                <input name='user' placeholder='Kullanıcı adınız'/>
                <label>Şifre</label>
                <input name='pass' type='password' placeholder='Şifreniz'/>
              </div>
              <div id='macFields' class='hidden'>
                <label>MAC Adresi</label>
                <input name='mac' placeholder='00:1A:79:XX:XX:XX'/>
              </div>
              <label>Harici XMLTV EPG URL (İsteğe bağlı)</label>
              <input name='epg' placeholder='http://.../epg.xml'/>
              <label><input style='width:auto' type='checkbox' name='consent' value='yes' required/> Güvenilir Wi-Fi ağındayım. Yerel HTTP aktarımı şifrelenmemiştir.</label>
              <button class='submit' type='submit'>TV'ye Gönder ▶</button>
            </form>
            <script>
            function setType(t){
              document.getElementById('typeInput').value=t;
              ['xtream','m3u','mac'].forEach(k=>document.getElementById('t-'+k).classList.remove('active'));
              document.getElementById('t-'+(t==='XTREAM'?'xtream':t==='M3U'?'m3u':'mac')).classList.add('active');
              document.getElementById('xtreamFields').classList.toggle('hidden', t!=='XTREAM');
              document.getElementById('macFields').classList.toggle('hidden', t!=='STALKER_MAC');
              document.getElementById('urlLabel').textContent = t==='M3U' ? 'M3U Playlist URL' : 'Sunucu Adresi (URL)';
            }
            </script></body></html>
        """.trimIndent()
    }
}
