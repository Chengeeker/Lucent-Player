package com.lucent.player

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

private const val MIDI_HEADER = 0x4d546864
private const val MIDI_TRACK = 0x4d54726b
private const val RIFF_HEADER = 0x52494646
private const val RMID_TYPE = 0x524d4944
private const val DATA_CHUNK = 0x64617461

private fun ByteBuffer.byteValue() = get().toInt() and 255
private fun ByteBuffer.shortValue() = short.toInt() and 65535

private fun ByteBuffer.vlq(): Int {
    var value = 0
    repeat(4) {
        val b = byteValue()
        value = (value shl 7) or (b and 127)
        if (b and 128 == 0) return value
    }
    throw IllegalArgumentException("Invalid MIDI length")
}

private fun ByteBuffer.skipBytes(length: Int) {
    require(length in 0..remaining())
    position(position() + length)
}

private fun ByteBuffer.chunk(length: Int): ByteBuffer {
    require(length in 0..remaining())
    val view = slice().order(ByteOrder.BIG_ENDIAN)
    view.limit(length)
    skipBytes(length)
    return view
}

private fun midiPayload(bytes: ByteArray): ByteBuffer {
    val file = ByteBuffer.wrap(bytes)
    if (file.getInt(0) != RIFF_HEADER) return file
    file.skipBytes(4)
    val riff = file.chunk(Integer.reverseBytes(file.int))
    require(riff.int == RMID_TYPE)
    while (riff.remaining() >= 8) {
        val type = riff.int
        val length = Integer.reverseBytes(riff.int)
        if (type == DATA_CHUNK) return riff.chunk(length)
        riff.skipBytes(length)
        riff.skipBytes(length and 1)
    }
    throw IllegalArgumentException("No RMID data")
}

private data class MidiTempo(val tick: Long, val micros: Int)
private data class MidiToken(val tick: Long, val text: String)
private class MidiVocal {
    val lyric = mutableListOf<MidiToken>()
    val text = mutableListOf<MidiToken>()
    val notes = mutableMapOf<Long, Int>()
    var karaoke = false
    val words get() = if (lyric.isNotEmpty()) lyric else text
}

private fun readEvents(stream: ByteBuffer, tempos: MutableList<MidiTempo>, credits: MutableList<String>): MidiVocal {
    val track = MidiVocal()
    var tick = 0L
    var running = 0
    while (stream.hasRemaining()) {
        tick += stream.vlq()
        val lead = stream.byteValue()
        val status = if (lead < 128) running else lead
        running = if (status in 0x80..0xef) status else 0
        when (status) {
            0xff -> {
                val tag = stream.byteValue()
                val length = stream.vlq()
                require(length <= stream.remaining())
                when {
                    tag == 0x2f -> break
                    tag == 0x51 && length == 3 -> {
                        val micros = (stream.byteValue() shl 16) or (stream.byteValue() shl 8) or stream.byteValue()
                        if (micros > 0 && tempos.size < 20_000) tempos += MidiTempo(tick, micros)
                    }
                    (tag in 1..3 || tag == 5) && length in 1..4096 -> {
                        val raw = ByteArray(length)
                        stream.get(raw)
                        val value = runCatching { decodeLyricText(raw) }.getOrNull() ?: continue
                        when {
                            tag == 5 && track.lyric.size < 20_000 -> track.lyric.add(MidiToken(tick, value))
                            tag == 3 -> if (value.equals("Words", true) || value.equals("Lyrics", true)) track.karaoke = true
                            tag == 2 || value.startsWith("@T") -> if (credits.size < 32) credits.add(value.removePrefix("@T").take(180))
                            tag == 1 && value.startsWith('@') -> track.karaoke = true
                            tag == 1 && track.text.size < 20_000 -> {
                                if (value.startsWith('/') || value.startsWith('\\')) track.karaoke = true
                                track.text.add(MidiToken(tick, value))
                            }
                        }
                    }
                    else -> stream.skipBytes(length)
                }
            }
            0xf0, 0xf7 -> stream.skipBytes(stream.vlq())
            in 0x80..0xef -> {
                val first = if (lead < 128) lead else stream.byteValue()
                require(first < 128)
                if (status !in 0xc0..0xdf) {
                    val second = stream.byteValue()
                    require(second < 128)
                    if (status in 0x90..0x9f && second > 0 && track.notes.size < 20_000)
                        track.notes.putIfAbsent(tick, first)
                }
            }
            else -> throw IllegalArgumentException("Invalid MIDI event")
        }
    }
    return track
}

