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

// The painter indexes words in the cleaned text. Remove only the exact source ranges
// that were consumed by the heading, voice or chords, even when a tag spans two words.
private fun lyricWordsForDisplay(
    words: List<MusicLyricWord>, line: String, verse: String, content: String,
): List<MusicLyricWord> {
    if (words.size !in 1..512 || words.sumOf { it.text.length } > 4096) return emptyList()
    val source = words.joinToString("") { it.text }
    if (source == content) return words
    val trimmed = source.trim()
    if (trimmed != line && trimmed != content) return emptyList()
    val body = if (trimmed == line) verse else content
    val start = source.indexOfFirst { !it.isWhitespace() } + trimmed.length - body.length
    val keep = BooleanArray(source.length) { it in start until (start + body.length) }
    if (body != content) for (tag in chord.findAll(body)) {
        for (i in tag.range) keep[start + i] = false
    }
    val first = source.indices.firstOrNull { keep[it] && !source[it].isWhitespace() } ?: return emptyList()
    val last = source.indices.last { keep[it] && !source[it].isWhitespace() }
    var cursor = 0
    return words.mapNotNull { word ->
        val token = word.text.filter { val i = cursor++; i in first..last && keep[i] }
        if (token.isEmpty()) null else word.copy(text = token)
    }
}

internal fun lyricLine(
    timeMs: Long, raw: String, endMs: Long? = null, words: List<MusicLyricWord> = emptyList(),
    marks: LyricMarks = LyricMarks.Empty, translation: String = "",
): MusicLyricLine? {
    if (timeMs !in 0..MAX_LYRIC_SPAN || raw.length > 4096) return null
    val line = raw.trim()
    val label = heading.find(line)?.value.orEmpty()
    val verse = line.removePrefix(label).trimStart()
    val voice = singer.find(verse)?.takeUnless {
        // A foreign phrase before a Chinese colon can be the lyric itself.
        '：' in it.value && splitBilingualLyric(verse) != null
    }
    val text = verse.removePrefix(voice?.value.orEmpty())
    val chords = chord.findAll(text).take(32).joinToString("  ") { it.groupValues[1] }
    val content = if (chords.isEmpty()) text else chord.replace(text, "").trim()
    if (content.isBlank() || content.length > 1024) return null
    val notes = if (chords.isBlank() && voice == null && label.isEmpty()) marks else marks.copy(
        section = label.trim('[', ']').ifBlank { marks.section },
        singer = voice?.groupValues?.get(1) ?: marks.singer, chords = chords.ifBlank { marks.chords },
    )
    val until = endMs?.takeIf { it in (timeMs + 1)..MAX_LYRIC_SPAN }
    val tokens = lyricWordsForDisplay(words, line, text, content)
    val limit = until ?: MAX_LYRIC_SPAN
    val good = tokens.isNotEmpty() && tokens.first().timeMs >= timeMs &&
        tokens.zipWithNext().all { (a,b) -> a.timeMs <= b.timeMs } &&
        tokens.all { it.timeMs <= limit && (it.endMs == null || it.endMs in it.timeMs..limit) } &&
        tokens.joinToString("") { it.text } == content
    return MusicLyricLine(timeMs, content, translation.take(1024), if (good) tokens else emptyList(), until, notes)
}

// Cleaning tags and validating timestamps must happen before splitting. The
// painter uses UTF-16 positions in the cleaned original, never the translation.
private fun MusicLyricLine.separateTranslation(pair: BilingualLyric, nextTime: Long?): MusicLyricLine {
    var cursor = 0
    val kept = words.mapNotNull { word ->
        val start = cursor
        cursor += word.text.length
        val from = maxOf(start, pair.originalStart)
        val to = minOf(cursor, pair.originalEnd)
        when {
            from >= to -> null
            start == from && cursor == to -> word
            else -> word.copy(text = text.substring(from, to))
        }
    }
    // Removing a timestamped translation must not end the line at the first
    // Chinese token. Preserve the original line's endpoint or its next cue.
    val until = endMs ?: words.lastOrNull()?.endMs
        ?: nextTime?.takeIf { kept.lastOrNull()?.endMs != null }
    return copy(text = pair.original, translation = pair.translation, words = kept, endMs = until)
}

