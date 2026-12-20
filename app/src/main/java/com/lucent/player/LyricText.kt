package com.lucent.player

import java.nio.charset.Charset
import java.util.Locale

internal const val MAX_LYRIC_BYTES = 1024 * 1024
internal const val MAX_LYRIC_LINES = 2000
internal const val MAX_LYRIC_SPAN = 7 * 24 * 60 * 60 * 1000L
internal val lrcExtensions = setOf("lrc", "elrc", "eslrc", "lrc8", "lrcutf8", "lrc2", "lrcv2", "lrcn", "lrcx", "tlrc", "rlrc")
internal val ttmlExtensions = setOf("ttml", "ttml2", "dfxp", "itt")
internal val sidecarExtensions = lrcExtensions + ttmlExtensions +
    setOf("spl", "yrc", "qrc", "krc", "lys", "srt", "ass", "ssa", "vtt", "webvtt", "lyrics", "lyr")
internal val lyricImports = sidecarExtensions + setOf(
    "txt", "sbv", "smi", "sami", "mpl", "mpl2", "chordpro", "chopro", "cho", "crd", "pro", "chord",
    "musicxml", "xml", "mid", "midi", "kar", "rmi", "rmid", "opensong", "openlyrics",
)

internal fun decodeLyricText(bytes: ByteArray): String {
    require(bytes.size <= MAX_LYRIC_BYTES)
    val utf16 = bytes.size >= 2 && (bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() ||
        bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte())
    val value = if (utf16) bytes.toString(Charsets.UTF_16) else
        runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrNull()
            ?: bytes.toString(Charset.forName("GB18030"))
    require('\u0000' !in value && value.count { it < ' ' && it !in "\n\t\r" } < 3)
    return value.removePrefix("\uFEFF")
}

internal fun parseLyricFile(bytes: ByteArray, name: String): MusicLyrics {
    require(bytes.size in 1..MAX_LYRIC_BYTES)
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    if (ext in setOf("mid", "midi", "kar", "rmi", "rmid")) return parseMidiLyrics(bytes)
    require(ext in lyricImports || ext.isEmpty())
    return parseLyricText(decodeLyricText(bytes), ext)
}

internal fun parseLyricText(raw: String, ext: String = ""): MusicLyrics {
    val body = raw.take(512 * 1024).trim().removePrefix("\uFEFF")
    if (body.isBlank()) return MusicLyrics()
    val start = body.take(400).lowercase(Locale.ROOT)
    return when {
        ext in setOf("krc", "yrc", "qrc", "lys") ->
            parseWordLyrics(body, ext)
        ext in ttmlExtensions || ext in setOf("xml", "musicxml", "opensong", "openlyrics") ||
            start.startsWith("<tt") || start.startsWith("<?xml") || start.startsWith("<score-partwise") ->
            parseLyricXml(body)
        ext == "ass" || ext == "ssa" || start.startsWith("[script info]") || start.startsWith("[events]") ->
            parseAssLyrics(body)
        ext in setOf("smi", "sami") || start.startsWith("<sami") -> parseSamiLyrics(body)
        ext in setOf("vtt", "webvtt", "srt", "sbv", "mpl", "mpl2") || start.startsWith("webvtt") ||
            "-->" in start -> parseSubtitleLyrics(body)
        Regex("""(?m)^\[\d+,\d+]""").containsMatchIn(start) ->
            parseWordLyrics(body, ext)
        ext in setOf("chordpro", "chopro", "cho", "crd", "pro", "chord") -> parseChordBook(body)
        else -> parseLrc(body)
    }
}

internal fun lyricTime(value: String): Long? {
    val stamp = value.trim().replace(',', '.')
    val result = when {
        stamp.endsWith("ms") -> stamp.dropLast(2).toDoubleOrNull()
        stamp.endsWith("s") -> stamp.dropLast(1).toDoubleOrNull()?.times(1000)
        stamp.endsWith("m") -> stamp.dropLast(1).toDoubleOrNull()?.times(60_000)
        stamp.endsWith("h") -> stamp.dropLast(1).toDoubleOrNull()?.times(3_600_000)
        else -> {
            val fields = stamp.split(':')
            if (fields.size !in 2..3) return null
            val seconds = fields.last().toDoubleOrNull() ?: return null
            val minutes = fields[fields.lastIndex - 1].toLongOrNull() ?: return null
            val hours = if (fields.size == 3) fields[0].toLongOrNull() ?: return null else 0L
            if (seconds !in 0.0..<60.0 || minutes !in 0..10080L || hours !in 0..168L) return null
            ((hours * 60 + minutes) * 60 + seconds) * 1000
        }
    } ?: return null
    return if (result.isFinite() && result >= 0 && result <= MAX_LYRIC_SPAN) (result + .5).toLong() else null
}

