package com.freeiptv.players.service

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.freeiptv.players.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class UpdateInfo(val versionCode: Int, val versionName: String, val apkUrl: String,
                      val digest: String, val size: Long)

object UpdateChecker {
    const val DEFAULT_UPDATE_URL = "https://api.github.com/repos/Erdinckarabatak/freeiptv-players-/releases/latest"
    private const val REPOSITORY = "https://github.com/Erdinckarabatak/freeiptv-players-/releases"
    private val lock = Mutex()
    private val client by lazy { OkHttpClient.Builder().followSslRedirects(false)
        .callTimeout(150, TimeUnit.SECONDS).build() }

    suspend fun checkForUpdate(): UpdateInfo? = withContext(Dispatchers.IO) {
        if (BuildConfig.BUILD_TYPE == "preview") return@withContext null
        val req = Request.Builder().url(DEFAULT_UPDATE_URL)
            .header("Accept", "application/vnd.github+json").header("Cache-Control","no-cache")
            .header("User-Agent","FreeIPTVPlayers").build()
        client.newCall(req).execute().use { resp ->
            check(resp.isSuccessful)
            val release = JSONObject(requireNotNull(resp.body).string())
            check(!release.optBoolean("prerelease") && !release.optBoolean("draft"))
            val tag = release.getString("tag_name")
            check(tag.matches(Regex("v[0-9]+")))
            val version = tag.drop(1).toInt()
            if (version <= BuildConfig.VERSION_CODE) return@withContext null
            val platform = if (BuildConfig.FLAVOR == "phone") "Telefon" else "TV"
            val expected = "FreeIPTV-$platform-$tag.apk"
            val files = release.getJSONArray("assets")
            val file = (0 until files.length()).map { files.getJSONObject(it) }
                .single { it.getString("name") == expected && it.getString("state") == "uploaded" }
            val url = file.getString("browser_download_url")
            check(url == "$REPOSITORY/download/$tag/$expected")
            val digest = file.getString("digest")
            check(digest.matches(Regex("sha256:[a-f0-9]{64}")))
            val size = file.getLong("size")
            check(size in 1L..268435456L)
            UpdateInfo(version, tag, url, digest, size)
        }
    }

    @Suppress("DEPRECATION")
    private fun verify(context: Context, file: File, info: UpdateInfo) {
        check(file.length() == info.size)
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                sha.update(buffer, 0, n)
            }
        }
        check("sha256:" + sha.digest().joinToString("") { "%02x".format(it) } == info.digest)
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = requireNotNull(pm.getPackageArchiveInfo(file.absolutePath, flags))
        val installed = pm.getPackageInfo(context.packageName, flags)
        fun PackageInfo.signers() = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners?.toSet() else signatures?.toSet()
        fun PackageInfo.version() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
        check(archive.packageName == context.packageName)
        check(archive.version() == info.versionCode.toLong() && archive.version() > installed.version())
        val signers = installed.signers()
        check(!signers.isNullOrEmpty() && signers == archive.signers())
    }

    suspend fun download(context: Context, info: UpdateInfo): File = withContext(Dispatchers.IO) {
        lock.withLock {
            val folder = File(context.cacheDir, "player-updates").apply { mkdirs() }
            val apk = File(folder, "FreeIPTV-${info.versionCode}.apk")
            if (apk.isFile && runCatching { verify(context, apk, info) }.isSuccess) return@withLock apk
            folder.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
            val temp = File(folder, "incoming.apk")
            try {
                val request = Request.Builder().url(info.apkUrl).build()
                client.newCall(request).execute().use { response ->
                    check(response.isSuccessful && response.request.url.isHttps)
                    requireNotNull(response.body).byteStream().use { input ->
                        temp.outputStream().buffered().use { out ->
                            var size = 0L
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                size += n
                                check(size <= info.size)
                                out.write(buffer, 0, n)
                            }
                        }
                    }
                }
                verify(context, temp, info)
                check(temp.renameTo(apk))
                apk
            } finally { temp.delete() }
        }
    }

    fun requestInstall(context: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return false
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".backup", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    fun openRelease(context: Context) {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$REPOSITORY/latest")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
