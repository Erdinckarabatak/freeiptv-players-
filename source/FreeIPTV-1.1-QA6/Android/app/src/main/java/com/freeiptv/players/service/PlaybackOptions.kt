package com.freeiptv.players.service

internal object PlaybackOptions {
    // Only alter a direct Xtream live endpoint. Never change playlist URLs or signed links.
    private val pattern = Regex("""(?i)^https?://[^?#]+/live/[^/?#]+/[^/?#]+/[0-9]+\.(ts|m3u8)$""")
    fun sources(url:String, directLive:Boolean, choice:String):Pair<String,String?> {
        if (!directLive || !pattern.matches(url)) return url to null
        val root = url.substringBeforeLast('.')
        return when(choice) {
            "ts" -> "$root.ts" to null
            "hls" -> "$root.m3u8" to null
            else -> url to if (url.endsWith(".ts", true)) "$root.m3u8" else "$root.ts"
        }
    }
    fun timings(cache:String) = when(cache) {
        "xl" -> intArrayOf(30000,90000,4000,6500)
        "large" -> intArrayOf(20000,60000,2000,3500)
        else -> intArrayOf(10000,30000,750,1500)
    }
}
