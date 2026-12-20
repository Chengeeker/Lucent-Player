package com.lucent.player

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class LyricDisplayFeaturesTest {
    private fun features(marks: LyricMarks) =
        MusicLyrics(listOf(MusicLyricLine(0, "风", marks = marks))).displayFeatures()

    @Test fun onlyStructuredNonblankFieldsEnableControls() {
        val none = LyricDisplayFeatures()
        assertEquals(none, MusicLyrics().displayFeatures())
        assertEquals(none, MusicLyrics(picture = byteArrayOf(1)).displayFeatures())
        assertEquals(none, MusicLyrics(listOf(MusicLyricLine(0, "风", "  ", marks =
            LyricMarks(" ", "\n", " ", "\t", " ", " ")))).displayFeatures())
        for (mark in listOf(LyricMarks(section = "副歌"), LyricMarks(chords = "Am"), LyricMarks(melody = "A4"))) {
            assertEquals(none.copy(hasAnnotations = true), features(mark))
        }
        assertEquals(none.copy(hasAnnotations = true, hasAccent = true), features(LyricMarks(singer = "甲")))
        assertEquals(none.copy(hasAccent = true), features(LyricMarks(color = 0xff7788ff.toInt())))
        assertEquals(none.copy(hasPronunciation = true), features(LyricMarks(pronunciation = "fēng")))
        assertEquals(none.copy(hasHarmony = true), features(LyricMarks(harmony = "呜")))
    }

    @Test fun inspectEveryOriginalRowIncludingAHiddenTranslation() {
        val raw = MusicLyrics(listOf(
            MusicLyricLine(0, "风", endMs = 500, marks = LyricMarks(singer = "甲")),
            MusicLyricLine(4500, "雨", "Rain", marks = LyricMarks(pronunciation = "yǔ")),
            MusicLyricLine(5000, "雪", marks = LyricMarks(harmony = "呀")),
        ))
        val display = raw.forDisplay(false)
        assertFalse(display.displayFeatures().hasTranslation)
        assertEquals(LyricDisplayFeatures(true, true, true, true, true, true), raw.displayFeatures())
    }

    @Test fun introAndGapsUseTheSameInclusiveFourSecondThresholdAsThePlayer() {
        for (duration in listOf(3999L, 4000L, 4001L)) {
            val intro = MusicLyrics(listOf(MusicLyricLine(duration, "风")))
            val second = MusicLyricLine(1000 + duration, "雨")
            val marked = MusicLyrics(listOf(MusicLyricLine(0, "风", endMs = 1000), second))
            val word = MusicLyrics(listOf(MusicLyricLine(0, "风", words = listOf(MusicLyricWord("风", 0, 1000))), second))
            for (lyrics in listOf(intro, marked, word)) {
                val start = lyrics.lines.last().timeMs - duration
                val available = duration >= 4000
                assertEquals(available, lyrics.displayFeatures().hasInterlude)
                assertEquals(available, interludeProgress(lyrics.lines, start) != null)
                assertEquals(available, interludeProgress(lyrics.lines, start + duration - 1) != null)
                assertNull(interludeProgress(lyrics.lines, start - 1))
                assertNull(interludeProgress(lyrics.lines, start + duration))
            }
        }
    }

    @Test fun noGuessedGapsFromUnknownEndsOverlapsInvalidTimesOrOutro() {
        val second = MusicLyricLine(9000, "雨")
        for (first in listOf(
            MusicLyricLine(500, "风"),
            MusicLyricLine(-1, "风", endMs = 1000),
            MusicLyricLine(500, "风", endMs = Long.MIN_VALUE),
            MusicLyricLine(500, "风", endMs = 500),
            MusicLyricLine(500, "风", endMs = 9500),
            MusicLyricLine(500, "风", endMs = 8000, words = listOf(MusicLyricWord("风", 500, 1000))),
            MusicLyricLine(500, "风", words = listOf(MusicLyricWord("风", 2000, 1000))),
        )) {
            val lyrics = MusicLyrics(listOf(first, second))
            assertFalse(lyrics.displayFeatures().hasInterlude)
            assertNull(interludeProgress(lyrics.lines, 5000))
        }
        for (time in listOf(-1L, 0L, Long.MAX_VALUE)) {
            val lyrics = MusicLyrics(listOf(MusicLyricLine(time, "风", endMs = 1000)))
            assertFalse(lyrics.displayFeatures().hasInterlude)
            assertNull(interludeProgress(lyrics.lines, 5000))
        }
    }

    @Test fun matchingTimesCanProvideATranslationWithoutCreatingAGap() {
        val duplicate = listOf(MusicLyricLine(0, "风", endMs = 500), MusicLyricLine(0, "Wind"))
        val parsed = timedLyrics(duplicate)
        assertEquals(LyricDisplayFeatures(hasTranslation = true), parsed.displayFeatures())
        assertFalse(MusicLyrics(duplicate).displayFeatures().hasInterlude)
        assertNull(interludeProgress(duplicate, 0))
        assertNull(interludeProgress(duplicate, 4500))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class PlainLyricDisplayTest {
    @Test fun untimedChordsRemainLiteralEvenWithAnnotationsDisabled() {
        val lyrics = parseLyricText("{title: Wind}\n{soc}\n[Am]风[G]声\n{eoc}", "chordpro")
        val options = LyricOptions(RuntimeEnvironment.getApplication())
        options.useAnnotations(false)
        assertTrue(lyrics.plain.contains("Am"))
        assertEquals(LyricDisplayFeatures(), lyrics.displayFeatures())
        assertEquals(lyrics.plain, lyrics.forDisplay(false).displayText(options))
    }
}
