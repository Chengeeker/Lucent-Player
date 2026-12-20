package com.lucent.player

import java.nio.charset.Charset
import org.junit.Assert.*
import org.junit.Test

class LyricTextTest {
    @Test fun enhancedLrcAppliesOffsetToEveryWordAndTheClosingTimestamp() {
        val line = parseLyricFile(
            "[offset:125]\n[00:01.2]<00:01.20>归<00:01.540>来<00:02.000>".toByteArray(),
            "归来.ELRC",
        ).lines.single()
        assertEquals("归来", line.text)
        assertEquals(1325L, line.timeMs)
        assertEquals(2125L, line.endMs)
        assertEquals(listOf(MusicLyricWord("归", 1325, 1665), MusicLyricWord("来", 1665, 2125)), line.words)
    }

    @Test fun splUsesSquareWordMarkersAndSupportsAnEndOnTheNextLine() {
        val lines = parseLyricFile(
            "[00:03:00]今[00:03:50]晚[00:04:00]\n[00:06.0]清风\n[00:07.35]".toByteArray(),
            "月光.SPL",
        ).lines
        assertEquals(listOf("今晚", "清风"), lines.map { it.text })
        assertEquals(listOf(MusicLyricWord("今", 3000, 3500), MusicLyricWord("晚", 3500, 4000)), lines[0].words)
        assertEquals(listOf(4000L, 7350L), lines.map { it.endMs })
    }

    @Test fun repeatedStartsKeepTheirFollowingTranslationAndRemoveDuplicateRows() {
        val lyrics = parseLyricText(
            "[ti:回声]\n[00:04.2][00:01.200]Echo\n回声\n[00:01.20]Echo\n[00:04.20]回声",
        )
        assertEquals(listOf("回声"), lyrics.credits)
        assertEquals(listOf(1200L, 4200L), lyrics.lines.map { it.timeMs })
        assertTrue(lyrics.lines.all { it.text == "Echo" && it.translation == "回声" })
    }

    @Test fun aSecondVoiceIsDistinctFromTheTranslation() {
        val line = parseLyricText(
            "[副歌]\n[00:02]女：[Am]星[F]光\n[00:02]男：依旧\n[00:02]Starlight",
        ).lines.single()
        assertEquals("星光", line.text)
        assertEquals("Starlight", line.translation)
        assertEquals("女", line.marks.singer)
        assertEquals("男 · 依旧", line.marks.harmony)
        assertEquals("副歌", line.marks.section)
        assertEquals("Am  F", line.marks.chords)
    }

    @Test fun timedCompanionMatchesOnlyExactTimesAndPhoneticsKeepTranslationAndWords() {
        val original = parseLyricText("[00:01]星<00:01.5>光\n[00:03]月")
        val translated = original.withCompanion(parseLyricText("[00:01]星光\n[00:01]Stars\n[00:03.1]Moon"))
        val result = translated.withCompanion(parseLyricText("xīng guāng\n\nyuè"), pronunciation = true)
        assertEquals(listOf("Stars", ""), result.lines.map { it.translation })
        assertEquals(listOf("xīng guāng", "yuè"), result.lines.map { it.marks.pronunciation })
        assertEquals(original.lines.first().words, result.lines.first().words)
        assertEquals(result, result.withCompanion(parseLyricText("无对应行")))
    }

    @Test fun gb18030AndUnicodeBomFilesDecodeWithoutLosingChinese() {
        val row = "[00:01.0]风吹过海面"
        val encoded = listOf(row.toByteArray(Charset.forName("GB18030")), row.toByteArray(Charsets.UTF_16),
            ("\uFEFF" + row).toByteArray())
        for (bytes in encoded) assertEquals("风吹过海面", parseLyricFile(bytes, "海.lrc").lines.single().text)
    }

    @Test fun invalidFilesAreRejectedAndBrokenWordTimingDegradesToLineTiming() {
        for (data in listOf(byteArrayOf(), ByteArray(MAX_LYRIC_BYTES + 1), byteArrayOf(65, 0, 66),
            byteArrayOf(1, 2, 3, 4), "a\u0000b".toByteArray(Charsets.UTF_16))) {
            assertThrows(IllegalArgumentException::class.java) { parseLyricFile(data, "x.lrc") }
        }
        assertThrows(IllegalArgumentException::class.java) { parseLyricFile("text".toByteArray(), "x.bin") }
        assertFalse(parseLyricText("[ti:只有标签]\n[ar:未知]").hasText)
        val line = parseLyricText("[00:02]下<00:01>雨").lines.single()
        assertEquals("下雨", line.text)
        assertEquals(2000L, line.timeMs)
        assertTrue(line.words.isEmpty())
    }
}
