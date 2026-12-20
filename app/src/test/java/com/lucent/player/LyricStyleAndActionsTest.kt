package com.lucent.player

import android.content.Context
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class LyricStyleAndActionsTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun pictureRoundTripSurvivesRestartAndPreservesTheActualChoice() {
        for (style in listOf(LyricStyle.AUTO, LyricStyle.CLASSIC, LyricStyle.IMMERSIVE)) {
            val original = LyricOptions(app)
            original.setMode(style)
            assertEquals(LyricStyle.PICTURE, original.pictureSwitchTarget)
            original.setMode(original.pictureSwitchTarget)
            original.setMode(LyricStyle.PICTURE)
            val recreated = LyricOptions(app)
            assertEquals(LyricStyle.PICTURE, recreated.style)
            assertEquals(style, recreated.pictureSwitchTarget)
            recreated.setMode(recreated.pictureSwitchTarget)
            val restored = LyricOptions(app)
            assertEquals(style, restored.style)
            if (style == LyricStyle.AUTO) {
                assertEquals(LyricStyle.CLASSIC, restored.style.resolved(false))
                assertEquals(LyricStyle.IMMERSIVE, restored.style.resolved(true))
            }
        }
    }

    @Test fun legacyPictureAndInvalidReturnStylesStillHaveAnExit() {
        val prefs = app.getSharedPreferences("lyricOptions", Context.MODE_PRIVATE)
        for (old in listOf(null, "PICTURE", "old-value")) {
            prefs.edit().putString("style", "PICTURE").putString("beforePicture", old).commit()
            val restored = LyricOptions(app)
            assertEquals(LyricStyle.IMMERSIVE, restored.pictureSwitchTarget)
            restored.setMode(LyricStyle.CLASSIC)
            restored.setMode(LyricStyle.PICTURE)
            assertEquals(LyricStyle.CLASSIC, LyricOptions(app).pictureSwitchTarget)
        }
    }

    @Test fun pictureTextFollowsFontSizeAndWeightWithoutSubstitutingFixedValues() {
        for (size in listOf(16, 24, 28, 32, 36, 40)) {
            for (weight in listOf(100, 600, 900)) {
                val style = pictureLyricTextStyle(size, weight)
                assertEquals(size.sp, style.fontSize)
                assertEquals(FontWeight(weight), style.fontWeight)
                assertTrue(style.lineHeight.value > size)
            }
        }
    }

    @Test fun untimedOrMissingLyricsStillAllowMainAndArtworkAndAnExistingOffsetReset() {
        for (lyric in listOf(MusicLyrics(), MusicLyrics(plain = "清风"), MusicLyrics(picture = byteArrayOf(1)))) {
            val actions = SongLyricActions(lyric, loading = false, offsetMs = 0)
            assertFalse(actions.canSync)
            assertFalse(actions.canReset)
            assertEquals(listOf(LyricSlot.MAIN, LyricSlot.PICTURE), LyricSlot.entries.filter(actions::canImport))
            assertTrue(SongLyricActions(lyric, false, -500).canReset)
        }
    }

    @Test fun companionsBecomeAvailableOnlyAfterTimedLyricsHaveLoaded() {
        val lyrics = parseLyricText("[00:02.0]远方")
        val pending = SongLyricActions(lyrics, loading = true, offsetMs = 500)
        assertFalse(pending.canSync)
        assertFalse(pending.canReset)
        assertFalse(pending.canImport(LyricSlot.TRANSLATION))
        assertFalse(pending.canImport(LyricSlot.PHONETIC))
        val loaded = SongLyricActions(lyrics, loading = false, offsetMs = 500)
        assertTrue(loaded.canSync)
        assertTrue(loaded.canReset)
        assertTrue(LyricSlot.entries.all(loaded::canImport))
    }
}
