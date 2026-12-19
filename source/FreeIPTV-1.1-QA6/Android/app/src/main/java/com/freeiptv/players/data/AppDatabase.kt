package com.freeiptv.players.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

class Converters {
    @TypeConverter fun fromSourceType(v: SourceType): String = v.name
    @TypeConverter fun toSourceType(v: String): SourceType = SourceType.valueOf(v)
    @TypeConverter fun fromMediaKind(v: MediaKind): String = v.name
    @TypeConverter fun toMediaKind(v: String): MediaKind = MediaKind.valueOf(v)
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY id DESC")
    fun observeAll(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists WHERE isActive = 1 LIMIT 1")
    fun observeActive(): Flow<PlaylistEntity?>

    @Query("SELECT * FROM playlists WHERE isActive = 1 LIMIT 1")
    suspend fun getActive(): PlaylistEntity?

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun getById(id: Long): PlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: PlaylistEntity): Long

    @Query("UPDATE playlists SET isActive = (id = :id)")
    suspend fun setActive(id: Long)

    @Query("UPDATE playlists SET lastSyncMs = :ts, expiryDateMs = :exp, maxConnections = :maxConn WHERE id = :id")
    suspend fun updateSyncMeta(id: Long, ts: Long, exp: Long, maxConn: Int)

    @Query("UPDATE playlists SET lastSyncMs = :ts WHERE id = :id")
    suspend fun updateSyncTime(id: Long, ts: Long)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
data class GroupCount(
    val groupName: String,
    val cnt: Int
)

data class RefreshIdentity(val id:Long,val kind:MediaKind,val streamUrl:String,val isFavorite:Boolean)

@Dao
interface ChannelDao {
    @Query("SELECT id, kind, streamUrl, isFavorite FROM channels WHERE playlistId=:playlistId ORDER BY id")
    suspend fun refreshIdentities(playlistId:Long):List<RefreshIdentity>

    @Query("UPDATE channels SET isFavorite = NOT isFavorite WHERE id = :id")
    suspend fun toggleFavorite(id:Long)

    @Query("SELECT * FROM channels WHERE playlistId = :playlistId AND kind = 'LIVE' ORDER BY id ASC")
    fun visibilityRows(playlistId: Long): Flow<List<ChannelEntity>>

    @Query("SELECT streamId FROM channels WHERE playlistId=:playlistId AND kind='SERIES' AND name=:title ORDER BY (id=:id) DESC LIMIT 1")
    suspend fun seriesId(playlistId:Long, id:Long, title:String):String?

    @Query("SELECT * FROM channels WHERE playlistId = :playlistId AND kind = :kind ORDER BY id ASC LIMIT 1500")
    fun observeByKind(playlistId: Long, kind: MediaKind): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels WHERE playlistId = :playlistId AND kind = :kind ORDER BY catalogTimeMs DESC, id DESC LIMIT :limit")
    fun observeLatestByKind(playlistId: Long, kind: MediaKind, limit: Int = 160): Flow<List<ChannelEntity>>

    @Query("""
        SELECT * FROM channels WHERE playlistId=:playlistId AND kind=:kind
        AND groupName NOT IN (:hidden)
        AND (:category IS NULL OR groupName=:category)
        AND (:query='' OR searchName LIKE '%' || :query || '%' OR LOWER(groupName) LIKE '%' || :query || '%')
        AND (:year='' OR year LIKE :year || '%')
        AND (:rating=0 OR CAST(rating AS REAL)>=:rating)
        ORDER BY CASE WHEN :orderMode='NAME_ASC' THEN searchName END ASC,
                 CASE WHEN :orderMode='NAME_DESC' THEN searchName END DESC,
                 CASE WHEN :orderMode='NEWEST' THEN catalogTimeMs END DESC,
                 CASE WHEN :orderMode='NEWEST' THEN id END DESC, id ASC
        LIMIT :limit
    """)
    fun browseVod(playlistId:Long,kind:MediaKind,hidden:List<String>,category:String?,query:String,year:String,rating:Int,orderMode:String,limit:Int):Flow<List<ChannelEntity>>

