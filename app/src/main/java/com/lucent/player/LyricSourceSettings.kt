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
import androidx.compose.ui.platform.LocalContext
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
    val context = LocalContext.current
    val app = context.applicationContext as AlbumApplication
    val music = app.music
    val state by music.state.collectAsState()
    val track = state.current
    val options = prefs.lyricOptions
    MusicGroup("歌词样式与来源", Icons.Outlined.AutoAwesome) {
        MusicChoice("歌词样式", options.style, listOf(
            LucentChoice(LyricStyle.AUTO, "跟随播放器", "音乐专属模式使用沉浸，其余使用经典"),
            LucentChoice(LyricStyle.CLASSIC, "经典", "沿用播放器主题"),
            LucentChoice(LyricStyle.IMMERSIVE, "沉浸", "封面取色、逐字高亮与对唱"),
            LucentChoice(LyricStyle.PICTURE, "图文", "在歌词配图或专辑封面上显示当前句"),
        ), options::setMode)
        if (track != null) LucentRow("本曲歌词", track.title, onClick = LocalOpenLyrics.current)
        MusicChoice("查找顺序", options.order, LyricOrder.entries.map { LucentChoice(it, it.label) }) {
            options.choose(it)
            music.reloadLyrics()
        }
    }
}

@Composable
internal fun LyricExtraSettings(prefs: AlbumPreferences) {
    val app = LocalContext.current.applicationContext as AlbumApplication
    val options = prefs.lyricOptions
    val picker = rememberLauncherForActivityResult(LocalFolderPicker()) { uri ->
        if (uri != null) runCatching { options.useDirectory(app, uri); app.music.reloadLyrics() }
            .onFailure { Toast.makeText(app, "无法保留该目录的读取权限，请重新选择。", Toast.LENGTH_SHORT).show() }
    }
    MusicGroup("歌词细节", Icons.Outlined.Subtitles) {
        LucentToggle("多彩歌词", options.color, options::useColor, "使用歌词配色或按演唱者区分颜色")
        LucentToggle("注音与音译", options.pronunciation, options::usePronunciation)
        LucentToggle("和声歌词", options.harmony, options::useHarmony)
        LucentToggle("段落、演唱者与乐谱提示", options.annotations, options::useAnnotations)
        LucentToggle("间奏进度", options.interlude, options::useInterlude)
    }
    MusicGroup("本地歌词", Icons.Outlined.FolderOpen) {
        LucentRow("歌词目录", options.tree?.let { Uri.parse(it).lastPathSegment?.substringAfter(':') }
            ?: "歌曲所在目录没有匹配时，再查找此目录下的同名歌词", onClick = {
            runCatching { picker.launch(null) }.onFailure {
                Toast.makeText(app, "无法打开目录选择器", Toast.LENGTH_SHORT).show()
            }
        })
        if (options.tree != null) LucentRow("停止使用这个目录", onClick = {
            options.useDirectory(app, null)
            app.music.reloadLyrics()
        })
    }
}

private fun editableLyrics(lyrics: MusicLyrics): String = if (!lyrics.isTimed) lyrics.plain
    else lyrics.lines.joinToString("\n") { line ->
        val t = line.timeMs
        val stamp = String.format(Locale.ROOT, "[%02d:%02d.%03d]", t / 60000, t / 1000 % 60, t % 1000)
        stamp + line.text + if (line.translation.isBlank()) "" else "\n" + stamp + line.translation
    }