internal fun lyricColor(input: String): Int? {
    val hex = input.trim().removePrefix("#")
    val rgb = when {
        hex.length == 3 -> hex.map { "$it$it" }.joinToString("")
        hex.length == 6 || hex.length == 8 -> hex.take(6)
        else -> return null
    }
    return rgb.toIntOrNull(16)?.or(0xff000000.toInt())
}

private val chord = Regex("""\[([A-G](?:#|b)?(?:maj|min|dim|aug|sus|add|m|M)?[0-9+#b]*(?:/[A-G][b#]?)?)]""")
private val heading = Regex("""(?i)^\[((?:pre[- ]?)?chorus|verse|intro|outro|bridge|hook|interlude|副歌|主歌|前奏|尾奏|间奏|过渡)([ \d]*)]""")
private val singer = Regex("""^((?:男|女|合|合唱|独白|男声|女声|A|B|V1|V2)|[^:：\n]{1,18}?(?=\s*[：]))\s*[:：]\s*""")
private val metaTag = Regex("""(?i)^\[(ti|ar|al|by|au|length|re|ve|offset|awlrc|tool|language|kana):(.*)]$""")
private val mark = Regex("""[\[<](\d{1,5}):(\d{1,2})(?:[.:](\d{1,6}))?[\]>]""")
private val shift = Regex("""(?i)\[offset:\s*([+-]?\d{1,8})]""")

internal fun lyricLine(
    timeMs: Long, raw: String, endMs: Long? = null, words: List<MusicLyricWord> = emptyList(),
    marks: LyricMarks = LyricMarks.Empty, translation: String = "",
): MusicLyricLine? {
    if (timeMs !in 0..MAX_LYRIC_SPAN || raw.length > 4096) return null
    val line = raw.trim()
    val label = heading.find(line)?.value.orEmpty()
    val verse = line.removePrefix(label).trimStart()
    val voice = singer.find(verse)
    val text = verse.removePrefix(voice?.value.orEmpty())
    val chords = chord.findAll(text).take(32).joinToString("  ") { it.groupValues[1] }
    val content = if (chords.isEmpty()) text else chord.replace(text, "").trim()
    if (content.isBlank() || content.length > 1024) return null
    val notes = if (chords.isBlank() && voice == null && label.isEmpty()) marks else marks.copy(
        section = label.trim('[', ']').ifBlank { marks.section },
        singer = voice?.groupValues?.get(1) ?: marks.singer, chords = chords.ifBlank { marks.chords },
    )
    val until = endMs?.takeIf { it in (timeMs + 1)..MAX_LYRIC_SPAN }
    val good = words.size in 1..512 && words.first().timeMs >= timeMs &&
        words.zipWithNext().all { (a,b) -> a.timeMs <= b.timeMs } &&
        words.all { it.timeMs <= (until ?: MAX_LYRIC_SPAN) && (it.endMs == null || it.endMs >= it.timeMs) } &&
        words.joinToString("") { it.text } == content
    return MusicLyricLine(timeMs, content, translation.take(1024), if (good) words else emptyList(), until, notes)
}

internal fun timedLyrics(rows: List<MusicLyricLine>, credits: List<String> = emptyList()): MusicLyrics {
    val lines = rows.take(MAX_LYRIC_LINES).sortedBy { it.timeMs }.groupBy { it.timeMs }.map { (_, group) ->
        val lead = group.first()
        if (group.size == 1) return@map lead
        val (voices, other) = group.drop(1).filter { it.text != lead.text }.partition {
            it.marks.singer.isNotEmpty() && it.marks.singer != lead.marks.singer
        }
        val harmony = (listOf(lead.marks.harmony) + voices.map { "${it.marks.singer} · ${it.text}" })
            .filter(String::isNotBlank).distinct().joinToString(" / ").take(1024)
        val translated = (listOf(lead.translation) + other.map { it.text }).filter(String::isNotBlank)
            .distinct().joinToString(" / ").take(1024)
        lead.copy(translation = translated, marks = lead.marks.copy(harmony = harmony))
    }
    return MusicLyrics(lines, credits = credits.distinct().take(32))
}

