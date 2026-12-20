package com.lucent.player

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.*
import dev.chengeeker.lucent.review.hapticClick
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

internal enum class MusicTool(val title: String) {
    TIMER("睡眠定时"), SOUND("播放工具"), LYRICS("歌词设置")
}

// Keep the source timestamps intact, including any embedded LRC offset.
// A positive correction makes lyrics appear earlier and seeks earlier by the same amount.
internal fun lyricClock(playbackMs: Long, offsetMs: Int): Long = playbackMs + offsetMs
internal fun lyricSeek(lineMs: Long, offsetMs: Int): Long = (lineMs - offsetMs).coerceAtLeast(0L)

internal fun MusicLyrics.forDisplay(showTranslation: Boolean): MusicLyrics = when {
    showTranslation -> this
    plainTranslationRows.isNotEmpty() -> copy(
        plain = plain.lineSequence().filterIndexed { i, _ -> i !in plainTranslationRows }.joinToString("\n"),
        plainTranslationRows = emptySet(),
    )
    lines.none { it.translation.isNotEmpty() } -> this
    else -> copy(lines = lines.map { if (it.translation.isEmpty()) it else it.copy(translation = "") })
}

@Composable
internal fun MusicScreenAwake(active: Boolean) {
    if (!active) return
    val view = LocalView.current
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
}

internal fun timerLabel(timer: SleepTimerState, nowMs: Long): String {
    if (timer.waitingForEnd) return "本曲结束后暂停"
    val seconds = ((timer.deadlineMs - nowMs).coerceAtLeast(0L) + 999) / 1000
    return "定时 %d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
internal fun PlayerTimerTitle(timer: SleepTimerState?) {
    val title = if (timer == null) "正在播放" else {
        val now by produceState(SystemClock.elapsedRealtime(), timer) {
            do {
                value = SystemClock.elapsedRealtime()
                if (timer.waitingForEnd || value >= timer.deadlineMs) break
                delay((timer.deadlineMs - value - 1) % 1000 + 1)
            } while (true)
        }
        timerLabel(timer, now)
    }
    Text(title, style = MaterialTheme.typography.labelMedium,
        color = if (timer == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicToolSheet(
    tool: MusicTool, music: LucentPlayerMusicPlayback, prefs: AlbumPreferences, dismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        MusicToolPanel(tool, dismiss) {
            when (tool) {
                MusicTool.TIMER -> SleepTimerControls(music, dismiss)
                MusicTool.SOUND -> MusicSoundControls(music)
                MusicTool.LYRICS -> MusicLyricSettings(prefs)
            }
        }
    }
}

// Keep the sheet's native drag gesture on the handle and title. At either end of
// the lyrics list, leftover deltas and fling velocity must not move the sheet.
private object LyricScrollBoundary : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(0f, available.y)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) =
        Velocity(0f, available.y)
}

@Composable
internal fun ColumnScope.MusicToolPanel(
    tool: MusicTool, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(tool.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        IconButton(onClick = hapticClick(dismiss)) { Icon(Icons.Rounded.Close, "关闭") }
    }
    // The expanded sheet anchor depends on its measured height. Give lyrics a stable
    // viewport below the handle and title, even as new rows arrive or expand.
    val scroll = rememberScrollState()
    val viewport = if (tool == MusicTool.LYRICS) {
        Modifier.heightIn(max = 800.dp).fillMaxHeight(.9f)
            .nestedScroll(LyricScrollBoundary).verticalScroll(scroll, overscrollEffect = null)
    } else Modifier.weight(1f, fill = false).verticalScroll(scroll)
    Column(Modifier.fillMaxWidth().then(viewport)
        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp), content = content)
}

