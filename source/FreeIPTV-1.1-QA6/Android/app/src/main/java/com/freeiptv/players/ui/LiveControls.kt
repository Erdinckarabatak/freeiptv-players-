package com.freeiptv.players.ui

import android.view.KeyEvent
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** Lives inside the player only, leaving D-pad navigation in channel lists intact. */
@Composable
internal fun BoxScope.LiveControls(
    visible: Boolean,
    fullscreen: Boolean,
    canStep: Boolean,
    onWake: () -> Unit,
    onToggle: () -> Unit,
    onReload: () -> Unit,
    onStep: (Int) -> Unit,
    channelDialogOpen: Boolean = false,
    onOpenChannels: (() -> Unit)? = null
) {
    val surface = remember { FocusRequester() }
    val refresh = remember { FocusRequester() }
    var controlsFocused by remember { mutableStateOf(false) }
    var focusRefresh by remember { mutableStateOf(false) }
    var returnToSurface by remember { mutableStateOf(false) }

    LaunchedEffect(fullscreen, channelDialogOpen) {
        if (fullscreen && !channelDialogOpen) surface.requestFocus()
    }
    LaunchedEffect(visible, focusRefresh) {
        if (visible && focusRefresh) {
            refresh.requestFocus()
            focusRefresh = false
        } else if (!visible && (returnToSurface || fullscreen)) {
            surface.requestFocus()
            returnToSurface = false
        }
    }
    // Ignore drags entirely. Consume after touch slop so a swipe cannot trigger
    // the single-tap fullscreen/play-pause action either.
    Box(Modifier.fillMaxSize().pointerInput(Unit){
        detectDragGestures {change,_->change.consume()}
    }.focusRequester(surface)
        .onPreviewKeyEvent { key ->
            val e = key.nativeKeyEvent
            if (e.keyCode !in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A)) return@onPreviewKeyEvent false
            // Act on key-up so the same press cannot also activate Refresh.
            if (e.action == KeyEvent.ACTION_UP) {
                onWake()
                if (!fullscreen) onToggle()
                else if (onOpenChannels != null) onOpenChannels()
                else focusRefresh = true
            }
            true
        }
        .clickable(role = Role.Button, onClickLabel = "Yayın kontrolleri") {
            if (visible || !fullscreen) onToggle()
            onWake()
        })
    if (!visible) return

    Row(
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)
            .clip(RoundedCornerShape(32.dp)).background(Color(0xDB0E111B))
            .border(1.dp, Color(0x80F5C76B), RoundedCornerShape(32.dp))
            .onFocusChanged {
                controlsFocused = it.hasFocus
                if (it.hasFocus) onWake()
            }
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown) onWake()
                false
            }
            .focusGroup()
            .padding(horizontal = 6.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (onOpenChannels != null) {
            var focused by remember { mutableStateOf(false) }
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .background(if (focused) Color(0xFFFFD166) else Color.Transparent)
                    .onFocusChanged { focused = it.isFocused }
                    .clickable(role = Role.Button, onClick = onOpenChannels),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.List, contentDescription = "Kanallar",
                    tint = if (focused) Color(0xFF0E111B) else Color.White,
                    modifier = Modifier.size(26.dp))
            }
        }
        listOf(-1, 0, 1).forEach { delta ->
            val enabled = delta == 0 || canStep
            var focused by remember { mutableStateOf(false) }
            val gold = Color(0xFFF5C76B)
            val label = when (delta) { -1 -> "Önceki kanal"; 0 -> "Yayını yenile"; else -> "Sonraki kanal" }
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .background(if (focused) gold else Color.Transparent)
                    .then(if (delta == 0) Modifier.focusRequester(refresh) else Modifier)
                    .onFocusChanged { focused = it.isFocused }
                    .clickable(enabled = enabled, role = Role.Button) {
                        onWake()
                        if (delta == 0) onReload() else onStep(delta)
                    }, contentAlignment = Alignment.Center
            ) {
                Icon(
                    when (delta) {
                        -1 -> Icons.Rounded.SkipPrevious
                        0 -> Icons.Rounded.Refresh
                        else -> Icons.Rounded.SkipNext
                    },
                    contentDescription = label,
                    tint = when {
                        !enabled -> Color.Gray
                        focused -> Color(0xFF0E111B)
                        delta == 0 -> gold
                        else -> Color.White
                    }, modifier = Modifier.size(27.dp)
                )
            }
        }
    }
    SideEffect { returnToSurface = controlsFocused }
}
