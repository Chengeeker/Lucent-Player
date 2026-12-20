package com.lucent.player

import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import kotlin.math.roundToLong

// Keep text nodes in document order. In a TTML line the whitespace between spans is meaningful.
private class LyricNode(val name: String, val attrs: Map<String, String> = emptyMap()) {
    val content = mutableListOf<Any>()
    val children: Sequence<LyricNode> get() = content.asSequence().filterIsInstance<LyricNode>()
    operator fun get(field: String): String = attrs[field].orEmpty()
    fun child(name: String) = children.firstOrNull { it.name == name }
    fun descendants(): Sequence<LyricNode> = children.flatMap { sequenceOf(it) + it.descendants() }
    fun text(): String = buildString {
        fun collect(node: LyricNode) {
            for (part in node.content) when {
                part is String -> append(part)
                part is LyricNode && part.name == "br" -> append('\n')
                part is LyricNode -> collect(part)
            }
        }
        collect(this@LyricNode)
    }.trim()
}

private class XmlLyricsHandler : DefaultHandler() {
    private val stack = mutableListOf(LyricNode("document"))
    private var count = 0
    private var length = 0
    val document get() = stack.first().children.single()

    override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
        throw SAXException("External references are not allowed")

    override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
        require(++count <= 30_000 && stack.size <= 40 && attributes.length <= 48)
        val attrs = buildMap<String, String> {
            for (index in 0 until attributes.length) {
                val key = attributes.getQName(index).ifEmpty { attributes.getLocalName(index) }
                if (key == "xmlns" || key.startsWith("xmlns:")) continue
                put(key.substringAfter(':').lowercase(), attributes.getValue(index).take(512))
            }
        }
        val name = qName.orEmpty().ifEmpty { localName.orEmpty() }.substringAfter(':').lowercase()
        val node = LyricNode(name, attrs)
        stack.last().content.add(node)
        stack.add(node)
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        this.length += length
        require(this.length <= 512 * 1024)
        stack.last().content.add(String(ch, start, length))
    }

    override fun endElement(uri: String?, localName: String?, qName: String?) {
        stack.removeAt(stack.lastIndex)
    }
}

internal fun parseLyricXml(body: String): MusicLyrics {
    // Reject declarations before handing the input to either Android's Expat or the JVM SAX reader.
    if (body.length > 512 * 1024 || body.contains("<!DOCTYPE", true) || body.contains("<!ENTITY", true))
        return MusicLyrics()
    return try {
        val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = false; isValidating = false }.newSAXParser()
        val handler = XmlLyricsHandler()
        reader.parse(InputSource(StringReader(body)), handler)
        val root = handler.document
        when (root.name) {
            "tt" -> parseTimedText(root)
            "score-partwise" -> parseScore(root)
            "song" -> parseSongBook(root)
            else -> MusicLyrics()
        }
    } catch (_: Exception) {
        MusicLyrics()
    }
}

private class TtmlClock(tt: LyricNode) {
    private val rate = tt["framerate"].toDoubleOrNull()?.takeIf { it in 1.0..240.0 } ?: 30.0
    private val ticks = tt["tickrate"].toDoubleOrNull()?.takeIf { it in 1.0..1_000_000_000.0 } ?: 1.0
    private val song = tt["timing"].isNotBlank() || tt.descendants().any {
        it["song-part"].isNotBlank() || it["key"].isNotBlank()
    }
    fun time(value: String, parent: Long = 0L): Long? {
        if (value.isBlank()) return null
        val input = value.trim()
        val ms = when {
            input.endsWith('t') || input.endsWith('f') -> {
                val amount = input.dropLast(1).toDoubleOrNull()?.takeIf { it in 0.0..1e15 } ?: return null
                (amount * 1000 / if (input.endsWith('t')) ticks else rate).roundToLong()
            }
            input.count { it == ':' } == 3 -> {
                val base = lyricTime(input.substringBeforeLast(':')) ?: return null
                val frame = input.substringAfterLast(':').toDoubleOrNull()?.takeIf { it in 0.0..rate } ?: return null
                base + (1000 * frame / rate).roundToLong()
            }
            else -> lyricTime(input) ?: return null
        }
        // Apple Music / AMLL spans use the song timeline, including when wrapped in a timed div.
        if (ms !in 0..MAX_LYRIC_SPAN) return null
        return (if (song) ms else parent + ms).takeIf { it in 0..MAX_LYRIC_SPAN }
    }
}

