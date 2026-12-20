package com.lucent.player

private val cue = Regex("""^([\d:.]{2,16}(?:,\d{1,6})?)\s*-->\s*([\d:.,]{2,20})""")
private val sbv = Regex("""^(\d{1,3}:\d\d:\d\d\.\d{1,3}),(\d{1,3}:\d\d:\d\d\.\d{1,3})$""")
private val mpl = Regex("""^\[(\d{1,9})]\[(\d{1,9})](.*)""")
private val htmlTag = Regex("""<[^>\n]{1,256}>""")
private val lineBreak = Regex("""(?i)<br\s*/?>""")
private val voiceTag = Regex("""(?i)<v(?:\.[^\s>]+)?\s+([^>]{1,80})>""")
private val rubyTag = Regex("""(?i)<rt>([^<]{1,256})</rt>""")
private val inlineTime = Regex("""<(\d{1,3}:\d{2}(?::\d{2})?\.\d{1,6})>""")
private val htmlColor = Regex("""(?i)(?:<c\.|color\s*=\s*["']?)([#\w]{3,12})""")

internal fun subtitleColor(value: String): Int? = lyricColor(when (value.lowercase()) {
    "white" -> "ffffff"
    "red" -> "ff0000"
    "green" -> "008000"
    "blue" -> "0000ff"
    "yellow" -> "ffff00"
    "cyan", "aqua" -> "00ffff"
    "pink" -> "ffc0cb"
    "lime" -> "00ff00"
    "magenta", "fuchsia" -> "ff00ff"
    "orange" -> "ffa500"
    "black" -> "000000"
    else -> value
})

private fun unescape(text: String) = text.replace("&lt;", "<").replace("&gt;", ">")
    .replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")

private fun cueText(value: String) = unescape(htmlTag.replace(rubyTag.replace(value, ""), ""))

private val languageHint = Regex("""(?i)<(?:lang\s+|p\b[^>]{0,128}?\bclass\s*=\s*['"]?)([\w-]{2,32})""")
private val translationHint = Regex("""(?i)^(?:\[(?:译文|翻译|translation)]|(?:译文|翻译|translation)\s*[:：])\s*""")

// An ordinary subtitle line break is not a translation marker. Prefer explicit
// language hints. For unmarked bilingual captions, only split distinct scripts.
private fun writingSystem(text: String): Character.UnicodeScript? {
    var script: Character.UnicodeScript? = null
    for (letter in text) {
        if (!letter.isLetter()) continue
        val current = when (val value = Character.UnicodeScript.of(letter.code)) {
            Character.UnicodeScript.COMMON, Character.UnicodeScript.INHERITED -> continue
            Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HIRAGANA -> Character.UnicodeScript.HAN
            else -> value
        }
        if (script != null && current != script) return null
        script = current
    }
    return script
}

private fun splitSubtitleText(lines: List<String>, clean: (String) -> String): Pair<String, String> {
    val first = lines.first()
    if (lines.size == 1) return first to ""
    val language = languageHint.find(first)?.groupValues?.get(1)
    val script = writingSystem(clean(first))
    val original = mutableListOf(first)
    val translation = mutableListOf<String>()
    for (line in lines.drop(1)) {
        val text = clean(line)
        val other = languageHint.find(line)?.groupValues?.get(1)
        val label = translationHint.find(text)?.value
        val translated = when {
            label != null -> true
            language != null && other != null -> !language.equals(other, ignoreCase = true)
            script != null -> writingSystem(text)?.let { it != script } == true
            else -> false
        }
        if (translated) translation += text.removePrefix(label.orEmpty()) else original += line
    }
    return original.joinToString("\n") to translation.joinToString("\n")
}

private fun subtitleLine(start: Long, end: Long?, lines: List<String>): MusicLyricLine? {
    if (end != null && end <= start) return null
    val values = lines.flatMap { lineBreak.split(it) }.filter { cueText(it).isNotBlank() }
    val first = values.firstOrNull() ?: return null
    val voice = voiceTag.find(first)?.groupValues?.get(1).orEmpty()
    val (otherVoices, rest) = values.drop(1).partition {
        val who = voiceTag.find(it)?.groupValues?.get(1)
        who != null && who != voice
    }
    val (main, translation) = splitSubtitleText(listOf(first) + rest, ::cueText)
    val ruby = rubyTag.findAll(main).joinToString(" ") { it.groupValues[1] }
    val color = htmlColor.find(main)?.groupValues?.get(1)?.let(::subtitleColor)
    val timeMarks = inlineTime.findAll(main).toList()
    val words = mutableListOf<MusicLyricWord>()
    var time = start
    var cursor = 0
    for (token in timeMarks) {
        val next = lyricTime(token.groupValues[1]) ?: continue
        val text = cueText(main.substring(cursor, token.range.first))
        if (text.isNotEmpty()) words += MusicLyricWord(text, time, next)
        time = next
        cursor = token.range.last + 1
    }
    if (timeMarks.isNotEmpty() && cursor < main.length) {
        val tail = cueText(main.substring(cursor))
        if (tail.isNotEmpty()) words += MusicLyricWord(tail, time, end)
    }
    return lyricLine(start, cueText(main), end, words,
        LyricMarks(singer = voice, pronunciation = ruby,
            harmony = otherVoices.joinToString(" / ") { cueText(it) }, color = color),
        translation)
}

