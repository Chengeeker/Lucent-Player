package com.lucent.player

import org.junit.Assert.*
import org.junit.Test

class LyricTextRoutingTest {
    private val text = MusicLyrics(plain = "山与海")
    private val timed = MusicLyrics(lines = listOf(MusicLyricLine(0, "风")))

    @Test fun onlyExistingTextOrTimedLyricsProvideASource() {
        for (fallback in listOf("导入歌词", "没有匹配的歌词")) {
            assertEquals("内嵌", timed.copy(source = "内嵌").lyricSourceLabel(fallback))
            assertEquals("纯文本歌词", text.lyricSourceLabel(fallback))
            assertEquals("同步歌词", timed.lyricSourceLabel(fallback))
            assertEquals(fallback, MusicLyrics().lyricSourceLabel(fallback))
        }
    }

    @Test fun compactClassicRetainsTranslationAndGapActionsWhenNeeded() {
        fun visible(raw: MusicLyrics) = raw.displayFeatures().needsToolbar(true, LyricStyle.CLASSIC)
        val translated = MusicLyrics(lines = listOf(MusicLyricLine(0, "风", "Wind")))
        assertTrue(visible(translated))
        assertFalse(visible(translated.forDisplay(false)))
        assertTrue(visible(MusicLyrics(lines = listOf(MusicLyricLine(4000, "风")))))
        assertFalse(visible(MusicLyrics(lines = listOf(MusicLyricLine(3999, "风")))))
        assertFalse(visible(timed))
        assertTrue(timed.displayFeatures().needsToolbar(false, LyricStyle.CLASSIC))
        assertTrue(timed.displayFeatures().needsToolbar(true, LyricStyle.IMMERSIVE))
    }

    @Test fun manualLyricsOnlyOfferTextSlotsAndRejectImageFiles() {
        assertEquals(listOf("MAIN", "TRANSLATION", "PHONETIC"), LyricSlot.entries.map { it.name })
        for (file in listOf("原图.jpg", "cover.PNG", "scan.webp")) {
            assertThrows(IllegalArgumentException::class.java) {
                parseLyricFile("[00:02]Hello".toByteArray(), file)
            }
        }
    }
}
