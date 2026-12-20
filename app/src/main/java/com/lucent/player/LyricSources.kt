package com.lucent.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.AtomicFile
import androidx.compose.runtime.*
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal enum class LyricStyle(val label: String) {
    AUTO("跟随播放器"), CLASSIC("经典"), IMMERSIVE("沉浸"), PICTURE("图文");
    fun resolved(pure: Boolean) = if (this != AUTO) this else if (pure) IMMERSIVE else CLASSIC
}
internal enum class LyricOrder(val label: String) {
    LOCAL("同名文件优先"), EMBEDDED("内嵌歌词优先"), TTML("TTML 优先"), SPL("SPL 优先")
}
internal enum class LyricSlot(val label: String) {
    MAIN("主歌词"), TRANSLATION("译文"), PHONETIC("注音 / 音译"), PICTURE("歌词配图")
}

internal class LyricOptions(context: Context) {
    private val storage = context.getSharedPreferences("lyricOptions", Context.MODE_PRIVATE)
    var style by mutableStateOf(LyricStyle.entries.find { it.name == storage.getString("style", null) } ?: LyricStyle.AUTO)
        private set
    // Older picture-only preferences returned to immersive. Keep the raw choice
    // thereafter so AUTO continues to follow the active player across restarts.
    private var beforePicture = LyricStyle.entries.firstOrNull {
        it != LyricStyle.PICTURE && it.name == storage.getString("beforePicture", null)
    } ?: LyricStyle.IMMERSIVE
    val pictureSwitchTarget get() = if (style == LyricStyle.PICTURE) beforePicture else LyricStyle.PICTURE
    var order by mutableStateOf(LyricOrder.entries.find { it.name == storage.getString("order", null) } ?: LyricOrder.LOCAL)
        private set
    var pronunciation by mutableStateOf(storage.getBoolean("pronunciation", true))
        private set
    var harmony by mutableStateOf(storage.getBoolean("harmony", true))
        private set
    var annotations by mutableStateOf(storage.getBoolean("annotations", true))
        private set
    var color by mutableStateOf(storage.getBoolean("color", true))
        private set
    var centered by mutableStateOf(storage.getBoolean("center", false))
        private set
    var interlude by mutableStateOf(storage.getBoolean("interlude", true))
        private set
    var tree by mutableStateOf(storage.getString("tree", null))
        private set
    private var change by mutableIntStateOf(0)

    fun setMode(value: LyricStyle) {
        if (style == value) return
        val editor = storage.edit().putString("style", value.name)
        if (value == LyricStyle.PICTURE) {
            beforePicture = style
            editor.putString("beforePicture", beforePicture.name)
        }
        editor.apply()
        style = value
    }
    fun choose(value: LyricOrder) { order = value; storage.edit().putString("order", value.name).apply() }
    fun usePronunciation(value: Boolean) { pronunciation = value; storage.edit().putBoolean("pronunciation", value).apply() }
    fun useHarmony(value: Boolean) { harmony = value; storage.edit().putBoolean("harmony", value).apply() }
    fun useAnnotations(value: Boolean) { annotations = value; storage.edit().putBoolean("annotations", value).apply() }
    fun useColor(value: Boolean) { color = value; storage.edit().putBoolean("color", value).apply() }
    fun useCenter(value: Boolean) { centered = value; storage.edit().putBoolean("center", value).apply() }
    fun useInterlude(value: Boolean) { interlude = value; storage.edit().putBoolean("interlude", value).apply() }
    fun useDirectory(context: Context, next: Uri?) {
        val old = tree?.let(Uri::parse)
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (next != null) {
            require(next.scheme == "content" && DocumentsContract.isTreeUri(next))
            context.contentResolver.takePersistableUriPermission(next, read)
        }
        // Picking the same directory can renew a grant revoked since the last selection.
        if (next == old) return
        tree = next?.toString()
        storage.edit().putString("tree", tree).apply()
        if (old != null) runCatching { context.contentResolver.releasePersistableUriPermission(old, read) }
    }
    fun songOffset(url: String): Int {
        // Reading the revision lets Compose update both the mini and full lyric clock.
        @Suppress("UNUSED_VARIABLE") val revision = change
        return storage.getInt("offset:$url", 0).coerceIn(-30000, 30000)
    }
    fun adjust(url: String, value: Int) {
        val editor = storage.edit()
        if (value == 0) editor.remove("offset:$url") else editor.putInt("offset:$url", value.coerceIn(-30000, 30000))
        editor.apply()
        change++
    }
}