private class TtmlLine(private val clock: TtmlClock, private val styles: Map<String, String>) {
    val text = StringBuilder()
    val words = mutableListOf<MusicLyricWord>()
    var translation = ""
    var pronunciation = ""
    var harmony = ""
    var color: Int? = null
    var singer = ""
    private fun collect(part: String, begin: Long?, end: Long?) {
        val token = part.replace(xmlWhitespace, " ")
        if (token.isBlank() && ('\n' in part || text.isEmpty())) return
        if (text.length > 4096) return
        text.append(token)
        if (begin != null && token.isNotBlank() && words.lastOrNull()?.timeMs != begin)
            words.add(MusicLyricWord(token, begin, end))
        else if (words.isNotEmpty()) {
            val last = words.last()
            words[words.lastIndex] = last.copy(text = last.text + token)
        }
    }
    fun read(node: LyricNode, base: Long, wordStart: Long? = null, wordEnd: Long? = null) {
        val role = node["role"].lowercase()
        when {
            role == "x-translation" || role == "translation" -> {
                if (translation.isBlank()) translation = node.text().take(1024)
                return
            }
            role in setOf("x-roman", "x-transliteration", "x-phonetic", "x-ruby") ||
                node["ruby"].startsWith("text", true) || node.name == "rt" -> {
                if (pronunciation.length < 1024) pronunciation = (pronunciation + " " + node.text()).trim().take(1024)
                return
            }
            role == "x-bg" || role == "background" -> {
                if (harmony.length < 1024) {
                    val backing = TtmlLine(clock, styles)
                    for (part in node.content) when (part) {
                        is String -> backing.collect(part, null, null)
                        is LyricNode -> backing.read(part, base)
                    }
                    harmony = (harmony + " " + backing.text).trim().take(1024)
                }
                return
            }
            node.name == "br" -> { collect(" ", null, null); return }
        }
        val start = if (node.name == "span") clock.time(node["begin"], base) ?: wordStart else wordStart
        val end = if (start == null) null else clock.time(node["end"], base)
            ?: clock.time(node["dur"])?.plus(start) ?: wordEnd
        if (color == null) color = subtitleColor(node["color"].ifBlank { styles[node["style"]].orEmpty() })
        if (singer.isEmpty()) singer = node["agent"]
        for (part in node.content) when (part) {
            is String -> collect(part, start, end)
            is LyricNode -> read(part, start ?: base, start, end)
        }
    }
}

private val xmlWhitespace = Regex("""[ \t\r\n]+""")

private fun parseTimedText(root: LyricNode): MusicLyrics {
    val clock = TtmlClock(root)
    val head = root.child("head")
    val styles = mutableMapOf<String, String>()
    val agents = mutableMapOf<String, String>()
    val credits = mutableListOf<String>()
    val translations = mutableMapOf<String, String>()
    val roman = mutableMapOf<String, String>()
    fun metadata(node: LyricNode, phonetic: Boolean = false) {
        val id = node["id"]
        when (node.name) {
            "style" -> if (id.isNotEmpty()) styles[id] = node["color"]
            "agent" -> if (id.isNotEmpty()) agents[id] = node.child("name")?.text()?.take(80).orEmpty().ifBlank { id }
            "title", "songwriter", "author", "copyright" -> if (credits.size < 32) credits.add(node.text().take(180))
            "meta" -> if (node["key"] in setOf("musicName", "artists", "album", "ttmlAuthorGithub") &&
                credits.size < 32) credits.add(node["value"].take(180))
            "text" -> {
                val map = if (phonetic) roman else translations
                val key = node["for"].removePrefix("#")
                if (key.isNotEmpty() && key !in map) map[key] = node.text().take(1024)
                return
            }
        }
        node.children.forEach { metadata(it, phonetic || node.name == "transliteration") }
    }
    if (head != null) metadata(head)
    val rows = mutableListOf<MusicLyricLine>()
    val plain = mutableListOf<String>()
    val plainTranslations = mutableMapOf<Int, String>()
    var pendingSection = ""
    fun visit(node: LyricNode, parent: Long?, parentSinger: String) {
        if (rows.size + plain.size >= MAX_LYRIC_LINES) return
        val start = clock.time(node["begin"], parent ?: 0L)
        val who = node["agent"].ifBlank { parentSinger }
        if (node["song-part"].isNotBlank()) pendingSection = node["song-part"].take(80)
        if (node.name != "p") {
            node.children.forEach { visit(it, start ?: parent, who) }
            return
        }
        val content = TtmlLine(clock, styles)
        content.read(node, start ?: parent ?: 0L)
        val text = content.text.toString().trim()
        if (text.isBlank()) return
        val begin = start ?: content.words.firstOrNull()?.timeMs ?: parent
        val key = node["key"].ifEmpty { node["id"] }
        val translation = content.translation.ifBlank { translations[key].orEmpty() }
        if (begin == null) {
            if (translation.isNotBlank() && translation != text) plainTranslations[plain.size] = translation
            plain += text.take(1024)
            return
        }
        val end = clock.time(node["end"], parent ?: 0L) ?: clock.time(node["dur"])?.plus(begin)
            ?: content.words.lastOrNull()?.endMs
        val agent = content.singer.ifBlank { who }.removePrefix("#")
        val marks = LyricMarks(
            singer = agents[agent] ?: agent.take(80),
            section = pendingSection,
            pronunciation = content.pronunciation.ifBlank { roman[key].orEmpty() },
            harmony = content.harmony,
            color = content.color,
        )
        val words = content.words
        if (words.isNotEmpty()) {
            words[0] = words.first().copy(text = words.first().text.trimStart())
            words[words.lastIndex] = words.last().copy(text = words.last().text.trimEnd())
        }
        lyricLine(begin, text, end, words, marks, translation)
            ?.let { rows.add(it); pendingSection = "" }
    }
    root.child("body")?.let { visit(it, null, "") }
    return if (rows.isEmpty()) untimedLyrics(plain, credits, plainTranslations) else timedLyrics(rows, credits)
}

