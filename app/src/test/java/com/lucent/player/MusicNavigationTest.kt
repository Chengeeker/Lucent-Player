package com.lucent.player

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.*
import org.junit.Test

class MusicNavigationTest {
    private val scope = object : SaverScope {
        override fun canBeSaved(value: Any) = value is String
    }

    private fun recreate(navigation: MusicNavigation): MusicNavigation = with(MusicNavigation.Saver) {
        restore(requireNotNull(scope.save(navigation)))!!
    }

    @Test fun libraryAlwaysOpensSongsAndZeroToThreeExtrasKeepTheirChosenOrder() {
        assertEquals(listOf("首页", "曲库", "歌手"),
            MusicNavigation(MusicDestination.HOME).destinations.map { it.label })
        val extras = listOf(MusicDestination.YEARS, MusicDestination.ALBUMS, MusicDestination.FOLDERS)
        for (count in 0..3) {
            val pins = extras.take(count)
            val nav = MusicNavigation(MusicDestination.HOME, pins)
            assertEquals(fixedMusicTabs + pins, nav.destinations)
            for (pin in pins) {
                nav.library(requireNotNull(pin.section))
                val restored = recreate(nav)
                assertEquals(nav.destinations, restored.destinations)
                assertEquals(pin, restored.destination)
                assertEquals(pin.section, restored.section)
            }
            nav.select(MusicDestination.LIBRARY)
            assertEquals(MusicSection.SONGS, nav.section)
            nav.select(MusicDestination.GENRES)
            assertEquals(MusicSection.SONGS, nav.section)
            assertEquals(nav.destinations, recreate(nav).destinations)
        }
    }

    @Test fun invalidOrRepeatedTabsCannotDisplaceFixedEntriesOrExceedFive() {
        val pins = musicShortcutsFrom("HOME,FOLDERS,FOLDERS,LIBRARY,obsolete,YEARS,ALBUMS,ARTISTS")
        assertEquals("FOLDERS,YEARS,ALBUMS", pins.encodeMusicShortcuts())
        assertEquals(5, MusicNavigation(MusicDestination.HOME, MusicDestination.entries).destinations.size)
        assertTrue(musicShortcutsFrom("", "ARTISTS").isEmpty())
        assertEquals(listOf(MusicDestination.RECENT), musicShortcutsFrom(null, "RECENT"))
        assertEquals(listOf(MusicDestination.ARTISTS), musicShortcutsFrom("broken"))
    }

    @Test fun homeSubcategoriesAndTheirAlbumsReturnInOrder() {
        val nav = MusicNavigation(MusicDestination.HOME)
        nav.library(MusicSection.GENRES)
        nav.detail = "genre:jazz"
        val restored = recreate(nav)
        restored.back()
        assertNull(restored.detail)
        assertEquals(MusicSection.GENRES, restored.section)
        restored.back()
        assertEquals(MusicDestination.HOME, restored.destination)
        assertNull(restored.section)
    }

    @Test fun selectionIsLimitedToTheVisibleCollectionEvenWhenTheLibraryStillContainsASong() {
        val scope = MusicSelectionScope()
        val selection = mutableListOf("A", "B")
        scope.bind(setOf("A", "B"), selection)
        assertTrue(scope.accepts(selection.toSet()))
        scope.bind(null, selection)
        assertFalse(scope.accepts(selection.toSet()))
        assertEquals(listOf("A", "B"), selection)
        scope.bind(setOf("B", "C"), selection)
        assertEquals(listOf("B"), selection)
        assertFalse(scope.accepts(setOf("A", "B")))
        scope.bind(emptySet(), selection)
        assertTrue(selection.isEmpty())
        assertFalse(scope.accepts(emptySet()))
    }

