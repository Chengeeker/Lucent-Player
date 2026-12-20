package com.lucent.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BilingualIntegrationTest {
    private val original = "Follow the river"
    private val translated = "沿着河流"

    @Test fun attachedChineseIsExcludedFromLineHighlightAndEstimatedKaraoke() {
        val raw = parseLyricFile(
            "[00:01.00]Follow the river沿着河流\n[00:03.00]Stay with me 陪在我身边".toByteArray(),
            "river.lrc",
        )
        assertTrue(raw.displayFeatures().hasTranslation)
        assertEquals(listOf(1000L, 3000L), raw.lines.map { it.timeMs })
        for (show in listOf(true, false, true)) {
            val lyrics = raw.forDisplay(show)
            val active = currentMusicLyricLine(lyrics, 1800L)!!
            assertEquals(original, active.text)
            assertEquals(if (show) translated else "", active.translation)
            assertTrue(musicKaraokeWords(lyrics.lines, 0, 5000L, MusicKaraokeMode.OFF).isEmpty())
            val words = musicKaraokeWords(lyrics.lines, 0, 5000L, MusicKaraokeMode.ALL)
            assertEquals(original, words.joinToString("") { it.text })
            assertEquals(1000L, words.first().timeMs)
            assertEquals(3000L, words.last().endMs)
        }
    }

    @Test fun translationInsideTheFinalTimedWordPreservesTheEnglishTimingAndGap() {
        val raw = parseMusicLyrics(
            "[00:01.00]<00:01.00>Follow <00:01.50>the river 沿着河流<00:03.00>\n" +
                "[00:08.00]Stay with me陪在我身边",
        )
        assertEquals(translated, raw.lines.first().translation)
        assertEquals(3000L, raw.lines.interludeStartBefore(1))
        for (lyrics in listOf(raw, raw.forDisplay(false))) {
            val words = musicKaraokeWords(lyrics.lines, 0, 10000L, MusicKaraokeMode.TIMED)
            assertEquals(listOf(1000L, 1500L), words.map { it.timeMs })
            assertEquals(listOf(1500L, 3000L), words.map { it.endMs })
            assertEquals(original, words.joinToString("") { it.text })
            assertEquals(original, currentMusicLyricLine(lyrics, 2999L)?.text)
            assertNull(currentMusicLyricLine(lyrics, 3000L))
        }
    }

    @Test fun repeatedTranslationOnTheNextLineOrTimestampAppearsOnlyOnce() {
        for (main in listOf(original, "$original $translated")) {
            for (second in listOf(translated, "[00:01.00]$translated")) {
                val lyric = parseMusicLyrics("[00:01.00]$main\n$second")
                val line = lyric.lines.single()
                assertEquals(original, line.text)
                assertEquals(translated, line.translation)
                assertEquals(line.copy(translation = ""), lyric.forDisplay(false).lines.single())
            }
        }
    }

    @Test fun separateAndInlineSubtitleTranslationsUseTheSameDisplayAndCueBoundaries() {
        val body = """
            1
            00:00:01,000 --> 00:00:03,000
            <i>Follow the river</i>
            沿着河流

            2
            00:00:04,000 --> 00:00:06,000
            Follow the river 沿着河流
        """.trimIndent()
        val raw = parseLyricFile(body.toByteArray(), "river.srt")
        assertEquals(listOf(translated, translated), raw.lines.map { it.translation })
        val hidden = raw.forDisplay(false)
        assertEquals(listOf(original, original), hidden.lines.map { it.text })
        assertTrue(hidden.lines.all { it.translation.isEmpty() })
        assertNull(currentMusicLyricLine(hidden, 3000L))
        assertEquals(original, currentMusicLyricLine(hidden, 4000L)?.text)
        assertNull(currentMusicLyricLine(hidden, 6000L))
    }

    @Test fun companionOverridesOnlyMatchingInlineTranslations() {
        val raw = parseMusicLyrics(
            "[00:01.00]Follow the river 沿着河流\n[00:03.00]Stay with me 陪在我身边",
            "[00:01.00]顺流而下",
        )
        assertEquals(listOf("顺流而下", "陪在我身边"), raw.lines.map { it.translation })
        assertEquals(listOf(original, "Stay with me"), raw.forDisplay(false).lines.map { it.text })
    }
}
