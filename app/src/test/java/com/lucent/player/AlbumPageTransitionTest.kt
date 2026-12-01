package com.lucent.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumPageTransitionTest {
    private val card = Rect(Offset(24f, 80f), Size(120f, 150f))
    private val page = Size(400f, 800f)

    @Test fun albumPageScreenshotStartsAtTheTappedCardAndExpandsAsAWhole() {
        assertEquals(card, albumPageFlightRect(card, page, 0f))
        assertEquals(Rect(Offset.Zero, page), albumPageFlightRect(card, page, 1f))
        assertEquals(Rect(Offset(12f, 40f), Offset(272f, 515f)), albumPageFlightRect(card, page, .5f))
    }

    @Test fun albumPageScreenshotCanReturnFromTheFullPageToItsCard() {
        assertEquals(Rect(Offset.Zero, page), albumPageFlightRect(card, page, 1f))
        assertEquals(card, albumPageFlightRect(card, page, 0f))
    }

    @Test fun albumSortCacheOnlyMatchesTheSameMediaSnapshotAndSort() {
        val media = emptyList<LocalMedia>()
        val cache = AlbumPageSortCache(media, LibrarySort(), media)
        assertTrue(cache.matches(media, LibrarySort()))
        assertFalse(cache.matches(ArrayList(media), LibrarySort()))
        assertFalse(cache.matches(media, LibrarySort(AlbumSort.NAME, true)))
    }
}