internal fun lyricPriority(file: LyricFile, order: LyricOrder): Int {
    val ext = file.name.substringAfterLast('.').lowercase(Locale.ROOT)
    return when {
        order == LyricOrder.TTML && ext in ttmlExtensions -> 0
        order == LyricOrder.SPL && ext == "spl" -> 0
        ext == "lrc" -> 1
        ext in ttmlExtensions -> 2
        ext == "spl" -> 3
        ext in lrcExtensions -> 4
        ext in setOf("yrc","lys","krc","qrc") -> 5
        else -> 6
    }
}

private suspend fun InputStream.lyricBytes(limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        coroutineContext.ensureActive()
        val size = read(buffer)
        if (size <= 0) break
        require(output.size() + size <= limit) { "文件过大" }
        output.write(buffer, 0, size)
    }
    return output.toByteArray()
}

private suspend fun <T> loadOrNull(action: suspend () -> T): T? = try {
    action()
} catch (e: CancellationException) { throw e }
catch (_: Exception) { null }

internal data class LyricAttachment(val name: String, val bytes: ByteArray)
internal class LyricCompanionMismatch(val timedMain: Boolean) : IllegalArgumentException()

// A user-picked file is copied only after successful validation. No write access to the original.
internal class SongLyricFiles(private val app: AlbumApplication, url: String) {
    private val key = UUID.nameUUIDFromBytes(url.toByteArray())
    private fun slot(which: LyricSlot) = AtomicFile(app.filesDir.resolve("lyrics/$key-${which.name}"))
    private fun AtomicFile.hasCopy() = baseFile.exists() || java.io.File(baseFile.path + ".bak").exists()
    private companion object { val lock = Any() }

    fun savedName(which: LyricSlot): String? = synchronized(lock) {
        val file = slot(which)
        if (!file.hasCopy()) return@synchronized null
        // Also let the user remove or replace a damaged copy.
        runCatching { DataInputStream(file.openRead().buffered()).use { it.readUTF() } }
            .getOrDefault("无法读取的副本")
    }

    fun read(which: LyricSlot): LyricAttachment? = synchronized(lock) {
        val file = slot(which)
        if (!file.hasCopy()) return@synchronized null
        runCatching {
            DataInputStream(file.openRead().buffered()).use { input ->
                val name = input.readUTF()
                val count = input.readInt()
                require(count in 1..MAX_LYRIC_BYTES)
                LyricAttachment(name, ByteArray(count).also { input.readFully(it) })
            }
        }.getOrNull()
    }

    private fun save(which: LyricSlot, data: LyricAttachment, replaceMain: Boolean) = synchronized(lock) {
        val file = slot(which)
        // The picker can stay open while another dialog writes a copy for the same track.
        if (which == LyricSlot.MAIN && !replaceMain) check(!file.hasCopy())
        val stream = file.startWrite()
        try {
            val out = DataOutputStream(stream.buffered())
            out.writeUTF(data.name)
            out.writeInt(data.bytes.size)
            out.write(data.bytes)
            out.flush()
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
    }

    suspend fun clear(which: LyricSlot) = withContext(Dispatchers.IO) {
        synchronized(lock) { slot(which).delete() }
    }

    suspend fun importFile(
        which: LyricSlot, uri: Uri, main: MusicLyrics, replaceMain: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val resolver = app.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }.orEmpty().takeLast(180).ifBlank { uri.lastPathSegment.orEmpty().takeLast(180) }
        val picture = which == LyricSlot.PICTURE
        val bytes = requireNotNull(resolver.openInputStream(uri)).use {
            it.lyricBytes(if (picture) 8 * MAX_LYRIC_BYTES else MAX_LYRIC_BYTES)
        }
        val result = if (picture) requireNotNull(LocalMusicMetadata(app).compactArtwork(bytes)) else {
            val parsed = parseLyricFile(bytes, name)
            require(parsed.hasText)
            if (which == LyricSlot.TRANSLATION || which == LyricSlot.PHONETIC) {
                if (!canMatchLyricCompanion(main, parsed)) throw LyricCompanionMismatch(main.isTimed)
            }
            bytes
        }
        coroutineContext.ensureActive()
        save(which, LyricAttachment(name, result), replaceMain)
    }

