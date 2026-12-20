package com.lucent.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricTranslationPatternTest {
    private val credits = listOf("作词 : 测试甲", "作曲 : 测试乙", "编曲 : 测试丙")
    private val verse = listOf(
        "“It’s dawn,” the pebble said." to "“天亮了，”小石子说。",
        "“We’ve sewn the fog,” replied the reeds." to "“我们缝好了雾，”芦苇答道。",
        "“Don’t wake the bridge,” I whispered." to "“别吵醒那座桥，”我轻声说。",
        "“I’ll count the raindrops,” said the clock." to "“我来数雨滴，”时钟说。",
    )

    @Test fun untimedCreditsStayAboveTheOriginalsWhenTranslationsAreHidden() {
        val rows = verse.map { (en, zh) -> "$en\u2009$zh" }
        val raw = parseLyricFile((credits + rows).joinToString("\n").toByteArray(), "sample.txt")
        assertFalse(raw.isTimed)
        assertTrue(raw.displayFeatures().hasTranslation)
        assertEquals(credits, raw.credits)
        assertEquals(verse.map { it.first }, raw.forDisplay(false).plain.lines())
        assertEquals(verse.flatMap { it.toList() }, raw.forDisplay(true).plain.lines())
    }

    @Test fun lineTimesKeepPunctuationAndEstimateKaraokeOnlyForTheOriginal() {
        val rows = verse.mapIndexed { i, (en, zh) ->
            val second = 10 + 2 * i
            "[00:$second.00]$en\u2009$zh"
        }
        val raw = parseLyricFile((credits + rows).joinToString("\n").toByteArray(), "sample.lrc")
        assertEquals(verse.size, raw.lines.size)
        checkSungText(raw, MusicKaraokeMode.ALL)
    }

    @Test fun wordTimesExcludeInlineTranslationsButKeepChineseSungOnSeparateBeats() {
        val rows = verse.mapIndexed { i, (en, zh) ->
            val second = 10 + 2 * i
            val end = second + 1
            val words = en.split(' ').mapIndexed { beat, word -> "<00:$second.${beat}0>$word" }
            "[00:$second.00]" + words.joinToString(" ") + "\u2009$zh<00:$end.00>"
        }
        val mixed = "[00:18.00]Count the sparks,\u2009<00:18.50>一颗<00:19.00>两颗<00:19.50>"
        val raw = parseLyricFile((credits + rows + mixed).joinToString("\n").toByteArray(), "sample.lrc")
        assertEquals(verse.size + 1, raw.lines.size)
        checkSungText(raw, MusicKaraokeMode.TIMED)
        assertEquals("", raw.lines.last().translation)
        val hidden = raw.forDisplay(false)
        val sung = "Count the sparks,\u2009一颗两颗"
        assertEquals(sung, currentMusicLyricLine(hidden, 19100L)?.text)
        val beats = musicKaraokeWords(hidden.lines, verse.size, 20000L, MusicKaraokeMode.TIMED)
        assertEquals(sung, beats.joinToString("") { it.text })
        assertEquals(listOf(18000L, 18500L, 19000L), beats.map { it.timeMs })
    }

    private fun checkSungText(raw: MusicLyrics, mode: MusicKaraokeMode) {
        for (show in listOf(true, false)) {
            val displayed = raw.forDisplay(show)
            assertEquals(credits, displayed.credits)
            verse.forEachIndexed { i, (en, zh) ->
                val start = 10000L + 2000L * i
                val line = currentMusicLyricLine(displayed, start + 300L)
                assertEquals(en, line?.text)
                assertEquals(if (show) zh else "", line?.translation)
                val words = musicKaraokeWords(displayed.lines, i, 20000L, mode)
                assertEquals(en, words.joinToString("") { it.text })
                assertEquals(start, words.first().timeMs)
                if (mode == MusicKaraokeMode.TIMED) {
                    assertEquals(en.split(' ').indices.map { start + 100L * it }, words.map { it.timeMs })
                    assertEquals(start + 1000L, words.last().endMs)
                }
            }
        }
    }
}