    @Query("SELECT DISTINCT SUBSTR(year,1,4) FROM channels WHERE playlistId=:playlistId AND kind=:kind AND LENGTH(year)>=4 AND SUBSTR(year,1,4) GLOB '[12][0-9][0-9][0-9]' ORDER BY SUBSTR(year,1,4) DESC")
    fun vodYears(playlistId:Long,kind:MediaKind):Flow<List<String>>

    @Query("SELECT h.* FROM watch_history h INNER JOIN channels c ON h.channelId=c.id WHERE h.profile=:profile AND c.playlistId=:playlistId AND h.kind=:kind ORDER BY h.watchedAtMs DESC LIMIT 50")
    fun vodHistory(playlistId:Long,profile:String,kind:MediaKind):Flow<List<WatchHistoryEntity>>

    @Query("SELECT groupName, COUNT(*) as cnt FROM channels WHERE playlistId = :playlistId AND kind = :kind GROUP BY groupName ORDER BY groupName ASC")
    fun observeGroupCounts(playlistId: Long, kind: MediaKind): Flow<List<GroupCount>>

    @Query("""
        SELECT * FROM channels
        WHERE playlistId = :playlistId AND kind = 'LIVE'
          AND (searchName LIKE '%bein sport%' OR searchName LIKE '%s sport%' OR searchName LIKE '%tivibu spor%'
               OR searchName LIKE '%trt spor%' OR searchName LIKE '%exxen spor%' OR searchName LIKE '%eurosport%'
               OR searchName LIKE '%sky sport%' OR searchName LIKE '%spor%' OR searchName LIKE '%sport%'
               OR searchName LIKE '%nba%' OR searchName LIKE '%ufc%' OR searchName LIKE '%dazn%'
               OR searchName LIKE '%futbol%' OR searchName LIKE '%football%')
          AND groupName NOT IN (:hiddenGroups)
        ORDER BY id ASC LIMIT :limit
    """)
    fun observeSports(playlistId: Long, hiddenGroups: List<String>, limit: Int): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels WHERE playlistId = :playlistId AND kind = :kind AND groupName IN (:groups) ORDER BY id ASC LIMIT 1500")
    fun observeByKindInGroups(playlistId: Long, kind: MediaKind, groups: List<String>): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels WHERE playlistId = :playlistId AND kind = :kind AND groupName = :group ORDER BY id ASC LIMIT 2500")
    fun observeByKindAndGroup(playlistId: Long, kind: MediaKind, group: String): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels WHERE playlistId = :playlistId AND isFavorite = 1 ORDER BY name ASC, id ASC")
    fun observeFavorites(playlistId: Long): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels WHERE playlistId = :playlistId AND kind = :kind AND (searchName LIKE '%' || :query || '%' OR LOWER(groupName) LIKE '%' || :query || '%') ORDER BY name ASC LIMIT 350")
    fun searchByKind(playlistId: Long, kind: MediaKind, query: String): Flow<List<ChannelEntity>>

    @Query("SELECT * FROM channels WHERE playlistId = :playlistId AND (searchName LIKE '%' || :query || '%' OR LOWER(groupName) LIKE '%' || :query || '%') ORDER BY name ASC LIMIT 350")
    fun searchAll(playlistId: Long, query: String): Flow<List<ChannelEntity>>

    @Query("SELECT DISTINCT groupName FROM channels WHERE playlistId = :playlistId AND kind = :kind ORDER BY groupName ASC")
    fun observeGroups(playlistId: Long, kind: MediaKind): Flow<List<String>>

    @Query("UPDATE channels SET kind = 'MOVIE' WHERE kind = 'SERIES' AND streamUrl LIKE '%/movie/%'")
    suspend fun healMisclassifiedMovies()

    @Query("SELECT streamUrl FROM channels WHERE playlistId = :playlistId AND isFavorite = 1")
    suspend fun getFavoriteUrls(playlistId: Long): List<String>

