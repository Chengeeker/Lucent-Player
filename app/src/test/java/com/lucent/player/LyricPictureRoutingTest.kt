package com.lucent.player

import org.junit.Assert.*
import org.junit.Test

class LyricPictureRoutingTest {
    private val picture = MusicLyrics(picture = byteArrayOf(7))
    private val text = MusicLyrics(plain = "山与海")
    private val timed = MusicLyrics(lines = listOf(MusicLyricLine(0, "风")))

    @Test fun onlyStandaloneImagesOverrideTheCurrentSongsPage() {
        for (pure in listOf(false, true)) {
            for (choice in LyricStyle.entries) {
                val preferred = choice.resolved(pure)
                assertEquals(LyricStyle.PICTURE, picture.lyricPageStyle(preferred))
                assertEquals(LyricStyle.PICTURE, picture.copy(plain = "  ").lyricPageStyle(preferred))
                for (other in listOf(MusicLyrics(), text, timed)) {
                    assertEquals(preferred, other.lyricPageStyle(preferred))
                    if (other.hasText) assertEquals(preferred, other.copy(picture = picture.picture).lyricPageStyle(preferred))
                }
            }
            assertFalse(showCoverLyrics(true, pure, picture))
            assertTrue(showCoverLyrics(true, pure, timed.copy(picture = picture.picture)))
        }
    }

    @Test fun sourceLabelsNeverTreatAnImportedImageAsMissingLyrics() {
        for (fallback in listOf("导入歌词", "没有匹配的歌词")) {
            assertEquals("图片歌词", picture.lyricSourceLabel(fallback))
            assertEquals("图片歌词", picture.copy(plain = "  ", source = "旧来源").lyricSourceLabel(fallback))
            assertEquals("内嵌", timed.copy(source = "内嵌", picture = picture.picture).lyricSourceLabel(fallback))
            assertEquals("纯文本歌词", text.lyricSourceLabel(fallback))
            assertEquals("同步歌词", timed.lyricSourceLabel(fallback))
            assertEquals(fallback, MusicLyrics().lyricSourceLabel(fallback))
        }
    }

    @Test fun compactClassicRetainsArtworkTranslationAndGapActionsWhenNeeded() {
        fun visible(raw: MusicLyrics) = raw.displayFeatures().needsToolbar(
            compact = true, style = raw.lyricPageStyle(LyricStyle.CLASSIC), hasPicture = raw.picture != null,
        )
        assertTrue(visible(picture))
        assertTrue(visible(text.copy(picture = picture.picture)))
        val translated = MusicLyrics(lines = listOf(MusicLyricLine(0, "风", "Wind")))
        assertTrue(visible(translated))
        assertFalse(visible(translated.forDisplay(false)))
        assertTrue(visible(MusicLyrics(lines = listOf(MusicLyricLine(4000, "风")))))
        assertFalse(visible(MusicLyrics(lines = listOf(MusicLyricLine(3999, "风")))))
        assertFalse(visible(timed))
        assertTrue(timed.displayFeatures().needsToolbar(false, LyricStyle.CLASSIC, false))
        assertTrue(timed.displayFeatures().needsToolbar(true, LyricStyle.IMMERSIVE, false))
    }

    @Test fun aDamagedImageCanStillBeReplacedWithoutAWorkingTimeline() {
        assertNull(decodeMusicArtwork(picture.picture))
        assertTrue(picture.isPictureOnly)
        assertTrue(SongLyricActions(picture, false, 0).canImport(LyricSlot.PICTURE))
        assertTrue(SongLyricActions(picture, false, 0).canImport(LyricSlot.MAIN))
        assertTrue(picture.displayFeatures().needsToolbar(true, LyricStyle.PICTURE, true))
    }
}