internal fun timedLyrics(rows: List<MusicLyricLine>, credits: List<String> = emptyList()): MusicLyrics {
    val timedGroups = rows.take(MAX_LYRIC_LINES).sortedBy { it.timeMs }.groupBy { it.timeMs }.values.toList()
    val inlineCredits = timedGroups.mapNotNull { it.firstOrNull()?.text?.takeIf(::isLyricCredit) }
    val groups = timedGroups.filterNot { it.firstOrNull()?.text?.let(::isLyricCredit) == true }
    val pattern = BilingualPattern()
    val candidates = groups.map { group ->
        val first = group.first()
        if (isLyricCredit(first.text)) return@map null
        val companion = first.translation.takeIf { it.isNotBlank() } ?: group.firstOrNull {
            !sameLyricWords(it.text, first.text) && (it.marks.singer.isEmpty() || it.marks.singer == first.marks.singer)
        }?.text
        val pair = splitBilingualLyric(first.text)
        val candidate = when {
            pair == null || first.hasSungChinese(pair) -> null
            companion == null -> pair
            companion == pair.translation || companion == pair.original -> pair.copy(explicit = true)
            // Already translated by the author. The primary may itself be mixed.
            else -> null
        }
        if (candidate == null && companion != null && isAuthoredBilingualPair(first.text, companion))
            pattern.observe(first.text, companion)
        else pattern.observeCandidate(candidate)
        candidate
    }
    val lines = groups.mapIndexed { index, group ->
        val first = group.first()
        val nextTime = groups.getOrNull(index + 1)?.first()?.timeMs
        val pair = candidates[index]
        val lead = if (pair != null && pattern.accepts(pair))
            first.separateTranslation(pair, nextTime) else first
        if (group.size == 1) return@mapIndexed lead
        val (voices, other) = group.drop(1).filter { !sameLyricWords(it.text, first.text) }.partition {
            it.marks.singer.isNotEmpty() && it.marks.singer != lead.marks.singer
        }
        val harmony = (listOf(lead.marks.harmony) + voices.map { "${it.marks.singer} · ${it.text}" })
            .filter(String::isNotBlank).distinct().joinToString(" / ").take(1024)
        val translated = (listOf(lead.translation) + other.map {
            val repeated = splitBilingualLyric(it.text)
            when {
                it.text == lead.text -> it.translation
                repeated?.original == lead.text -> repeated.translation
                else -> it.text
            }
        }).filter(String::isNotBlank)
            .distinct().joinToString(" / ").take(1024)
        lead.copy(translation = translated, marks = lead.marks.copy(harmony = harmony))
    }
    return MusicLyrics(lines, credits = (credits + inlineCredits).distinct().take(32))
}

private fun MusicLyrics.companionTexts(other: MusicLyrics): List<String> {
    if (!isTimed || !other.hasText) return emptyList()
    val byTime = other.lines.associateBy { it.timeMs }
    if (!other.isTimed && other.plainTranslationRows.isNotEmpty()) {
        // A bilingual TXT has two display rows per cue. Never pair it by row
        // number alone, since an unmatched original would be shown as a translation.
        val rows = other.plain.lines()
        val originals = rows.indices.filterNot { it in other.plainTranslationRows }
        if (originals.size != lines.size || originals.indices.any { rows[originals[it]].trim() != lines[it].text })
            return emptyList()
        return originals.map { i ->
            if (i + 1 in other.plainTranslationRows) rows.getOrNull(i + 1).orEmpty().trim().take(1024) else ""
        }
    }
    val plainLines = if (other.isTimed) emptyList() else other.plain.lines().filter { it.isNotBlank() }
    if (!other.isTimed && plainLines.size != lines.size) return emptyList()
    return lines.mapIndexed { index, row ->
        val line = byTime[row.timeMs]
        val text = when {
            line == null -> plainLines.getOrNull(index)?.trim().orEmpty()
            line.text == row.text -> line.translation
            // An embedded bilingual track can punctuate the same original differently.
            sameLyricWords(line.text, row.text) -> line.translation
            else -> line.text
        }
        text.takeUnless { it == row.text }.orEmpty().take(1024)
    }
}

internal fun canMatchLyricCompanion(main: MusicLyrics, other: MusicLyrics): Boolean =
    main.companionTexts(other).any { it.isNotBlank() }

internal fun MusicLyrics.withCompanion(
    other: MusicLyrics, pronunciation: Boolean = false, fillMissingOnly: Boolean = false,
): MusicLyrics {
    val matches = companionTexts(other)
    if (matches.none { it.isNotBlank() }) return this
    return copy(lines = lines.mapIndexed { index, row ->
        val text = matches[index]
        when {
            text.isBlank() -> row
            pronunciation -> row.copy(marks = row.marks.copy(pronunciation = text))
            fillMissingOnly && row.translation.isNotBlank() -> row
            else -> row.copy(translation = text)
        }
    })
}

