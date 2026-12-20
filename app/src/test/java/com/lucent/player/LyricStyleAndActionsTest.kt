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

    @Test fun untouchedLyricsCenterInBothModesWithoutPersistingADefault() {
        val classic = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        val immersive = app.getSharedPreferences("lyricOptions", Context.MODE_PRIVATE)
        classic.edit().remove("musicLyricsCenter").commit()
        immersive.edit().remove("center").remove("style").commit()
        val fresh = AlbumPreferences(app)
        assertTrue(fresh.musicLyricsCenter)
        assertTrue(fresh.lyricOptions.centered)
        assertEquals(LyricStyle.AUTO, fresh.lyricOptions.style)

        // An upgrade may already have style and display choices but no alignment key.
        for (style in LyricStyle.entries) {
            immersive.edit().putString("style", style.name).putBoolean("harmony", false).commit()
            val upgraded = AlbumPreferences(app)
            assertEquals(style, upgraded.lyricOptions.style)
            assertTrue(upgraded.musicLyricsCenter)
            assertTrue(upgraded.lyricOptions.centered)
            assertFalse(upgraded.lyricOptions.harmony)
        }
        assertFalse(classic.contains("musicLyricsCenter"))
        assertFalse(immersive.contains("center"))
    }

    @Test fun immersiveInheritsLegacyAlignmentUntilItsOwnSwitchIsUsed() {
        val classic = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        val immersive = app.getSharedPreferences("lyricOptions", Context.MODE_PRIVATE)
        classic.edit().putBoolean("musicLyricsCenter", false).commit()
        immersive.edit().remove("center").commit()
        val prefs = AlbumPreferences(app)
        assertFalse(prefs.lyricOptions.centered)
        assertFalse(LyricOptions(app).centered)
        prefs.updateMusicLyricsCenter(true)
        assertTrue(prefs.lyricOptions.centered)
        assertFalse(immersive.contains("center"))

        prefs.lyricOptions.useCenter(false)
        assertFalse(prefs.lyricOptions.centered)
        assertTrue(classic.getBoolean("musicLyricsCenter", false))
        assertFalse(AlbumPreferences(app).lyricOptions.centered)
        prefs.updateMusicLyricsCenter(false)
        prefs.lyricOptions.useCenter(true)
        assertTrue(AlbumPreferences(app).lyricOptions.centered)
        assertFalse(classic.getBoolean("musicLyricsCenter", true))
    }

    @Test fun automaticStyleRetainsIndependentAlignmentChoicesAcrossModeChangesAndRestarts() {
        val prefs = AlbumPreferences(app)
        prefs.setMediaEnabled(MediaKind.VIDEO, false)
        prefs.setMediaEnabled(MediaKind.IMAGE, false)
        prefs.lyricOptions.setMode(LyricStyle.AUTO)
        for (classicCentered in listOf(true, false)) {
            prefs.updateMusicLyricsCenter(classicCentered)
            prefs.lyricOptions.useCenter(!classicCentered)
            for (dedicated in listOf(true, false)) {
                prefs.updatePureMusic(dedicated)
                val restored = AlbumPreferences(app)
                val style = restored.lyricOptions.style.resolved(restored.pureMusic)
                assertEquals(if (dedicated) LyricStyle.IMMERSIVE else LyricStyle.CLASSIC, style)
                assertEquals(classicCentered, restored.musicLyricsCenter)
                assertEquals(!classicCentered, restored.lyricOptions.centered)
            }
        }
    }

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
