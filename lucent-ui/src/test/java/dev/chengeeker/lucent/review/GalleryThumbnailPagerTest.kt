package dev.chengeeker.lucent.review

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryThumbnailPagerTest {
    @Test fun phoneRotationAndExtraWideWindowsDoNotEnlargeTheStrip() {
        val phone = Density(1.75f)
        for (viewport in listOf(IntSize(720, 1600), IntSize(1600, 720), IntSize(2560, 720))) {
            assertEquals(GalleryFilmstripSize(81, 40.dp, 1f), phone.galleryFilmstripSize(viewport, compact = true))
            assertEquals(GalleryFilmstripSize(108, 64.dp, 1f), phone.galleryFilmstripSize(viewport, compact = false))
        }
        val density = Density(1f)
        assertEquals(GalleryFilmstripSize(64, 64.dp, 1f), density.galleryFilmstripSize(IntSize(2200, 600), compact = false))
        assertEquals(48, density.galleryFilmstripSize(IntSize(324, 800), compact = false).cellWidthPx)
        assertEquals(1, density.galleryFilmstripSize(IntSize.Zero, compact = false).cellWidthPx)
    }

    @Test fun largeWindowsScaleWidthHeightAndClearanceTogether() {
        val tablet = Density(1.25f)
        for (viewport in listOf(IntSize(1000, 1600), IntSize(1600, 1000))) {
            assertEquals(GalleryFilmstripSize(90, 60.dp, 1.5f), tablet.galleryFilmstripSize(viewport, compact = true))
            val normal = tablet.galleryFilmstripSize(viewport, compact = false)
            assertEquals(GalleryFilmstripSize(120, 96.dp, 1.5f), normal)
            assertEquals(136.dp, galleryOriginalPillBottomMargin(true, 32.dp, normal.height))
            assertEquals(24.dp, galleryOriginalPillBottomMargin(false, 32.dp, normal.height))
        }
        val large = Density(1f).galleryFilmstripSize(IntSize(1600, 1000), compact = false)
        assertEquals(GalleryFilmstripSize(128, 128.dp, 2f), large)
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
