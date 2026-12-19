package com.freeiptv.players

import android.app.Application
import com.freeiptv.players.data.AppDatabase
import com.freeiptv.players.data.AppPrefs
import com.freeiptv.players.data.PlaylistSyncEngine

class FreeIptvApp : Application() {
    lateinit var db: AppDatabase private set
    lateinit var prefs: AppPrefs private set
    lateinit var syncEngine: PlaylistSyncEngine private set

    internal val cloud by lazy { com.freeiptv.players.cloud.FreeAccount(this) }
    override fun onCreate() {
        super.onCreate()
        com.freeiptv.players.service.ReleaseMessages.setup(this)
        db = AppDatabase.get(this)
        prefs = AppPrefs(this)
        syncEngine = PlaylistSyncEngine(db)
        cloud.setup()
    }
}