    @Test fun onlyAnExplicitSearchTapRequestsTheKeyboard() {
        val nav = MusicNavigation(MusicDestination.LIBRARY)
        nav.startSearch()
        assertTrue(nav.searchFocusRequested)
        nav.query = "台风"
        assertFalse(recreate(nav).searchFocusRequested)
        nav.consumeSearchFocus()
        assertTrue(nav.searching)
        assertFalse(nav.searchFocusRequested)
        nav.closeSearch()
        nav.startSearch()
        assertTrue(nav.searchFocusRequested)
        nav.select(MusicDestination.HOME)
        assertFalse(nav.searchFocusRequested)
    }

    @Test fun barLabelsStayShortWhilePageTitlesRemainDescriptive() {
        for (pin in musicShortcutOptions) {
            assertTrue(pin.barLabel.length <= 3)
            assertEquals(pin.label, pin.section?.label)
        }
        assertEquals("最近", MusicDestination.RECENT.barLabel)
    }

    @Test fun searchIsTransientAndReturnsToItsActualOrigin() {
        for (start in MusicDestination.entries) {
            val nav = MusicNavigation(start, listOf(start))
            val section = nav.section
            nav.startSearch()
            nav.query = "橘月"
            val restored = recreate(nav)
            assertTrue(restored.searching)
            assertEquals("橘月", restored.query)
            restored.back()
            assertFalse(restored.searching)
            assertEquals("", restored.query)
            assertEquals(section, restored.section)
            assertEquals(start, restored.destination)
            assertEquals(0, restored.topRequest)
            restored.startSearch()
            restored.query = "海"
            restored.select(MusicDestination.HOME)
            assertFalse(restored.searching)
            assertEquals("", restored.query)
        }
    }

    @Test fun pinningOrReorderingKeepsTheOpenAlbumAndRemovingItClearsStaleContent() {
        val nav = MusicNavigation(MusicDestination.LIBRARY)
        nav.library(MusicSection.ALBUMS)
        assertEquals(MusicDestination.HOME, nav.destination)
        nav.detail = "album:1"
        val pins = listOf(MusicDestination.ARTISTS, MusicDestination.ALBUMS)
        nav.updateShortcuts(pins)
        nav.updateShortcuts(pins.reversed())
        assertEquals("album:1", nav.detail)
        assertEquals(MusicDestination.ALBUMS, nav.destination)
        nav.back()
        assertEquals(MusicSection.ALBUMS, nav.section)
        nav.startSearch()
        nav.query = "album"
        nav.updateShortcuts(emptyList())
        assertEquals(MusicDestination.LIBRARY, nav.destination)
        assertEquals(MusicSection.SONGS, nav.section)
        assertFalse(nav.searching)
        assertEquals("", nav.query)
        assertFalse(nav.searchFocusRequested)
        nav.updateShortcuts(pins)
        nav.select(MusicDestination.ALBUMS)
        nav.detail = "album:2"
        nav.updateShortcuts(listOf(MusicDestination.FOLDERS))
        assertNull(nav.detail)
        assertEquals(MusicDestination.LIBRARY, nav.destination)
    }

    @Test fun restoringAnOldFilterOrShortcutDoesNotLeaveHiddenTabsOrRequestTheKeyboard() {
        val pin = MusicNavigation.Saver.restore(listOf("SHORTCUT", "SONGS", "folder:1", "", "FOLDERS"))!!
        assertEquals(MusicDestination.FOLDERS, pin.destination)
        assertEquals("folder:1", pin.detail)
        val album = MusicNavigation.Saver.restore(listOf("LIBRARY", "ALBUMS", "album:1", "", "FOLDERS"))!!
        assertEquals(MusicSection.ALBUMS, album.section)
        assertEquals("album:1", album.detail)
        album.select(MusicDestination.LIBRARY)
        assertEquals(MusicSection.SONGS, album.section)
        val old = MusicNavigation.Saver.restore(listOf("SEARCH", "SONGS", "", "旧搜索"))!!
        assertEquals(MusicDestination.LIBRARY, old.destination)
        assertFalse(old.searching)
        assertEquals("", old.query)
    }
}