@Composable
private fun SleepTimerControls(music: LucentPlayerMusicPlayback, dismiss: () -> Unit) {
    val timer = music.sleepTimer
    var minutes by rememberSaveable { mutableIntStateOf(15) }
    var finish by rememberSaveable { mutableStateOf(timer?.finishTrack ?: true) }
    if (timer != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                PlayerTimerTitle(timer)
                if (!timer.waitingForEnd) Text(if (timer.finishTrack) "到时播完当前歌曲" else "到时立即暂停",
                    style = MaterialTheme.typography.bodySmall)
            }
            LucentAction("取消定时", { music.cancelSleepTimer(); dismiss() }, primary = false)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MusicAdjustment("时长", minutes, 1..120, { "$it 分钟" }) { minutes = it }
        MusicPresets(listOf(15, 30, 45, 60), minutes, { "$it 分钟" }) { minutes = it }
    }
    LucentCard {
        LucentToggle("到时播完当前歌曲", finish, { finish = it })
    }
    var failed by remember { mutableStateOf(false) }
    if (failed) Text("请先播放一首歌曲，再开启定时。", color = MaterialTheme.colorScheme.error)
    LucentAction(if (timer == null) "开始定时" else "重新计时", {
        music.startSleepTimer(minutes, finish)
        if (music.sleepTimer == null) failed = true else dismiss()
    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp))
}

@Composable
private fun MusicSoundControls(music: LucentPlayerMusicPlayback) {
    val state by music.state.collectAsState()
    val tools = (LocalContext.current.applicationContext as AlbumApplication).playbackTools
    val scope = rememberCoroutineScope()
    val speed = (state.speed * 100).roundToInt().coerceIn(50, 200)
    val label: (Int) -> String = { "${it / 100f}×" }
    val setSpeed: (Int) -> Unit = { scope.launch { music.setSpeed(it / 100f) } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MusicAdjustment("播放速度", speed, 50..200, label, step = tools.step, onChange = setSpeed)
        MusicPresets(listOf(50, 75, 100, 125, 150, 200), speed, label, setSpeed)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("步长", style = MaterialTheme.typography.labelLarge)
            Box(Modifier.weight(1f)) {
                MusicPresets(listOf(5, 1), tools.step, label, tools::chooseStep)
            }
        }
    }
    MusicAdjustment("音调", music.pitchSemitones, -12..12, {
        when {
            it == 0 -> "原调"
            it > 0 -> "+$it 半音"
            else -> "$it 半音"
        }
    }) { scope.launch { music.setPitchSemitones(it) } }
    LucentAction("恢复原速和原调", {
        scope.launch { music.setSpeed(1f); music.setPitchSemitones(0) }
    }, modifier = Modifier.fillMaxWidth(), primary = false,
        enabled = speed != 100 || music.pitchSemitones != 0)
    DisposableEffect(tools) {
        onDispose { tools.previewVolume(tools.volumePercent) }
    }
    MusicAdjustment("应用音量", tools.volumePercent, 0..100, { "$it%" },
        onReset = { tools.saveVolume(100) }, resetValue = 100, resetLabel = "恢复应用音量",
        onPreview = tools::previewVolume, onChange = tools::saveVolume)
    state.current?.let { LoopControls(music, tools, it.scopeId) }
}

internal fun loopTime(ms: Long): String {
    val time = ms.coerceAtLeast(0)
    return String.format(Locale.ROOT, "%d:%02d.%d", time / 60000, time / 1000 % 60, time / 100 % 10)
}

@Composable
private fun LoopControls(music: LucentPlayerMusicPlayback, tools: LocalPlaybackTools, trackId: String) {
    val position by music.position.collectAsState()
    val duration by music.duration.collectAsState()
    val scope = rememberCoroutineScope()
    val loop = tools.marks?.takeIf { it.trackId == trackId }
    var error by remember(trackId, loop) { mutableStateOf<String?>(null) }
    var draft by remember(trackId) { mutableStateOf<Long?>(null) }
    val now = draft ?: position
    val hint = when {
        music.sleepTimer?.waitingForEnd == true -> "定时已到，本曲结束后暂停"
        loop == null -> "在播放进度上标记相距至少一秒的两个位置。"
        loop.bMs == null -> "起点 A  ${loopTime(loop.aMs)} · 设置 B 后开始循环"
        else -> "循环中  ${loopTime(loop.aMs)} – ${loopTime(loop.bMs)}"
    }
    LucentCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("A–B 循环", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(loopTime(now), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            if (duration > 0) Slider(
                value = now.coerceIn(0, duration).toFloat(), valueRange = 0f..duration.toFloat(),
                onValueChange = { draft = it.toLong() },
                onValueChangeFinished = {
                    draft?.let { target ->
                        scope.launch { if (music.state.value.current?.scopeId == trackId) music.seek(target) }
                    }
                    draft = null
                    error = null
                },
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "定位循环片段"
                    stateDescription = loopTime(now)
                },
            )
            Text(error ?: hint, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall,
                color = if (error == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val canMark = music.sleepTimer?.waitingForEnd != true
                if (loop == null) {
                    LucentAction("标记起点 A", { error = tools.mark(trackId, true) },
                        Modifier.weight(1f).heightIn(min = 48.dp), enabled = canMark)
                } else {
                    LucentAction(if (loop.bMs == null) "清除起点" else "停止循环", { tools.clearLoop() },
                        Modifier.weight(1f).heightIn(min = 48.dp), primary = false)
                    val restart = loop.bMs != null
                    LucentAction(if (restart) "重设 A" else "标记 B", { error = tools.mark(trackId, restart) },
                        Modifier.weight(1f).heightIn(min = 48.dp), enabled = canMark)
                }
            }
        }
    }
}

