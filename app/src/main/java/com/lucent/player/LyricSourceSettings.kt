package com.lucent.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.*
import dev.chengeeker.lucent.review.ReviewAlertDialog
import dev.chengeeker.lucent.review.hapticClick
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalLyricsLocked = compositionLocalOf { false }

private class LyricDocumentPicker : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@Composable
internal fun LyricSourceSettings(prefs: AlbumPreferences) {
    val app = LocalContext.current.applicationContext as AlbumApplication
    val state by app.music.state.collectAsState()
    val track = state.current
    val options = prefs.lyricOptions
    MusicChoice("歌词样式", options.style, listOf(
        LucentChoice(LyricStyle.AUTO, "自动", "音乐专属模式使用沉浸，其余使用经典"),
        LucentChoice(LyricStyle.CLASSIC, "经典", "逐行显示，切歌后回到封面"),
        LucentChoice(LyricStyle.IMMERSIVE, "沉浸", "突出当前行，切歌时留在歌词页"),
    ), summary = if (options.style == LyricStyle.AUTO) "自动 · 当前为${options.style.resolved(prefs.pureMusic).label}" else null,
        onSelect = options::setMode)
    if (track != null) LucentRow("管理本曲歌词", track.title, onClick = LocalOpenLyrics.current)
}

@Composable
internal fun LyricExtraSettings(prefs: AlbumPreferences) {
    val app = LocalContext.current.applicationContext as AlbumApplication
    val options = prefs.lyricOptions
    MusicDisclosure("歌词时间与来源", "所有歌曲的歌词时间、查找顺序和目录") {
        LyricOffsetSetting(prefs)
        MusicChoice("自动查找顺序", options.order, listOf(
            LucentChoice(LyricOrder.LOCAL, "同名文件优先", "先找歌曲旁的歌词，再找已选目录，最后用内嵌歌词"),
            LucentChoice(LyricOrder.EMBEDDED, "内嵌歌词优先", "歌曲没有内嵌歌词时再找同名文件"),
            LucentChoice(LyricOrder.TTML, "TTML 优先", "同一目录有多个同名歌词时先选 TTML"),
            LucentChoice(LyricOrder.SPL, "SPL 优先", "同一目录有多个同名歌词时先选 SPL"),
        ), summary = "${options.order.label} · 手动导入的主歌词始终优先") {
            options.choose(it)
            app.music.reloadLyrics()
        }
        LucentRow("歌词目录", options.tree?.let { Uri.parse(it).lastPathSegment?.substringAfter(':') }
            ?: "歌曲所在目录没有匹配时，再查找此目录下的同名歌词", onClick = LocalOpenLyricDirectory.current)
        StopUsingLyricDirectory(prefs)
    }
}

@Composable
internal fun StopUsingLyricDirectory(prefs: AlbumPreferences) {
    val tree = prefs.lyricOptions.tree ?: return
    val app = LocalContext.current.applicationContext as AlbumApplication
    val name = Uri.parse(tree).lastPathSegment?.substringAfter(':')?.takeIf(String::isNotBlank) ?: "已选目录"
    var confirm by remember(tree) { mutableStateOf(false) }
    LucentRow("停止使用歌词目录", if (MediaKind.AUDIO !in prefs.enabledMedia) "音乐已关闭 · $name" else null,
        onClick = { confirm = true })
    if (confirm && !LocalLyricsLocked.current) ReviewAlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("停止使用歌词目录？") },
        text = { Text("取消对「$name」的目录授权，保留其中的文件。") },
        confirmButton = {
            LucentAction("停止使用", {
                prefs.lyricOptions.useDirectory(app, null)
                app.music.reloadLyrics()
                confirm = false
            }, primary = false)
        },
        dismissButton = { LucentAction("取消", { confirm = false }, primary = false) },
    )
}

