package com.lucent.player

import org.junit.Assert.*
import org.junit.Test

class LyricPlaybackTest {
    @Test fun aGapKeepsTheScrollAnchorButHasNoActiveWordsOrTranslation() {
        val first = MusicLyricLine(5000, "First", "第一句", endMs = 6000)
        val second = MusicLyricLine(15000, "Second", words = listOf(MusicLyricWord("Second", 15000, 16000)))
        val lyrics = MusicLyrics(listOf(first, second))
        assertNull(currentMusicLyricLine(lyrics, 4999))
        assertEquals("前奏", instrumentalLabel(lyrics.lines, 4999))
        assertEquals(.5f, interludeProgress(lyrics.lines, 2500)!!, .001f)
        assertSame(first, currentMusicLyricLine(lyrics, 5000))
        assertNull(interludeProgress(lyrics.lines, 5999))
        assertNull(currentMusicLyricLine(lyrics, 6000))
        assertEquals("间奏", instrumentalLabel(lyrics.lines, 6000))
        assertEquals(0, lyrics.lines.lyricAnchor(10500))
        assertEquals(.5f, interludeProgress(lyrics.lines, 10500)!!, .001f)
        assertSame(second, currentMusicLyricLine(lyrics, 15000))
        assertNull(currentMusicLyricLine(lyrics, 16000))
        assertEquals("尾奏", instrumentalLabel(lyrics.lines, 16000))
        assertNull(interludeProgress(lyrics.lines, 16000))
    }

    @Test fun unmarkedEndsStillLastUntilTheNextLine() {
        val lyrics = parseLyricText("[00:00]风\n[00:08]雨")
        assertEquals("风", currentMusicLyricLine(lyrics, 7999)?.text)
        assertEquals("雨", currentMusicLyricLine(lyrics, 8000)?.text)
        assertEquals("雨", currentMusicLyricLine(lyrics, 19000)?.text)
        assertNull(interludeProgress(lyrics.lines, 5999))
        assertNull(currentMusicLyricLine(MusicLyrics(), 4000))
    }

    @Test fun oversizedLyricsKeepTheirFirstLineReadable() {
        val heights = listOf(40, 360, 50)
        val positions = lyricScrollGeometry(200, heights, 14, 1)
        assertEquals(0f, positions.topPaddingPx + positions.startsPx[1] - positions.targetPx, .01f)
        assertEquals(0f, lyricScrollGeometry(90, listOf(280), 14, 0).targetPx, .01f)
    }
}