internal fun lyricOffsetLabel(offsetMs: Int): String {
    if (offsetMs == 0) return "同步"
    val seconds = kotlin.math.abs(offsetMs) / 1000f
    return (if (offsetMs > 0) "提前" else "延后") + " $seconds 秒"
}

@Composable
internal fun LyricOffsetSetting(prefs: AlbumPreferences) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        // Keep sub-step offsets from older preferences readable and resettable.
        MusicAdjustment("全局歌词时间", prefs.musicLyricOffsetMs, -5000..5000, ::lyricOffsetLabel,
            onReset = { prefs.updateMusicLyricOffsetMs(0) }, step = 100, onChange = prefs::updateMusicLyricOffsetMs)
    }
}

// Only volume previews changes during a drag. Persist the final value once.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MusicAdjustment(
    title: String, value: Int, range: IntRange, label: (Int) -> String,
    onReset: (() -> Unit)? = null, resetValue: Int = 0, resetLabel: String = "重置歌词时间",
    step: Int = 1, onPreview: ((Int) -> Unit)? = null, onChange: (Int) -> Unit,
) {
    var draft by remember(value) { mutableStateOf<Int?>(null) }
    val current = draft ?: value
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(label(current), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            if (onReset != null) {
                IconButton(onClick = hapticClick(onReset), enabled = current != resetValue) {
                    Icon(Icons.Rounded.Restore, resetLabel)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = hapticClick { onChange((current - step).coerceIn(range)) }, enabled = current > range.first) {
                Icon(Icons.Rounded.Remove, "减少$title")
            }
            Slider(value = current.toFloat(), valueRange = range.first.toFloat()..range.last.toFloat(),
                steps = if (step == 1) range.last - range.first - 1 else 0,
                track = { SliderDefaults.Track(sliderState = it, drawTick = { _, _ -> }) },
                modifier = Modifier.weight(1f).semantics {
                    contentDescription = title
                    stateDescription = label(current)
                },
                onValueChange = {
                    val next = ((it / step).roundToInt() * step).coerceIn(range)
                    if (draft != next) onPreview?.invoke(next)
                    draft = next
                },
                onValueChangeFinished = { draft?.let(onChange); draft = null })
            IconButton(onClick = hapticClick { onChange((current + step).coerceIn(range)) }, enabled = current < range.last) {
                Icon(Icons.Rounded.Add, "增加$title")
            }
        }
    }
}

// Pick a divisor so the last line never has an orphan preset. Reserve the
// checkmark width even before selection, including at larger font scales.
internal fun musicPresetColumns(count: Int, widthDp: Float, fontScale: Float): Int {
    val minWidth = 36f + 50f * fontScale
    return (count downTo 1).firstOrNull { columns ->
        count % columns == 0 && columns * minWidth + (columns - 1) * 8f <= widthDp
    } ?: 1
}

@Composable
private fun MusicPresets(
    values: List<Int>, current: Int, label: (Int) -> String, onChange: (Int) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = musicPresetColumns(values.size, maxWidth.value, LocalDensity.current.fontScale)
        val colors = MaterialTheme.colorScheme
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            values.chunked(columns).forEach { items ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items.forEach { item ->
                        val selected = current == item
                        Surface(
                            selected = selected, onClick = hapticClick { onChange(item) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { role = Role.RadioButton },
                            shape = MaterialTheme.shapes.medium,
                            color = if (selected) colors.primaryContainer else colors.surfaceContainerHigh,
                            contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
                        ) {
                            Row(Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                if (selected) {
                                    Icon(Icons.Rounded.Check, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(label(item), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}
