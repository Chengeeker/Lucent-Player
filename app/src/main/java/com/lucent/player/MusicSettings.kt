package com.lucent.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.*

internal fun musicSettingsBottomPadding(miniVisible: Boolean) =
    28.dp + selectionBarClearance(miniVisible)

internal enum class MusicPlayerEntry(val mini: Boolean, val expand: Boolean, val label: String, val description: String) {
    MINI(true, false, "留在当前页", "在底部显示迷你播放器"),
    EXPAND(true, true, "打开播放页", "返回后显示迷你播放器"),
    FULL(false, true, "只用完整播放页", "返回后不显示迷你播放器");

    val summary get() = "$label，$description"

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
    title: String, miniVisible: Boolean, onBack: () -> Unit, overscroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    val scrolling = if (overscroll) Modifier.verticalScroll(scroll)
        else Modifier.verticalScroll(scroll, overscrollEffect = null)
    BackdropHost(overlay = { LucentHeader(title, onBack) }) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .then(scrolling)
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
            LucentToggle("后台播放", prefs.musicKeepBackground, prefs::updateMusicKeepBackground,
                "锁屏或切换应用时生效")
            LucentToggle("从最近任务划掉时暂停", prefs.musicStopOnTaskRemoved, prefs::updateMusicStopOnTaskRemoved,
                "同时取消睡眠定时")
            LucentToggle("跳过静音", prefs.musicSkipSilence, prefs::updateMusicSkipSilence,
                "缩短歌曲中的无声停顿")
        }
        MusicGroup("播放页", Icons.Outlined.Album) {
            LucentToggle("播放页保持亮屏", prefs.musicKeepScreenOn, prefs::updateMusicKeepScreenOn,
                "暂停或收起后跟随系统")
            val entry = MusicPlayerEntry.from(prefs.musicMiniPlayer, prefs.musicOpenPlayer)
            MusicChoice("点歌后的界面", entry, MusicPlayerEntry.entries.map { LucentChoice(it, it.label, it.description) },
                summary = entry.summary) {
                prefs.updateMusicPlayerEntry(it.mini, it.expand)
            }
            LucentRow("歌词设置", onClick = onLyrics)
        }
        MusicGroup("外观与歌曲列表", Icons.Outlined.Palette) {
            LucentToggle("列表用文件名代替歌名", prefs.musicListFilename, prefs::updateMusicListFilename)
            LucentToggle("显示「下一首播放」按钮", prefs.musicShowPlayNext, prefs::updateMusicShowPlayNext,
                "仅在可以安排下一首时显示在歌曲旁")
            MusicChoice("播放页封面", prefs.musicRoundCover,
                listOf(LucentChoice(false, "圆角方形"), LucentChoice(true, "圆形")),
                onSelect = prefs::updateMusicRoundCover)
            MusicChoice("播放页进度条", prefs.musicProgressWavy,
                listOf(LucentChoice(false, "直线"), LucentChoice(true, "波浪线")),
                onSelect = prefs::updateMusicProgressWavy)
            if (prefs.musicMiniPlayer) {
                MusicChoice("下滑隐藏迷你播放器后", prefs.musicMiniRecovery,
                    MiniPlayerRecovery.entries.map { LucentChoice(it, it.label, it.description) },
                    summary = prefs.musicMiniRecovery.label, onSelect = prefs::updateMusicMiniRecovery)
            }
        }
    }
}

@Composable
internal fun LyricSettingsPage(prefs: AlbumPreferences, miniVisible: Boolean, onBack: () -> Unit) {
    // Keep the standalone page as steady at the scroll boundary as the in-player lyrics sheet.
    MusicPreferences("歌词设置", miniVisible, onBack, overscroll = false) { MusicLyricSettings(prefs) }
}

// Only offer controls which the source can actually supply. Inspect the original
// lyrics so switching an option off never hides the way to turn it back on.
internal enum class LyricExtra(val label: String, val summary: String) {
    COLOR("多彩歌词", "多彩歌词"), INTERLUDE("前奏与间奏进度", "前奏与间奏"),
    PHONETIC("注音与音译", "注音与音译"), HARMONY("和声歌词", "和声"),
    ANNOTATIONS("段落、演唱者与乐谱提示", "歌曲标注")
}

internal fun LyricDisplayFeatures.extras() = buildList {
    if (hasAccent) add(LyricExtra.COLOR)
    if (hasInterlude) add(LyricExtra.INTERLUDE)
    if (hasPronunciation) add(LyricExtra.PHONETIC)
    if (hasHarmony) add(LyricExtra.HARMONY)
    if (hasAnnotations) add(LyricExtra.ANNOTATIONS)
}

internal val lyricSizePresets = setOf(16, 18, 20, 24, 28, 32, 36, 40)
internal val lyricWeightPresets = mapOf(300 to "细", 400 to "常规", 600 to "半粗", 700 to "粗", 900 to "特粗")

internal fun lyricFontSizes(current: Int, saved: Int? = null) =
    (lyricSizePresets + listOfNotNull(current, saved)).sorted().map { LucentChoice(it, "$it sp") }

