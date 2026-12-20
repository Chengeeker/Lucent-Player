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

    @Test fun homeAndLibraryAreFixedAndTheShortcutDoesNotDuplicateALibraryFilter() {
        assertEquals(listOf("首页", "曲库", "歌手"), MusicDestination.entries.map { it.label(MusicSection.ARTISTS) })
        for (pin in musicShortcutOptions) {
            val filters = librarySections(pin)
            assertEquals(MusicSection.SONGS, filters.first())
            assertFalse(pin in filters)
            assertTrue(filters.size in 3..4)
            assertFalse(MusicSection.FAVORITES in filters || MusicSection.RECENT in filters)
            val nav = MusicNavigation(MusicDestination.HOME, pin)
            nav.library(pin)
            assertEquals(MusicDestination.SHORTCUT, nav.destination)
            assertEquals(pin, nav.section)
            nav.select(MusicDestination.LIBRARY)
            assertEquals(MusicSection.SONGS, nav.section)
        }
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
            assertTrue(MusicDestination.SHORTCUT.barLabel(pin).length <= 3)
            assertEquals(pin.label, MusicDestination.SHORTCUT.label(pin))
        }
        assertEquals("最近", MusicDestination.SHORTCUT.barLabel(MusicSection.RECENT))
    }

    @Test fun searchIsTransientAndReturnsToItsActualOrigin() {
        for (start in MusicDestination.entries) {
            val nav = MusicNavigation(start)
            if (start == MusicDestination.LIBRARY) nav.library(MusicSection.FOLDERS)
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

    @Test fun pinningTheOpenCategoryKeepsItReachableAndReleasesItsOldTab() {
        val nav = MusicNavigation(MusicDestination.LIBRARY)
        nav.library(MusicSection.ALBUMS)
        nav.detail = "album:1"
        nav.pin(MusicSection.ALBUMS)
        assertEquals("album:1", nav.detail)
        assertEquals(MusicDestination.SHORTCUT, nav.destination)
        nav.back()
        assertEquals(MusicSection.ALBUMS, nav.section)
        nav.select(MusicDestination.LIBRARY)
        assertEquals(MusicSection.SONGS, nav.section)
        nav.pin(MusicSection.SONGS)
        assertEquals(MusicSection.ALBUMS, nav.shortcut)
        val old = MusicNavigation.Saver.restore(listOf("SEARCH", "SONGS", "", "旧搜索"))!!
        assertEquals(MusicDestination.LIBRARY, old.destination)
        assertFalse(old.searching)
        assertEquals("", old.query)
    }
}
