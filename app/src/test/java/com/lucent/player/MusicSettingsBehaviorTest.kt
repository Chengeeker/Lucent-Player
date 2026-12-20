package com.lucent.player

import android.content.Context
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class MusicSettingsBehaviorTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun oldTypographyCanBeReselectedAfterTryingPresetsAndRestarting() {
        val saved = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        saved.edit().putInt("musicLyricsFontSize", 22).putInt("musicLyricsWeight", 200).commit()
        val prefs = AlbumPreferences(app)
        assertNull(prefs.savedLyricSize)
        assertNull(prefs.savedLyricWeight)
        prefs.updateMusicLyricsFontSize(28)
        prefs.updateMusicLyricsWeight(700)
        prefs.updateMusicLyricsWeight(400)
        val restored = AlbumPreferences(app)
        val weights = lyricWeights(restored.musicLyricsWeight, restored.savedLyricWeight)
        val sizes = lyricFontSizes(restored.musicLyricsFontSize, restored.savedLyricSize)
        restored.updateMusicLyricsWeight(weights.single { it.value == 200 }.value)
        restored.updateMusicLyricsFontSize(sizes.single { it.value == 22 }.value)
        val again = AlbumPreferences(app)
        assertEquals(22, again.musicLyricsFontSize)
        assertEquals(200, again.musicLyricsWeight)
        assertEquals(1, lyricWeights(again.musicLyricsWeight, again.savedLyricWeight).count { it.value == 200 })
    }

    @Test fun hiddenAudioKeepsSettingsReachableUntilTheLyricGrantIsRemoved() {
        val prefs = AlbumPreferences(app)
        val tree = Uri.parse("content://test.lyrics/tree/local")
        assertTrue(prefs.canManageMusic)
        prefs.lyricOptions.useDirectory(app, tree)
        prefs.setMediaEnabled(MediaKind.AUDIO, false)
        val restored = AlbumPreferences(app)
        assertTrue(restored.canManageMusic)
        assertTrue(app.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission })
        restored.lyricOptions.useDirectory(app, null)
        assertFalse(restored.canManageMusic)
        assertTrue(app.contentResolver.persistedUriPermissions.none { it.uri == tree })
        assertFalse(AlbumPreferences(app).canManageMusic)
    }

    @Test fun permissionSummaryListsGrantsEvenWhenTheMediaIsNotDisplayed() {
        val music = setOf(MediaKind.AUDIO)
        assertEquals("音乐未授权", mediaPermissionSummary(music, MediaAccess()))
        assertEquals("图片已授权（未显示） · 音乐已授权",
            mediaPermissionSummary(music, MediaAccess(images = true, audio = true)))
        assertEquals("图片部分授权 · 视频部分授权（未显示） · 音乐已授权（未显示）",
            mediaPermissionSummary(setOf(MediaKind.IMAGE), MediaAccess(selectedVisual = true, audio = true)))
        assertEquals("图片已授权 · 视频已授权 · 音乐已授权",
            mediaPermissionSummary(MediaKind.all, MediaAccess(images = true, videos = true, audio = true)))
    }

    @Test fun readingTheSingleChoiceRespectsAllFourLegacyCombinationsWithoutWritingThemBack() {
        val saved = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        for (mini in listOf(false, true)) for (expand in listOf(false, true)) {
            saved.edit().putBoolean("musicMiniPlayer", mini).putBoolean("musicOpenPlayer", expand).commit()
            val prefs = AlbumPreferences(app)
            val entry = MusicPlayerEntry.from(prefs.musicMiniPlayer, prefs.musicOpenPlayer)
            assertEquals(mini, entry.mini)
            assertEquals(!mini || expand, entry.expand)
            assertEquals(mini, saved.getBoolean("musicMiniPlayer", !mini))
            assertEquals(expand, saved.getBoolean("musicOpenPlayer", !expand))
        }
    }

    @Test fun eachChoicePersistsBothFlagsAndKeepsTheHiddenMiniRecoveryPreference() {
        val prefs = AlbumPreferences(app)
        prefs.updateMusicMiniRecovery(MiniPlayerRecovery.RESUME)
        for (entry in listOf(MusicPlayerEntry.EXPAND, MusicPlayerEntry.FULL, MusicPlayerEntry.MINI)) {
            prefs.updateMusicPlayerEntry(entry.mini, entry.expand)
            val restored = AlbumPreferences(app)
            assertEquals(entry.mini, restored.musicMiniPlayer)
            assertEquals(entry.expand, restored.musicOpenPlayer)
            assertEquals(entry, MusicPlayerEntry.from(restored.musicMiniPlayer, restored.musicOpenPlayer))
            assertEquals(MiniPlayerRecovery.RESUME, restored.musicMiniRecovery)
        }
    }

    @Test fun startAndLayoutChoicesFollowActualDestinationsWithoutResettingSavedRules() {
        val prefs = AlbumPreferences(app)
        val folder = "external_primary:Pictures/Private/"
        prefs.setListedFolder(MediaKind.IMAGE, FolderListMode.BLACKLIST, folder, true)
        prefs.updateTabLayout(LibraryTabLayout.ALL)
        prefs.updateDefaultTab(LibraryTab.PHOTOS)
        assertTrue(prefs.canChooseTabLayout)
        prefs.setMediaEnabled(MediaKind.IMAGE, false)
        assertFalse(prefs.canChooseTabLayout)
        assertTrue(prefs.canChooseStartPage)
        prefs.setMediaEnabled(MediaKind.VIDEO, false)
        assertTrue(prefs.musicOnly)
        assertFalse(prefs.canChooseStartPage)
        prefs.updatePureMusic(true)
        assertTrue(prefs.canChooseStartPage)
        prefs.updateMusicStart(MusicDestination.LIBRARY)
        val restored = AlbumPreferences(app)
        assertTrue(restored.canChooseStartPage)
        assertEquals(MusicDestination.LIBRARY, restored.musicStart)
        restored.setMediaEnabled(MediaKind.IMAGE, true)
        restored.setMediaEnabled(MediaKind.VIDEO, true)
        restored.setMediaEnabled(MediaKind.AUDIO, false)
        assertTrue(restored.canChooseTabLayout)
        assertEquals(LibraryTabLayout.ALL, restored.tabLayout)
        assertEquals(LibraryTab.PHOTOS, restored.effectiveDefaultTab)
        assertFalse(restored.mediaFolderRules.getValue(MediaKind.IMAGE).shows(folder))
    }
}
