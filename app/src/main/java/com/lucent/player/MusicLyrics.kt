package com.lucent.player

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import android.net.Uri
import android.os.Build
import android.util.Size
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.Charset
import kotlin.coroutines.coroutineContext

data class MusicLyricWord(val text: String, val timeMs: Long, val endMs: Long? = null)

data class LyricMarks(
    val singer: String = "",
    val section: String = "",
    val pronunciation: String = "",
    val harmony: String = "",
    val chords: String = "",
    val melody: String = "",
    val color: Int? = null,
) {
    internal val hasAccent: Boolean get() = color != null || singer.isNotBlank()
    companion object { val Empty = LyricMarks() }
}

/** Original and translation always share ONE time/index; not two rival timed rows. */
data class MusicLyricLine(
    val timeMs: Long,
    val text: String,
    val translation: String = "",
    val words: List<MusicLyricWord> = emptyList(),
    val endMs: Long? = null,
    val marks: LyricMarks = LyricMarks.Empty,
)
data class MusicLyrics(
    val lines: List<MusicLyricLine> = emptyList(), val plain: String = "",
    val source: String = "", val credits: List<String> = emptyList(),
    // Untimed translations keep their row numbers, never invented playback times.
    internal val plainTranslationRows: Set<Int> = emptySet(),
) {
    val isTimed: Boolean get() = lines.isNotEmpty()
    val hasText: Boolean get() = isTimed || plain.isNotBlank()

    // Read the first sung phrase only once, even on a page updated by the playback clock.
    internal val plainPreview by lazy {
        val rows = plain.lines()
        val index = rows.indexOfFirst { it.isNotBlank() && !isLyricCredit(it) }
        if (index < 0) null else rows[index] to rows.getOrNull(index + 1)
            ?.takeIf { index + 1 in plainTranslationRows }
    }

    // Assign once per song in performance order. Hashing names gave 男 and 女 the same color.
    internal val singerOrder: Map<String, Int> by lazy {
        buildMap<String, Int> {
            for (line in lines) {
                val singer = line.marks.singer
                if (singer.isNotBlank() && singer !in this) put(singer, size)
            }
        }
    }
}
data class EmbeddedMusicTags(
    val title: String = "", val artist: String = "", val album: String = "",
    val lyrics: String = "", val cover: ByteArray? = null,
)

enum class MusicKaraokeMode(val key: String, val label: String, val description: String) {
    OFF("off", "关闭", "只高亮当前行"),
    TIMED("timed", "仅用原有时间", "只高亮歌词已标明时间的字词"),
    SONG("song", "补齐缺失的行", "部分行有逐字时间时，为其余行估算"),
    ALL("all", "自动补全", "优先使用逐字时间，只有行时间时按每行时长估算");
    companion object {
        fun from(value: String?): MusicKaraokeMode = entries.firstOrNull { it.key == value } ?: ALL
    }
}

internal fun parseMusicLyrics(raw: String, translationRaw: String = ""): MusicLyrics {
    val parsed = parseLyricText(raw)
    if (translationRaw.isBlank()) return parsed
    return parsed.withCompanion(parseLyricText(translationRaw))
}

/** GreenMusic-compatible karaoke policy; estimated timings are never tagged as real. */
internal fun musicKaraokeWords(
    lines: List<MusicLyricLine>, index: Int, durationMs: Long, mode: MusicKaraokeMode,
): List<MusicLyricWord> {
    if (mode == MusicKaraokeMode.OFF || index !in lines.indices) return emptyList()
    val line = lines[index]
    if (line.words.isNotEmpty()) return line.words.mapIndexed { i, word ->
        word.copy(endMs = word.endMs ?: line.words.getOrNull(i + 1)?.timeMs
            ?: line.endMs ?: lines.getOrNull(index + 1)?.timeMs ?: word.timeMs + 750L)
    }
    if (mode == MusicKaraokeMode.TIMED ||
        mode == MusicKaraokeMode.SONG && lines.none { it.words.isNotEmpty() }) return emptyList()
    val parts = musicLyricGraphemes(line.text)
    if (parts.isEmpty()) return emptyList()
    val next = line.endMs ?: lines.getOrNull(index + 1)?.timeMs
    var end = next?.coerceAtMost(line.timeMs + 8000L)
        ?: line.timeMs + (parts.size * 220L).coerceIn(800L, 8000L)
    if (durationMs > 0) end = minOf(end, durationMs)
    if (end <= line.timeMs) return emptyList()
    val span = end - line.timeMs
    return parts.mapIndexed { i, part ->
        MusicLyricWord(part, line.timeMs + span * i / parts.size,
            line.timeMs + span * (i + 1) / parts.size)
    }
}