private fun noteLabel(note: Int): String {
    val names = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
    return names[note % 12] + (note / 12 - 1)
}

// SMF formats 0 and 1 use one timeline. Tempo changes can occur on a separate conductor track.
private fun midiLines(vocal: MidiVocal, tempos: List<MidiTempo>, division: Int, credits: List<String>): MusicLyrics {
    val smpte = division and 0x8000 != 0
    val fixedTick = if (smpte) {
        val fps = 256 - (division ushr 8)
        val ticks = division and 255
        require(fps in setOf(24, 25, 29, 30) && ticks > 0)
        1000.0 / (if (fps == 29) 30000.0 / 1001 else fps.toDouble()) / ticks
    } else 0.0
    var step = 500.0 / division
    var tempoIndex = 0
    var tick = 0L
    var time = 0.0
    val rows = mutableListOf<MusicLyricLine>()
    val words = mutableListOf<MusicLyricWord>()
    val melody = mutableListOf<String>()
    fun finish() {
        if (words.isNotEmpty()) {
            words[0] = words.first().copy(text = words.first().text.trimStart())
            words[words.lastIndex] = words.last().copy(text = words.last().text.trimEnd())
            lyricLine(words.first().timeMs, words.joinToString("") { it.text }, words = words.toList(),
                marks = LyricMarks(melody = melody.joinToString("  ").take(1024)))?.let(rows::add)
        }
        words.clear()
        melody.clear()
    }
    for (entry in vocal.words) {
        if (rows.size >= MAX_LYRIC_LINES) break
        while (!smpte && tempoIndex < tempos.size && tempos[tempoIndex].tick <= entry.tick) {
            val change = tempos[tempoIndex++]
            time += (change.tick - tick) * step
            tick = change.tick
            step = change.micros / (1000.0 * division)
        }
        val whenMs = if (smpte) fixedTick * entry.tick else time + (entry.tick - tick) * step
        if (whenMs > MAX_LYRIC_SPAN) break
        val start = whenMs.roundToLong()
        if (words.size >= 256 || words.isNotEmpty() && start - words.last().timeMs > 3_000) finish()
        // Soft Karaoke uses slash/backslash for line/page breaks. SMF lyric events also use CR/LF.
        val parts = entry.text.split('/', '\\', '\r', '\n')
        for ((index, part) in parts.withIndex()) {
            if (index > 0) finish()
            if (part.isEmpty() || (words.isEmpty() && part.isBlank())) continue
            words += MusicLyricWord(part, start)
            vocal.notes[entry.tick]?.let { melody += noteLabel(it) }
        }
    }
    finish()
    return timedLyrics(rows, credits)
}

internal fun parseMidiLyrics(bytes: ByteArray): MusicLyrics {
    if (bytes.size !in 14..MAX_LYRIC_BYTES) return MusicLyrics()
    return try {
        val stream = midiPayload(bytes)
        require(stream.int == MIDI_HEADER)
        val header = stream.chunk(stream.int)
        val format = header.shortValue()
        val count = header.shortValue()
        val division = header.shortValue()
        require(format in 0..1 && count in 1..256 && division != 0)
        val tempos = mutableListOf<MidiTempo>()
        val credits = mutableListOf<String>()
        var selected: MidiVocal? = null
        repeat(count) {
            require(stream.int == MIDI_TRACK)
            val track = readEvents(stream.chunk(stream.int), tempos, credits)
            val current = selected
            if (track.lyric.isNotEmpty() && track.lyric.size > (current?.lyric?.size ?: 0) ||
                track.karaoke && track.text.isNotEmpty() && current?.lyric.isNullOrEmpty() &&
                track.text.size > (current?.text?.size ?: 0)) selected = track
        }
        val song = selected ?: return MusicLyrics()
        midiLines(song, tempos.sortedBy { it.tick }, division, credits)
    } catch (_: IllegalArgumentException) {
        MusicLyrics()
    } catch (_: java.nio.BufferUnderflowException) {
        MusicLyrics()
    }
}