internal fun MusicLyrics.withCompanion(other: MusicLyrics, pronunciation: Boolean = false): MusicLyrics {
    if (!isTimed || !other.hasText) return this
    val byTime = other.lines.associateBy { it.timeMs }
    val plainLines = if (other.isTimed) emptyList() else other.plain.lines().filter { it.isNotBlank() }
    return copy(lines = lines.mapIndexed { index, row ->
        val line = byTime[row.timeMs]
        val text = if (line != null) line.text.takeUnless { it == row.text } ?: line.translation
            else if (plainLines.size == lines.size) plainLines[index].trim() else ""
        when {
            text.isBlank() || text == row.text -> row
            pronunciation -> row.copy(marks = row.marks.copy(pronunciation = text.take(1024)))
            else -> row.copy(translation = text.take(1024))
        }
    })
}

private fun parseLrc(input: String): MusicLyrics {
    val offset = shift.find(input)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    val lines = ArrayList<MusicLyricLine>()
    val credits = mutableListOf<String>()
    val plain = mutableListOf<String>()
    var section = ""
    var lastStart = 0
    fun stamp(match: MatchResult): Long {
        val (min, sec, fraction) = match.destructured
        return ((min.toLong() * 60 + sec.toLong()) * 1000 + fraction.padEnd(3, '0').take(3).toLong() + offset)
            .coerceAtLeast(0L)
    }
    for (source in input.lineSequence().take(12000)) {
        if (lines.size >= MAX_LYRIC_LINES) break
        val row = source.trim()
        if (row.isEmpty() || row.length > 4096) continue
        val meta = metaTag.matchEntire(row)
        if (meta != null) {
            if (meta.groupValues[1].lowercase() in setOf("ti", "al", "ar", "by", "au", "language") && credits.size < 32)
                credits.add(meta.groupValues[2].take(180))
            continue
        }
        val tags = mark.findAll(row).take(514).toList()
        if (tags.isEmpty()) {
            if (heading.matches(row)) { section = row.trim('[', ']'); continue }
            if (lines.isEmpty()) plain.add(row)
            else if (!row.startsWith('[')) {
                for (index in lastStart until lines.size) {
                    val line = lines[index]
                    if (line.text != row && line.translation.length < 1024)
                        lines[index] = line.copy(translation = listOf(line.translation, row)
                            .filter(String::isNotBlank).joinToString(" / ").take(1024))
                }
            }
            continue
        }
        if (tags.first().range.first != 0 || tags.size > 513) continue
        var prefixes = 1
        while (prefixes < tags.size && tags[prefixes].value.startsWith('[') &&
            tags[prefixes - 1].range.last + 1 == tags[prefixes].range.first) prefixes++
        val firstText = tags[prefixes - 1].range.last + 1
        if (firstText == row.length) {
            val end = stamp(tags.first())
            val last = lines.lastOrNull()
            if (last != null && end > last.timeMs && last.endMs == null)
                lines[lines.lastIndex] = last.copy(endMs = end)
            continue
        }
        val value = row.substring(firstText)
        val text = mark.replace(value, "").trim()
        if (heading.matches(text)) { section = text.trim('[', ']'); continue }
        lastStart = lines.size
        for (prefix in tags.take(prefixes.coerceAtMost(32))) {
            val start = stamp(prefix)
            val words = mutableListOf<MusicLyricWord>()
            var begin = start
            var cursor = firstText
            for (tag in tags.drop(prefixes)) {
                val end = stamp(tag)
                val token = row.substring(cursor, tag.range.first)
                if (token.isNotEmpty()) words += MusicLyricWord(token, begin, end)
                begin = end
                cursor = tag.range.last + 1
            }
            if (tags.size > prefixes && cursor < row.length) words += MusicLyricWord(row.substring(cursor), begin)
            val end = if (cursor == row.length) begin else null
            lyricLine(start, text, end, words, LyricMarks(section = section))?.let(lines::add)
        }
        if (lastStart != lines.size) section = ""
    }
    return if (lines.isEmpty()) MusicLyrics(plain = plain.joinToString("\n").take(128 * 1024), credits = credits)
        else timedLyrics(lines, credits)
}

private fun parseChordBook(input: String): MusicLyrics {
    val directives = Regex("""^\{([^}:]+)(?::([^}]+))?}$""")
    val rows = input.lineSequence().take(MAX_LYRIC_LINES).mapNotNull { row ->
        val directive = directives.matchEntire(row.trim())
        when {
            directive != null -> when (directive.groupValues[1].lowercase()) {
                "start_of_chorus", "soc" -> "副歌"
                "start_of_verse", "sov", "start_of_bridge" -> directive.groupValues[2].ifBlank { "主歌" }
                "title", "t", "artist", "subtitle", "comment", "c" -> directive.groupValues[2].trim()
                else -> null
            }
            else -> row.take(1024)
        }
    }.toList()
    return MusicLyrics(plain = rows.joinToString("\n").trim().take(128 * 1024))
}
