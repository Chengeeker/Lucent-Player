package com.lucent.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.*

internal fun musicSettingsBottomPadding(miniVisible: Boolean) =
    28.dp + selectionBarClearance(miniVisible)

internal enum class MusicPlayerEntry(val mini: Boolean, val expand: Boolean, val label: String, val description: String) {
    MINI(true, false, "显示迷你播放器", "留在当前页面继续选歌"),
    EXPAND(true, true, "展开播放页", "收起后显示迷你播放器"),
    FULL(false, true, "只用完整播放页", "收起后不显示迷你播放器");

    companion object {
        // Older versions retained the expand preference even when the mini-player was disabled.
        fun from(mini: Boolean, expand: Boolean) = when {
            !mini -> FULL
            expand -> EXPAND
            else -> MINI
        }
    }
}

@Composable
private fun MusicPreferences(
    title: String, miniVisible: Boolean, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    BackdropHost(overlay = { LucentHeader(title, onBack) }) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 72.dp, bottom = musicSettingsBottomPadding(miniVisible)),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun MusicSettingsPage(
    prefs: AlbumPreferences, miniVisible: Boolean, onBack: () -> Unit, onLyrics: () -> Unit,
) {
    MusicPreferences("音乐播放器", miniVisible, onBack) {
        MusicGroup("播放", Icons.Outlined.Headphones) {
            LucentToggle("后台播放", prefs.musicKeepBackground, prefs::updateMusicKeepBackground)
            LucentToggle("划掉应用时暂停", prefs.musicStopOnTaskRemoved, prefs::updateMusicStopOnTaskRemoved,
                "同时取消睡眠定时")
            LucentToggle("跳过静音", prefs.musicSkipSilence, prefs::updateMusicSkipSilence)
        }
        MusicGroup("播放页", Icons.Outlined.Album) {
            LucentToggle("播放时保持亮屏", prefs.musicKeepScreenOn, prefs::updateMusicKeepScreenOn)
            val entry = MusicPlayerEntry.from(prefs.musicMiniPlayer, prefs.musicOpenPlayer)
            MusicChoice("点歌时", entry, MusicPlayerEntry.entries.map { LucentChoice(it, it.label, it.description) }) {
                if (it != entry) prefs.updateMusicPlayerEntry(it.mini, it.expand)
            }
            LucentRow("歌词设置", onClick = onLyrics)
        }
        LucentCard {
            MusicDisclosure("外观与歌曲列表", if (prefs.musicMiniPlayer)
                "封面、进度条、迷你播放器和列表选项" else "封面、进度条、歌曲标题和下一首按钮") {
                LucentToggle("用文件名作标题", prefs.musicListFilename, prefs::updateMusicListFilename)
                LucentToggle("显示「下一首播放」", prefs.musicShowPlayNext, prefs::updateMusicShowPlayNext)
                MusicChoice("封面形状", prefs.musicRoundCover,
                    listOf(LucentChoice(false, "圆角方形"), LucentChoice(true, "圆形")),
                    prefs::updateMusicRoundCover)
                MusicChoice("进度条", prefs.musicProgressWavy,
                    listOf(LucentChoice(false, "直线"), LucentChoice(true, "波浪线")),
                    prefs::updateMusicProgressWavy)
                if (prefs.musicMiniPlayer) {
                    MusicChoice("迷你播放器收起后恢复", prefs.musicMiniRecovery,
                        MiniPlayerRecovery.entries.map { LucentChoice(it, it.label, it.description) },
                        prefs::updateMusicMiniRecovery)
                }
            }
        }
    }
}

@Composable
internal fun LyricSettingsPage(prefs: AlbumPreferences, miniVisible: Boolean, onBack: () -> Unit) {
    MusicPreferences("歌词设置", miniVisible, onBack) { MusicLyricSettings(prefs) }
}

