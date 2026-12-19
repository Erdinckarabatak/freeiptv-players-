# Keep Room entities, DAOs, and database
-keep class com.freeiptv.players.data.** { *; }
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao class *

# Keep Media3 / Jellyfin FFmpeg decoder JNI bindings
-keep class androidx.media3.** { *; }
-keep class org.jellyfin.media3.** { *; }
-dontwarn org.jellyfin.media3.**

# Keep OkHttp / Coroutines
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
