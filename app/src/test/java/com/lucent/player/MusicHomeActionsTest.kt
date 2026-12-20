package com.lucent.player

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class MusicHomeActionsTest {
    private val day = LocalDate.of(2026, 12, 20)
    private fun track(id: Int) = MusicTrack("content://media/external/audio/media/$id", "1", "$id.mp3")

    @Test fun smallLibrariesOfferAReshuffleOnlyAndNineSongsCanOfferDifferentPicks() {
        for (size in 0..12) {
            val tracks = (1..size).map(::track)
            val first = songSuggestions(tracks, day, 0)
            val next = songSuggestions(tracks, day, 1)
            assertEquals(first.toSet() != next.toSet(), canReplaceSuggestions(tracks, first))
            if (size in 2..8) assertNotEquals(first, next)
        }
    }

    @Test fun duplicatesAndSongsOutsideTheSuggestionWindowDoNotPromiseNewPicks() {
        val repeated = List(40) { track(it % 8 + 1) } + track(9)
        val picks = songSuggestions(repeated, day, 0)
        assertEquals(8, picks.size)
        assertFalse(canReplaceSuggestions(repeated, picks))
    }

    @Test fun hiddenTracksCannotSupplyAnInsertionDateForTheVisibleCatalog() {
        fun row(id: Int, date: Long?) = IndexedMedia(
            LocalMedia(track(id).url, "$id.mp3", false, "1", "audio/mpeg"), "disk:Music/", addedAtSeconds = date,
        )
        val known = row(1, 123L)
        val unknown = row(2, null)
        val index = listOf(known, unknown)
        assertFalse(MusicCatalog(emptyList(), index, LibrarySort()).hasVisibleAddedDate(index))
        assertFalse(MusicCatalog(listOf(unknown.item), index, LibrarySort()).hasVisibleAddedDate(index))
        assertTrue(MusicCatalog(listOf(unknown.item, known.item), index, LibrarySort()).hasVisibleAddedDate(index))
    }

    @Test fun singleSongDoesNotPromiseDailyChanges() {
        assertEquals("本机歌曲", dailyMixSummary(1))
        assertEquals("每天更新", dailyMixSummary(30))
    }
}
