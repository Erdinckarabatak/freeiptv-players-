package com.freeiptv.players.data

import android.util.Base64
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal object FavoriteOrder {
    fun key(ch:ChannelEntity):String {
        val sha=MessageDigest.getInstance("SHA-256").digest(ch.streamUrl.toByteArray(Charsets.UTF_8))
        return ch.kind.name.lowercase(Locale.ROOT)+"|station:"+Base64.encodeToString(sha,Base64.NO_WRAP)
    }
    fun read(raw:String,owner:String):List<String> = runCatching {
        val items=JSONObject(raw).optJSONArray(owner) ?: JSONArray()
        (0 until minOf(items.length(),350000)).mapNotNull{items.optString(it).takeIf{v->v.length<80 && v.substringBefore("|") in listOf("live","movie","series") && v.contains("|station:")}}.distinct()
    }.getOrDefault(emptyList())
    fun sort(rows:List<ChannelEntity>,order:List<String>):List<ChannelEntity> {
        if(order.isEmpty())return rows
        val ranks=order.withIndex().associate{it.value to it.index}
        return rows.map{it to (ranks[key(it)] ?: Int.MAX_VALUE)}.sortedBy{it.second}.map{it.first}
    }
    fun update(raw:String,owner:String,rows:List<ChannelEntity>):String {
        val root=runCatching{JSONObject(raw)}.getOrElse{JSONObject()}
        val keys=rows.map(::key).distinct()
        val included=keys.toSet()
        root.put(owner,JSONArray(keys+read(raw,owner).filterNot{it in included}))
        return root.toString()
    }
}