internal fun lyricWeights(current: Int, saved: Int? = null) =
    (lyricWeightPresets.keys + listOfNotNull(current, saved)).sorted().map {
        LucentChoice(it, lyricWeightPresets[it] ?: "原有粗细（$it）")
    }

// The player sheet and the settings route expose exactly the same options.
@Composable
internal fun MusicLyricSettings(prefs: AlbumPreferences) {
    val options = prefs.lyricOptions
    val style = options.style.resolved(prefs.pureMusic)
    val music = (LocalContext.current.applicationContext as AlbumApplication).music
    val raw by music.lyrics.collectAsState()
    val extras = remember(raw) { raw.displayFeatures().extras() }
    MusicGroup("歌词显示", Icons.Outlined.Lyrics) {
        LucentToggle("封面下显示歌词", prefs.musicCoverLyrics, prefs::updateMusicCoverLyrics)
        MusicChoice("歌词字号", prefs.musicLyricsFontSize, lyricFontSizes(prefs.musicLyricsFontSize, prefs.savedLyricSize),
            onSelect = prefs::updateMusicLyricsFontSize)
        MusicChoice("逐字高亮", prefs.musicLyricKaraoke,
            MusicKaraokeMode.entries.map { LucentChoice(it, it.label, it.description) },
            onSelect = prefs::updateMusicLyricKaraoke)
        LyricSourceSettings(prefs)
    }
    LucentCard {
        MusicDisclosure("歌词排版", "居中对齐、淡化其他行和歌词粗细") {
            if (style == LyricStyle.IMMERSIVE)
                LucentToggle("居中对齐", options.centered, options::useCenter)
            else LucentToggle("居中对齐", prefs.musicLyricsCenter, prefs::updateMusicLyricsCenter)
            LucentToggle("淡化其他行", prefs.musicLyricsBlur, prefs::updateMusicLyricsBlur)
            MusicChoice("歌词粗细", prefs.musicLyricsWeight, lyricWeights(prefs.musicLyricsWeight, prefs.savedLyricWeight),
                onSelect = prefs::updateMusicLyricsWeight)
        }
        if (extras.isNotEmpty()) {
            MusicDisclosure("歌词附加内容", extras.joinToString("、") { it.summary }) {
                Text("只列出本曲支持的选项，更改对所有歌曲生效。",
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                for (extra in extras) key(extra) {
                    when (extra) {
                        LyricExtra.COLOR -> LucentToggle(extra.label, options.color, options::useColor,
                            "按歌词标记或演唱者为文字着色")
                        LyricExtra.INTERLUDE -> LucentToggle(extra.label, options.interlude, options::useInterlude,
                            "歌词间隔至少 4 秒且空间足够时显示")
                        LyricExtra.PHONETIC -> LucentToggle(extra.label, options.pronunciation, options::usePronunciation)
                        LyricExtra.HARMONY -> LucentToggle(extra.label, options.harmony, options::useHarmony)
                        LyricExtra.ANNOTATIONS -> LucentToggle(extra.label, options.annotations, options::useAnnotations)
                    }
                }
            }
        }
        LyricExtraSettings(prefs)
    }
}

@Composable
internal fun MusicDisclosure(
    title: String, summary: String, animateExpansion: Boolean = true, content: @Composable () -> Unit,
) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    // Restored rows must have their full height on the first measure, or the
    // surrounding scroll state will lose its saved position. Only animate user input.
    var reveal by remember(title) { mutableStateOf(MutableTransitionState(expanded)) }
    val animate = animateExpansion && LocalLucentStyle.current.motion
    fun setOpen(open: Boolean) {
        if (open && !expanded) {
            reveal = MutableTransitionState(!animate).apply { targetState = true }
        }
        expanded = open
    }
    Box(Modifier.fillMaxWidth().lucentClick(role = Role.Button) { setOpen(!expanded) }.semantics {
        stateDescription = if (expanded) "已展开" else "已收起"
        if (expanded) collapse { setOpen(false); true }
        else expand { setOpen(true); true }
    }) {
        LucentRow(title, summary) {
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    // Remove the controls and their space together, even during an interrupted entrance.
    if (expanded && animate) {
        AnimatedVisibility(
            visibleState = reveal,
            enter = expandVertically(animationSpec = tween(180), expandFrom = Alignment.Top),
            exit = ExitTransition.None,
        ) {
            Column(Modifier.fillMaxWidth()) { content() }
        }
    } else if (expanded) content()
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
    title: String, value: T, options: List<LucentChoice<T>>, summary: String? = null, onSelect: (T) -> Unit,
) {
    var choosing by rememberSaveable(title) { mutableStateOf(false) }
    val label = lucentSelectedChoice(value, options)?.label ?: "请选择"
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // In a narrow pane or at large font scales, let the value wrap below the title.
        if (summary != null || maxWidth < 252.dp * LocalDensity.current.fontScale) {
            LucentRow(title, summary ?: label, onClick = { choosing = true })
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
                            if (option.value != value) onSelect(option.value)
                            choosing = false
                        }
                    }
                }
            },
            confirmButton = { LucentAction("取消", { choosing = false }, primary = false) },
        )
    }
}
