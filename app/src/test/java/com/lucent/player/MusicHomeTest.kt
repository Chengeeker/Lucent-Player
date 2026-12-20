package com.lucent.player

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class MusicHomeTest {
    private val day = LocalDate.of(2026, 12, 20)
    private fun song(id: Int, album: String = "专辑$id") =
        MusicTrack("content://media/external/audio/media/$id", "1", "song-$id.mp3", artist = "歌手", album = album)

    @Test fun suggestionsFitSmallLibrariesAndHaveNoPlaceholders() {
        for (n in 0..9) {
            val library = List(n) { song(it) }
            val picks = songSuggestions(library, day, 0)
            assertEquals(minOf(n, 8), picks.size)
            assertEquals(picks.size, picks.distinctBy { it.url }.size)
            assertTrue(library.containsAll(picks))
            if (n > 1) assertNotEquals(picks.first(), songSuggestions(library, day, 1).first())
        }
    }

    @Test fun recentWindowRotatesOnDemandAndOnTheLocalDayWithoutChangingLibraryOrder() {
        val library = List(100) { song(it) }
        val original = library.toList()
        val first = songSuggestions(library, day, 0)
        val next = songSuggestions(library, day, 1)
        assertEquals(first, songSuggestions(library, day, 0))
        assertTrue(first.intersect(next.toSet()).isEmpty())
        assertNotEquals(first, songSuggestions(library, day.plusDays(1), 0))
        val all = (0 until 5).flatMap { songSuggestions(library, day, it) }
        assertEquals(original.take(40).toSet(), all.toSet())
        assertEquals(original, library)
    }

    @Test fun picksPreferDifferentAlbumsButWillFillFromOneAlbumAndIgnoreRepeatedUrls() {
        val varied = List(32) { song(it, "同名系列${it / 4}") }
        val picks = songSuggestions(varied, day, 0)
        assertEquals(8, picks.distinctBy { it.album }.size)
        val only = List(6) { song(it, "一张专辑") }
        assertEquals(only.toSet(), songSuggestions(only + only.first().copy(version = "2"), day, 1).toSet())
    }

    @Test fun refreshingInterleavesUnevenAlbumsAndReusesOnlyUnavoidableTracks() {
        for (n in 8..40) {
            val library = List(n) { song(it, "专辑${it / 5}") }
            for (round in 0..10) {
                val current = songSuggestions(library, day, round)
                val next = songSuggestions(library, day, round + 1)
                assertEquals(maxOf(0, 16 - n), current.intersect(next.toSet()).size)
                assertNotEquals(current, next)
            }
        }
    }

    @Test fun eachHomeShortcutReturnsToHomeAndCannotShadowACatalogKey() {
        val navigation = MusicNavigation(MusicDestination.HOME)
        val keys = listOf(MIX_KEY, SUGGESTIONS_KEY, HISTORY_KEY, TOP_KEY, ADDED_KEY)
        assertEquals(keys.size, keys.distinct().size)
        for (key in keys) {
            assertFalse(key.contains(':'))
            navigation.detail = key
            navigation.back()
            assertNull(navigation.detail)
            assertEquals(MusicDestination.HOME, navigation.destination)
        }
        navigation.library(MusicSection.FAVORITES)
        assertEquals(MusicSection.FAVORITES, navigation.section)
        navigation.back()
        assertEquals(MusicDestination.HOME, navigation.destination)
    }
}