private fun editableLyrics(lyrics: MusicLyrics): String = if (!lyrics.isTimed) lyrics.plain
    else lyrics.lines.joinToString("\n") { line ->
        val t = line.timeMs
        val stamp = String.format(Locale.ROOT, "[%02d:%02d.%03d]", t / 60000, t / 1000 % 60, t % 1000)
        stamp + line.text + if (line.translation.isBlank()) "" else "\n" + stamp + line.translation
    }

internal class SongLyricActions(lyrics: MusicLyrics, loading: Boolean, offsetMs: Int) {
    val canSync = !loading && lyrics.isTimed
    val canReset = !loading && offsetMs != 0
    fun canImport(slot: LyricSlot) = when (slot) {
        LyricSlot.MAIN -> true
        LyricSlot.TRANSLATION, LyricSlot.PHONETIC -> canSync
    }
}

@Composable
private fun LyricDialogBody(editing: Boolean, content: @Composable (Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // With a landscape IME, scroll the text inside the field. Scrolling its parent
        // to the cursor instead clips the field label and the first line of a long song.
        val compact = editing && maxHeight < 196.dp
        val scroll = key(editing) { rememberScrollState() }
        Column(
            if (compact) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { content(compact) }
    }
}

@Composable
internal fun SongLyricDialog(
    app: AlbumApplication, track: MusicTrack?, prefs: AlbumPreferences, close: () -> Unit,
) {
    val options = prefs.lyricOptions
    val music = app.music
    val lyrics by music.lyrics.collectAsState()
    val loading by music.lyricsLoading.collectAsState()
    val scope = rememberCoroutineScope()
    // The queue can advance independently while the user is writing.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    // Keep a reference while editing, without putting a second long lyric in the saved-state Bundle.
    var original by remember { mutableStateOf<String?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var editUrl by rememberSaveable { mutableStateOf("") }
    var editTitle by rememberSaveable { mutableStateOf("") }
    var requestKeyboard by remember { mutableStateOf(false) }
    val editor = editing
    if (editor == null && track == null) {
        SideEffect { close() }
        return
    }
    val songUrl = if (editor != null) editUrl else requireNotNull(track).url
    val songTitle = if (editor != null) editTitle else requireNotNull(track).title
    val files = remember(songUrl) { SongLyricFiles(app, songUrl) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var requested by rememberSaveable { mutableStateOf("") }
    var replaceOnImport by rememberSaveable { mutableStateOf(false) }
    var replacing by remember(songUrl) { mutableStateOf(false) }
    var reset by remember(songUrl) { mutableStateOf<LyricSlot?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var slots by remember(files, revision) { mutableStateOf<Map<LyricSlot, String>?>(null) }
    LaunchedEffect(files, revision) {
        slots = withContext(Dispatchers.IO) {
            LyricSlot.entries.mapNotNull { slot -> files.savedName(slot)?.let { slot to it } }.toMap()
        }
    }
    fun notify(text: String) { Toast.makeText(app, text, Toast.LENGTH_SHORT).show() }
    fun update(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
                revision++
                editing = null
                if (music.state.value.current?.url == songUrl) {
                    music.reloadLyrics()
                    notify("已更新本曲歌词")
                } else notify("已更新《$songTitle》的歌词")
            } catch (cancel: CancellationException) { throw cancel }
            catch (mismatch: LyricCompanionMismatch) {
                notify(if (mismatch.timedMain) "时间或行数与主歌词不匹配，原设置已保留。"
                    else "请先选择带时间轴的主歌词。原设置已保留。")
            }
            catch (_: Exception) { notify("未能读取，请检查格式和大小。原设置已保留。") }
            finally { busy = false }
        }
    }
    val launcher = rememberLauncherForActivityResult(LyricDocumentPicker()) { uri ->
        val slot = LyricSlot.entries.find { it.name == pending }
        if (uri != null && slot != null) {
            if (requested != songUrl || requested != music.state.value.current?.url) {
                notify("歌曲已切换，请重新选择文件")
            } else {
                val replace = replaceOnImport
                val main = music.lyrics.value
                update { files.importFile(slot, uri, main, replace) }
            }
        }
        pending = null
        replaceOnImport = false
    }
    // Keep the launcher registered behind the app lock, but never show a separate dialog window.
    if (LocalLyricsLocked.current) return
    fun pick(slot: LyricSlot, replace: Boolean = false) {
        requested = songUrl
        pending = slot.name
        replaceOnImport = replace
        runCatching { launcher.launch(arrayOf("*/*")) }
            .onFailure { pending = null; notify("无法打开文件选择器") }
    }
    val editable = !busy && slots != null
    val currentCopy = slots?.get(LyricSlot.MAIN)
    val offset = options.songOffset(songUrl)
    val actions = SongLyricActions(lyrics, loading, offset)
    val offsetLabel = if (offset == 0) "同步" else (if (offset > 0) "提前 " else "延后 ") +
        "${kotlin.math.abs(offset) / 1000f} 秒"
    ReviewAlertDialog(
        fitKeyboard = true,
        onDismissRequest = {
            if (!busy) when {
                editor == null -> close()
                editor == original -> editing = null
                else -> confirmDiscard = true
            }
        },
        title = { Text(if (editor == null) "本曲歌词" else "编辑歌词") },
        text = {
            LyricDialogBody(editing = editor != null) { compact ->
                if (!compact) Text(songTitle, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                if (editor != null) {
                    val changedSong = songUrl != track?.url
                    if (!compact && changedSong) {
                        Text(if (track == null) "保存后将更新上方歌曲的本机歌词。" else "已切歌，保存仍会更新上方歌曲。",
                            color = MaterialTheme.colorScheme.primary)
                    }
                    val label = when {
                        !compact -> "歌词正文"
                        changedSong -> "保存到《$songTitle》"
                        else -> "歌词正文 · $songTitle"
                    }
                    OutlinedTextField(value = editor, onValueChange = { if (it.length <= 64000) editing = it },
                        modifier = Modifier.fillMaxWidth().focusRequester(
                            rememberEditorFocus(requestKeyboard) { requestKeyboard = false }),
                        minLines = if (compact) 1 else 4, maxLines = 10, readOnly = busy,
                        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    if (!compact) Text("支持纯文本或 LRC。本机副本只保留行时间、原文和译文。恢复自动查找会删除副本。")
                } else {
                    Text(if (loading) "正在读取歌词…" else lyrics.lyricSourceLabel("没有匹配的歌词") +
                        if (lyrics.isTimed) " · ${lyrics.lines.size} 行" else "", color = MaterialTheme.colorScheme.primary)
                    if (lyrics.credits.isNotEmpty()) Text(lyrics.credits.joinToString(" · "), maxLines = 3)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = hapticClick {
                            if (lyrics.plain.length > 64000 || lyrics.lines.sumOf { it.text.length + it.translation.length + 30 } > 64000)
                                notify("歌词过长，请使用文件导入")
                            else {
                                editUrl = songUrl
                                editTitle = songTitle
                                requestKeyboard = true
                                original = editableLyrics(lyrics)
                                editing = original
                            }
                        }, enabled = editable && !loading) { Text(if (lyrics.hasText) "编辑" else "填写歌词") }
                        if (!loading && lyrics.hasText) TextButton(onClick = hapticClick {
                            val text = lyrics.forDisplay(prefs.musicShowTranslation).displayText(options)
                            app.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText(songTitle, text.take(128 * 1024)))
                            notify(if (text.length > 128 * 1024) "歌词过长，已复制前 128 K 字符" else "歌词已复制")
                        }) { Text("复制显示的歌词") }
                    }
                    if (actions.canSync) {
                        Text("单曲校时", style = MaterialTheme.typography.labelLarge)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = hapticClick { options.adjust(songUrl, offset - 500) },
                                enabled = !busy && offset > -30000) {
                                Icon(Icons.Outlined.Remove, "本曲歌词延后半秒")
                            }
                            TextButton(onClick = hapticClick { options.adjust(songUrl, 0) },
                                enabled = !busy && actions.canReset, modifier = Modifier.weight(1f)) {
                                if (actions.canReset) {
                                    Icon(Icons.Outlined.Restore, "重置单曲校时", Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(offsetLabel, Modifier.weight(1f, fill = false))
                            }
                            IconButton(onClick = hapticClick { options.adjust(songUrl, offset + 500) },
                                enabled = !busy && offset < 30000) {
                                Icon(Icons.Outlined.Add, "本曲歌词提前半秒")
                            }
                        }
                    } else if (actions.canReset) {
                        TextButton(onClick = hapticClick { options.adjust(songUrl, 0) }, enabled = !busy) {
                            Text("重置单曲校时 · $offsetLabel")
                        }
                    }
                    Text("从本机导入", style = MaterialTheme.typography.labelLarge)
                    Text("主歌词支持 LRC、SPL、TTML、字幕、明文逐字歌词等。每个文件不超过 1 MB。",
                        style = MaterialTheme.typography.bodySmall)
                    if (!loading && !actions.canSync) Text("有时间轴的主歌词支持单曲校时、译文和注音。",
                        style = MaterialTheme.typography.bodySmall)
                    for (slot in LyricSlot.entries) {
                        if (actions.canImport(slot)) TextButton(onClick = hapticClick {
                            if (slot == LyricSlot.MAIN && currentCopy != null) replacing = true else pick(slot)
                        }, enabled = editable, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Outlined.NoteAdd, null)
                            Spacer(Modifier.width(10.dp))
                            Text(slot.label, Modifier.weight(1f))
                            Icon(Icons.Outlined.ChevronRight, null)
                        }
                        val name = slots?.get(slot)
                        if (name != null) TextButton(onClick = hapticClick { reset = slot }, enabled = !busy) {
                            Text(if (slot == LyricSlot.MAIN) "恢复自动查找 · $name" else "移除${slot.label} · $name",
                                maxLines = 2)
                        }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = { TextButton(onClick = hapticClick {
            if (editor == null) close()
            else if (currentCopy != null) replacing = true
            else update { files.edit(editor) }
        }, enabled = !busy && (editor == null || editable && editor.isNotBlank())) { Text(if (editor == null) "完成" else "保存") } },
        dismissButton = { if (editor != null) TextButton(onClick = hapticClick { editing = null }, enabled = !busy) { Text("取消") } },
    )
    if (confirmDiscard && editor != null) DiscardEditorDialog(
        keepEditing = { confirmDiscard = false },
        discard = { confirmDiscard = false; editing = null },
    )
    if (replacing && currentCopy != null) {
        ReviewAlertDialog(onDismissRequest = { replacing = false }, title = { Text("替换本曲的主歌词？") },
            text = { Text("新歌词将覆盖本机副本「$currentCopy」。原文件会保留，覆盖后无法恢复旧副本。") },
            confirmButton = { LucentAction(if (editor == null) "选择文件" else "替换", {
                replacing = false
                if (editor == null) pick(LyricSlot.MAIN, replace = true)
                else update { files.edit(editor, replaceMain = true) }
            }, primary = false) },
            dismissButton = { LucentAction("取消", { replacing = false }, primary = false) })
    }
    reset?.let { slot ->
        ReviewAlertDialog(onDismissRequest = { reset = null }, title = { Text("移除本曲的${slot.label}副本？") },
            text = { Text("只会删除本机副本，原文件会保留。已编辑的内容无法恢复。") },
            confirmButton = { LucentAction("移除", { reset = null; update { files.clear(slot) } }, primary = false) },
            dismissButton = { LucentAction("取消", { reset = null }, primary = false) })
    }
}