internal fun musicLyricGraphemes(text: String): List<String> {
    val result = mutableListOf<String>()
    var start = 0
    var index = 0
    var join = false
    var regional = false
    while (index < text.length) {
        val cp = text.codePointAt(index)
        val type = Character.getType(cp)
        val mark = type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt() ||
            cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF || cp in 0x1F3FB..0x1F3FF
        val isRegional = cp in 0x1F1E6..0x1F1FF
        if (index > start && !mark && !join && cp != 0x200D && !(isRegional && regional)) {
            result += text.substring(start, index)
            start = index
        }
        join = cp == 0x200D
        regional = isRegional && !regional
        index += Character.charCount(cp)
    }
    if (index > start) result += text.substring(start)
    return result
}

/** Keep the scroll anchor during instrumental passages, but stop singing at an explicit end. */
internal fun List<MusicLyricLine>.lyricAnchor(position: Long): Int =
    binarySearchBy(position) { it.timeMs }.let { if (it >= 0) it else -it - 2 }

internal fun MusicLyricLine.singingAt(position: Long): Boolean =
    position >= timeMs && position < (endMs ?: words.lastOrNull()?.endMs ?: Long.MAX_VALUE)

internal fun currentMusicLyricLine(lyrics: MusicLyrics, position: Long): MusicLyricLine? =
    lyrics.lines.getOrNull(lyrics.lines.lyricAnchor(position))?.takeIf { it.singingAt(position) }

internal fun MusicLyrics.previewTranslation(position: Long): String? =
    if (isTimed) currentMusicLyricLine(this, position)?.translation?.takeIf { it.isNotBlank() }
    else plainPreview?.second

internal fun instrumentalLabel(lines: List<MusicLyricLine>, time: Long): String = when {
    lines.isEmpty() -> "暂无歌词"
    time < lines.first().timeMs -> "前奏"
    time >= lines.last().timeMs -> "尾奏"
    else -> "间奏"
}


private fun intBE(a: ByteArray, i: Int): Int = if (i < 0 || i + 4 > a.size) -1 else
    ((a[i].toInt() and 255) shl 24) or ((a[i+1].toInt() and 255) shl 16) or
        ((a[i+2].toInt() and 255) shl 8) or (a[i+3].toInt() and 255)
private fun intLE(a: ByteArray, i: Int): Int = if (i < 0 || i + 4 > a.size) -1 else
    (a[i].toInt() and 255) or ((a[i+1].toInt() and 255) shl 8) or
        ((a[i+2].toInt() and 255) shl 16) or ((a[i+3].toInt() and 255) shl 24)
private fun syncSafe(a: ByteArray, i: Int): Int {
    if (i < 0 || i + 4 > a.size || (i..i+3).any { a[it].toInt() and 128 != 0 }) return -1
    return ((a[i].toInt() and 127) shl 21) or ((a[i+1].toInt() and 127) shl 14) or
        ((a[i+2].toInt() and 127) shl 7) or (a[i+3].toInt() and 127)
}
private fun charsetOf(encoding: Int): Charset = when (encoding) {
    0 -> Charsets.ISO_8859_1
    1 -> Charsets.UTF_16
    2 -> Charsets.UTF_16BE
    else -> Charsets.UTF_8
}
private fun decodeText(data: ByteArray): String {
    if (data.size < 2) return ""
    return runCatching { String(data, 1, data.size - 1, charsetOf(data[0].toInt() and 255)).trim('\u0000',' ','\r','\n').take(65536) }.getOrDefault("")
}
private fun untilTerminator(a: ByteArray, start: Int, encoding: Int): Int {
    val width = if (encoding in 1..2) 2 else 1
    var i = start
    while (i + width <= a.size) {
        if (a[i] == 0.toByte() && (width == 1 || a[i+1] == 0.toByte())) return i + width
        i += width
    }
    return a.size
}
private fun fromEncoding(bytes: ByteArray, begin: Int, encoding: Int): String =
    if (begin >= bytes.size) "" else decodeText(byteArrayOf(encoding.toByte()) + bytes.copyOfRange(begin,bytes.size))
private fun ByteArray.indexFrom(value: Byte, start: Int): Int {
    for (i in start until size) if (get(i) == value) return i
    return -1
}

