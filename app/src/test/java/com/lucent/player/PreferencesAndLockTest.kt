package com.lucent.player

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import java.time.Duration
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class PreferencesAndLockTest {
    private val app get() = RuntimeEnvironment.getApplication() as AlbumApplication

    @Before fun reset() {
        app.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("app_lock", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun pureMusicRequiresExplicitOptInAndOnlyTheAudioType() {
        val prefs = AlbumPreferences(app)
        prefs.updateDefaultTab(LibraryTab.VIDEOS)
        prefs.updatePureMusic(true)
        assertFalse(prefs.pureMusic)
        prefs.setMediaEnabled(MediaKind.VIDEO, false)
        assertFalse(prefs.musicOnly)
        prefs.setMediaEnabled(MediaKind.IMAGE, false)
        assertTrue(prefs.musicOnly)
        assertFalse(prefs.pureMusic)
        assertEquals(MusicDestination.HOME, prefs.musicStart)
        prefs.updatePureMusic(true)
        prefs.updateMusicStart(MusicDestination.LIBRARY)
        val restored = AlbumPreferences(app)
        assertTrue(restored.pureMusic)
        assertEquals(MusicDestination.LIBRARY, restored.musicStart)
        restored.setMediaEnabled(MediaKind.IMAGE, true)
        assertFalse(restored.pureMusic)
        restored.setMediaEnabled(MediaKind.IMAGE, false)
        assertTrue(restored.pureMusic)
        restored.setMediaEnabled(MediaKind.VIDEO, true)
        assertFalse(restored.pureMusic)
        assertEquals(LibraryTab.VIDEOS, restored.effectiveDefaultTab)
        restored.setMediaEnabled(MediaKind.VIDEO, false)
        restored.updatePureMusic(false)
        assertFalse(AlbumPreferences(app).pureMusic)
    }

    @Test fun legacySearchAndInvalidShortcutFallBackWithoutRewritingOldPreferences() {
        val store = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        store.edit().putString("musicStart", "SEARCH").putString("musicShortcut", "SONGS").commit()
        val before = store.all
        val prefs = AlbumPreferences(app)
        assertEquals(MusicDestination.LIBRARY, prefs.musicStart)
        assertEquals(listOf(MusicDestination.ARTISTS), prefs.musicShortcuts)
        prefs.updateMusicShortcuts(listOf(MusicDestination.FOLDERS))
        prefs.updateMusicStart(MusicDestination.HOME)
        assertEquals(before, store.all)
    }

    @Test fun oldShortcutAndDefaultSurviveHidingReorderingAndReturningToTheOrdinaryLibrary() {
        val store = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        val initial = AlbumPreferences(app)
        initial.updateTabLayout(LibraryTabLayout.ALL)
        initial.updateDefaultTab(LibraryTab.VIDEOS)
        initial.setListedFolder(MediaKind.IMAGE, FolderListMode.BLACKLIST, "primary:Pictures/Private/", true)
        initial.setMediaEnabled(MediaKind.VIDEO, false)
        initial.setMediaEnabled(MediaKind.IMAGE, false)
        initial.updatePureMusic(true)
        store.edit().putString("musicStart", "SHORTCUT").putString("musicShortcut", "FOLDERS").commit()
        val before = store.all
        val prefs = AlbumPreferences(app)
        assertEquals(listOf(MusicDestination.FOLDERS), prefs.musicShortcuts)
        assertEquals(MusicDestination.FOLDERS, prefs.musicStart)
        assertEquals(before, store.all)
        prefs.updateMusicShortcuts(emptyList())
        val hidden = AlbumPreferences(app)
        assertEquals(fixedMusicTabs, hidden.musicDestinations)
        assertEquals(MusicDestination.LIBRARY, hidden.musicStart)
        hidden.updateMusicStart(MusicDestination.YEARS)
        val extras = listOf(MusicDestination.ALBUMS, MusicDestination.FOLDERS, MusicDestination.RECENT)
        hidden.updateMusicShortcuts(extras)
        val restored = AlbumPreferences(app)
        assertEquals(fixedMusicTabs + extras, restored.musicDestinations)
        assertEquals(MusicDestination.FOLDERS, restored.musicStart)
        assertEquals(before, store.all - "musicShortcuts")
        restored.updateMusicStart(MusicDestination.RECENT)
        restored.updateMusicShortcuts(extras.reversed())
        assertEquals(MusicDestination.RECENT, AlbumPreferences(app).musicStart)
        restored.setMediaEnabled(MediaKind.VIDEO, true)
        restored.setMediaEnabled(MediaKind.IMAGE, true)
        restored.updateMusicShortcuts(emptyList())
        val ordinary = AlbumPreferences(app)
        assertFalse(ordinary.pureMusic)
        assertEquals(LibraryTabLayout.ALL, ordinary.tabLayout)
        assertEquals(LibraryTab.VIDEOS, ordinary.effectiveDefaultTab)
        assertEquals(extras.reversed(), ordinary.musicShortcuts)
        assertFalse(ordinary.mediaFolderRules.getValue(MediaKind.IMAGE).shows("primary:Pictures/Private/"))
    }

    @Test fun musicHistoryIsOptInBoundedAndIndependentFromFavoritesAndPhotos() {
        val prefs = AlbumPreferences(app)
        val url = "content://media/external_primary/audio/media/"
        prefs.songPlayed(url + 1)
        assertTrue(prefs.recentSongs.isEmpty())
        prefs.setMediaEnabled(MediaKind.IMAGE, false)
        prefs.setMediaEnabled(MediaKind.VIDEO, false)
        prefs.updatePureMusic(true)
        prefs.toggleFavoriteSong(url + 2)
        assertTrue(prefs.favoritePhotos.isEmpty())
        for (id in 1..102) prefs.songPlayed(url + id)
        prefs.songPlayed(url + 27)
        prefs.songPlayed(url + 27)
        prefs.setMediaEnabled(MediaKind.VIDEO, true)
        prefs.songPlayed(url + 3)
        val restored = AlbumPreferences(app)
        assertEquals(100, restored.recentSongs.size)
        assertEquals(100, restored.recentSongs.distinct().size)
        assertEquals(listOf(url + 27, url + 102), restored.recentSongs.take(2))
        assertFalse(restored.recentSongs.contains(url + 2))
        restored.clearRecentSongs()
        assertTrue(AlbumPreferences(app).recentSongs.isEmpty())
        assertEquals(setOf(url + 2), AlbumPreferences(app).favoriteSongs)
        restored.toggleFavoriteSong(url + 2)
        assertTrue(AlbumPreferences(app).favoriteSongs.isEmpty())
    }

    @Test fun defaultTabSettingPersistsAndDefaultsToPhotos() {
        assertEquals(LibraryTab.PHOTOS, AlbumPreferences(app).defaultTab)
        AlbumPreferences(app).updateDefaultTab(LibraryTab.ALBUMS)
        assertEquals(LibraryTab.ALBUMS, AlbumPreferences(app).defaultTab)
    }

    @Test fun visibleTabsAndStartupFollowMediaTypesWithoutLosingSavedPreferences() {
        val prefs = AlbumPreferences(app)
        assertEquals(listOf(LibraryTab.PHOTOS, LibraryTab.VIDEOS, LibraryTab.ALBUMS, LibraryTab.MUSIC), prefs.visibleTabs)
        prefs.updateTabLayout(LibraryTabLayout.ALL)
        assertEquals(LibraryTab.MIXED, prefs.visibleTabs.first())
        prefs.updateDefaultTab(LibraryTab.MIXED)
        prefs.setListedFolder(MediaKind.IMAGE, FolderListMode.BLACKLIST, "external_primary:DCIM/cache/", true)
        prefs.setMediaEnabled(MediaKind.IMAGE, false)
        assertEquals(listOf(LibraryTab.VIDEOS, LibraryTab.ALBUMS, LibraryTab.MUSIC), prefs.visibleTabs)
        assertEquals(LibraryTab.VIDEOS, prefs.effectiveDefaultTab)
        prefs.setMediaEnabled(MediaKind.VIDEO, false)
        prefs.setMediaEnabled(MediaKind.AUDIO, false)
        val restored = AlbumPreferences(app)
        assertEquals(setOf(MediaKind.AUDIO), restored.enabledMedia)
        assertEquals(listOf(LibraryTab.MUSIC), restored.visibleTabs)
        assertEquals(LibraryTab.MUSIC, restored.effectiveDefaultTab)
        assertEquals(LibraryTab.MIXED, restored.defaultTab)
        assertEquals(setOf("external_primary:DCIM/cache/"), restored.mediaFolderRules.getValue(MediaKind.IMAGE).blacklist)
        restored.setMediaEnabled(MediaKind.IMAGE, true)
        restored.setMediaEnabled(MediaKind.VIDEO, true)
        assertEquals(LibraryTab.MIXED, restored.effectiveDefaultTab)
    }

    @Test fun combinedLayoutKeepsASingleVisualEntryWhenEitherKindIsDisabled() {
        val full = MediaKind.all
        val combined = LibraryTabLayout.COMBINED
        assertEquals(listOf(LibraryTab.MIXED, LibraryTab.ALBUMS, LibraryTab.MUSIC), libraryTabs(full, combined))
        assertEquals(listOf(LibraryTab.PHOTOS, LibraryTab.ALBUMS, LibraryTab.MUSIC),
            libraryTabs(full - MediaKind.VIDEO, combined))
        assertEquals(listOf(LibraryTab.VIDEOS, LibraryTab.ALBUMS, LibraryTab.MUSIC),
            libraryTabs(full - MediaKind.IMAGE, combined))
        assertEquals(listOf(LibraryTab.PHOTOS, LibraryTab.ALBUMS), libraryTabs(setOf(MediaKind.IMAGE), combined))
        assertEquals(listOf(LibraryTab.MUSIC), libraryTabs(setOf(MediaKind.AUDIO), combined))
    }

    @Test fun legacyMixedPreferenceMigratesAndLayoutCanBeSavedWithOnlyPhotos() {
        app.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putBoolean("showMixedTab", true).commit()
        val previous = AlbumPreferences(app)
        assertEquals(LibraryTabLayout.ALL, previous.tabLayout)
        assertEquals(listOf(LibraryTab.MIXED, LibraryTab.PHOTOS, LibraryTab.VIDEOS, LibraryTab.ALBUMS, LibraryTab.MUSIC),
            previous.visibleTabs)
        previous.setMediaEnabled(MediaKind.VIDEO, false)
        previous.updateTabLayout(LibraryTabLayout.COMBINED)
        val restored = AlbumPreferences(app)
        assertEquals(LibraryTabLayout.COMBINED, restored.tabLayout)
        assertEquals(listOf(LibraryTab.PHOTOS, LibraryTab.ALBUMS, LibraryTab.MUSIC), restored.visibleTabs)
        restored.setMediaEnabled(MediaKind.VIDEO, true)
        assertEquals(listOf(LibraryTab.MIXED, LibraryTab.ALBUMS, LibraryTab.MUSIC), restored.visibleTabs)
    }

    @Test fun appearanceAndGridPersistAndRespectBounds() {
        val prefs = AlbumPreferences(app)
        prefs.updateColumns(5)
        prefs.updateFolderColumns(1)
        prefs.updateStyle(prefs.style.copy(mode = "dark", font = 1.2f, seed = 2, glass = true, translucent = false, haptics = false))
        prefs.updatePredictive(true)
        val reloaded = AlbumPreferences(app)
        assertEquals(5, reloaded.columns)
        assertEquals(1, reloaded.folderColumns)
        assertEquals("dark", reloaded.style.mode)
        assertEquals(1.2f, reloaded.style.font, 0.001f)
        assertEquals(2, reloaded.style.seed)
        assertTrue(reloaded.style.glass)
        assertFalse(reloaded.style.translucent)
        assertFalse(reloaded.style.haptics)
        assertTrue(reloaded.predictive)
        reloaded.updateColumns(99)
        assertEquals(5, reloaded.columns)
    }

    @Test fun musicOptionsMigrateAndPersistWithoutChangingPlaybackDefaults() {
        val p = AlbumPreferences(app)
        assertFalse(p.musicOpenPlayer)
        assertFalse(p.musicSkipSilence)
        assertFalse(p.musicKeepScreenOn)
        assertFalse(p.musicStopOnTaskRemoved)
        assertTrue(p.musicShowPlayNext)
        assertTrue(p.musicCoverLyrics)
        assertFalse(p.musicListFilename)
        assertFalse(p.musicRoundCover)
        assertTrue(p.musicShowTranslation)
        assertEquals(0, p.musicLyricOffsetMs)
        p.updateMusicOpenPlayer(true)
        p.updateMusicSkipSilence(true)
        p.updateMusicKeepScreenOn(true)
        p.updateMusicStopOnTaskRemoved(true)
        p.updateMusicShowPlayNext(false)
        p.updateMusicCoverLyrics(false)
        p.updateMusicListFilename(true)
        p.updateMusicRoundCover(true)
        p.updateMusicShowTranslation(false)
        p.updateMusicLyricOffsetMs(-350)
        val restored = AlbumPreferences(app)
        assertTrue(restored.musicOpenPlayer)
        assertTrue(restored.musicSkipSilence)
        assertTrue(restored.musicKeepScreenOn)
        assertTrue(restored.musicStopOnTaskRemoved)
        assertFalse(restored.musicShowPlayNext)
        assertFalse(restored.musicCoverLyrics)
        assertTrue(restored.musicListFilename)
        assertTrue(restored.musicRoundCover)
        assertFalse(restored.musicShowTranslation)
        assertEquals(-350, restored.musicLyricOffsetMs)
        p.updateMusicLyricOffsetMs(9999)
        assertEquals(5000, AlbumPreferences(app).musicLyricOffsetMs)
        p.updateMusicLyricOffsetMs(-9999)
        assertEquals(-5000, AlbumPreferences(app).musicLyricOffsetMs)
    }

    @Test fun musicPreferencesPersistAndHaveSensibleDefaults() {
        val p = AlbumPreferences(app)
        assertTrue(p.musicMiniPlayer)
        assertEquals(MiniPlayerRecovery.MANUAL, p.musicMiniRecovery)
        assertTrue(p.musicKeepBackground)
        assertFalse(p.musicProgressWavy) // default keeps the existing straight slider
        assertEquals(24, p.musicLyricsFontSize)
        assertEquals(MusicKaraokeMode.ALL, p.musicLyricKaraoke)
        p.updateMusicMiniPlayer(false)
        p.updateMusicMiniRecovery(MiniPlayerRecovery.RESUME)
        p.updateMusicKeepBackground(false)
        p.updateMusicProgressWavy(true)
        p.updateMusicLyricsFontSize(32)
        p.updateMusicLyricsWeight(700)
        p.updateMusicLyricsCenter(false)
        p.updateMusicLyricsBlur(false)
        p.updateMusicLyricsStagger(false)
        p.updateMusicLyricKaraoke(MusicKaraokeMode.TIMED)
        val reloaded = AlbumPreferences(app)
        assertFalse(reloaded.musicMiniPlayer)
        assertEquals(MiniPlayerRecovery.RESUME, reloaded.musicMiniRecovery)
        assertFalse(reloaded.musicKeepBackground)
        assertTrue(reloaded.musicProgressWavy)
        assertEquals(32, reloaded.musicLyricsFontSize)
        assertEquals(700, reloaded.musicLyricsWeight)
        assertEquals(MusicKaraokeMode.TIMED, reloaded.musicLyricKaraoke)
        assertFalse(reloaded.musicLyricsCenter)
        assertFalse(reloaded.musicLyricsBlur)
        assertFalse(reloaded.musicLyricsStagger)
    }

    @Test fun oldFolderExclusionsSurviveAndMusicListsStaySeparate() {
        val shared = "external_primary:Recordings/"
        val songs = "external_primary:Music/"
        val storage = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        storage.edit().putStringSet("blockedMediaFolders", setOf(shared))
            .putString("downloadTree", "content://test/tree/photos").putInt("cacheThreshold", 16).commit()

        val prefs = AlbumPreferences(app)
        assertTrue(MediaKind.entries.all { prefs.mediaFolderRules.getValue(it).blacklist == setOf(shared) })
        prefs.changeFolderListMode(MediaKind.AUDIO, FolderListMode.WHITELIST)
        prefs.setListedFolder(MediaKind.AUDIO, FolderListMode.WHITELIST, songs, true)
        prefs.setListedFolder(MediaKind.AUDIO, FolderListMode.BLACKLIST, shared, false)
        prefs.releaseLegacyStorageAccess()

        val restored = AlbumPreferences(app)
        val audio = restored.mediaFolderRules.getValue(MediaKind.AUDIO)
        assertEquals(FolderListMode.WHITELIST, audio.mode)
        assertEquals(setOf(songs), audio.whitelist)
        assertTrue(audio.blacklist.isEmpty())
        assertEquals(setOf(shared), restored.mediaFolderRules.getValue(MediaKind.IMAGE).blacklist)
        assertEquals(setOf(shared), restored.mediaFolderRules.getValue(MediaKind.VIDEO).blacklist)
        assertFalse(storage.contains("downloadTree"))
        assertFalse(storage.contains("cacheThreshold"))

        restored.changeFolderListMode(MediaKind.AUDIO, FolderListMode.BLACKLIST)
        assertTrue(AlbumPreferences(app).mediaFolderRules.getValue(MediaKind.AUDIO).shows(shared))
        restored.changeFolderListMode(MediaKind.AUDIO, FolderListMode.WHITELIST)
        assertTrue(AlbumPreferences(app).mediaFolderRules.getValue(MediaKind.AUDIO).shows(songs))
    }

    @Test fun sortingPersistsAndDefaultsToNewestModifiedFirst() {
        val prefs = AlbumPreferences(app)
        assertEquals(AlbumSort.MODIFIED, prefs.sortMode)
        assertTrue(prefs.sortDescending)
        prefs.updateSort(AlbumSort.NAME)
        assertTrue(prefs.sortDescending)
        prefs.updateSort(AlbumSort.NAME)
        assertFalse(prefs.sortDescending)
        val restored = AlbumPreferences(app)
        assertEquals(AlbumSort.NAME, restored.sortMode)
        assertFalse(restored.sortDescending)
    }

    @Test fun libraryTabsPersistTheirOwnSort() {
        val prefs = AlbumPreferences(app)
        prefs.updateLibrarySort(LibraryTab.MIXED, AlbumSort.NAME)
        prefs.updateLibrarySort(LibraryTab.PHOTOS, AlbumSort.CAPTURE)
        prefs.updateLibrarySort(LibraryTab.VIDEOS, AlbumSort.CAPTURE)
        prefs.updateLibrarySort(LibraryTab.VIDEOS, AlbumSort.CAPTURE)
        prefs.updateLibrarySort(LibraryTab.ALBUMS, AlbumSort.NAME)
        prefs.updateLibrarySort(LibraryTab.ALBUMS, AlbumSort.NAME)
        prefs.updateLibrarySort(LibraryTab.MUSIC, AlbumSort.MODIFIED)
        val restored = AlbumPreferences(app)
        assertEquals(LibrarySort(AlbumSort.NAME, true), restored.librarySort(LibraryTab.MIXED))
        assertEquals(LibrarySort(AlbumSort.CAPTURE, true), restored.librarySort(LibraryTab.PHOTOS))
        assertEquals(LibrarySort(AlbumSort.CAPTURE, false), restored.librarySort(LibraryTab.VIDEOS))
        assertEquals(LibrarySort(AlbumSort.NAME, false), restored.librarySort(LibraryTab.ALBUMS))
        assertEquals(LibrarySort(AlbumSort.MODIFIED, false), restored.librarySort(LibraryTab.MUSIC))
    }

    @Test fun mediaNameCardPreferencesPersist() {
        val prefs = AlbumPreferences(app)
        assertFalse(prefs.showMediaNames)
        assertFalse(prefs.compactMediaNames)
        prefs.updateShowMediaNames(true)
        prefs.updateCompactMediaNames(true)
        val reloaded = AlbumPreferences(app)
        assertTrue(reloaded.showMediaNames)
        assertTrue(reloaded.compactMediaNames)
        prefs.updateColumns(5)
        assertTrue(prefs.showMediaNames) // 4-5 columns hide labels visually, not persistently
    }

    @Test fun pinIsSaltedAndFailuresRemainLimitedAfterReload() {
        val lock = AppLock(app)
        lock.setPin("123456")
        val saved = app.getSharedPreferences("app_lock", Context.MODE_PRIVATE).all
        assertFalse(saved.values.any { it == "123456" })
        repeat(5) { assertFalse(lock.verifyPin("999999")) }
        val reloaded = AppLock(app)
        assertTrue(reloaded.remainingSeconds() > 0)
        assertFalse(reloaded.verifyPin("123456"))
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        assertTrue(reloaded.verifyPin("123456"))
        reloaded.setBiometric(true)
        reloaded.disablePin()
        assertFalse(reloaded.pinEnabled)
        assertTrue(reloaded.biometricEnabled)
    }

    @Test fun appStartsLockedAndRelocksAfterBackground() {
        AppLock(app).setPin("2468")
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val session = ViewModelProvider(activity)[LockSession::class.java]
            assertTrue(session.locked)
            session.locked = false
            controller.pause().stop()
            assertTrue(session.locked)
        }
    }

    @Test
    @Config(sdk = [26, 28])
    fun olderAndroidStartsLockedWithPin() {
        AppLock(app).setPin("2468")
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            assertTrue(ViewModelProvider(controller.get())[LockSession::class.java].locked)
            assertTrue(AppLock(app).verifyPin("2468"))
        }
    }

}