internal fun parseSubtitleLyrics(body: String): MusicLyrics {
    val rows = mutableListOf<MusicLyricLine>()
    val text = mutableListOf<String>()
    var start: Long? = null
    var end: Long? = null
    fun flush() {
        start?.let { stamp ->
            if (end != null) subtitleLine(stamp, end, text)?.let(rows::add)
        }
        start = null
        text.clear()
    }
    for (source in body.lineSequence().take(20_000)) {
        if (rows.size >= MAX_LYRIC_LINES) break
        val value = source.trim()
        if (value.isEmpty() || value.length > 4096) { flush(); continue }
        val direct = mpl.matchEntire(value)
        if (direct != null) {
            flush()
            val (from, to, line) = direct.destructured
            subtitleLine(from.toLong() * 100, to.toLong() * 100, line.split('|').map { it.removePrefix("/") })
                ?.let(rows::add)
            continue
        }
        val marker = cue.find(value) ?: sbv.matchEntire(value)
        if (marker != null) {
            flush()
            start = lyricTime(marker.groupValues[1])
            end = lyricTime(marker.groupValues[2])
        } else if (start != null && text.size < 8) text += value
    }
    flush()
    return timedLyrics(rows)
}

internal fun parseSamiLyrics(body: String): MusicLyrics {
    val sync = Regex("""(?i)<sync\b[^>]{0,160}?\bstart\s*=\s*['"]?(\d{1,9})[^>]{0,160}>""")
    val paragraph = Regex("""(?i)(?=<p\b)""")
    val marks = sync.findAll(body).take(MAX_LYRIC_LINES + 1).toList()
    val rows = mutableListOf<MusicLyricLine>()
    for ((i, marker) in marks.withIndex()) {
        val after = marks.getOrNull(i + 1)
        val stop = after?.range?.first ?: body.length
        val begin = marker.range.last + 1
        if (stop - begin > 4096) continue
        val lines = paragraph.split(body.substring(begin, stop)).map { it.trim() }
        subtitleLine(marker.groupValues[1].toLong(), after?.groupValues?.get(1)?.toLong(), lines)?.let(rows::add)
    }
    return timedLyrics(rows)
}

private val assOverrides = Regex("""\{[^}]{1,512}\}""")
private val assTiming = Regex("""(?i)\\(?:kf|ko|k)(\d{1,7})""")
private val assColor = Regex("""(?i)\\1?c&H([0-9a-f]{6})""")
private val drawing = Regex("""\\p[1-9]""")
private fun assRgb(hex: String): Int? {
    val bgr = hex.trim().removePrefix("&H").trimEnd('&').takeLast(6)
    if (bgr.length != 6) return null
    return lyricColor(bgr.substring(4) + bgr.substring(2, 4) + bgr.substring(0, 2))
}

