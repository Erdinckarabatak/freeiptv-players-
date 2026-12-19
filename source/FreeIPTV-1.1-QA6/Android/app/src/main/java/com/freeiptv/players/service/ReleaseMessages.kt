package com.freeiptv.players.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.freeiptv.players.BuildConfig
import com.freeiptv.players.MainActivity
import com.freeiptv.players.R
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.flow.MutableStateFlow
import java.security.MessageDigest

enum class MessageStatus { OFF, BLOCKED, NO_PLAY_SERVICES, GITHUB, LOCAL, CONNECTING, ACTIVE, RETRY }
data class ReleaseMessage(val title: String, val body: String)

object ReleaseMessages {
    private const val CHANNEL = "freeiptv_releases"
    private const val ID = 8201
    private const val STORE = "release_messages"
    private val group = if (BuildConfig.FLAVOR == "tv") "freeiptv_tv" else "freeiptv_phone"
    internal val topics = listOf("freeiptv_all", group)
    val status = MutableStateFlow(MessageStatus.OFF)
    val pending = MutableStateFlow<ReleaseMessage?>(null)
    private var syncing = false
    private var tokenChanged = false
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    fun wanted(ctx: Context) = prefs(ctx).getBoolean("opt_in", true)
    fun permitted(ctx: Context): Boolean {
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = ctx.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)
            if (channel?.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        return true
    }

    fun setup(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "FreeIPTV · Sürüm duyuruları", NotificationManager.IMPORTANCE_DEFAULT)
            channel.setShowBadge(true)
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        NoticeFeed.cached(ctx)
        val p = prefs(ctx)
        if (wanted(ctx) && permitted(ctx) && p.contains("message")) {
            pending.value = ReleaseMessage(p.getString("title",null) ?: "FreeIPTV",p.getString("message",null).orEmpty())
        }
    }

    fun enable(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("opt_in",on).apply()
        if (!on) clear(ctx)
        sync(ctx.applicationContext)
    }

    private fun fingerprint(input: String) = MessageDigest.getInstance("SHA-256")
        .digest(input.toByteArray()).joinToString("") { "%02x".format(it) }

    // Run on the main thread. Changes while a request is in flight are reconciled on completion.
    fun sync(ctx: Context, rotated: Boolean = false) {
        val app = ctx.applicationContext
        NoticeFeed.schedule(app)
        val p = prefs(app)
        val allowed = wanted(app) && permitted(app)
        val disabled = if (!wanted(app)) MessageStatus.OFF else MessageStatus.BLOCKED
        if (!allowed) { status.value = disabled; clear(app) }
        if (rotated) tokenChanged = true
        if (syncing) return
        if (BuildConfig.BUILD_TYPE != "release" || FirebaseApp.getApps(app).isEmpty()) {
            if (allowed) status.value = if (BuildConfig.BUILD_TYPE == "release") MessageStatus.GITHUB else MessageStatus.LOCAL
            return
        }
        if (GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(app) != ConnectionResult.SUCCESS) {
            if (allowed) status.value = MessageStatus.NO_PLAY_SERVICES
            return
        }
        val fcm = FirebaseMessaging.getInstance()
        if (!allowed && !p.getBoolean("registered",false) && !tokenChanged) {
            fcm.isAutoInitEnabled = false
            return
        }
        syncing = true
        tokenChanged = false
        fun complete(ok: Boolean) {
            syncing = false
            val now = wanted(app) && permitted(app)
            if (ok && !allowed) p.edit().remove("registered").remove("confirmation").apply()
            if (now != allowed || tokenChanged) { sync(app); return }
            status.value = if (!now) disabled else if (ok) MessageStatus.ACTIVE else MessageStatus.RETRY
        }
        if (!allowed) {
            fcm.isAutoInitEnabled = false
            p.edit().remove("confirmation").apply()
            Tasks.whenAll(topics.map { fcm.unsubscribeFromTopic(it) }).addOnCompleteListener { done ->
                if (!done.isSuccessful || (wanted(app) && permitted(app))) complete(false)
                else fcm.deleteToken().addOnCompleteListener { complete(it.isSuccessful) }
            }
            return
        }
        status.value = MessageStatus.CONNECTING
        p.edit().putBoolean("registered",true).apply()
        fcm.isAutoInitEnabled = true
        fcm.token.addOnCompleteListener { task ->
            if (!task.isSuccessful || !wanted(app) || !permitted(app)) {
                complete(false)
                return@addOnCompleteListener
            }
            val signature = fingerprint(task.result + "|" + topics.joinToString() + "|" + BuildConfig.VERSION_CODE)
            if (p.getString("confirmation",null) == signature) {
                complete(true)
                return@addOnCompleteListener
            }
            Tasks.whenAll(topics.map { fcm.subscribeToTopic(it) }).addOnCompleteListener { result ->
                if (result.isSuccessful) p.edit().putString("confirmation",signature).apply()
                complete(result.isSuccessful)
            }
        }
    }

    fun clear(ctx: Context) {
        pending.value = null
        prefs(ctx).edit().remove("title").remove("message").apply()
        NotificationManagerCompat.from(ctx).cancel(ID)
    }

    @android.annotation.SuppressLint("MissingPermission")
    fun accept(ctx: Context, message: RemoteMessage) {
        if (!wanted(ctx) || !permitted(ctx)) return
        val topic = message.from?.removePrefix("/topics/")
        if (message.from?.startsWith("/topics/") == true && topic !in topics) return
        val title = (message.notification?.title ?: message.data["title"]).orEmpty().take(90).ifBlank { "FreeIPTV" }
        val body = (message.notification?.body ?: message.data["body"]).orEmpty().trim().take(550)
        if (body.isBlank()) return
        val id = message.messageId ?: fingerprint(title + body + message.sentTime)
        display(ctx,title,body,id)
    }

    @android.annotation.SuppressLint("MissingPermission")
    internal fun display(ctx: Context, title: String, body: String, id: String) {
        if (!wanted(ctx) || !permitted(ctx)) return
        val p = prefs(ctx)
        if (p.getString("lastId",null) == id) return
        p.edit().putString("lastId",id).putString("title",title).putString("message",body).apply()
        pending.value = ReleaseMessage(title,body)
        val open = Intent(ctx,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(ctx,ID,open,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(ctx,CHANNEL).setSmallIcon(R.drawable.ic_release_notice)
            .setContentTitle(title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_STATUS).setAutoCancel(true).setContentIntent(tap).build()
        try { NotificationManagerCompat.from(ctx).notify(ID,notification) } catch (_: SecurityException) { clear(ctx) }
    }
}

class FreeIptvMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val app = applicationContext
        android.os.Handler(mainLooper).post { ReleaseMessages.sync(app,rotated = true) }
    }
    override fun onMessageReceived(message: RemoteMessage) {
        ReleaseMessages.accept(applicationContext,message)
    }
}