private fun parseSongBook(root: LyricNode): MusicLyrics {
    val lyrics = root.child("lyrics") ?: return MusicLyrics()
    val credits = root.descendants().filter { it.name == "title" || it.name == "author" }
        .take(20).map { it.text().take(180) }.toList()
    if (lyrics.children.none()) return MusicLyrics(plain = lyrics.text().take(128 * 1024), credits = credits)
    val text = buildString {
        fun render(node: LyricNode) {
            when (node.name) {
                "br" -> appendLine()
                "chord" -> append('[').append(node["name"].ifBlank { node["root"] }).append(']')
                "verse" -> if (node["name"].isNotBlank()) appendLine("[" + node["name"] + "]")
            }
            for (part in node.content) when (part) {
                is String -> if (part.isNotBlank() || node.name == "lines" && '\n' !in part) append(part)
                is LyricNode -> render(part)
            }
            if (node.name == "lines" || node.name == "verse") appendLine()
        }
        render(lyrics)
    }.trim().take(128 * 1024)
    return MusicLyrics(plain = text, credits = credits)
}

private fun LyricNode.childText(name: String) = child(name)?.text().orEmpty()

private fun noteName(step: String, alter: String) = step + when (alter) {
    "1" -> "♯"
    "-1" -> "♭"
    else -> ""
}

// Read the first vocal part in score order. A measure forms a phrase. Preserve rests,
// note onsets and explicit tempo changes instead of guessing new timings from text.
private fun parseScore(root: LyricNode): MusicLyrics {
    val part = root.children.firstOrNull { it.name == "part" && it.descendants().any { e -> e.name == "lyric" } }
        ?: return MusicLyrics()
    val credits = root.descendants().filter { it.name in setOf("creator", "work-title", "movement-title") }
        .take(20).map { it.text().take(180) }.toList()
    val rows = mutableListOf<MusicLyricLine>()
    var divisions = 1.0
    var tempo = 120.0
    var clock = 0.0
    for (measure in part.children.filter { it.name == "measure" }) {
        if (rows.size >= MAX_LYRIC_LINES || clock > MAX_LYRIC_SPAN) break
        val sectionStart = clock
        var latest = clock
        val words = mutableListOf<MusicLyricWord>()
        val notes = mutableListOf<String>()
        val chords = mutableListOf<String>()
        var section = ""
        for (event in measure.children) {
            if (event.name == "attributes") {
                divisions = event.childText("divisions").toDoubleOrNull()?.takeIf { it in 0.001..1e7 } ?: divisions
            }
            if (event.name == "direction" || event.name == "sound") {
                tempo = (event.child("sound") ?: event)["tempo"].toDoubleOrNull()
                    ?.takeIf { it in 1.0..2000.0 } ?: tempo
                section = event.child("direction-type")?.childText("rehearsal")?.take(80) ?: section
            }
            if (event.name == "harmony") {
                val tone = event.child("root") ?: continue
                val symbol = noteName(tone.childText("root-step"), tone.childText("root-alter"))
                val kind = event.child("kind")
                val suffix = kind?.get("text").orEmpty().ifBlank {
                    when (val value = kind?.text()) { "minor" -> "m"; "major", null -> ""; else -> value }
                }
                chords += symbol + suffix
            }
            if (event.name !in setOf("backup", "forward", "note") || event.child("chord") != null) continue
            val units = event.childText("duration").toDoubleOrNull()?.takeIf { it in 0.0..1e7 } ?: continue
            val duration = units * 60000.0 / tempo / divisions
            if (event.name == "backup") { clock = maxOf(sectionStart, clock - duration); continue }
            val startMs = clock.roundToLong()
            clock += duration
            latest = maxOf(latest, clock)
            val lyric = event.child("lyric") ?: continue
            val syllable = lyric.childText("text")
            if (syllable.isEmpty() || words.size >= 512 || clock > MAX_LYRIC_SPAN) continue
            val gap = if (lyric.childText("syllabic") in setOf("single", "end")) " " else ""
            words += MusicLyricWord(syllable + gap, startMs, clock.roundToLong())
            event.child("pitch")?.let {
                notes += noteName(it.childText("step"), it.childText("alter")) + it.childText("octave")
            }
        }
        clock = latest
        if (words.isEmpty()) continue
        words[words.lastIndex] = words.last().copy(text = words.last().text.trimEnd())
        lyricLine(words.first().timeMs, words.joinToString("") { it.text }, words.last().endMs, words,
            LyricMarks(section = section, melody = notes.joinToString("  ").take(1024),
                chords = chords.joinToString("  ").take(1024)))?.let(rows::add)
    }
    return timedLyrics(rows, credits)
}
