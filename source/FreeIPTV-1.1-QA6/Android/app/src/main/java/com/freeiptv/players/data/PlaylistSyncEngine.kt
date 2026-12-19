package com.freeiptv.players.data

import android.net.Uri
import android.util.LruCache
import android.util.JsonReader
import android.util.JsonToken
import android.util.Xml
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

internal fun artworkUrl(raw:String,base:String?=null):String {
    val value=raw.trim()
    if(value.isEmpty() || value.lowercase(Locale.ROOT) in listOf("null","undefined","none") || value.startsWith("#") || value.startsWith("?"))return ""
    return (value.toHttpUrlOrNull() ?: base?.toHttpUrlOrNull()?.resolve(value))?.toString().orEmpty()
}
private class CatalogFailure(message: String) : java.io.IOException(message)

fun playlistFailureReason(cause: Throwable?): String = when (cause) {
    is CatalogFailure -> cause.message.orEmpty()
    is java.net.UnknownHostException -> "TV sunucu adresini bulamadı."
    is java.net.SocketTimeoutException -> "Sunucu zamanında yanıt vermedi."
    is javax.net.ssl.SSLException -> "Güvenli bağlantı kurulamadı."
    is java.io.IOException -> "TV sunucuya bağlanamadı."
    is org.json.JSONException -> "Sunucu beklenen liste biçiminde yanıt vermedi."
    else -> "Liste işlenemedi."
}

class PlaylistSyncEngine(private val db: AppDatabase) {
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addInterceptor { chain ->
            val req = chain.request().newBuilder()
                .header("User-Agent", "FreeIPTVPlayers/2.0 (Android TV)")
                .build()
            chain.proceed(req)
        }
        .build()

    // Bounded EPG cache keyed by epgId or streamId
    private val epgCache = LruCache<String, List<EpgProgram>>(500)

    fun getCachedEpg(key: String): List<EpgProgram> = epgCache.get(key) ?: emptyList()

    fun getCurrentEpg(key: String): EpgProgram? {
        if (key.isBlank()) return null
        val now = System.currentTimeMillis()
        return getCachedEpg(key).firstOrNull { now in it.startMs..it.endMs }
    }

