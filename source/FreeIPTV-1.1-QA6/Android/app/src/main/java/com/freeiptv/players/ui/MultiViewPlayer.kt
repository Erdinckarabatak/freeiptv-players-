package com.freeiptv.players.ui

import android.util.TypedValue
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.freeiptv.players.data.AspectMode
import com.freeiptv.players.data.SubtitleColor
import com.freeiptv.players.data.SubtitleSize

@OptIn(UnstableApi::class)
@Composable
fun SinglePlayerSurface(
    player: ExoPlayer,
    aspectMode: AspectMode,
    subtitleSize: SubtitleSize = SubtitleSize.MEDIUM,
    subtitleColor: SubtitleColor = SubtitleColor.WHITE,
    subtitleBackground: Boolean = true,
    modifier: Modifier = Modifier
) {
    fun shouldKeepScreenOn() = player.playWhenReady &&
        (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_READY) &&
        player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE

    var keepDisplayAwake by remember(player) { mutableStateOf(shouldKeepScreenOn()) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                keepDisplayAwake = shouldKeepScreenOn()
            }
        }
        player.addListener(listener)
        keepDisplayAwake = shouldKeepScreenOn()
        onDispose { player.removeListener(listener) }
    }
    val resizeMode = when (aspectMode) {
        AspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        AspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        AspectMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        AspectMode.RATIO_4_3 -> AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT
    }
    val captionStyle = remember(subtitleColor, subtitleBackground) {
        CaptionStyleCompat(
            subtitleColor.argb,
            if (subtitleBackground) android.graphics.Color.argb(175, 11, 13, 20) else android.graphics.Color.TRANSPARENT,
            android.graphics.Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
            android.graphics.Color.BLACK,
            null
        )
    }
    AndroidView(
        modifier = modifier.background(Color.Black),
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                if (tvMode) {
                    isFocusable = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                }
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                setKeepContentOnPlayerReset(false)
                setBackgroundColor(android.graphics.Color.BLACK)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                this.player = player
                this.resizeMode = resizeMode
                subtitleView?.setStyle(captionStyle)
                subtitleView?.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, subtitleSize.sp)
            }
        },
        update = { view ->
            if (view.player !== player) view.player = player
            view.keepScreenOn = keepDisplayAwake
            view.resizeMode = resizeMode
            view.subtitleView?.setStyle(captionStyle)
            view.subtitleView?.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, subtitleSize.sp)
        }
    )
}
