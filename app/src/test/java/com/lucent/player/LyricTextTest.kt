package com.lucent.player

import java.nio.charset.Charset
import org.junit.Assert.*
import org.junit.Test

class LyricTextTest {
    @Test fun duetVoicesHaveDistinctStableSlotsInBothLyricViews() {
        val song = parseLyricText("[00:01]前奏\n[00:02]男：山\n[00:03]女：水\n[00:04]男：风\n[00:05]合唱：月")
        assertEquals(mapOf("男" to 0, "女" to 1, "合唱" to 2), song.singerOrder)
        assertEquals(song.singerOrder, song.copy(source = "SPL").singerOrder)
        assertEquals(mapOf("女" to 0, "男" to 1), parseLyricText("[00:01]女：星\n[00:02]男：云").singerOrder)
        assertFalse(LyricMarks.Empty.hasAccent)
        assertTrue(LyricMarks(color = 0xffabc123.toInt()).hasAccent)
    }

    @Test fun cleaningSpeakerHeadingsAndChordsPreservesOriginalSyllableTimes() {
        val lyric = parseLyricText(
            "[00:01] [副歌] 女：<00:01.20>[Am]风<00:01.65>[G]声 <00:02.10>",
        )
        val line = lyric.lines.single()
        assertEquals("风声", line.text)
        assertEquals("女", line.marks.singer)
        assertEquals("副歌", line.marks.section)
        assertEquals("Am  G", line.marks.chords)
        assertEquals(listOf(MusicLyricWord("风", 1200, 1650), MusicLyricWord("声", 1650, 2100)),
            musicKaraokeWords(lyric.lines, 0, 4000, MusicKaraokeMode.TIMED))
        val split = parseLyricText("[00:01]A: [A<00:01.2>m]Sea <00:01.6>wind<00:02>").lines.single()
        assertEquals("Sea wind", split.text)
        assertEquals(listOf("Sea ", "wind"), split.words.map { it.text })
        assertEquals(listOf(1200L, 1600L), split.words.map { it.timeMs })
    }

    @Test fun invalidWordEndsAndUnrelatedWordsCannotPaintPastTheirLine() {
        assertTrue(lyricLine(1000, "风", 2000, listOf(MusicLyricWord("风", 1100, 2300)))!!.words.isEmpty())
        assertTrue(lyricLine(1000, "风", 2000, listOf(MusicLyricWord("另", 1100, 1300)))!!.words.isEmpty())
    }

    @Test fun companionValidationAgreesWithMatchingBeforeImport() {
        val original = parseLyricText("[00:01]风\n[00:03]声")
        assertFalse(canMatchLyricCompanion(parseLyricText("风\n声"), parseLyricText("A\nB")))
        for (source in listOf("", "wind", "风\n声", "[00:02]wind", "[00:01]风")) {
            val other = parseLyricText(source)
            assertFalse(canMatchLyricCompanion(original, other))
            assertSame(original, original.withCompanion(other))
        }
        for (source in listOf("wind\nsound", "[00:01]wind", "[00:01]风\n[00:01]wind")) {
            val other = parseLyricText(source)
            assertTrue(canMatchLyricCompanion(original, other))
            assertEquals("wind", original.withCompanion(other).lines.first().translation)
        }
    }

    @Test fun chordBookHasReadableChordsAndVersesWithoutFictitiousTimes() {
        val sheet = "{title: River}\n{artist: 舟}\n{start_of_verse: 主歌 1}\n[Am]风[G]声\n{eov}\n{soc}\n[C/G][F]\n{eoc}"
        for (ext in listOf("chordpro", "chopro", "cho", "crd", "pro", "chord")) {
            val result = parseLyricFile(sheet.toByteArray(), "song.$ext")
            assertFalse(result.isTimed)
            assertEquals(listOf("River", "舟"), result.credits)
            assertEquals("River\n舟\n[主歌 1]\n[Am]  [G]\n风声\n[副歌]\n[C/G]  [F]", result.plain)
        }
        assertEquals("[副歌]\n海浪", parseLyricText("[副歌]\n海浪").plain)
    }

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

    @Test fun punctuationVariantsOfTheSameTimedLineAreNotImportedAsTranslations() {
        val duplicate = parseLyricText("[00:01]Wait!\n[00:01]Wait…")
        assertEquals(1, duplicate.lines.size)
        assertEquals("", duplicate.lines.single().translation)

        val original = parseLyricText("[00:01]Wait!")
        val punctuationOnly = parseLyricText("[00:01]Wait…")
        assertFalse(canMatchLyricCompanion(original, punctuationOnly))
        assertSame(original, original.withCompanion(punctuationOnly))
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
