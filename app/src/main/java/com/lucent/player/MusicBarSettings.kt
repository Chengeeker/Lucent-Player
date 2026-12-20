package com.lucent.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.LucentAction
import dev.chengeeker.lucent.LucentRow
import dev.chengeeker.lucent.review.ReviewAlertDialog
import dev.chengeeker.lucent.review.hapticChange

@Composable
internal fun MusicBarSettings(prefs: AlbumPreferences, report: (String) -> Unit) {
    // Null dismisses the picker. A blank draft intentionally keeps only Home and Library.
    var draft by rememberSaveable { mutableStateOf<String?>(null) }
    LucentRow("悬浮底栏显示内容", prefs.musicDestinations.joinToString(" · ") { it.label },
        Icons.Outlined.ViewWeek, onClick = { draft = prefs.musicShortcuts.encodeMusicShortcuts() })
    val selected = musicShortcutsFrom(draft ?: return)
    val dismiss = { draft = null }
    ReviewAlertDialog(
        onDismissRequest = dismiss,
        // Use the inset-aware Lucent layout so the actions stay reachable on short, wide screens.
        fitKeyboard = true,
        title = { Text("悬浮底栏显示内容") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text("首页和曲库固定显示。最多再选 $maxMusicShortcuts 项，按勾选顺序排列。")
                Spacer(Modifier.height(12.dp))
                musicShortcutOptions.forEach { tab ->
                    val checked = tab in selected
                    val enabled = checked || selected.size < maxMusicShortcuts
                    val colors = MaterialTheme.colorScheme
                    val tint = when {
                        !enabled -> colors.onSurface.copy(alpha = .38f)
                        checked -> colors.primary
                        else -> colors.onSurfaceVariant
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .toggleable(value = checked, enabled = enabled, role = Role.Checkbox,
                            onValueChange = hapticChange { add ->
                                draft = (if (add) selected + tab else selected - tab).encodeMusicShortcuts()
                            }),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(requireNotNull(tab.section).shortcutIcon(checked), null, tint = tint)
                        Text(tab.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                            color = if (enabled) colors.onSurface else tint)
                        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
                    }
                }
            }
        },
        confirmButton = { LucentAction("确定", {
            runCatching { prefs.updateMusicShortcuts(selected) }
                .onSuccess { dismiss() }
                .onFailure { report("无法保存底栏显示内容，请重试。") }
        }) },
        dismissButton = { LucentAction("取消", dismiss, primary = false) },
    )
}
