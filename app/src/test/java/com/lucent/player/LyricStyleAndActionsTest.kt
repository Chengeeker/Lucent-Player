package com.lucent.player

import android.content.Context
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

    @Test fun oldPictureStyleRestoresTheOriginalTextChoiceAcrossRestarts() {
        val prefs = app.getSharedPreferences("lyricOptions", Context.MODE_PRIVATE)
        for (style in LyricStyle.entries) {
            prefs.edit().putString("style", "PICTURE").putString("beforePicture", style.name)
                .putBoolean("center", true).putBoolean("harmony", false).commit()
            val restored = LyricOptions(app)
            assertEquals(style, restored.style)
            assertEquals(style, LyricOptions(app).style)
            assertFalse(prefs.contains("beforePicture"))
            assertTrue(restored.centered)
            assertFalse(restored.harmony)
        }
    }

    @Test fun missingOrObsoleteReturnChoiceFollowsThePlayerMode() {
        val prefs = app.getSharedPreferences("lyricOptions", Context.MODE_PRIVATE)
        for (old in listOf(null, "PICTURE", "old-value")) {
            prefs.edit().putString("style", "PICTURE").putString("beforePicture", old).commit()
            val restored = LyricOptions(app)
            assertEquals(LyricStyle.AUTO, restored.style)
            assertEquals(LyricStyle.IMMERSIVE, restored.style.resolved(true))
            assertEquals(LyricStyle.CLASSIC, restored.style.resolved(false))
            restored.setMode(LyricStyle.CLASSIC)
            assertEquals(LyricStyle.CLASSIC, LyricOptions(app).style)
        }
    }

    @Test fun anExplicitChoiceAlwaysWinsOverObsoleteHistory() {
        val prefs = app.getSharedPreferences("lyricOptions", Context.MODE_PRIVATE)
        prefs.edit().putString("style", "CLASSIC").putString("beforePicture", "IMMERSIVE").commit()
        assertEquals(LyricStyle.CLASSIC, LyricOptions(app).style)
    }

    @Test fun untimedOrMissingLyricsOnlyAllowMainAndAnExistingOffsetReset() {
        for (lyric in listOf(MusicLyrics(), MusicLyrics(plain = "清风"))) {
            val actions = SongLyricActions(lyric, loading = false, offsetMs = 0)
            assertFalse(actions.canSync)
            assertFalse(actions.canReset)
            assertEquals(listOf(LyricSlot.MAIN), LyricSlot.entries.filter(actions::canImport))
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