private class AudioTagFields {
    var title = ""
    var album = ""
    val artists = linkedSetOf<String>()
    val lyricSources = linkedSetOf<String>()
    private var cover: ByteArray? = null
    private var front = false

    fun artist(value: String) {
        value.splitToSequence('\u0000').map { it.trim() }.filter(String::isNotBlank)
            .take(64).forEach { if (artists.size < 64) artists += it }
    }

    // Both ID3 APIC and FLAC PICTURE use "-->" for external references and 3 for front art.
    // A URL is not an image. Never fetch it or let it mask a later embedded picture.
    fun picture(bytes: ByteArray, start: Int, size: Int, mime: String, role: Int) {
        if (front || (cover != null && role != 3) || mime.trim() == "-->") return
        if (size !in 9..786432 || start < 0 || start > bytes.size - size) return
        val prefix = String(bytes, start, minOf(size, 16), Charsets.US_ASCII).trimStart()
        if (prefix.startsWith("http:", true) || prefix.startsWith("https:", true) ||
            prefix.startsWith("file:", true) || prefix.startsWith("content:", true)) return
        cover = bytes.copyOfRange(start, start + size)
        front = role == 3
    }

    fun result() = EmbeddedMusicTags(title, artists.joinToString("、"), album, lyricSources.joinToString("\n"), cover)
}

private fun ByteArray.matchesTag(offset: Int, id: String): Boolean =
    offset >= 0 && offset <= size - id.length && id.indices.all { this[offset + it].toInt() == id[it].code }

internal fun parseEmbeddedMusicTags(bytes: ByteArray): EmbeddedMusicTags {
    val tags = AudioTagFields()
    var offset = 0
    if (bytes.size >= 10 && bytes.matchesTag(0, "ID3")) {
        val length = syncSafe(bytes, 6)
        if (length < 0) return tags.result()
        parseId3(bytes, tags)
        // Skip the complete physical tag, including an optional ID3v2.4 footer.
        // Do not search inside APIC bytes for a FLAC signature.
        offset = 10 + length
        if (bytes[3].toInt() == 4 && bytes[5].toInt() and 0x10 != 0 && bytes.matchesTag(offset, "3DI"))
            offset += 10
    }
    when {
        bytes.matchesTag(offset, "fLaC") -> parseFlac(bytes, offset + 4, tags)
        bytes.matchesTag(offset, "RIFF") && bytes.matchesTag(offset + 8, "WAVE") -> parseWave(bytes, offset, tags)
    }
    return tags.result()
}

private fun parseId3(bytes: ByteArray, tags: AudioTagFields) {
    if (bytes.size < 10 || !bytes.matchesTag(0, "ID3")) return
    val version = bytes[3].toInt() and 255
    if (version !in 3..4) return
    val length = syncSafe(bytes, 6)
    if (length < 1) return
    val sourceEnd = minOf(bytes.size, length + 10)
    val flags = bytes[5].toInt()
    // Undo tag-level unsynchronisation before following the original v2.3 frame lengths.
    val tag = if (version == 3 && flags and 0x80 != 0) {
        val restored = ByteArrayOutputStream(sourceEnd)
        restored.write(bytes, 0, 10)
        var cursor = 10
        while (cursor < sourceEnd) {
            val value = bytes[cursor++].toInt() and 255
            restored.write(value)
            if (value == 255 && cursor < sourceEnd && bytes[cursor] == 0.toByte()) cursor++
        }
        restored.toByteArray()
    } else bytes
    val end = minOf(tag.size, sourceEnd)
    var p = 10
    if (flags and 0x40 != 0) {
        val extra = if (version == 4) syncSafe(tag, p) else intBE(tag, p)
        if (extra !in 6..(end - p)) return
        p += extra + if (version == 3) 4 else 0
    }
    while (p + 10 <= end) {
        val id = String(tag, p, 4, Charsets.US_ASCII)
        if (id.any { !it.isLetterOrDigit() }) break
        val n = if (version == 4) syncSafe(tag, p + 4) else intBE(tag, p + 4)
        if (n <= 0 || n > end - p - 10) break
        val options = tag[p + 9].toInt() and 255
        val start = p + 10
        p = start + n
        if (n > 1024 * 1024 || options and (if (version == 3) 0xe0 else 0x4c) != 0) continue
        val skip = if (version == 4 && options and 1 != 0) 4 else 0
        if (skip >= n) continue
        val body = if (version == 4 && (flags and 0x80 != 0 || options and 2 != 0)) {
            val restored = ByteArrayOutputStream(n)
            var i = start + skip
            while (i < p) {
                val b = tag[i++].toInt() and 255
                restored.write(b)
                if (b == 255 && i < p && tag[i] == 0.toByte()) i++
            }
            restored.toByteArray()
        } else tag.copyOfRange(start + skip, p)
        when (id) {
            "TIT2" -> tags.title = decodeText(body).ifBlank { tags.title }
            "TPE1" -> tags.artist(decodeText(body))
            "TALB" -> tags.album = decodeText(body).ifBlank { tags.album }
            "USLT" -> if (body.size >= 5) {
                val enc = body[0].toInt() and 255
                val value = fromEncoding(body, untilTerminator(body, 4, enc), enc)
                if (value.isNotBlank()) tags.lyricSources += value
            }
            "TXXX" -> if (body.size >= 3) {
                val enc = body[0].toInt() and 255
                val pos = untilTerminator(body, 1, enc)
                val label = String(body, 1, (pos - 1 - (if (enc in 1..2) 2 else 1)).coerceAtLeast(0), charsetOf(enc))
                if (label.contains("lyric", true)) {
                    val value = fromEncoding(body, pos, enc)
                    if (value.isNotBlank()) tags.lyricSources += value
                }
            }
            "APIC" -> if (body.size >= 14) {
                val mimeEnd = body.indexFrom(0, 1)
                if (mimeEnd !in 1..128 || mimeEnd + 2 >= body.size) continue
                val mime = String(body, 1, mimeEnd - 1, Charsets.US_ASCII)
                val begin = untilTerminator(body, mimeEnd + 2, body[0].toInt() and 255)
                tags.picture(body, begin, body.size - begin, mime, body[mimeEnd + 1].toInt() and 255)
            }
        }
    }
}

