package dev.chengeeker.lucent.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryThumbnailPagerTest {
    @Test fun horizontalFilmstripDragWinsEvenWithSmallVerticalDrift() {
        assertEquals(false, galleryFilmstripVerticalGesture(17f, 11f, 12f))
        assertEquals(false, galleryFilmstripVerticalGesture(-17f, -18f, 12f))
        assertEquals(true, galleryFilmstripVerticalGesture(9f, 20f, 12f))
        assertNull(galleryFilmstripVerticalGesture(6f, 7f, 12f))
    }

    @Test fun playbackWaitsForCenteredPageAndForBothScrollsToStop() {
        assertNull(galleryPlaybackCandidate(4, 4, 0f, moving = true))
        assertNull(galleryPlaybackCandidate(4, 3, 0f, moving = false))
        assertNull(galleryPlaybackCandidate(4, 4, -.003f, moving = false))
        assertEquals(4, galleryPlaybackCandidate(4, 4, 0f, moving = false))
    }

    @Test fun stoppedStripClearsLeftAndRightEdgeOffsets() {
        for (offset in listOf(.003f, -.003f, .0008f, -.0008f)) {
            assertEquals(0f, galleryThumbnailOffsetToRequest(offset, offset, samePage = true, moving = false))
        }
    }

    @Test fun stopReplacesPendingFractionEvenBeforeItShowsInPagerState() {
        assertEquals(0f, galleryThumbnailOffsetToRequest(.003f, 0f, samePage = true, moving = false))
        assertEquals(0f, galleryThumbnailOffsetToRequest(-.003f, .24f, samePage = false, moving = false))
    }

    @Test fun movingStripKeepsFractionAndSuppressesRedundantUpdates() {
        assertEquals(.24f, galleryThumbnailOffsetToRequest(.24f, .10f, samePage = true, moving = true))
        assertEquals(-.24f, galleryThumbnailOffsetToRequest(-.24f, -.24f, samePage = false, moving = true))
        assertNull(galleryThumbnailOffsetToRequest(.10f, .1005f, samePage = true, moving = true))
    }
}
