package com.freeiptv.players

import android.Manifest
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.freeiptv.players.data.BackgroundMode
import com.freeiptv.players.service.SharedPlayerHolder
import com.freeiptv.players.ui.FreeIptvTheme
import com.freeiptv.players.ui.WhatsAppTvApp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var isInPip by mutableStateOf(false)
    private var digitBuffer by mutableStateOf("")
    private var digitJob: Job? = null
    private var committedChannelNumber by mutableStateOf<Int?>(null)
    private var channelStepEvent by mutableStateOf<Pair<Long, Int>?>(null)
    private var sleepJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val isTvDevice = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        if (isTvDevice) {
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permissions = getSharedPreferences("notification_permission", MODE_PRIVATE)
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!permissions.getBoolean("checked", false)) {
                permissions.edit().putBoolean("checked", true).apply()
                if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                    ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
                }
            }
        }
        val app = application as FreeIptvApp

        // Observe Sleep Timer setting and stop playback when timer expires
        lifecycleScope.launch {
            app.prefs.settings.collectLatest { s ->
                sleepJob?.cancel()
                if (s.sleepTimerMinutes > 0) {
                    sleepJob = launch {
                        delay(s.sleepTimerMinutes * 60_000L)
                        SharedPlayerHolder.stopPlayback()
                        app.prefs.setSleepTimer(0)
                    }
                }
            }
        }

        app.cloud.receive(intent.dataString)
        intent.data=null
        setContent {
            FreeIptvTheme {
                com.freeiptv.players.cloud.AccountUI(app.cloud,app.prefs.settings.value.language.name=="EN")
                WhatsAppTvApp(
                    isInPipMode = isInPip,
                    digitOverlay = digitBuffer,
                    jumpToChannelNumber = committedChannelNumber,
                    onChannelJumpHandled = { committedChannelNumber = null },
                    channelStepEvent = channelStepEvent,
                    onChannelStepHandled = { channelStepEvent = null },
                    onRequestPip = { tryEnterPip() },
                    onFullscreenChanged = { isFs ->
                        if (!isTvDevice) {
                            if (isFs) {
                                requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                WindowCompat.setDecorFitsSystemWindows(window, false)
                                WindowInsetsControllerCompat(window, window.decorView).let { ctrl ->
                                    ctrl.hide(WindowInsetsCompat.Type.systemBars())
                                    ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                                }
                            } else {
                                requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                WindowCompat.setDecorFitsSystemWindows(window, true)
                                WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
                            }
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent:android.content.Intent){
        super.onNewIntent(intent)
        (application as FreeIptvApp).cloud.receive(intent.dataString)
        intent.data=null
    }
    override fun onResume() {
        super.onResume()
        (application as FreeIptvApp).cloud.foreground(true)
        com.freeiptv.players.service.ReleaseMessages.sync(applicationContext)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1001) com.freeiptv.players.service.ReleaseMessages.sync(applicationContext)
    }

    private fun tryEnterPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val app = application as FreeIptvApp
        val mode = app.prefs.settings.value.backgroundMode
        val state = SharedPlayerHolder.uiState.value
        val playing = state.isPlaying || state.isBuffering
        if (playing && (mode == BackgroundMode.AUDIO_AND_PIP || mode == BackgroundMode.PIP_ONLY)) {
            tryEnterPip()
        }
    }

    override fun onStop() {
        super.onStop()
        (application as FreeIptvApp).cloud.foreground(false)
        val app = application as FreeIptvApp
        val mode = app.prefs.settings.value.backgroundMode
        // Only stop playback if user explicitly turned OFF background playback
        if ((mode == BackgroundMode.OFF || mode == BackgroundMode.PIP_ONLY) && !isInPip) {
            SharedPlayerHolder.stopPlayback()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPip = isInPictureInPictureMode
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                SharedPlayerHolder.togglePlayPause()
                return true
            }
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MEDIA_NEXT -> {
                channelStepEvent = System.nanoTime() to 1
                return true
            }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                channelStepEvent = System.nanoTime() to -1
                return true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                SharedPlayerHolder.seekBy(15_000L)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                SharedPlayerHolder.seekBy(-15_000L)
                return true
            }
        }
        val digit = when (keyCode) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        if (digit >= 0) {
            if (digitBuffer.length < 4) digitBuffer += digit.toString()
            digitJob?.cancel()
            digitJob = lifecycleScope.launch {
                delay(1400L)
                committedChannelNumber = digitBuffer.toIntOrNull()
                digitBuffer = ""
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}
