package com.freeiptv.players.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class SourceType { M3U, XTREAM, STALKER_MAC }
enum class MediaKind { LIVE, MOVIE, SERIES }
enum class AppLang(val code: String, val label: String) {
    TR("TR", "Türkçe"),
    EN("EN", "English")
}
enum class BackgroundMode(val label: String) {
    AUDIO_AND_PIP("Ses + PiP"),
    AUDIO_ONLY("Sadece Ses"),
    PIP_ONLY("Sadece PiP"),
    OFF("Kapalı")
}
enum class AspectMode(val label: String) {
    FIT("16:9 Fit"),
    FILL("Tam Ekran"),
    ZOOM("Zoom"),
    RATIO_4_3("4:3")
}
enum class SubtitleSize(val label: String, val sp: Float) {
    SMALL("Küçük", 16f),
    MEDIUM("Orta", 22f),
    LARGE("Büyük", 28f),
    XLARGE("Çok Büyük", 34f)
}
enum class SubtitleColor(val label: String, val argb: Int) {
    WHITE("Beyaz", android.graphics.Color.WHITE),
    YELLOW("Sarı", android.graphics.Color.YELLOW)
}
enum class SortMode(val label: String) {
    DEFAULT("Varsayılan"),
    NAME_ASC("A-Z"),
    NAME_DESC("Z-A"),
    NEWEST("Son Eklenen")
}

data class EpisodeItem(
    val season: Int,
    val episodeNum: Int,
    val title: String,
    val streamUrl: String,
    val duration: String = ""
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: SourceType,
    val url: String,
    val username: String = "",
    val password: String = "",
    val macAddress: String = "",
    val xmltvUrl: String = "",
    val isActive: Boolean = false,
    val lastSyncMs: Long = 0L,
    val expiryDateMs: Long = 0L,
    val maxConnections: Int = 0
)

@Entity(
    tableName = "channels",
    indices = [
        Index(value = ["playlistId", "kind", "groupName", "name"]),
        Index(value = ["playlistId", "isFavorite"]),
        Index(value = ["playlistId", "searchName"])
    ]
)
data class ChannelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val kind: MediaKind,
    val streamId: String,
    val name: String,
    val searchName: String,
    val groupName: String,
    val streamUrl: String,
    val logoUrl: String = "",
    val epgId: String = "",
    val isFavorite: Boolean = false,
    val hasArchive: Boolean = false,
    val archiveDays: Int = 0,
    val rating: String = "",
    val year: String = "",
    @ColumnInfo(defaultValue = "0") val catalogTimeMs: Long = 0L
)

@Entity(tableName = "watch_history", primaryKeys = ["profile","streamUrl"])
data class WatchHistoryEntity(
    val profile: String,
    val streamUrl: String,
    val channelId: Long,
    val name: String,
    val kind: MediaKind,
    val logoUrl: String = "",
    val groupName: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val watchedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "scheduled_tasks")
data class ScheduledTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val channelName: String,
    val streamUrl: String,
    val programTitle: String,
    val startAtMs: Long,
    val durationMin: Int = 60,
    val isRecording: Boolean = true
)

data class EpgProgram(
    val channelKey: String,
    val title: String,
    val description: String = "",
    val startMs: Long,
    val endMs: Long,
    val hasArchive: Boolean = false
)

fun foldSearch(input: String): String {
    val sb = StringBuilder(input.length)
    for (ch in input.lowercase()) {
        sb.append(
            when (ch) {
                'ç' -> 'c'
                'ğ' -> 'g'
                'ı', 'İ', 'î' -> 'i'
                'ö' -> 'o'
                'ş' -> 's'
                'ü' -> 'u'
                else -> ch
            }
        )
    }
    return sb.toString()
}
