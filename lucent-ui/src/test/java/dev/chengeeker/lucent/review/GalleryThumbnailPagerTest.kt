package dev.chengeeker.lucent.review

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryThumbnailPagerTest {
    @Test fun filmstripKeepsThePortraitPitchWhenRotated() {
        val phone = Density(1.75f)
        val tablet = Density(1.25f)
        for (window in listOf(IntSize(720, 1600), IntSize(1600, 720))) {
            val width = window.width - 42 // 12 dp at each edge
            assertEquals(81, phone.galleryThumbnailCellWidthPx(window, width, compact = true))
            assertEquals(108, phone.galleryThumbnailCellWidthPx(window, width, compact = false))
        }
        for (window in listOf(IntSize(1000, 1600), IntSize(1600, 1000))) {
            val width = window.width - 30
            assertEquals(60, tablet.galleryThumbnailCellWidthPx(window, width, compact = true))
            assertEquals(80, tablet.galleryThumbnailCellWidthPx(window, width, compact = false))
        }
    }

    @Test fun filmstripRespectsNarrowHostsAndUnmeasuredWindows() {
        val density = Density(1f)
        assertEquals(48, density.galleryThumbnailCellWidthPx(IntSize(1280, 800), 300, compact = false))
        assertEquals(48, density.galleryThumbnailCellWidthPx(IntSize.Zero, 300, compact = false))
        assertEquals(1, density.galleryThumbnailCellWidthPx(IntSize.Zero, 0, compact = false))
    }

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