    @Query("UPDATE channels SET isFavorite = :fav WHERE id = :id")
    suspend fun setFavorite(id: Long, fav: Boolean)

    @Query("DELETE FROM channels WHERE playlistId = :playlistId AND kind = :kind")
    suspend fun deleteByKind(playlistId: Long, kind: MediaKind)

    @Query("DELETE FROM channels WHERE playlistId = :playlistId")
    suspend fun deleteByPlaylist(playlistId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<ChannelEntity>)
}

@Dao
interface WatchHistoryDao {
    @Query("SELECT * FROM watch_history WHERE profile=:profile ORDER BY watchedAtMs DESC")
    fun forProfile(profile: String): Flow<List<WatchHistoryEntity>>

    @Query("DELETE FROM watch_history WHERE profile=:profile AND watchedAtMs < :before")
    suspend fun expire(profile: String, before: Long)

    @Query("DELETE FROM watch_history WHERE profile=:profile")
    suspend fun clearProfile(profile: String)

    @Query("DELETE FROM watch_history WHERE profile=:profile AND streamUrl=:url")
    suspend fun removeOne(profile: String, url:String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: WatchHistoryEntity)

    @Query("SELECT watchedAtMs FROM watch_history WHERE profile=:profile AND streamUrl=:url")
    suspend fun savedAt(profile:String,url:String):Long?

    // A delayed IO job from a prior player must not overwrite a newer bookmark.
    @Transaction
    suspend fun saveIfNewer(entry:WatchHistoryEntity) {
        if ((savedAt(entry.profile,entry.streamUrl) ?: Long.MIN_VALUE) <= entry.watchedAtMs) upsert(entry)
    }
}

@Dao
interface ScheduledTaskDao {
    @Query("SELECT * FROM scheduled_tasks ORDER BY startAtMs ASC")
    fun observeAll(): Flow<List<ScheduledTaskEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(task: ScheduledTaskEntity): Long

    @Query("DELETE FROM scheduled_tasks WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(
    entities = [PlaylistEntity::class, ChannelEntity::class, WatchHistoryEntity::class, ScheduledTaskEntity::class],
    version = 4,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun playlistDao(): PlaylistDao
    abstract fun channelDao(): ChannelDao
    abstract fun watchHistoryDao(): WatchHistoryDao
    abstract fun scheduledTaskDao(): ScheduledTaskDao

    companion object {
        @Volatile private var instance: AppDatabase? = null
        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "freeiptv_players.db"
                ).addMigrations(object : Migration(2, 3) {
                    override fun migrate(db: SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE channels ADD COLUMN catalogTimeMs INTEGER NOT NULL DEFAULT 0")
                    }
                }, object : Migration(3, 4) {
                    override fun migrate(db: SupportSQLiteDatabase) {
                        val p = context.applicationContext.getSharedPreferences("freeiptv_prefs", Context.MODE_PRIVATE)
                        val profile = p.getString("active_profile", null)?.takeUnless { it.isBlank() || it == "Profil Ekle" }
                            ?: if (p.getString("app_lang","TR")=="EN") "Guest" else "Misafir"
                        db.execSQL("CREATE TABLE history_v4 (profile TEXT NOT NULL, streamUrl TEXT NOT NULL, channelId INTEGER NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, logoUrl TEXT NOT NULL, groupName TEXT NOT NULL, positionMs INTEGER NOT NULL, durationMs INTEGER NOT NULL, watchedAtMs INTEGER NOT NULL, PRIMARY KEY(profile,streamUrl))")
                        db.execSQL("INSERT INTO history_v4 SELECT ?,streamUrl,channelId,name,kind,logoUrl,groupName,positionMs,durationMs,watchedAtMs FROM watch_history", arrayOf(profile))
                        db.execSQL("DROP TABLE watch_history")
                        db.execSQL("ALTER TABLE history_v4 RENAME TO watch_history")
                    }
                }).build().also { instance = it }
            }
    }
}
