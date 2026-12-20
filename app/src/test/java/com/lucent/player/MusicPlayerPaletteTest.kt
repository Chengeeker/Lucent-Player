package com.lucent.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.*
import org.junit.Test

class MusicPlayerPaletteTest {
    @Test fun achromaticCoversUseTheThemeButRealBlueIsStillEligible() {
        val gray = mapOf(0xff000000.toInt() to 28, 0xff777777.toInt() to 35, 0xffffffff.toInt() to 37)
        assertNull(chooseMusicSeed(gray))
        val blue = 0xff4285f4.toInt()
        assertEquals(blue, chooseMusicSeed(gray + (blue to 40)))
    }

    @Test fun brightAndDarkCustomLyricsRemainReadableWithoutRecoloringThePlayer() {
        for (dark in listOf(true, false)) {
            for (seed in listOf(0xffcd334d, 0xffedc375, 0xff228588, 0xff474fd3, 0xffa8a8a8)) {
                val scheme = greenMusicArtworkScheme(seed.toInt(), dark)
                val backgrounds = listOf(scheme.surface, scheme.playerGradientTop)
                assertTrue(backgrounds.all { (it.luminance() < .5f) == dark })
                val original = scheme.onSurface
                assertEquals(original, scheme.lyricInk(original))
                for (custom in listOf(Color.White, Color.Black, Color.Yellow, Color.Blue, Color.Red,
                    Color(0x20EEEEEE), scheme.primary, scheme.tertiary)) {
                    val ink = scheme.lyricInk(custom)
                    assertEquals(1f, ink.alpha, 0f)
                    for (paper in backgrounds) {
                        val a = paper.luminance()
                        val b = ink.luminance()
                        assertTrue((maxOf(a, b) + .05f) / (minOf(a, b) + .05f) >= 4.5f)
                    }
                }
                assertEquals(backgrounds, listOf(scheme.surface, scheme.playerGradientTop))
            }
        }
    }

    @Test fun missingAndInvalidArtworkAreNotDecodedOrBorrowedFromThePreviousTrack() {
        assertNull(decodeMusicArtwork(null))
        assertNull(decodeMusicArtwork(byteArrayOf(1, 2)))
        assertNull(decodeMusicBitmap(ByteArray(769 * 1024), edge = 224))
        assertNull(MusicArtworkPaletteCache.cached("missing", ByteArray(1), dark = true))
    }
}