// ASS and SSA share the event syntax. Honour Format overrides and retain commas in Text.
internal fun parseAssLyrics(body: String): MusicLyrics {
    val rows = mutableListOf<MusicLyricLine>()
    val colors = mutableMapOf<String, Int>()
    var fields = listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
    var styleFields = listOf("name", "fontname", "fontsize", "primarycolour")
    var styleSection = false
    for (source in body.lineSequence().take(20_000)) {
        if (rows.size >= MAX_LYRIC_LINES) break
        val row = source.trim()
        if (row.length > 4096) continue
        if (row.startsWith('[')) { styleSection = row.contains("styles", true); continue }
        val data = row.substringAfter(':', "").trimStart()
        if (row.startsWith("Format:", true)) {
            val format = data.split(',').map { it.trim().lowercase() }
            if (styleSection) styleFields = format
            else if (format.lastOrNull() == "text") fields = format
            continue
        }
        if (row.startsWith("Style:", true) && colors.size < 256) {
            val values = data.split(',')
            val name = values.getOrNull(styleFields.indexOf("name"))?.trim() ?: continue
            values.getOrNull(styleFields.indexOf("primarycolour"))?.let(::assRgb)?.let { colors[name] = it }
            continue
        }
        if (!row.startsWith("Dialogue:", true)) continue
        val values = data.split(',', limit = fields.size)
        fun read(field: String) = values.getOrNull(fields.indexOf(field))?.trim().orEmpty()
        val start = lyricTime(read("start")) ?: continue
        val end = lyricTime(read("end")) ?: continue
        if (end <= start) continue
        val lines = read("text").replace("\\h", " ").split("\\N", "\\n")
        val (main, translation) = splitSubtitleText(lines) { assOverrides.replace(it, "") }
        if (drawing.containsMatchIn(main)) continue
        val words = mutableListOf<MusicLyricWord>()
        val markers = assOverrides.findAll(main).filter { assTiming.containsMatchIn(it.value) }.toList()
        var position = start
        for ((i, marker) in markers.withIndex()) {
            val duration = assTiming.find(marker.value)!!.groupValues[1].toLong() * 10L
            val text = assOverrides.replace(main.substring(marker.range.last + 1,
                markers.getOrNull(i + 1)?.range?.first ?: main.length), "")
            if (text.isNotEmpty()) words += MusicLyricWord(text, position, position + duration)
            position += duration
        }
        val color = assColor.find(main)?.groupValues?.get(1)?.let(::assRgb) ?: colors[read("style")]
        lyricLine(start, assOverrides.replace(main, ""), end, words,
            LyricMarks(singer = read("name").ifBlank { read("actor") }.take(80), color = color),
            translation)?.let(rows::add)
    }
    return timedLyrics(rows)
}

private val rowTiming = Regex("""^\[(\d{1,9}),(\d{1,9})]""")
private val voiceProperty = Regex("""^\[([0-8])]""")
private val relativeWord = Regex("""<(\d{1,9}),(\d{1,9}),\d{1,6}>""")
private val absoluteWord = Regex("""\((\d{1,9}),(\d{1,9})(?:,\d{1,6})?\)""")

// Plain text only. KRC offsets are relative to the line. YRC precedes its syllable,
// whereas QRC and Lyricify Syllable put absolute milliseconds after it.
internal fun parseWordLyrics(body: String, ext: String): MusicLyrics {
    val input = if (ext == "qrc" && body.contains("LyricContent=\"")) {
        unescape(body.substringAfter("LyricContent=\"").substringBefore('"'))
            .replace("&#10;", "\n").replace("&#xA;", "\n")
    } else body
    val rows = mutableListOf<MusicLyricLine>()
    for (source in input.lineSequence().take(12_000)) {
        if (rows.size >= MAX_LYRIC_LINES) break
        val row = source.trim()
        if (row.length > 4096) continue
        val header = rowTiming.find(row)
        val role = voiceProperty.find(row)?.groupValues?.get(1)?.toInt()
        if (header == null && role == null) continue
        val from = header?.groupValues?.get(1)?.toLong()
        val text = row.substringAfter(']')
        val relative = text.startsWith('<')
        val tokens = (if (relative) relativeWord else absoluteWord).findAll(text).take(513).toList()
        if (tokens.size !in 1..512) continue
        val prefix = relative || (header != null && tokens.first().range.first == 0 && ext != "qrc")
        val words = mutableListOf<MusicLyricWord>()
        for ((i, token) in tokens.withIndex()) {
            val (time, duration) = token.destructured
            val begin = time.toLong() + if (relative) (from ?: 0L) else 0L
            val value = if (prefix) text.substring(token.range.last + 1,
                tokens.getOrNull(i + 1)?.range?.first ?: text.length)
            else text.substring((tokens.getOrNull(i - 1)?.range?.last ?: -1) + 1, token.range.first)
            if (value.isNotEmpty()) words += MusicLyricWord(value, begin, begin + duration.toLong())
        }
        if (words.isEmpty()) continue
        val begin = from ?: words.first().timeMs
        val end = header?.let { begin + it.groupValues[2].toLong() } ?: words.last().endMs
        val voice = when (role?.rem(3)) { 1 -> "A"; 2 -> "B"; else -> "" }
        val line = lyricLine(begin, words.joinToString("") { it.text }, end, words,
            LyricMarks(singer = voice)) ?: continue
        val last = rows.lastOrNull()
        if (role != null && role >= 6 && last != null && begin >= last.timeMs && begin <= (last.endMs ?: last.timeMs)) {
            val harmony = listOf(last.marks.harmony, line.text).filter(String::isNotBlank).joinToString(" / ")
            rows[rows.lastIndex] = last.copy(marks = last.marks.copy(harmony = harmony.take(1024)))
        } else rows += line
    }
    return timedLyrics(rows)
}