/** Plain text keeps its original order and remains scrollable without a timeline. */
internal fun untimedLyrics(
    rows: List<String>, credits: List<String>, authored: Map<Int, String> = emptyMap(),
): MusicLyrics {
    val pattern = BilingualPattern()
    val pairs = mutableMapOf<Int, BilingualLyric>()
    val consumesNext = mutableSetOf<Int>()
    var chars = 0
    var limit = 0
    while (limit < rows.size && chars < 128 * 1024) {
        val i = limit++
        val row = rows[i]
        chars += row.length + 1
        val translation = authored[i]
        if (translation != null) {
            chars += translation.length + 1
            pattern.observe(row.takeIf { isAuthoredBilingualPair(it, translation) }, translation)
            continue
        }
        if (row.isBlank() || heading.matches(row) || isLyricCredit(row)) continue
        val next = rows.getOrNull(limit)?.takeUnless { limit in authored || isLyricCredit(it) }
        val inline = splitBilingualLyric(row)
        val pair = when {
            inline != null && inline.translation == next -> inline.copy(explicit = true)
            inline != null || next == null -> inline
            // Two adjacent plain rows are weak evidence, even though the
            // temporary separator looks like a hard break to the tokenizer.
            else -> splitBilingualLyric("$row\n$next")?.takeIf {
                it.original == row && it.translation == next
            }?.copy(explicit = false)
        }
        pattern.observeCandidate(pair)
        if (pair != null) {
            pairs[i] = pair
            if (next != null && next == pair.translation) {
                consumesNext += i
                chars += next.length + 1
                limit++
            }
        }
    }
    val result = mutableListOf<String>()
    val translations = mutableSetOf<Int>()
    val inlineCredits = rows.asSequence().filter(::isLyricCredit).map { it.take(180) }.take(32).toList()
    var i = 0
    while (i < limit) {
        if (isLyricCredit(rows[i])) {
            i++
            continue
        }
        val pair = pairs[i]?.takeIf(pattern::accepts)
        result += pair?.original ?: rows[i]
        val translation = authored[i] ?: pair?.translation
        if (translation != null) {
            translations += result.size
            result += translation
            if (i in consumesNext) i++
        }
        i++
    }
    val plain = result.joinToString("\n").take(128 * 1024)
    return MusicLyrics(plain = plain, credits = (credits + inlineCredits).distinct().take(32),
        plainTranslationRows = translations)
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
            if (heading.matches(row)) {
                if (lines.isEmpty()) plain.add(row)
                section = row.trim('[', ']')
                continue
            }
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
    if (lines.isEmpty()) return untimedLyrics(plain, credits)
    return timedLyrics(lines, credits + plain.asSequence().filter(::isLyricCredit).take(32).toList())
}

private fun parseChordBook(input: String): MusicLyrics {
    val directives = Regex("""^\{([^}:]+)(?::([^}]*))?\}$""")
    val rows = mutableListOf<String>()
    val credits = linkedSetOf<String>()
    for (source in input.lineSequence().take(MAX_LYRIC_LINES)) {
        val row = source.take(4096).trimEnd()
        val directive = directives.matchEntire(row.trimStart())
        if (directive != null) {
            val name = directive.groupValues[1].trim().lowercase()
            val value = directive.groupValues[2].trim()
            val heading = when (name) {
                "start_of_chorus", "soc", "chorus" -> "副歌"
                "start_of_verse", "sov" -> "主歌"
                "start_of_bridge", "sob" -> "过渡"
                "start_of_intro" -> "前奏"
                "start_of_interlude" -> "间奏"
                "start_of_outro" -> "尾奏"
                else -> ""
            }
            when {
                heading.isNotEmpty() -> rows.add("[" + value.ifBlank { heading } + "]")
                name in setOf("title", "t", "artist", "subtitle", "st", "album", "composer", "lyricist") -> {
                    if (value.isNotEmpty()) {
                        rows += value
                        if (credits.size < 32) credits += value.take(180)
                    }
                }
                name in setOf("comment", "c", "comment_italic", "ci", "comment_box", "cb") -> rows += value
            }
            continue
        }
        // A separate chord line keeps the verse legible in proportional fonts, without
        // inventing a time axis or dropping a chord-only instrumental passage.
        val symbols = chord.findAll(row).joinToString("  ") { it.value }
        if (symbols.isBlank()) rows.add(row)
        else {
            rows += symbols
            val words = chord.replace(row, "").trim()
            if (words.isNotBlank()) rows += words
        }
    }
    return MusicLyrics(plain = rows.joinToString("\n").trim().take(128 * 1024), credits = credits.toList())
}
