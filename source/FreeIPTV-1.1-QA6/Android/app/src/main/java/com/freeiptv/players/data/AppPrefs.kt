package com.freeiptv.players.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.MessageDigest

data class PlayerSettings(
    val backgroundMode: BackgroundMode = BackgroundMode.AUDIO_AND_PIP,
    val afrEnabled: Boolean = true,
    val useSoftwareDecoder: Boolean = false,
    val decoder: String = "auto",
    val liveFormat: String = "auto",
    val buffer: String = "normal",
    val keepHistory: Boolean = true,
    val expireHistory: Boolean = false,
    val nextEpisode: Boolean = true,
    val quietPreview: Boolean = false,
    val posterStyle: String = "grid",
    val refreshHours: Int = 6,
    val aspectMode: AspectMode = AspectMode.FIT,
    val vodSpeed: Float = 1.0f,
    val sleepTimerMinutes: Int = 0,
    val autoRefresh: Boolean = true,
    val hasPin: Boolean = false,
    val lockedGroups: Set<String> = emptySet(),
    val hiddenGroups: Set<String> = emptySet(),
    val subtitleSize: SubtitleSize = SubtitleSize.MEDIUM,
    val subtitleColor: SubtitleColor = SubtitleColor.WHITE,
    val subtitleBackground: Boolean = true,
    val sortMode: SortMode = SortMode.DEFAULT,
    val deviceId: String = "",
    val language: AppLang = AppLang.TR,
    val activeProfile: String = "Profil Ekle",
    val isKidsProfile: Boolean = false,
    val savedProfiles: Set<String> = emptySet()
)

// Legacy versions can leave the active guest outside saved_profiles.
internal fun PlayerSettings.editableProfileNames(): List<String> {
    val names = savedProfiles.filterNot { it.equals("Kids", true) || it.equals("Profil Ekle", true) }.toMutableSet()
    if (activeProfile.isNotBlank() && !activeProfile.equals("Profil Ekle", true) && !activeProfile.equals("Kids", true)) {
        names.add(activeProfile)
    }
    if (names.isEmpty() && !isKidsProfile) names.add(if (language == AppLang.EN) "Guest" else "Misafir")
    return names.sortedWith(compareBy<String> { it != activeProfile }.thenBy { it })
}

class AppPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("freeiptv_prefs", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<PlayerSettings> = _settings.asStateFlow()

    private fun choice(key:String, fallback:String, vararg valid:String):String =
        prefs.getString(key,null)?.takeIf { it in valid || it==fallback } ?: fallback

    fun playbackChoice(key:String, value:String) {
        require(key in setOf("decoder","live_format","buffer","poster_style","refresh_hours"))
        prefs.edit().putString(key,value).apply {
            if (key=="decoder") putBoolean("sw_decoder",value=="software")
        }.apply()
        _settings.value = load()
    }
    fun setOption(key:String, enabled:Boolean) {
        require(key in setOf("history_on","expire_history","auto_next","quiet_preview"))
        prefs.edit().putBoolean(key,enabled).apply()
        _settings.value = load()
    }
    private fun load(): PlayerSettings {
        val bg = runCatching {
            BackgroundMode.valueOf(prefs.getString("bg_mode", BackgroundMode.AUDIO_AND_PIP.name)!!)
        }.getOrDefault(BackgroundMode.AUDIO_AND_PIP)
        val aspect = runCatching {
            AspectMode.valueOf(prefs.getString("aspect_mode", AspectMode.FIT.name)!!)
        }.getOrDefault(AspectMode.FIT)
        val subSize = runCatching {
            SubtitleSize.valueOf(prefs.getString("sub_size", SubtitleSize.MEDIUM.name)!!)
        }.getOrDefault(SubtitleSize.MEDIUM)
        val subColor = runCatching {
            SubtitleColor.valueOf(prefs.getString("sub_color", SubtitleColor.WHITE.name)!!)
        }.getOrDefault(SubtitleColor.WHITE)
        val sort = runCatching {
            SortMode.valueOf(prefs.getString("sort_mode", SortMode.DEFAULT.name)!!)
        }.getOrDefault(SortMode.DEFAULT)
        var devId = prefs.getString("device_id", null)
        if (devId.isNullOrBlank() || !devId.matches(Regex("02(:[0-9A-F]{2}){5}"))) {
            val r = java.security.SecureRandom()
            devId = "02:" + (1..5).map { String.format(java.util.Locale.US, "%02X", r.nextInt(256)) }.joinToString(":")
            prefs.edit().putString("device_id", devId).apply()
        }
        val lang = runCatching {
            AppLang.valueOf(prefs.getString("app_lang", AppLang.TR.name)!!)
        }.getOrDefault(AppLang.TR)
        return PlayerSettings(
            backgroundMode = bg,
            afrEnabled = prefs.getBoolean("afr_enabled", true),
            useSoftwareDecoder = prefs.getBoolean("sw_decoder", false),
            decoder = choice("decoder", if (prefs.getBoolean("sw_decoder", false)) "software" else "auto", "hardware","software","auto"),
            liveFormat = choice("live_format","auto","ts","hls"),
            buffer = choice("buffer","normal","large","xl"),
            keepHistory = prefs.getBoolean("history_on",true),
            expireHistory = prefs.getBoolean("expire_history",false),
            nextEpisode = prefs.getBoolean("auto_next",true),
            quietPreview = prefs.getBoolean("quiet_preview",false),
            posterStyle = choice("poster_style","grid","list","large"),
            refreshHours = choice("refresh_hours","6","24").toInt(),
            aspectMode = aspect,
            vodSpeed = prefs.getFloat("vod_speed", 1.0f),
            sleepTimerMinutes = prefs.getInt("sleep_timer", 0),
            autoRefresh = prefs.getBoolean("auto_refresh", true),
            hasPin = !prefs.getString("pin_hash", null).isNullOrBlank(),
            lockedGroups = prefs.getStringSet("locked_groups", emptySet())?.toSet() ?: emptySet(),
            hiddenGroups = prefs.getStringSet("hidden_groups", emptySet())?.toSet() ?: emptySet(),
            subtitleSize = subSize,
            subtitleColor = subColor,
            subtitleBackground = prefs.getBoolean("sub_bg", true),
            sortMode = sort,
            deviceId = devId,
            language = lang,
            activeProfile = prefs.getString("active_profile", "Profil Ekle") ?: "Profil Ekle",
            isKidsProfile = prefs.getBoolean("is_kids_profile", false),
            savedProfiles = prefs.getStringSet("saved_profiles", emptySet())?.toSet() ?: emptySet()
        )
    }

    fun reloadAfterRestore() { _settings.value = load() }

    fun viewingList(profile: String): Long = prefs.getLong("viewing_list:$profile", -1L)

    fun rememberViewingList(profile: String, id: Long) {
        if(viewingList(profile)!=id)prefs.edit().putLong("viewing_list:$profile", id).apply()
    }

    // Older profiles used their displayed name as the owner of playback data.
    private fun profileOwners() = org.json.JSONObject(prefs.getString("profile_owners", "{}") ?: "{}")

    fun profileOwner(name: String): String = profileOwners().optString(name, name)

    fun renameProfile(current: String, requested: String): Boolean {
        val name = requested.trim()
        val profiles = prefs.getStringSet("saved_profiles", emptySet()).orEmpty().toMutableSet()
        if (current !in _settings.value.editableProfileNames() || name.isBlank() || name.length > 60 ||
            name.equals("Kids", true) || name.equals("Profil Ekle", true) ||
            _settings.value.editableProfileNames().any { it != current && it.equals(name, true) }) return false
        if (name == current) return true

        val owners = profileOwners()
        val owner = owners.optString(current, current)
        owners.remove(current)
        owners.put(name, owner)
        val pins = profilePins()
        pins.remove(current)?.let { pins.put(name, it) }
        profiles.remove(current)
        profiles.add(name)

        val extra = portableProfiles()
        extra.remove(current)?.let{ extra.put(name,it) }
        val editor = prefs.edit()
            .putString("sync_profiles",extra.toString())
            .putStringSet("saved_profiles", profiles)
            .putString("profile_owners", owners.toString())
            .putString("profile_pins", pins.toString())
        if (_settings.value.activeProfile == current ||
            (_settings.value.activeProfile == "Profil Ekle" && current !in _settings.value.savedProfiles)) {
            editor.putString("active_profile", name)
        }
        val oldListKey = "viewing_list:" + current
        val newListKey = "viewing_list:" + name
        if (prefs.contains(oldListKey)) editor.putLong(newListKey, prefs.getLong(oldListKey, -1L))
        else editor.remove(newListKey)
        editor.remove(oldListKey)
        if (!editor.commit()) return false
        _settings.value = load()
        return true
    }

    private fun profilePins() = org.json.JSONObject(prefs.getString("profile_pins", "{}") ?: "{}")

    fun hasProfilePin(name: String) = profilePins().has(name)

    private fun profileDigest(pin: String, salt: ByteArray): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, 60000, 256)
        return try { javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded }
            finally { spec.clearPassword() }
    }

    fun matchesProfilePin(name: String, pin: String): Boolean {
        val parts = profilePins().getString(name).split(":")
        if(parts.size==3 && parts[0]=="v2"){
            val salt=android.util.Base64.decode(parts[1],0)
            val key=if(android.os.Build.VERSION.SDK_INT>=26){
                val spec=javax.crypto.spec.PBEKeySpec(pin.toCharArray(),salt,120000,256)
                try{javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded}finally{spec.clearPassword()}
            }else{
                val h=javax.crypto.Mac.getInstance("HmacSHA256")
                h.init(javax.crypto.spec.SecretKeySpec(pin.toByteArray(),"HmacSHA256"))
                var v=h.doFinal(salt+byteArrayOf(0,0,0,1));val k=v.clone()
                repeat(119999){v=h.doFinal(v);for(i in v.indices)k[i]=(k[i].toInt() xor v[i].toInt()).toByte()};k
            }
            return MessageDigest.isEqual(key,android.util.Base64.decode(parts.last(),0))
        }
        if(parts.size==1)return parts.first()==hashPin(pin)
        val salt = android.util.Base64.decode(parts.first(), 0)
        return MessageDigest.isEqual(profileDigest(pin, salt), android.util.Base64.decode(parts.last(), 0))
    }

    fun addProfile(name: String, pin: String? = null) {
        val clean = name.trim()
        if (clean.isBlank()) return
        val cur = (prefs.getStringSet("saved_profiles", emptySet())?.toMutableSet() ?: mutableSetOf())
        if (cur.any { it.equals(clean, true) }) return
        val pins = profilePins()
        if (pin != null) {
            require(pin.matches(Regex("[0-9]{4}")))
            val salt = ByteArray(16).also(java.security.SecureRandom()::nextBytes)
            fun encode(bytes: ByteArray) = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            pins.put(clean, encode(salt) + ":" + encode(profileDigest(pin, salt)))
        }
        val owners = profileOwners()
        if (owners.keys().asSequence().any { owners.getString(it) == clean }) {
            owners.put(clean, java.util.UUID.randomUUID().toString())
        }
        cur.add(clean)
        prefs.edit().putString("sync_profiles",portableProfiles().toString()).putString("profile_owners", owners.toString()).putString("profile_pins", pins.toString()).putStringSet("saved_profiles", cur).putString("active_profile", clean).putBoolean("is_kids_profile", false).apply()
        _settings.value = load()
    }

    // Preserve Apple-only fields and inactive viewers when updating one Android profile.
    internal fun portableProfiles():JSONObject {
        val extras=JSONObject(prefs.getString("sync_profiles","{}") ?: "{}")
        val state=settings.value
        val names=state.savedProfiles.toMutableSet()
        if(state.activeProfile!="Profil Ekle" && state.activeProfile.isNotBlank())names.add(state.activeProfile)
        for(name in names.sorted()){
            val entry=extras.optJSONObject(name) ?: JSONObject()
            val selected=viewingList(name)
            if(selected>0)entry.put("list",selected)
            if(name==state.activeProfile){
                entry.put("kids",state.isKidsProfile)
                entry.put("hidden",groupKeys(state.hiddenGroups))
                entry.put("locked",groupKeys(state.lockedGroups))
                val options=entry.optJSONObject("options") ?: JSONObject()
                options.put("english",state.language==AppLang.EN).put("history",state.keepHistory)
                    .put("expire",state.expireHistory).put("autoplay",state.nextEpisode)
                    .put("quiet",state.quietPreview).put("afr",state.afrEnabled)
                    .put("autoRefresh",state.autoRefresh).put("refreshHours",state.refreshHours)
                    .put("subBG",state.subtitleBackground).put("yellow",state.subtitleColor==SubtitleColor.YELLOW)
                    .put("buffer",buffers.indexOf(state.buffer)).put("aspect",state.aspectMode.ordinal)
                    .put("sort",state.sortMode.ordinal).put("poster",posters.indexOf(state.posterStyle))
                    .put("subSize",state.subtitleSize.ordinal).put("background",backgrounds.indexOf(state.backgroundMode.name))
                    .put("speed",state.vodSpeed.toDouble()).put("format",state.liveFormat).put("decoder",state.decoder)
                // These display options have no Android equivalent. Never reset received values.
                if(!options.has("quality"))options.put("quality",0)
                for(key in listOf("autoHide","announcements","autoUpdate"))if(!options.has(key))options.put(key,true)
                entry.put("options",options)
            }
            if(entry.length()>0)extras.put(name,entry)
        }
        return extras
    }
    private fun groupKeys(groups:Set<String>)=JSONArray(groups.sorted().map{
        val kind=it.substringBefore(':')
        if(':' in it && kind in listOf("LIVE","MOVIE","SERIES"))kind.lowercase()+"|"+it.substringAfter(':') else it
    })
    private fun restoreProfile(editor:SharedPreferences.Editor,entry:JSONObject){
        for(key in listOf("hidden","locked")){
            val keys=entry.optJSONArray(key) ?: continue
            val groups=(0 until keys.length()).map { index->
                val value=keys.getString(index)
                val kind=value.substringBefore('|')
                if('|' in value && kind in listOf("live","movie","series"))kind.uppercase()+":"+value.substringAfter('|') else value
            }
            editor.putStringSet(key+"_groups",groups.toSet())
        }
        val opts=entry.optJSONObject("options") ?: return
        fun select(key:String,target:String,names:List<String>){
            names.getOrNull(opts.optInt(key,-1))?.let{ editor.putString(target,it) }
        }
        select("background","bg_mode",backgrounds)
        select("aspect","aspect_mode",AspectMode.values().map{it.name})
        select("subSize","sub_size",SubtitleSize.values().map{it.name})
        select("sort","sort_mode",SortMode.values().map{it.name})
        select("buffer","buffer",buffers)
        select("poster","poster_style",posters)
        for((key,target) in mapOf("history" to "history_on","expire" to "expire_history","autoplay" to "auto_next",
            "quiet" to "quiet_preview","afr" to "afr_enabled","autoRefresh" to "auto_refresh","subBG" to "sub_bg")){
            if(opts.has(key))editor.putBoolean(target,opts.getBoolean(key))
        }
        if(opts.has("english"))editor.putString("app_lang",if(opts.getBoolean("english"))"EN" else "TR")
        if(opts.has("yellow"))editor.putString("sub_color",if(opts.getBoolean("yellow"))"YELLOW" else "WHITE")
        opts.optString("decoder").takeIf{it in setOf("auto","hardware","software")}?.let{
            editor.putString("decoder",it).putBoolean("sw_decoder",it=="software")
        }
        opts.optString("format").takeIf{it in setOf("auto","ts","hls")}?.let{ editor.putString("live_format",it) }
        opts.optInt("refreshHours").takeIf{it==6 || it==24}?.let{editor.putString("refresh_hours",it.toString())}
        opts.optDouble("speed").takeIf{it in 0.25..3.0}?.let{editor.putFloat("vod_speed",it.toFloat())}
    }
    private val backgrounds=listOf("OFF","AUDIO_ONLY","PIP_ONLY","AUDIO_AND_PIP")
    private val posters=listOf("grid","large","list")
    private val buffers=listOf("normal","large","xl")
    fun setActiveProfile(name: String, kids: Boolean) {
        val extras=portableProfiles()
        val entry=extras.optJSONObject(name)
        val editor=prefs.edit().putString("sync_profiles",extras.toString())
            .putString("active_profile",name).putBoolean("is_kids_profile",kids || entry?.optBoolean("kids")==true)
        if(entry!=null && name!=settings.value.activeProfile)restoreProfile(editor,entry)
        editor.apply()
        _settings.value = load()
    }

    fun setBackgroundMode(mode: BackgroundMode) {
        prefs.edit().putString("bg_mode", mode.name).apply()
        _settings.value = load()
    }

    fun setAfrEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("afr_enabled", enabled).apply()
        _settings.value = load()
    }

    fun setSoftwareDecoder(sw: Boolean) {
        prefs.edit().putBoolean("sw_decoder", sw).apply()
        _settings.value = load()
    }

    fun setAspectMode(mode: AspectMode) {
        prefs.edit().putString("aspect_mode", mode.name).apply()
        _settings.value = load()
    }

    fun setVodSpeed(speed: Float) {
        prefs.edit().putFloat("vod_speed", speed).apply()
        _settings.value = load()
    }

    fun setSleepTimer(minutes: Int) {
        prefs.edit().putInt("sleep_timer", minutes).apply()
        _settings.value = load()
    }

    fun setAutoRefresh(enabled: Boolean) {
        prefs.edit().putBoolean("auto_refresh", enabled).apply()
        _settings.value = load()
    }

    fun setSubtitleSize(size: SubtitleSize) {
        prefs.edit().putString("sub_size", size.name).apply()
        _settings.value = load()
    }

    fun setSubtitleColor(color: SubtitleColor) {
        prefs.edit().putString("sub_color", color.name).apply()
        _settings.value = load()
    }

    fun setSubtitleBackground(enabled: Boolean) {
        prefs.edit().putBoolean("sub_bg", enabled).apply()
        _settings.value = load()
    }

    fun setSortMode(mode: SortMode) {
        prefs.edit().putString("sort_mode", mode.name).apply()
        _settings.value = load()
    }

    fun setLanguage(lang: AppLang) {
        prefs.edit().putString("app_lang", lang.name).apply()
        _settings.value = load()
    }

    fun setPin(pin: String?) {
        if (pin.isNullOrBlank()) prefs.edit().remove("pin_hash").apply()
        else prefs.edit().putString("pin_hash", hashPin(pin)).apply()
        _settings.value = load()
    }

    fun verifyPin(pin: String): Boolean {
        val stored = prefs.getString("pin_hash", null) ?: return true
        return stored == hashPin(pin)
    }

    fun saveStationVisibility(keys:Set<String>){
        val next = _settings.value.hiddenGroups.filterNot{it.startsWith("station:")}.toMutableSet()
        next.addAll(keys.filter{it.startsWith("station:")})
        prefs.edit().putStringSet("hidden_groups",next).apply()
        _settings.value=load()
    }

    fun toggleHiddenGroup(kind: MediaKind, group: String) {
        val key = "${kind.name}:$group"
        val cur = _settings.value.hiddenGroups.toMutableSet()
        if (!cur.add(key)) cur.remove(key)
        prefs.edit().putStringSet("hidden_groups", cur).apply()
        _settings.value = load()
    }

    fun setAllGroupsHidden(kind: MediaKind, groups: List<String>, hide: Boolean) {
        val cur = _settings.value.hiddenGroups.toMutableSet()
        if (hide) {
            groups.forEach { cur.add("${kind.name}:$it") }
        } else {
            groups.forEach { cur.remove("${kind.name}:$it") }
        }
        prefs.edit().putStringSet("hidden_groups", cur).apply()
        _settings.value = load()
    }

    fun toggleLockedGroup(group: String) {
        val cur = _settings.value.lockedGroups.toMutableSet()
        if (!cur.add(group)) cur.remove(group)
        prefs.edit().putStringSet("locked_groups", cur).apply()
        _settings.value = load()
    }

    private fun hashPin(pin: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest("freeiptv-players:$pin".toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
