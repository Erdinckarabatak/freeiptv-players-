package com.freeiptv.players.data

import android.content.Context
import android.database.Cursor
import android.net.Uri
import androidx.room.withTransaction
import com.freeiptv.players.FreeIptvApp
import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object PersonalBackup {
    private val encryptedMagic = "FreeIPTV-Android-1\n".toByteArray()
    private val plainMagic = "FreeIPTV-Android-2\n".toByteArray()

    private fun isEncrypted(input: DataInputStream): Boolean {
        val header = ByteArray(encryptedMagic.size).also(input::readFully)
        return when {
            header.contentEquals(encryptedMagic) -> true
            header.contentEquals(plainMagic) -> false
            else -> throw IllegalArgumentException("Geçersiz yedek dosyası")
        }
    }

    fun requiresPassword(app: FreeIptvApp, uri: Uri): Boolean =
        DataInputStream(requireNotNull(app.contentResolver.openInputStream(uri))).use(::isEncrypted)
    private val tables = listOf("playlists", "channels", "watch_history")
    private val stringSets = setOf("saved_profiles", "locked_groups", "hidden_groups")
    private val stringPrefs = setOf("bg_mode","aspect_mode","sub_size","sub_color","sort_mode",
        "app_lang","active_profile","pin_hash","profile_pins","profile_owners","sync_profiles","decoder","live_format","buffer","poster_style","refresh_hours","favorite_folders","favorite_orders")
    private val booleanPrefs = setOf("afr_enabled","sw_decoder","auto_refresh","sub_bg","is_kids_profile","history_on","expire_history","quiet_preview","auto_next")

    internal fun portablePreference(key:String)=key in stringSets || key in stringPrefs || key in booleanPrefs ||
        key=="vod_speed" || key.startsWith("viewing_list:")

    internal data class CloudInfo(val count:Int,val compact:Boolean)
    internal fun cloudInfo(data:ByteArray):CloudInfo {
        require(data.size<=8*1024*1024 && data.copyOfRange(0,plainMagic.size).contentEquals(plainMagic))
        return GZIPInputStream(data.inputStream(plainMagic.size,data.size-plainMagic.size)).bufferedReader().use{input->
            val header=JSONObject(requireNotNull(input.readLine()))
            val columns=JSONArray(requireNotNull(input.readLine()))
            require((0 until columns.length()).map{columns.getString(it)}.containsAll(listOf("id","name","type","url")))
            var count=0
            while(requireNotNull(input.readLine())!="END") count++
            CloudInfo(count,header.optBoolean("sync_omit_artwork",false) || header.optBoolean("sync_rebuild_catalog",false))
        }
    }

    private fun cipher(password: String, salt: ByteArray): AesGcmHkdfStreaming {
        val spec = PBEKeySpec(password.toCharArray(), salt, 210000, 256)
        val key = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded }
            finally { spec.clearPassword() }
        return try { AesGcmHkdfStreaming(key, "HmacSha256", 32, 65536, 0) } finally { key.fill(0) }
    }

    private fun prefs(app: Context) = app.getSharedPreferences("freeiptv_prefs", Context.MODE_PRIVATE)

    suspend fun write(app: FreeIptvApp, uri: Uri, password: String) {
        writeTo(app,requireNotNull(app.contentResolver.openOutputStream(uri,"wt")),password)
    }
    suspend fun snapshot(app:FreeIptvApp,omitArtwork:Boolean=false,inheritedOmission:Boolean=false,rebuildCatalog:Boolean=false):ByteArray {
        val output=java.io.ByteArrayOutputStream()
        writeTo(app,output,"",omitArtwork,inheritedOmission,rebuildCatalog)
        return output.toByteArray()
    }
    private suspend fun writeTo(app:FreeIptvApp,stream:java.io.OutputStream,password:String,omitArtwork:Boolean=false,inheritedOmission:Boolean=false,rebuildCatalog:Boolean=false) {
        val saved = JSONObject()
        for ((key,value) in prefs(app).all.toSortedMap()) {
            when (key) {
                in stringSets -> saved.put(key, JSONArray((value as Set<*>).filterIsInstance<String>().sorted()))
                in stringPrefs, in booleanPrefs, "vod_speed" -> saved.put(key,value)
            }
        }
        val profiles=app.prefs.portableProfiles()
        if(profiles.length()>0)saved.put("sync_profiles",profiles.toString())
        if(omitArtwork || inheritedOmission)saved.put("sync_omit_artwork",true)
        if(rebuildCatalog)saved.put("sync_rebuild_catalog",true)
        stream.use { raw ->
            val payload = if (password.isEmpty()) {
                raw.write(plainMagic)
                raw
            } else {
                val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                raw.write(encryptedMagic)
                raw.write(salt)
                cipher(password, salt).newEncryptingStream(raw, encryptedMagic)
            }
            GZIPOutputStream(payload).bufferedWriter().use { writer ->
                writer.appendLine(saved.toString())
                app.db.withTransaction {
                    val db = app.db.openHelper.writableDatabase
                    if(rebuildCatalog){
                        // Preserve per-profile Apple favorites even if they are not
                        // the active Android viewer's isFavorite flag.
                        db.execSQL("CREATE TEMP TABLE sync_star_refs(listId INTEGER,kind TEXT,stream TEXT)")
                        db.execSQL("CREATE INDEX temp.sync_star_key ON sync_star_refs(listId,kind,stream)")
                        db.execSQL("CREATE TEMP TABLE sync_legacy_star_lists(listId INTEGER PRIMARY KEY)")
                        profiles.keys().forEach { name ->
                            val profile=profiles.optJSONObject(name) ?: return@forEach
                            val refs=profile.optJSONArray("starRefs")
                            val stars=profile.optJSONArray("stars")
                            if(refs!=null){
                                for(i in 0 until refs.length()){
                                    val r=refs.optJSONArray(i) ?: continue
                                    val list=r.optLong(0);val kind=r.optString(1);val url=r.optString(2)
                                    if(list>0 && kind in setOf("LIVE","MOVIE","SERIES") && url.isNotBlank())
                                        db.execSQL("INSERT INTO sync_star_refs VALUES (?,?,?)",arrayOf(list,kind,url))
                                }
                            }else if(stars!=null){
                                // Legacy Apple snapshots have only hashed IDs. Keeping
                                // the exact list is safer than losing inactive stars.
                                for(i in 0 until stars.length()){
                                    val list=stars.optString(i).substringBefore('|').toLongOrNull() ?: continue
                                    if(list>0)db.execSQL("INSERT OR IGNORE INTO sync_legacy_star_lists VALUES (?)",arrayOf(list))
                                }
                            }
                        }
                    }
                    for (table in tables) {
                        // Preserve full file-only and recovered lists, all live rows,
                        // favorites and every referenced movie/series (including episode parents).
                        val sql=if(rebuildCatalog && table=="channels") """
                           SELECT c.* FROM channels c LEFT JOIN playlists p ON p.id=c.playlistId
                           WHERE p.id IS NULL OR TRIM(p.url)='' OR c.kind='LIVE' OR c.isFavorite=1
                           OR c.id IN (SELECT channelId FROM watch_history)
                           OR c.streamUrl IN (SELECT streamUrl FROM watch_history)
                           OR EXISTS (SELECT 1 FROM temp.sync_star_refs f WHERE f.listId=c.playlistId AND f.kind=c.kind AND f.stream=c.streamUrl)
                           OR c.playlistId IN (SELECT listId FROM temp.sync_legacy_star_lists)
                        """.trimIndent() else "SELECT * FROM $table"
                        db.query(sql).use { c ->
                            val artColumn=if(omitArtwork && table=="channels")c.getColumnIndex("logoUrl") else -1
                            val syncColumn=if(rebuildCatalog && table=="playlists")c.getColumnIndex("lastSyncMs") else -1
                            val urlColumn=if(syncColumn>=0)c.getColumnIndex("url") else -1
                            writer.appendLine(JSONArray(c.columnNames.toList()).toString())
                            while(c.moveToNext()) {
                                val row = JSONArray()
                                for(i in 0 until c.columnCount) when(c.getType(i)) {
                                    Cursor.FIELD_TYPE_INTEGER -> row.put(if(i==syncColumn && c.getString(urlColumn).isNotBlank())0L else c.getLong(i))
                                    Cursor.FIELD_TYPE_STRING -> row.put(if(i==artColumn) "" else c.getString(i))
                                    else -> error("Beklenmeyen alan")
                                }
                                writer.appendLine(row.toString())
                            }
                        }
                        writer.appendLine("END")
                    }
                    if(rebuildCatalog){
                        db.execSQL("DROP TABLE temp.sync_star_refs")
                        db.execSQL("DROP TABLE temp.sync_legacy_star_lists")
                    }
                }
                writer.appendLine("DONE")
            }
        }
    }

    suspend fun restore(app: FreeIptvApp, uri: Uri, password: String) {
        readFrom(app,requireNotNull(app.contentResolver.openInputStream(uri)),password)
    }
    // A guest copy is authenticated by the Android keystore. It has no cloud size limit.
    suspend fun restoreLocalGuest(app:FreeIptvApp,data:ByteArray){
        require(data.take(plainMagic.size).toByteArray().contentEquals(plainMagic))
        readFrom(app,data.inputStream(),"")
    }
    suspend fun loadSnapshot(app:FreeIptvApp,data:ByteArray,preserveArtwork:Boolean=true){
        require(data.size<=8*1024*1024 && data.copyOfRange(0,plainMagic.size).contentEquals(plainMagic))
        readFrom(app,data.inputStream(),"",cloud=preserveArtwork)
    }
    private suspend fun readFrom(app:FreeIptvApp,source:java.io.InputStream,password:String,cloud:Boolean=false) {
        DataInputStream(source).use { raw ->
            val payload = if (isEncrypted(raw)) {
                require(password.isNotEmpty())
                val salt = ByteArray(16).also(raw::readFully)
                cipher(password, salt).newDecryptingStream(raw, encryptedMagic)
            } else {
                raw
            }
            GZIPInputStream(payload).bufferedReader().use { reader ->
                val saved = JSONObject(requireNotNull(reader.readLine()))
                val known=app.getSharedPreferences("freeiptv_prefs",Context.MODE_PRIVATE)
                val localKeys=known.all.keys.filter{it.startsWith("viewing_list:")}
                val edit = prefs(app).edit()
                localKeys.forEach{edit.remove(it)}
                val extra=JSONObject(saved.optString("sync_profiles","{}"))
                for(key in listOf("profile_pins","profile_owners"))if(saved.has(key))JSONObject(saved.getString(key))
                extra.keys().forEach{k->val id=extra.optJSONObject(k)?.optLong("list")?:0L;if(id>0)edit.putLong("viewing_list:"+k,id)}
                for(key in stringSets + stringPrefs + booleanPrefs + "vod_speed") {
                    if (!saved.has(key)) { edit.remove(key); continue }
                    when(key) {
                        in stringSets -> {
                            val items = saved.getJSONArray(key)
                            edit.putStringSet(key,(0 until items.length()).map(items::getString).toSet())
                        }
                        in stringPrefs -> edit.putString(key,saved.getString(key))
                        in booleanPrefs -> edit.putBoolean(key,saved.getBoolean(key))
                        "vod_speed" -> edit.putFloat(key,saved.getDouble(key).toFloat())
                    }
                }
                app.db.withTransaction {
                    val db = app.db.openHelper.writableDatabase
                    val rebuild=cloud && saved.optBoolean("sync_rebuild_catalog",false)
                    if(cloud) db.execSQL("CREATE TEMP TABLE sync_old_sources AS SELECT id,type,url,username,password,macAddress,lastSyncMs FROM playlists")
                    for (table in tables) {
                        val columns = db.query("SELECT * FROM $table LIMIT 0").use { it.columnNames.toList() }
                        val header = JSONArray(requireNotNull(reader.readLine()))
                        val fields = (0 until header.length()).map(header::getString)
                        val legacyHistory = table == "watch_history" && "profile" !in fields
                        val actualFields = if (legacyHistory) fields + "profile" else fields
                        require(actualFields.size == columns.size && actualFields.toSet() == columns.toSet())
                        // A remote device can return a previously reduced catalog without a flag.
                        // Never erase matching local logos just because its snapshot has blanks.
                        if(cloud && table=="channels"){
                            db.execSQL("""
                                CREATE TEMP TABLE sync_art AS
                                SELECT n.id AS listId, c.kind AS kind, c.streamUrl AS stream, c.logoUrl AS logo
                                FROM temp.sync_old_sources AS o
                                JOIN playlists AS n ON o.type=n.type AND o.url=n.url AND o.username=n.username AND o.password=n.password AND o.macAddress=n.macAddress
                                JOIN channels AS c ON o.id=c.playlistId WHERE c.logoUrl<>''
                            """.trimIndent())
                            db.execSQL("CREATE INDEX temp.sync_art_match ON sync_art(listId,kind,stream)")
                            if(rebuild){
                                // Only reuse caches with an unambiguous exact provider match.
                                db.execSQL("""
                                    CREATE TEMP TABLE sync_source_map AS
                                    SELECT n.id AS newId, MIN(o.id) AS oldId, MIN(o.lastSyncMs) AS synced
                                    FROM playlists n JOIN temp.sync_old_sources o
                                    ON o.type=n.type AND o.url=n.url AND o.username=n.username AND o.password=n.password AND o.macAddress=n.macAddress
                                    WHERE TRIM(n.url)<>''
                                    GROUP BY n.id HAVING COUNT(*)=1
                                """.trimIndent())
                                db.execSQL("""
                                    CREATE TEMP TABLE sync_catalog AS
                                    SELECT m.newId AS targetList, c.* FROM channels c
                                    JOIN temp.sync_source_map m ON m.oldId=c.playlistId WHERE c.kind<>'LIVE'
                                """.trimIndent())
                            }
                            db.execSQL("DROP TABLE temp.sync_old_sources")
                        }
                        db.execSQL("DELETE FROM $table")
                        val query = "INSERT INTO $table (" + actualFields.joinToString(",") + ") VALUES (" + actualFields.joinToString(",") { "?" } + ")"
                        db.compileStatement(query).use { st ->
                            while (true) {
                                val line = requireNotNull(reader.readLine())
                                if(line=="END") break
                                val row=JSONArray(line)
                                require(row.length()==fields.size)
                                for(i in fields.indices) when(val v=row.get(i)) {
                                    is Number -> st.bindLong(i+1,v.toLong())
                                    is String -> st.bindString(i+1,v)
                                    else -> error("Geçersiz veri")
                                }
                                if (legacyHistory) {
                                    val owner = saved.optString("active_profile").takeUnless { it.isBlank() || it=="Profil Ekle" }
                                        ?: if (saved.optString("app_lang")=="EN") "Guest" else "Misafir"
                                    st.bindString(fields.size+1,owner)
                                }
                                st.executeInsert()
                            }
                        }
                    }
                    require(reader.readLine()=="DONE" && reader.readLine()==null)
                    if(rebuild){
                        // Incoming rows/IDs are authoritative for favorites and history.
                        // Missing cache-only VOD rows get fresh IDs, never local favorites.
                        db.execSQL("CREATE TEMP TABLE sync_incoming AS SELECT playlistId,kind,streamUrl FROM channels")
                        db.execSQL("CREATE INDEX temp.sync_incoming_key ON sync_incoming(playlistId,kind,streamUrl)")
                        db.execSQL("""
                            INSERT INTO channels(playlistId,kind,streamId,name,searchName,groupName,streamUrl,logoUrl,epgId,isFavorite,hasArchive,archiveDays,rating,year,catalogTimeMs)
                            SELECT c.targetList,c.kind,c.streamId,c.name,c.searchName,c.groupName,c.streamUrl,c.logoUrl,c.epgId,0,c.hasArchive,c.archiveDays,c.rating,c.year,c.catalogTimeMs
                            FROM temp.sync_catalog c WHERE NOT EXISTS(
                                SELECT 1 FROM temp.sync_incoming i WHERE i.playlistId=c.targetList AND i.kind=c.kind AND i.streamUrl=c.streamUrl
                            )
                        """.trimIndent())
                        db.execSQL("""
                            UPDATE playlists SET lastSyncMs=COALESCE((SELECT m.synced FROM temp.sync_source_map m WHERE m.newId=playlists.id),lastSyncMs)
                        """.trimIndent())
                        db.execSQL("DROP TABLE temp.sync_incoming")
                        db.execSQL("DROP TABLE temp.sync_catalog")
                        db.execSQL("DROP TABLE temp.sync_source_map")
                    }
                    if(cloud){
                        db.execSQL("""
                            UPDATE channels SET logoUrl=COALESCE((
                                SELECT a.logo FROM temp.sync_art a
                                WHERE a.listId=channels.playlistId AND a.kind=channels.kind AND a.stream=channels.streamUrl LIMIT 1
                            ),'') WHERE logoUrl=''
                        """.trimIndent())
                        db.execSQL("DROP TABLE temp.sync_art")
                    }
                    require(edit.commit())
                }
                app.prefs.reloadAfterRestore()
            }
        }
    }
}