    suspend fun edit(text: String, replaceMain: Boolean = false) = withContext(Dispatchers.IO) {
        val bytes = text.toByteArray()
        require(text.isNotBlank() && text.length <= 64000 && parseLyricFile(bytes, "编辑.lrc").hasText)
        coroutineContext.ensureActive()
        save(LyricSlot.MAIN, LyricAttachment("本机编辑.lrc", bytes), replaceMain)
    }
}

private suspend fun folderMatches(app: AlbumApplication, tree: Uri, filename: String): List<LyricFile> {
    val id = DocumentsContract.getTreeDocumentId(tree)
    val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
    val columns = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID)
    val stem = filename.substringBeforeLast('.')
    val results = mutableListOf<LyricFile>()
    app.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
        while (cursor.moveToNext() && cursor.position < 20000) {
            coroutineContext.ensureActive()
            val name = cursor.getString(0) ?: continue
            if (!stem.equals(name.substringBeforeLast('.'), true) ||
                name.substringAfterLast('.').lowercase(Locale.ROOT) !in sidecarExtensions) continue
            val child = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(1))
            results += LyricFile(child.toString(), name, "")
        }
    }
    return results.groupBy { it.name.substringAfterLast('.').lowercase(Locale.ROOT) }.values.mapNotNull { files ->
        files.singleOrNull { it.name.substringBeforeLast('.') == stem } ?: files.singleOrNull()
    }
}

internal suspend fun resolveSongLyrics(app: AlbumApplication, track: MusicTrack, embedded: String): MusicLyrics {
    val options = app.preferences.lyricOptions
    val files = SongLyricFiles(app, track.url)
    fun manual(slot: LyricSlot) = files.read(slot)?.let { parseLyricFile(it.bytes, it.name).copy(source = it.name) }
    val order = options.order
    val inside by lazy { runCatching { parseLyricText(embedded).copy(source = "内嵌") }.getOrDefault(MusicLyrics()) }
    suspend fun readFirst(candidates: List<LyricFile>, directory: Boolean = false): MusicLyrics? {
        val ordered = candidates.sortedWith(compareBy<LyricFile> { lyricPriority(it, order) }.thenBy { it.name })
        for (file in ordered.take(12)) {
            val lyric = loadOrNull {
                val uri = Uri.parse(file.url)
                if (!directory && !isMediaItem(uri, "file")) return@loadOrNull null
                val bytes = app.contentResolver.openInputStream(uri)?.use { it.lyricBytes(MAX_LYRIC_BYTES) }
                    ?: return@loadOrNull null
                val source = (if (directory) "歌词目录 · " else "同目录 · ") + file.name.substringAfterLast('.').uppercase()
                parseLyricFile(bytes, file.name).copy(source = source)
            } ?: continue
            if (lyric.hasText) return if (lyric.isTimed && inside.isTimed && lyric.lines.none { it.translation.isNotBlank() })
                lyric.withCompanion(inside) else lyric
        }
        return null
    }
    val main = loadOrNull { manual(LyricSlot.MAIN) }?.takeIf { it.hasText }
        ?: (if (order == LyricOrder.EMBEDDED) inside.takeIf { it.hasText } else null)
        ?: readFirst(track.lyricFiles.ifEmpty { listOfNotNull(track.lyricsUrl?.let { LyricFile(it, "同名.lrc", "") }) })
        ?: options.tree?.let { loadOrNull { readFirst(folderMatches(app, Uri.parse(it), track.filename), true) } }
        ?: inside.takeIf { it.hasText } ?: MusicLyrics()
    val translated = loadOrNull { manual(LyricSlot.TRANSLATION) }?.let { main.withCompanion(it) } ?: main
    val annotated = loadOrNull { manual(LyricSlot.PHONETIC) }?.let { translated.withCompanion(it, true) } ?: translated
    return annotated.copy(picture = files.read(LyricSlot.PICTURE)?.bytes)
}

internal fun MusicLyrics.displayText(options: LyricOptions): String = if (!isTimed) plain else lines.joinToString("\n") { line ->
    buildList {
        if (options.annotations) addAll(listOf(line.marks.section, line.marks.singer, line.marks.chords, line.marks.melody))
        if (options.pronunciation) add(line.marks.pronunciation)
        add(line.text)
        if (options.harmony) add(line.marks.harmony)
        add(line.translation)
    }.filter { it.isNotBlank() }.joinToString("\n")
}