private fun parseFlac(bytes: ByteArray, offset: Int, tags: AudioTagFields) {
    var p = offset
    while (p + 4 <= bytes.size) {
        val flag = bytes[p].toInt() and 255
        val type = flag and 127
        val size = ((bytes[p + 1].toInt() and 255) shl 16) or
            ((bytes[p + 2].toInt() and 255) shl 8) or (bytes[p + 3].toInt() and 255)
        val begin = p + 4
        if (size > bytes.size - begin) break
        val end = begin + size
        if (type == 4 && size >= 8) {
            val vendor = intLE(bytes, begin)
            if (vendor in 0..(size - 8)) {
                var i = begin + 4 + vendor
                val count = intLE(bytes, i).coerceIn(0, 10_000)
                i += 4
                val artists = linkedSetOf<String>()
                for (j in 0 until count) {
                    if (end - i < 4) break
                    val len = intLE(bytes, i)
                    i += 4
                    if (len < 0 || len > end - i) break
                    val pair = String(bytes, i, minOf(len, 256 * 1024), Charsets.UTF_8)
                    i += len
                    val value = pair.substringAfter('=', "").trim()
                    if (value.isBlank()) continue
                    when (pair.substringBefore('=', "").uppercase()) {
                        "TITLE" -> tags.title = value
                        "ARTIST", "ARTISTS" -> if (artists.size < 64) artists += value
                        "ALBUM" -> tags.album = value
                        "LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS", "LYRIC" -> tags.lyricSources += value
                    }
                }
                if (artists.isNotEmpty()) {
                    tags.artists.clear()
                    artists.forEach(tags::artist)
                }
            }
        } else if (type == 6 && size >= 32) {
            val mimeSize = intBE(bytes, begin + 4)
            if (mimeSize in 0..128 && mimeSize <= size - 32) {
                val mime = String(bytes, begin + 8, mimeSize, Charsets.US_ASCII)
                val desc = intBE(bytes, begin + 8 + mimeSize)
                if (desc in 0..(size - 32 - mimeSize)) {
                    // Ignore untrusted image dimensions. Only the byte count bounds the data.
                    val data = begin + 32 + mimeSize + desc
                    val count = intBE(bytes, data - 4)
                    if (count <= end - data) tags.picture(bytes, data, count, mime, intBE(bytes, begin))
                }
            }
        }
        p = end
        if (flag and 128 != 0) break
    }
}