    private fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        return if (t.startsWith("http://", true) || t.startsWith("https://", true)) t else "http://$t"
    }

    suspend fun syncPlaylist(playlist: PlaylistEntity): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val favs = db.channelDao().getFavoriteUrls(playlist.id).toHashSet()
            val failedKinds = mutableSetOf<MediaKind>()
            var account: JSONObject? = null
            val items = when (playlist.type) {
                SourceType.M3U -> fetchM3u(playlist, favs)
                SourceType.XTREAM -> fetchXtream(playlist, favs, failedKinds) { account = it }
                SourceType.STALKER_MAC -> fetchStalker(playlist, favs)
            }
            var expMs = playlist.expiryDateMs
            var maxConn = playlist.maxConnections
            account?.let { ui ->
                val expSec = ui.optString("exp_date").toLongOrNull() ?: 0L
                if (expSec > 0L) expMs = expSec * 1000L
                maxConn = ui.optString("max_connections").toIntOrNull() ?: maxConn
            }
            if (items.isEmpty()) throw CatalogFailure("Sunucu kullanılabilir içerik döndürmedi.")
            // Atomic transaction: never wipes DB if network failed!
            db.withTransaction {
                val latest=db.playlistDao().getById(playlist.id)
                // A download started before a cloud restore must not replace a
                // newly restored subscription using the recycled numeric ID.
                if(latest==null || latest.copy(isActive=playlist.isActive)!=playlist)throw CatalogFailure("Liste değişti; yeniden yenile.")
                val identities = db.channelDao().refreshIdentities(playlist.id)
                val currentFavorites = identities.filter { it.isFavorite }.map { it.streamUrl }.toHashSet()
                val ids = identities.groupBy { it.kind to it.streamUrl }.mapValues { (_,v) -> ArrayDeque(v.map { it.id }) }
                // Preserve playback-history links and star changes made during the download.
                val refreshed = items.map { item ->
                    item.copy(id = ids[item.kind to item.streamUrl]?.removeFirstOrNull() ?: 0L,
                        isFavorite = item.streamUrl in currentFavorites)
                }
                if (failedKinds.isEmpty()) db.channelDao().deleteByPlaylist(playlist.id)
                else (MediaKind.values().toSet() - failedKinds).forEach { db.channelDao().deleteByKind(playlist.id, it) }
                for (start in refreshed.indices step 500) {
                    db.channelDao().insertAll(refreshed.subList(start, minOf(start + 500, refreshed.size)))
                }
                db.playlistDao().updateSyncMeta(playlist.id, if(playlist.lastSyncMs==0L && failedKinds.isNotEmpty())0L else System.currentTimeMillis(), expMs, maxConn)
            }
            if (playlist.xmltvUrl.isNotBlank()) {
                runCatching { fetchExternalXmltv(playlist.xmltvUrl) }
            }
            items.size
        }
    }

    private fun fetchM3u(playlist: PlaylistEntity, favs: Set<String>): List<ChannelEntity> {
        val req = Request.Builder().url(normalizeUrl(playlist.url)).build()
        val results = ArrayList<ChannelEntity>(1024)
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw CatalogFailure("Liste isteği başarısız (HTTP ${resp.code}).")
            val body = resp.body ?: error("Boş yanıt")
            BufferedReader(InputStreamReader(body.byteStream())).use { reader ->
                var curName = ""
                var curGroup = "Genel"
                var curLogo = ""
                var curEpgId = ""
                var curArchive = false
                var curArchiveDays = 0
                var lineNum = 0

                while (true) {
                    val raw = reader.readLine() ?: break
                    val line = raw.trim()
                    if (line.isEmpty()) continue
                    if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                        val commaIdx = findOutsideQuotesComma(line)
                        val meta = if (commaIdx >= 0) line.substring(0, commaIdx) else line
                        curName = if (commaIdx >= 0) line.substring(commaIdx + 1).trim() else "Kanal"
                        curGroup = extractAttr(meta, "group-title").ifBlank { "Genel" }
                        curLogo = artworkUrl(extractAttr(meta, "tvg-logo"),resp.request.url.toString())
                        curEpgId = extractAttr(meta, "tvg-id").ifBlank { extractAttr(meta, "tvg-name") }
                        val days = extractAttr(meta, "catchup-days").toIntOrNull()
                            ?: extractAttr(meta, "tvg-rec").toIntOrNull() ?: 0
                        curArchiveDays = days
                        curArchive = days > 0 || extractAttr(meta, "catchup").isNotBlank()
                    } else if (line.startsWith("#EXTGRP:", ignoreCase = true)) {
                        curGroup = line.substringAfter(":").trim().ifBlank { curGroup }
                    } else if (!line.startsWith("#") && (line.startsWith("http://") || line.startsWith("https://") || line.startsWith("rtmp://") || line.startsWith("rtsp://"))) {
                        lineNum++
                        val kind = inferKind(line, curGroup)
                        val name = curName.ifBlank { "Kanal $lineNum" }
                        results.add(
                            ChannelEntity(
                                playlistId = playlist.id,
                                kind = kind,
                                streamId = "m3u_$lineNum",
                                name = name,
                                searchName = foldSearch(name),
                                groupName = curGroup,
                                streamUrl = line,
                                logoUrl = curLogo,
                                epgId = curEpgId,
                                isFavorite = line in favs,
                                hasArchive = curArchive,
                                archiveDays = curArchiveDays
                            )
                        )
                        curName = ""
                        curLogo = ""
                        curEpgId = ""
                        curArchive = false
                        curArchiveDays = 0
                    }
                }
            }
        }
        return results
    }

    private suspend fun fetchXtream(playlist: PlaylistEntity, favs: Set<String>, failedKinds: MutableSet<MediaKind>, onAccount: (JSONObject) -> Unit): List<ChannelEntity> = withContext(Dispatchers.IO) {
        val base = normalizeUrl(playlist.url).trimEnd('/')
        val u = URLEncoder.encode(playlist.username.trim(), "UTF-8")
        val p = URLEncoder.encode(playlist.password.trim(), "UTF-8")
        fun api(action: String) = "$base/player_api.php?username=$u&password=$p&action=$action"

        // Validate account before replacing the existing local catalog.
        val authReq = Request.Builder().url("$base/player_api.php?username=$u&password=$p").build()
        httpClient.newCall(authReq).execute().use { response ->
            // Catalogue requests authenticate independently with the same credentials.
            if (response.code in 502..504) return@use
            if (!response.isSuccessful) throw CatalogFailure("Abonelik doğrulanamadı (HTTP ${response.code})")
            val info = JSONObject(response.body?.string().orEmpty()).optJSONObject("user_info")
                ?: throw CatalogFailure("Sunucudan hesap bilgisi alınamadı.")
            if (info.optString("auth") != "1" || info.optString("status").equals("Expired", true)
                || info.optString("status").equals("Disabled", true)) throw CatalogFailure("Sunucu aboneliği onaylamadı.")
            onAccount(info)
        }

        // Fetch category maps in parallel
        val liveCatsDef = async { fetchXtreamCategoryMap(api("get_live_categories")) }
        val vodCatsDef = async { fetchXtreamCategoryMap(api("get_vod_categories")) }
        val serCatsDef = async { fetchXtreamCategoryMap(api("get_series_categories")) }
        val liveCats = liveCatsDef.await()
        val vodCats = vodCatsDef.await()
        val serCats = serCatsDef.await()

        val all = ArrayList<ChannelEntity>(2048)

        var firstError: CatalogFailure? = null
        fun catalog(action: String, kind: MediaKind, label: String, consume: (JSONObject) -> Unit) {
            val start = all.size
            try {
                readCatalog(api(action), consume)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                all.subList(start, all.size).clear()
                failedKinds.add(kind)
                if (firstError == null) firstError = CatalogFailure("$label · ${playlistFailureReason(e)}")
            }
        }

        // Live streams
        catalog("get_live_streams", MediaKind.LIVE, "Canlı TV") { o ->
            val sid = o.optString("stream_id")
            val name = o.optString("name")
            if (name.isBlank() || sid.isBlank() || (name.trim().startsWith("###") && name.trim().endsWith("###"))) return@catalog
            val group = liveCats[o.optString("category_id")] ?: "Canlı TV"
            val url = "$base/live/$u/$p/$sid.ts"
            val archive = o.optInt("tv_archive", 0) == 1
            all.add(
                ChannelEntity(
                    playlistId = playlist.id,
                    kind = MediaKind.LIVE,
                    streamId = sid,
                    name = name,
                    searchName = foldSearch(name),
                    groupName = group,
                    streamUrl = url,
                    logoUrl = artworkUrl(o.optString("stream_icon"),"$base/"),
                    epgId = o.optString("epg_channel_id"),
                    isFavorite = url in favs,
                    hasArchive = archive,
                    archiveDays = o.optInt("tv_archive_duration", 0)
                )
            )
        }

        // VOD movies
        catalog("get_vod_streams", MediaKind.MOVIE, "Filmler") { o ->
            val sid = o.optString("stream_id")
            val name = o.optString("name")
            if (name.isBlank()) return@catalog
            val ext = o.optString("container_extension").trimStart('.').ifBlank { "mp4" }
            val group = vodCats[o.optString("category_id")] ?: "Filmler"
            val url = "$base/movie/$u/$p/$sid.$ext"
            all.add(
                ChannelEntity(
                    playlistId = playlist.id,
                    kind = MediaKind.MOVIE,
                    streamId = sid,
                    name = name,
                    searchName = foldSearch(name),
                    groupName = group,
                    streamUrl = url,
                    logoUrl = artworkUrl(o.optString("stream_icon"),"$base/"),
                    isFavorite = url in favs,
                    rating = o.optString("rating"),
                    catalogTimeMs = catalogTime(o.optString("added"))
                )
            )
        }

        // Series
        catalog("get_series", MediaKind.SERIES, "Diziler") { o ->
            val sid = o.optString("series_id")
            val name = o.optString("name")
            if (name.isBlank()) return@catalog
            val group = serCats[o.optString("category_id")] ?: "Diziler"
            val url = "$base/series/$u/$p/$sid"
            all.add(
                ChannelEntity(
                    playlistId = playlist.id,
                    kind = MediaKind.SERIES,
                    streamId = sid,
                    name = name,
                    searchName = foldSearch(name),
                    groupName = group,
                    streamUrl = url,
                    logoUrl = artworkUrl(o.optString("cover"),"$base/"),
                    isFavorite = url in favs,
                    rating = o.optString("rating"),
                    year = o.optString("releaseDate"),
                    catalogTimeMs = catalogTime(o.optString("added")).takeIf { it > 0L } ?: catalogTime(o.optString("last_modified"))
                )
            )
        }
        if (all.isEmpty()) firstError?.let { throw it }
        all
    }

    private fun catalogTime(raw: String): Long {
        val n = raw.trim().toLongOrNull() ?: return 0L
        val ms = if (n in 1..9_999_999_999L) n * 1000L else n
        return ms.takeIf { it >= 946684800000L && it <= System.currentTimeMillis() + 86400000L } ?: 0L
    }

    private fun fetchStalker(playlist: PlaylistEntity, favs: Set<String>): List<ChannelEntity> {
        val base = normalizeUrl(playlist.url).trimEnd('/')
        val mac = playlist.macAddress.trim().uppercase(Locale.US)
        val cookie = "mac=${URLEncoder.encode(mac, "UTF-8")}; stb_lang=en; timezone=UTC"
        val portalEndpoint = if (base.endsWith(".php")) base else "$base/portal.php"

        // 1. Handshake to obtain Bearer token
        val hsReq = Request.Builder()
            .url("$portalEndpoint?type=stb&action=handshake&token=&JsHttpRequest=1-xml")
            .header("Cookie", cookie)
            .build()
        val token = httpClient.newCall(hsReq).execute().use { resp ->
            val txt = resp.body?.string().orEmpty()
            JSONObject(txt).optJSONObject("js")?.optString("token").orEmpty()
        }
        if (token.isBlank()) error("Stalker Portal MAC yetkilendirmesi başarısız ($mac)")

        // 2. Fetch all ITV channels
        val chReq = Request.Builder()
            .url("$portalEndpoint?type=itv&action=get_all_channels&JsHttpRequest=1-xml")
            .header("Cookie", cookie)
            .header("Authorization", "Bearer $token")
            .build()
        val results = ArrayList<ChannelEntity>(512)
        httpClient.newCall(chReq).execute().use { resp ->
            val txt = resp.body?.string().orEmpty()
            val dataArr = JSONObject(txt).optJSONObject("js")?.optJSONArray("data") ?: return results
            for (i in 0 until dataArr.length()) {
                val o = dataArr.optJSONObject(i) ?: continue
                val name = o.optString("name")
                if (name.isBlank()) continue
                val cmd = o.optString("cmd").replace("ffmpeg ", "").replace("ffrt ", "").trim()
                val streamUrl = if (cmd.startsWith("http")) cmd else "$base/$cmd"
                results.add(
                    ChannelEntity(
                        playlistId = playlist.id,
                        kind = MediaKind.LIVE,
                        streamId = o.optString("id"),
                        name = name,
                        searchName = foldSearch(name),
                        groupName = "Stalker TV",
                        streamUrl = streamUrl,
                        logoUrl = artworkUrl(o.optString("logo"),portalEndpoint),
                        isFavorite = streamUrl in favs,
                        hasArchive = o.optInt("enable_tv_archive", 0) == 1
                    )
                )
            }
        }
        return results
    }

    fun fetchExternalXmltv(xmltvUrl: String) {
        val req = Request.Builder().url(xmltvUrl.trim()).build()
        val fmt = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val grouped = HashMap<String, MutableList<EpgProgram>>()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return
            val stream = resp.body?.byteStream() ?: return
            val parser = Xml.newPullParser()
            parser.setInput(stream, null)
            var event = parser.eventType
            var chId = ""
            var startMs = 0L
            var endMs = 0L
            var title = ""
            var desc = ""
            var inProg = false
            var count = 0

            while (event != XmlPullParser.END_DOCUMENT && count < 15000) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "programme" -> {
                            inProg = true
                            chId = parser.getAttributeValue(null, "channel").orEmpty()
                            startMs = runCatching { fmt.parse(parser.getAttributeValue(null, "start").orEmpty())?.time ?: 0L }.getOrDefault(0L)
                            endMs = runCatching { fmt.parse(parser.getAttributeValue(null, "stop").orEmpty())?.time ?: 0L }.getOrDefault(0L)
                            title = ""
                            desc = ""
                        }
                        "title" -> if (inProg) title = parser.nextText().orEmpty()
                        "desc" -> if (inProg) desc = parser.nextText().orEmpty()
                    }
                    XmlPullParser.END_TAG -> if (parser.name == "programme" && inProg) {
                        if (chId.isNotBlank() && title.isNotBlank()) {
                            grouped.getOrPut(chId) { ArrayList() }.add(
                                EpgProgram(chId, title, desc, startMs, endMs)
                            )
                            count++
                        }
                        inProg = false
                    }
                }
                event = parser.next()
            }
        }
        grouped.forEach { (k, v) -> epgCache.put(k, v) }
    }

    suspend fun fetchXtreamSeriesEpisodes(playlist: PlaylistEntity, seriesId: String): List<EpisodeItem> = withContext(Dispatchers.IO) {
        if (playlist.type != SourceType.XTREAM || seriesId.isBlank()) return@withContext emptyList()
        runCatching {
            val base = normalizeUrl(playlist.url).trimEnd('/')
            val u = URLEncoder.encode(playlist.username.trim(), "UTF-8")
            val p = URLEncoder.encode(playlist.password.trim(), "UTF-8")
            val req = Request.Builder().url("$base/player_api.php?username=$u&password=$p&action=get_series_info&series_id=$seriesId").build()
            val out = mutableListOf<EpisodeItem>()
            httpClient.newCall(req).execute().use { resp ->
                val root = JSONObject(resp.body?.string().orEmpty())
                fun parseEpObj(o: JSONObject, defaultSeason: Int, fallbackEpNum: Int) {
                    val eid = o.optString("id").ifBlank { o.optString("stream_id") }
                    val direct = o.optString("direct_source")
                    if (eid.isBlank() && !direct.startsWith("http")) return
                    val ext = o.optString("container_extension")
                        .ifBlank { o.optJSONObject("info")?.optString("container_extension").orEmpty() }
                        .trimStart('.')
                        .ifBlank { "mp4" }
                    val sNum = o.optInt("season", defaultSeason).let { if (it > 0) it else defaultSeason }
                    val epNum = o.optInt("episode_num", fallbackEpNum)
                    val title = o.optString("title").ifBlank { "S${sNum} B${epNum}" }
                    val dur = o.optJSONObject("info")?.optString("duration").orEmpty()
                    val epUrl = if (direct.startsWith("http")) direct else "$base/series/$u/$p/$eid.$ext"
                    out.add(EpisodeItem(sNum, epNum, title, epUrl, dur))
                }
                fun parseEpArray(arr: JSONArray, defaultSeason: Int) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        parseEpObj(o, defaultSeason, i + 1)
                    }
                }
                val epsObj = root.optJSONObject("episodes")
                if (epsObj != null) {
                    val keys = epsObj.keys()
                    while (keys.hasNext()) {
                        val seasonKey = keys.next()
                        val seasonNum = seasonKey.toIntOrNull() ?: 1
                        val arr = epsObj.optJSONArray(seasonKey)
                        if (arr != null) {
                            parseEpArray(arr, seasonNum)
                        } else {
                            val subObj = epsObj.optJSONObject(seasonKey)
                            if (subObj != null) {
                                var idx = 1
                                val subKeys = subObj.keys()
                                while (subKeys.hasNext()) {
                                    val k = subKeys.next()
                                    val epJson = subObj.optJSONObject(k)
                                    if (epJson != null) parseEpObj(epJson, seasonNum, k.toIntOrNull() ?: idx)
                                    idx++
                                }
                            }
                        }
                    }
                } else {
                    val epsArr = root.optJSONArray("episodes")
                    if (epsArr != null) {
                        for (sIdx in 0 until epsArr.length()) {
                            val sub = epsArr.optJSONArray(sIdx)
                            if (sub != null) {
                                parseEpArray(sub, sIdx + 1)
                            } else {
                                val single = epsArr.optJSONObject(sIdx)
                                if (single != null) parseEpArray(JSONArray().put(single), single.optInt("season", 1))
                            }
                        }
                    }
                }
            }
            out.sortedWith(compareBy<EpisodeItem> { it.season }.thenBy { it.episodeNum })
        }.getOrDefault(emptyList())
    }

    suspend fun fetchXtreamPlot(playlist: PlaylistEntity, kind: MediaKind, streamId: String): String = withContext(Dispatchers.IO) {
        if (playlist.type != SourceType.XTREAM || streamId.isBlank()) return@withContext ""
        runCatching {
            val base = normalizeUrl(playlist.url).trimEnd('/')
            val u = URLEncoder.encode(playlist.username.trim(), "UTF-8")
            val p = URLEncoder.encode(playlist.password.trim(), "UTF-8")
            val action = if (kind == MediaKind.SERIES) "get_series_info&series_id=$streamId" else "get_vod_info&vod_id=$streamId"
            val req = Request.Builder().url("$base/player_api.php?username=$u&password=$p&action=$action").build()
            httpClient.newCall(req).execute().use { resp ->
                val info = JSONObject(resp.body?.string().orEmpty()).optJSONObject("info") ?: return@use ""
                fun field(k:String)=info.optString(k).trim().takeUnless{it=="null" || it=="0"}.orEmpty()
                val duration=field("duration").ifBlank { field("duration_secs").toIntOrNull()?.let { "${it/60} min" }.orEmpty() }
                val cast=field("cast").ifBlank { field("actors") }.split(',').take(4).joinToString(", ")
                listOf(duration,cast,field("plot").ifBlank { field("description") }).filter { it.isNotBlank() }.joinToString(" · ")
            }
        }.getOrDefault("")
    }

    suspend fun fetchXtreamShortEpg(playlist: PlaylistEntity, streamId: String): List<Triple<String, String, String>> = withContext(Dispatchers.IO) {
        if (playlist.type != SourceType.XTREAM || streamId.isBlank()) return@withContext emptyList()
        runCatching {
            val base = normalizeUrl(playlist.url).trimEnd('/')
            val u = URLEncoder.encode(playlist.username.trim(), "UTF-8")
            val p = URLEncoder.encode(playlist.password.trim(), "UTF-8")
            val req = Request.Builder().url("$base/player_api.php?username=$u&password=$p&action=get_short_epg&stream_id=$streamId&limit=12").build()
            val out = mutableListOf<Triple<String, String, String>>()
            fun dec(raw: String): String = runCatching {
                String(android.util.Base64.decode(raw, android.util.Base64.DEFAULT), Charsets.UTF_8)
            }.getOrDefault(raw)
            httpClient.newCall(req).execute().use { resp ->
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("epg_listings") ?: return@use
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = dec(o.optString("title")).trim()
                    val desc = dec(o.optString("description")).trim()
                    val time = "${o.optString("start").takeLast(8).take(5)} – ${o.optString("end").takeLast(8).take(5)}"
                    if (title.isNotBlank()) out.add(Triple(time, title, desc))
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun readCatalog(url: String, consume: (JSONObject) -> Unit) {
        val request = Request.Builder().url(url).build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw CatalogFailure("Katalog isteği başarısız (HTTP ${response.code})")
            val body = response.body ?: throw CatalogFailure("Sunucu boş yanıt verdi.")
            JsonReader(body.charStream().buffered()).use { reader ->
                if (reader.peek() != JsonToken.BEGIN_ARRAY) throw CatalogFailure("Geçersiz katalog yanıtı.")
                reader.beginArray()
                while (reader.hasNext()) {
                    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                        reader.skipValue()
                        continue
                    }
                    val item = JSONObject()
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val key = reader.nextName()
                        when (reader.peek()) {
                            JsonToken.NUMBER, JsonToken.STRING -> item.put(key, reader.nextString())
                            JsonToken.BOOLEAN -> item.put(key, reader.nextBoolean())
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                    consume(item)
                }
                reader.endArray()
                if (reader.peek() != JsonToken.END_DOCUMENT) throw CatalogFailure("Geçersiz katalog yanıtı.")
            }
        }
    }

    private fun fetchXtreamCategoryMap(url: String): Map<String, String> {
        val arr = try { fetchJsonArray(url) } catch (_: java.io.IOException) { null } catch (_: org.json.JSONException) { null } ?: return emptyMap()
        val map = HashMap<String, String>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            map[o.optString("category_id")] = o.optString("category_name")
        }
        return map
    }

    private fun fetchJsonArray(url: String): JSONArray? {
        val req = Request.Builder().url(url).build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw CatalogFailure("Katalog isteği başarısız (HTTP ${resp.code})")
            val txt = resp.body?.string()?.trim().orEmpty()
            if (txt.startsWith("[")) JSONArray(txt) else throw CatalogFailure("Geçersiz katalog yanıtı.")
        }
    }

    private fun findOutsideQuotesComma(s: String): Int {
        var inQuotes = false
        for (i in s.indices) {
            when (s[i]) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) return i
            }
        }
        return -1
    }

    private fun extractAttr(meta: String, attr: String): String {
        val idx = meta.indexOf("$attr=", ignoreCase = true)
        if (idx < 0) return ""
        val after = meta.substring(idx + attr.length + 1).trimStart()
        return if (after.startsWith("\"")) {
            after.substring(1).substringBefore("\"")
        } else {
            after.substringBefore(" ").substringBefore(",")
        }
    }

    private fun inferKind(url: String, group: String): MediaKind {
        val u = url.lowercase(Locale.US)
        val g = group.lowercase(Locale.US)
        return when {
            u.contains("/series/") || g.contains("dizi") || g.contains("series") -> MediaKind.SERIES
            u.contains("/movie/") || u.endsWith(".mp4") || u.endsWith(".mkv") || g.contains("film") || g.contains("vod") || g.contains("movie") -> MediaKind.MOVIE
            else -> MediaKind.LIVE
        }
    }
}