// The player sheet and the settings route expose exactly the same options.
@Composable
internal fun MusicLyricSettings(prefs: AlbumPreferences) {
    val options = prefs.lyricOptions
    val style = options.style.resolved(prefs.pureMusic)
    MusicGroup("歌词显示", Icons.Outlined.Lyrics) {
        LucentToggle("封面下显示歌词", prefs.musicCoverLyrics, prefs::updateMusicCoverLyrics)
        LucentToggle("显示译文", prefs.musicShowTranslation, prefs::updateMusicShowTranslation)
        MusicChoice("字号", prefs.musicLyricsFontSize,
            listOf(16, 18, 20, 24, 28, 32, 36, 40).map { LucentChoice(it, "$it sp") },
            prefs::updateMusicLyricsFontSize)
        MusicChoice("逐字高亮", prefs.musicLyricKaraoke,
            MusicKaraokeMode.entries.map { LucentChoice(it, it.label, it.description) },
            prefs::updateMusicLyricKaraoke)
        LyricSourceSettings(prefs)
    }
    LucentCard {
        MusicDisclosure("排版与效果", if (style == LyricStyle.PICTURE) "字重、多彩歌词和间奏进度"
            else "字重、对齐、行间淡化和多彩歌词") {
            if (style != LyricStyle.PICTURE) {
                if (style == LyricStyle.IMMERSIVE)
                    LucentToggle("居中对齐", options.centered, options::useCenter)
                else LucentToggle("居中对齐", prefs.musicLyricsCenter, prefs::updateMusicLyricsCenter)
                LucentToggle("淡化其他行", prefs.musicLyricsBlur, prefs::updateMusicLyricsBlur)
            }
            LucentToggle("多彩歌词", options.color, options::useColor, "使用歌词配色或按演唱者区分颜色")
            LucentToggle("间奏进度", options.interlude, options::useInterlude)
            MusicChoice("字重", prefs.musicLyricsWeight,
                (100..900 step 100).map { LucentChoice(it, it.toString()) },
                prefs::updateMusicLyricsWeight)
        }
        MusicDisclosure("歌词标注", "注音、和声、演唱者与乐谱提示") {
            LucentToggle("注音与音译", options.pronunciation, options::usePronunciation)
            LucentToggle("和声歌词", options.harmony, options::useHarmony)
            LucentToggle("段落、演唱者与乐谱提示", options.annotations, options::useAnnotations)
        }
        LyricExtraSettings(prefs)
    }
}

@Composable
internal fun MusicDisclosure(title: String, summary: String, content: @Composable () -> Unit) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().lucentClick(role = Role.Button) { expanded = !expanded }.semantics {
        stateDescription = if (expanded) "已展开" else "已收起"
        if (expanded) collapse { expanded = false; true }
        else expand { expanded = true; true }
    }) {
        LucentRow(title, summary) {
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    // Remove hidden controls from both keyboard focus and hit testing immediately.
    if (expanded) content()
}

@Composable
internal fun MusicGroup(title: String, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.padding(horizontal = 16.dp).semantics { heading() },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
        LucentCard(content = content)
    }
}

@Composable
internal fun <T> MusicChoice(
    title: String, value: T, options: List<LucentChoice<T>>, onSelect: (T) -> Unit,
) {
    var choosing by rememberSaveable(title) { mutableStateOf(false) }
    val label = lucentSelectedChoice(value, options)?.label ?: "请选择"
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // In a narrow pane or at large font scales, let the value wrap below the title.
        if (maxWidth < 252.dp * LocalDensity.current.fontScale) {
            LucentRow(title, label, onClick = { choosing = true })
        } else {
            LucentRow(title, onClick = { choosing = true }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (choosing && !LocalLyricsLocked.current) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(title) },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()).selectableGroup()) {
                    options.forEach { option ->
                        LucentOptionRow(option.label, option.value == value, option.description) {
                            onSelect(option.value)
                            choosing = false
                        }
                    }
                }
            },
            confirmButton = { LucentAction("取消", { choosing = false }, primary = false) },
        )
    }
}