private fun parseWave(bytes: ByteArray, offset: Int, tags: AudioTagFields) {
    val length = intLE(bytes, offset + 4)
    if (length < 4) return
    val end = offset + 8 + minOf(length, bytes.size - offset - 8)
    fun chunks(begin: Int, limit: Int, read: (String, Int, Int) -> Unit) {
        var p = begin
        while (limit - p >= 8) {
            val size = intLE(bytes, p + 4)
            if (size < 0 || size > limit - p - 8) break
            read(String(bytes, p, 4, Charsets.US_ASCII), p + 8, size)
            p += 8 + size + (size and 1)
        }
    }
    chunks(offset + 12, end) { id, start, size ->
        if (id.equals("id3 ", true) && size in 10..(1024 * 1024)) {
            parseId3(bytes.copyOfRange(start, start + size), tags)
        } else if (id == "LIST" && size >= 4 && bytes.matchesTag(start, "INFO")) {
            chunks(start + 4, start + size) { key, value, len ->
                if (len in 1..65536 && (key == "INAM" || key == "IART" || key == "IPRD")) {
                    val raw = bytes.copyOfRange(value, value + len)
                    val text = runCatching { raw.decodeToString(throwOnInvalidSequence = true) }
                        .getOrElse { String(raw, Charset.forName("GB18030")) }.trim('\u0000', ' ', '\r', '\n')
                    when (key) {
                        "INAM" -> if (tags.title.isBlank()) tags.title = text
                        "IART" -> if (tags.artists.isEmpty()) tags.artist(text)
                        "IPRD" -> if (tags.album.isBlank()) tags.album = text
                    }
                }
            }
        }
    }
}

class LocalMusicMetadata(private val app: AlbumApplication) {
    private companion object {
        const val MAX_ARTWORK_BYTES = 768 * 1024
        const val MAX_SOURCE_ARTWORK_BYTES = 8 * 1024 * 1024
    }

    private suspend fun readPrefix(url: String, limit: Int): ByteArray? {
        val uri = Uri.parse(url)
        if (uri.scheme != "content") return null
        return app.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (bytes.size() < limit) {
                coroutineContext.ensureActive()
                val count = input.read(buffer, 0, minOf(buffer.size, limit - bytes.size()))
                if (count <= 0) break
                bytes.write(buffer, 0, count)
            }
            bytes.toByteArray()
        }
    }

    internal fun compactArtwork(bytes: ByteArray?): ByteArray? =
        decodeMusicBitmap(bytes, 640, MAX_SOURCE_ARTWORK_BYTES)?.let(::encodeArtwork)

    @Suppress("DEPRECATION")
    private fun encodeArtwork(bitmap: Bitmap): ByteArray? = try {
        ByteArrayOutputStream().use { output ->
            if (!bitmap.compress(Bitmap.CompressFormat.WEBP, 90, output)) null
            else output.toByteArray().takeIf { it.size in 64..MAX_ARTWORK_BYTES }
        }
    } finally {
        bitmap.recycle()
    }

    private fun platformTags(track: MusicTrack): EmbeddedMusicTags {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(app, Uri.parse(track.url))
            EmbeddedMusicTags(
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty(),
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty(),
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty(),
                cover = compactArtwork(retriever.embeddedPicture),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            EmbeddedMusicTags()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun mediaStoreArtwork(track: MusicTrack): ByteArray? {
        if (Build.VERSION.SDK_INT < 29) return null
        val uri = track.albumArtUri?.let(Uri::parse) ?: return null
        val bitmap = runCatching { app.contentResolver.loadThumbnail(uri, Size(640, 640), null) }.getOrNull()
            ?: return null
        return encodeArtwork(bitmap)
    }

    suspend fun read(track: MusicTrack): EmbeddedMusicTags = withContext(Dispatchers.IO) {
        val parsed = readPrefix(track.url, 1024 * 1024)?.let(::parseEmbeddedMusicTags) ?: EmbeddedMusicTags()
        val needsPlatform = parsed.cover == null || parsed.title.isBlank() || parsed.artist.isBlank() || parsed.album.isBlank()
        val platform = if (needsPlatform) platformTags(track) else EmbeddedMusicTags()
        coroutineContext.ensureActive()
        parsed.copy(
            title = parsed.title.ifBlank { platform.title },
            artist = parsed.artist.ifBlank { platform.artist },
            album = parsed.album.ifBlank { platform.album },
            cover = parsed.cover ?: platform.cover ?: mediaStoreArtwork(track),
        )
    }

    suspend fun lyrics(track: MusicTrack, embedded: EmbeddedMusicTags): MusicLyrics = withContext(Dispatchers.IO) {
        resolveSongLyrics(app, track, embedded.lyrics)
    }
}