@Composable
internal fun SongLyricDialog(
    app: AlbumApplication, track: MusicTrack, prefs: AlbumPreferences, close: () -> Unit,
) {
    val options = prefs.lyricOptions
    val music = app.music
    val lyrics by music.lyrics.collectAsState()
    val loading by music.lyricsLoading.collectAsState()
    val scope = rememberCoroutineScope()
    // The queue can advance independently while the user is writing.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var editUrl by rememberSaveable { mutableStateOf("") }
    var editTitle by rememberSaveable { mutableStateOf("") }
    val editor = editing
    val songUrl = if (editor != null) editUrl else track.url
    val songTitle = if (editor != null) editTitle else track.title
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
        runCatching { launcher.launch(arrayOf(if (slot == LyricSlot.PICTURE) "image/*" else "*/*")) }
            .onFailure { pending = null; notify("无法打开文件选择器") }
    }
    val editable = !busy && slots != null
    val currentCopy = slots?.get(LyricSlot.MAIN)
    val offset = options.songOffset(track.url)
    ReviewAlertDialog(
        onDismissRequest = { if (!busy) { if (editing != null) editing = null else close() } },
        title = { Text(if (editor == null) "本曲歌词" else "编辑歌词") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(songTitle, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                if (editor != null) {
                    if (songUrl != track.url) Text("已切歌，保存仍会更新上方歌曲。", color = MaterialTheme.colorScheme.primary)
                    Text("可写纯文本或 LRC，只保存在本机。编辑副本只保留行时间、原文和译文。恢复自动查找会删除副本。")
                    OutlinedTextField(value = editor, onValueChange = { if (it.length <= 64000) editing = it },
                        modifier = Modifier.fillMaxWidth(), minLines = 6, maxLines = 10, readOnly = busy,
                        label = { Text("歌词正文") })
                } else {
                    Text(lyrics.source.ifBlank { "没有匹配的歌词" } +
                        if (lyrics.isTimed) " · ${lyrics.lines.size} 行" else "", color = MaterialTheme.colorScheme.primary)
                    if (lyrics.credits.isNotEmpty()) Text(lyrics.credits.joinToString(" · "), maxLines = 3)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = hapticClick {
                            if (lyrics.plain.length > 64000 || lyrics.lines.sumOf { it.text.length + it.translation.length + 30 } > 64000)
                                notify("歌词过长，请使用文件导入")
                            else {
                                editUrl = track.url
                                editTitle = track.title
                                editing = editableLyrics(lyrics)
                            }
                        }, enabled = editable && !loading) { Text("编辑") }
                        TextButton(onClick = hapticClick {
                            val text = lyrics.forDisplay(prefs.musicShowTranslation).displayText(options)
                            app.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText(track.title, text.take(128 * 1024)))
                            notify(if (text.length > 128 * 1024) "歌词过长，已复制前 128 K 字符" else "歌词已复制")
                        }, enabled = lyrics.hasText) { Text("复制全文") }
                    }
                    Text("单曲校时", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = hapticClick { options.adjust(track.url, offset - 500) }) {
                            Icon(Icons.Outlined.Remove, "本曲歌词延后半秒")
                        }
                        TextButton(onClick = hapticClick { options.adjust(track.url, 0) },
                            modifier = Modifier.weight(1f)) {
                            Text(if (offset == 0) "同步" else (if (offset > 0) "提前 " else "延后 ") +
                                "${kotlin.math.abs(offset) / 1000f} 秒")
                        }
                        IconButton(onClick = hapticClick { options.adjust(track.url, offset + 500) }) {
                            Icon(Icons.Outlined.Add, "本曲歌词提前半秒")
                        }
                    }
                    Text("从本机导入", style = MaterialTheme.typography.labelLarge)
                    Text("主歌词支持 LRC、SPL、TTML、字幕、明文逐字歌词等。歌词不超过 1 MB，配图不超过 8 MB。",
                        style = MaterialTheme.typography.bodySmall)
                    for (slot in LyricSlot.entries) {
                        TextButton(onClick = hapticClick {
                            if (slot == LyricSlot.MAIN && currentCopy != null) replacing = true else pick(slot)
                        }, enabled = editable, modifier = Modifier.fillMaxWidth()) {
                            Icon(if (slot == LyricSlot.PICTURE) Icons.Outlined.Image else Icons.Outlined.NoteAdd, null)
                            Spacer(Modifier.width(10.dp))
                            Text(slot.label, Modifier.weight(1f))
                            Icon(Icons.Outlined.ChevronRight, null)
                        }
                        val name = slots?.get(slot)
                        if (name != null) TextButton(onClick = hapticClick { reset = slot }, enabled = !busy) {
                            Text(if (slot == LyricSlot.MAIN) "恢复自动查找 · $name" else "移除 · $name", maxLines = 2)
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
