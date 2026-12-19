package com.freeiptv.players.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Base64
import com.freeiptv.players.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Only signed FreeIPTV announcements and Android client configuration. No executable content. */
object NoticeFeed {
    private const val URL = "https://erdinckarabatak.github.io/freeiptv-players-/indir/notifications-v1.json"
    private const val PUBLIC_KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEjENNk6pCkkQnHFbxzYU1IVyIyPL74mzofXkRdiVmbc4RD/QA6ZHHuUqi35lwb0d4J7lc7i53dW3liaSz5gIL4A=="
    private const val ID = 8202
    private const val HOUR = 3600000L
    private val fetching = AtomicBoolean()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client by lazy {
        OkHttpClient.Builder().followRedirects(false).callTimeout(18,TimeUnit.SECONDS).build()
    }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("notice_feed_v1",Context.MODE_PRIVATE)
    private fun enabled(ctx: Context) = ReleaseMessages.wanted(ctx) && ReleaseMessages.permitted(ctx)
    private fun decode(raw: String): ByteArray = Base64.decode(raw,Base64.NO_WRAP)
    private val publicKey by lazy {
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decode(PUBLIC_KEY)))
    }
    private fun authenticated(raw: String): JSONObject {
        require(raw.length in 100..32768)
        val envelope = JSONObject(raw)
        val payload = decode(envelope.getString("payload"))
        val check = Signature.getInstance("SHA256withECDSA")
        check.initVerify(publicKey)
        check.update(payload)
        require(check.verify(decode(envelope.getString("signature"))))
        val data = JSONObject(payload.toString(Charsets.UTF_8))
        require(data.getString("app") == "freeiptv-players" && data.getInt("schema") == 1)
        return data
    }

    private fun link(ctx: Context, data: JSONObject) {
        if (BuildConfig.BUILD_TYPE != "release" || !enabled(ctx) || FirebaseApp.getApps(ctx).isNotEmpty()) return
        val configs = data.optJSONObject("android") ?: return
        val cfg = configs.getJSONObject(ctx.packageName)
        val project = cfg.getString("project")
        val sender = cfg.getString("sender")
        val appId = cfg.getString("appId")
        val clientKey = cfg.getString("apiKey")
        require(project.matches(Regex("free-?iptv[a-z0-9-]{0,22}")))
        require(sender.matches(Regex("[0-9]{5,20}")) && appId.startsWith("1:" + sender + ":android:"))
        require(clientKey.matches(Regex("AIza[A-Za-z0-9_-]{35}")))
        FirebaseApp.initializeApp(ctx,FirebaseOptions.Builder()
            .setProjectId(project).setGcmSenderId(sender)
            .setApiKey(clientKey).setApplicationId(appId).build())
    }

    fun cached(ctx: Context) {
        if (BuildConfig.BUILD_TYPE != "release" || !enabled(ctx)) return
        val raw = prefs(ctx).getString("config",null) ?: return
        runCatching { link(ctx,authenticated(raw)) }
    }

    fun schedule(ctx: Context) {
        if (BuildConfig.BUILD_TYPE != "release") return
        val app = ctx.applicationContext
        val js = app.getSystemService(JobScheduler::class.java)
        if (!enabled(app)) {
            runCatching { js.cancel(ID) }
            return
        }
        runCatching {
            if (js.getPendingJob(ID) == null) {
                js.schedule(JobInfo.Builder(ID,ComponentName(app,NoticeJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(6*HOUR).build())
            }
        }
        if (System.currentTimeMillis() - prefs(app).getLong("last",0L) !in 0L..(HOUR / 4))
            scope.launch { refresh(app) }
    }

    suspend fun refresh(ctx: Context) {
        if (!enabled(ctx) || !fetching.compareAndSet(false,true)) return
        try {
            val raw = withContext(Dispatchers.IO) {
                val request = Request.Builder().url(URL).header("Cache-Control","no-cache").build()
                client.newCall(request).execute().use { response ->
                    check(response.isSuccessful)
                    val body = requireNotNull(response.body)
                    require(body.contentLength() <= 32768)
                    val src = body.source()
                    require(!src.request(32769L))
                    src.readUtf8()
                }
            }
            if (enabled(ctx)) applyEnvelope(ctx,raw)
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* Network and invalid envelopes never interrupt playback. */ }
        finally { fetching.set(false) }
    }

    internal fun applyEnvelope(ctx: Context, raw: String) {
        val data = authenticated(raw)
        val p = prefs(ctx)
        val sequence = data.getLong("revision")
        require(sequence >= p.getLong("revision",0L))
        if (!enabled(ctx)) return
        val before = FirebaseApp.getApps(ctx).isEmpty()
        if (data.has("android")) {
            link(ctx,data)
            if (BuildConfig.BUILD_TYPE == "release") p.edit().putString("config",raw).apply()
        }
        p.edit().putLong("revision",sequence).putLong("last",System.currentTimeMillis()).apply()
        if (before && FirebaseApp.getApps(ctx).isNotEmpty()) ReleaseMessages.sync(ctx)
        val notice = data.optJSONObject("notice") ?: return
        if (notice.getString("target") !in ReleaseMessages.topics) return
        if (System.currentTimeMillis()/1000L !in notice.getLong("start")..notice.getLong("end")) return
        if (sequence <= p.getLong("shown",0L)) return
        val title = notice.getString("title").trim().take(90).ifBlank { "FreeIPTV" }
        val text = notice.getString("body").trim().take(550)
        if (text.isEmpty()) return
        ReleaseMessages.display(ctx,title,text,"feed-" + sequence)
        p.edit().putLong("shown",sequence).apply()
    }
}

class NoticeJob : JobService() {
    private var task: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        task = CoroutineScope(Dispatchers.Main).launch {
            try { NoticeFeed.refresh(applicationContext) }
            finally { if (isActive) jobFinished(params,false) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return false
    }
}
