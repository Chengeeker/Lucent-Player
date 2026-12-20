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
class MusicBrowserSortTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun oldMusicSortIsInheritedWithoutWritingUntilTheBrowserSortChanges() {
        val storage = app.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        storage.edit().putString("musicSortMode", "name").putBoolean("musicSortDescending", false).commit()
        val prefs = AlbumPreferences(app)
        assertEquals(LibrarySort(AlbumSort.NAME, false), prefs.musicBrowserSort)
        prefs.updateMusicBrowserSort(AlbumSort.MODIFIED)
        assertFalse(storage.contains("musicBrowserSortMode"))
        prefs.updateLibrarySort(LibraryTab.MUSIC, AlbumSort.NAME)
        assertEquals(LibrarySort(AlbumSort.NAME, true), prefs.musicBrowserSort)
        prefs.setMediaEnabled(MediaKind.VIDEO, false)
        prefs.setMediaEnabled(MediaKind.IMAGE, false)
        prefs.updatePureMusic(true)
        assertEquals(prefs.librarySort(LibraryTab.MUSIC), prefs.musicBrowserSort)
        assertFalse(storage.contains("musicBrowserSortMode"))
        assertFalse(storage.contains("musicBrowserSortDescending"))
    }

    @Test fun changingBrowserOrderPreservesEveryOrdinaryTabAcrossRestarts() {
        val prefs = AlbumPreferences(app)
        prefs.updateLibrarySort(LibraryTab.MUSIC, AlbumSort.NAME)
        prefs.updateLibrarySort(LibraryTab.VIDEOS, AlbumSort.CAPTURE)
        val ordinary = LibraryTab.entries.associateWith { prefs.librarySort(it) }
        prefs.setMediaEnabled(MediaKind.VIDEO, false)
        prefs.setMediaEnabled(MediaKind.IMAGE, false)
        prefs.updatePureMusic(true)
        prefs.updateMusicBrowserSort(AlbumSort.NAME)
        val restored = AlbumPreferences(app)
        assertEquals(LibrarySort(AlbumSort.NAME, false), restored.musicBrowserSort)
        restored.setMediaEnabled(MediaKind.IMAGE, true)
        assertFalse(restored.pureMusic)
        assertEquals(ordinary, LibraryTab.entries.associateWith { restored.librarySort(it) })
        restored.updateLibrarySort(LibraryTab.MUSIC, AlbumSort.MODIFIED)
        restored.setMediaEnabled(MediaKind.IMAGE, false)
        assertTrue(restored.pureMusic)
        assertEquals(LibrarySort(AlbumSort.NAME, false), AlbumPreferences(app).musicBrowserSort)
        assertEquals(LibrarySort(AlbumSort.MODIFIED, true), AlbumPreferences(app).librarySort(LibraryTab.MUSIC))
    }
}
