package com.freeiptv.players.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SettingsTabs(en: Boolean, current: Int, select: (Int) -> Unit) {
    val titles = if (en) listOf("All", "Playback", "Subtitles", "System")
                 else listOf("Tümü", "Oynatma", "Altyazı", "Sistem")
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        titles.forEachIndexed { i, title ->
            var focused by remember { mutableStateOf(false) }
            val selectedTab = current == i
            Box(Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                .onFocusChanged { focused = it.isFocused }
                .background(if (focused) focusGold else if (selectedTab) focusBlue else GeminiColors.Raised)
                .semantics { selected = selectedTab }.clickable(role = Role.Tab) { select(i) }
                .heightIn(min = 44.dp).padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    color = if (focused) GeminiColors.Ink else GeminiColors.TextMain)
            }
        }
    }
}

@Composable
internal fun PreferenceHeading(title: String) {
    Text(title, color = focusGold, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp))
}

@Composable
internal fun SettingRow(title: String, subtitle: String, badge: String = "", checked: Boolean? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    val action = if (checked == null) Modifier.clickable(onClick = onClick)
        else Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = { onClick() })
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .onFocusChanged { focused = it.isFocused }
            .background(if (focused) focusBlue else GeminiColors.CardBg)
            .border(if (focused) 3.dp else 1.dp, if (focused) focusGold else GeminiColors.Line.copy(alpha = .46f), shape)
            .then(action).heightIn(min = 62.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = GeminiColors.TextMain, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotBlank()) Text(subtitle, color = if (focused) Color.White else Color(0xFFC1CBE0),
                fontSize = 12.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(10.dp))
        if (checked != null) {
            // The row owns the click and accessibility action, so a TV remote only stops here once.
            Switch(checked = checked, onCheckedChange = null, colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF119968),
                checkedBorderColor = Color(0xFF52DEAD), uncheckedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFF57647C), uncheckedBorderColor = Color(0xFF91A1BA)
            ))
        } else {
            Text(badge, color = if (focused) Color.White else Color(0xFFAACEFF), fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 126.dp).clip(RoundedCornerShape(9.dp))
                    .background(Color(0xFF1E314C)).padding(horizontal = 9.dp, vertical = 6.dp))
        }
    }
}

@Composable
internal fun ChoiceSetting(
    title: String, subtitle: String, labels: List<String>, current: Int, en: Boolean, select: (Int) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    SettingRow(title, subtitle, labels.getOrElse(current) { "—" } + "  ›") { open = true }
    if (!open) return
    val focus = remember { FocusRequester() }
    AlertDialog(onDismissRequest = { open = false }, containerColor = GeminiColors.Panel,
        title = { Text(title, color = GeminiColors.TextMain, fontSize = 19.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                labels.forEachIndexed { i, label ->
                    val active = current == i
                    Box(if (active) Modifier.focusRequester(focus) else Modifier) {
                        SettingRow(label, "", if (active) "✓" else "›") {
                            open = false
                            if (!active) select(i)
                        }
                    }
                }
            }
            LaunchedEffect(Unit) { if (tvMode && current in labels.indices) focus.requestFocus() }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(if (en) "Cancel" else "Vazgeç") } })
}
