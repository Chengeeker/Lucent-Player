package dev.chengeeker.lucent.review

import android.graphics.Rect
import android.media.ExifInterface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.contrast
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GalleryHighResolutionTest {
    @Test fun photoMenuUsesAboutHalfOfAPhoneButDoesNotStretchOnAWideWindow() {
        assertEquals(164.dp, galleryPhotoMenuWidth(320.dp))
        assertEquals(184.dp, galleryPhotoMenuWidth(400.dp))
        assertEquals(196.dp, galleryPhotoMenuWidth(800.dp))
    }

    @Test fun letterboxUsesTheViewerScrimButLibraryAndMusicKeepThePageColor() {
        for (page in listOf(Color(0xFFFFF8F6), Color(0xFF1B1C20))) {
            assertEquals(page, BackdropScene.Page.background(page))
            val underlay = BackdropScene.Gallery.background(page)
            assertEquals(Color.Black, Color.Transparent.compositeOver(underlay))
            val photo = Color(0xFFEF6530)
            assertEquals(photo, photo.compositeOver(underlay))
        }
    }

    @Test fun lightGlassOverTheLetterboxKeepsTheScrimVisibleAndControlsLegible() {
        val page = Color(0xFFFFF8F6)
        val tint = glassBaseColor(page).copy(alpha = galleryMenuGlassOpacity(translucent = true))
        val gap = tint.compositeOver(BackdropScene.Gallery.background(page))
        assertEquals(.56f, gap.red, .005f)
        assertEquals(gap.red, gap.green, .005f)
        assertEquals(gap.red, gap.blue, .005f)
        assertTrue(contrast(Color.Black, gap) >= 4.5f)
        assertTrue(contrast(galleryFavoriteOnThinGlass, gap) >= 3f)
        assertTrue(contrast(galleryDeleteOnThinGlass, gap) >= 3f)
    }

    @Test fun galleryGlassMenuKeepsLabelsReadableInBothThemesAndGlassSettings() {
        assertEquals(Color.Black, glassBaseColor(Color(0xFF201E24)))
        assertEquals(Color.White, glassBaseColor(Color(0xFFF9F5FC)))
        val classic = galleryMenuGlassOpacity(translucent = true)
        val frosted = galleryMenuGlassOpacity(translucent = false)
        assertTrue(classic < frosted)
        for (alpha in listOf(classic, frosted)) {
            assertTrue(contrast(Color.White, Color.Black.copy(alpha = alpha).compositeOver(Color.White)) >= 4.5f)
            assertTrue(contrast(Color.Black, Color.White.copy(alpha = alpha).compositeOver(Color.Black)) >= 4.5f)
        }
    }

    @Test fun detailsPullDismissesOnlyAfterEnoughTravelOrADownwardFling() {
        assertFalse(finishPhotoDetailsPull(.10f, 240f, 96f, downwardFling = false))
        assertFalse(finishPhotoDetailsPull(.01f, 240f, 96f, downwardFling = true))
        assertTrue(finishPhotoDetailsPull(.35f, 240f, 96f, downwardFling = false))
        assertTrue(finishPhotoDetailsPull(.10f, 240f, 96f, downwardFling = true))
        assertTrue(finishPhotoDetailsPull(.20f, 500f, 96f, downwardFling = false))
        assertFalse(finishPhotoDetailsPull(1f, 0f, 168f, downwardFling = true))
    }

    @Test fun originalAlreadyDecodedWaitsForTheThumbnailHandoff() {
        assertEquals(0f, galleryOriginalTargetAlpha(ready = true, handedOff = false), 0f)
        assertEquals(0f, galleryOriginalTargetAlpha(ready = false, handedOff = true), 0f)
        assertEquals(1f, galleryOriginalTargetAlpha(ready = true, handedOff = true), 0f)
    }

    @Test fun localSourcesUseTheSourceUriAndDoNotOfferOriginalLoading() {
        val context = RuntimeEnvironment.getApplication()
        val uri = "content://media/external_primary/images/media/5"
        val media = GalleryMedia(url = uri, preview = "file:///thumb.jpg", sourceVersion = "1")
        val edited = media.copy(sourceVersion = "2")
        assertEquals(uri, media.imageRequest(context).data)
        assertNotEquals(media.imageRequest(context).parameters, edited.imageRequest(context).parameters)
        assertNotEquals(media.hdrKey, edited.hdrKey)
        assertFalse(media.showOriginalControl)
        assertFalse(GalleryMedia(url = "file:///photo.jpg").showOriginalControl)
        assertTrue(GalleryMedia(url = "https://example.test/photo.jpg").showOriginalControl)
        assertFalse(galleryLoadError(java.io.FileNotFoundException(), localSource = true).contains("网络"))
    }

    @Test fun zoomMapsToSmallerOriginalPixelWindow() {
        val wide = Size(1080f, 2400f)
        val normal = requireNotNull(galleryRegionPlan(8000, 6000, wide, 1f, Offset.Zero))
        val zoomed = requireNotNull(galleryRegionPlan(8000, 6000, wide, 4f, Offset.Zero))
        assertEquals(8000, normal.rect.width())
        assertEquals(6000, normal.rect.height())
        assertTrue(zoomed.rect.width() < normal.rect.width())
        assertTrue(zoomed.rect.height() < normal.rect.height())
        assertTrue(zoomed.rect.left >= 0)
        assertTrue(zoomed.rect.right <= 8000)
    }

    @Test fun panningMovesVisibleSourceRect() {
        val viewport = Size(1080f, 2300f)
        val leftward = requireNotNull(galleryRegionPlan(8000, 6000, viewport, 4f, Offset(-160f, 0f)))
        val rightward = requireNotNull(galleryRegionPlan(8000, 6000, viewport, 4f, Offset(160f, 0f)))
        assertTrue(leftward.rect.left > rightward.rect.left)
    }

    @Test fun decodedTilesHaveBoundedMemoryEvenForGigapixelSource() {
        val plan = requireNotNull(galleryRegionPlan(100000, 80000, Size(1440f, 3200f), 2f, Offset.Zero))
        val w = plan.rect.width() / plan.sampleSize
        val h = plan.rect.height() / plan.sampleSize
        assertTrue(w <= 2560)
        assertTrue(h <= 2560)
        assertTrue(w.toLong() * h <= 4_194_304L)
    }

    @Test fun invalidViewportOrImageIsNotDecoded() {
        assertNull(galleryRegionPlan(0, 1000, Size(1080f, 2300f), 3f, Offset.Zero))
        assertNull(galleryRegionPlan(2000, 1000, Size.Zero, 3f, Offset.Zero))
        assertNull(galleryRegionPlan(2000, 1000, Size(1000f, 1000f), Float.NaN, Offset.Zero))
    }

    @Test fun exifRotationAndMirroringReturnValidEncodedCoordinates() {
        val area = Rect(100, 200, 400, 800)
        assertEquals(Rect(200, 7600, 800, 7900),
            galleryUnrotateRegion(area, 6000, 8000, ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(Rect(5600, 7200, 5900, 7800),
            galleryUnrotateRegion(area, 6000, 8000, ExifInterface.ORIENTATION_ROTATE_180))
        assertEquals(Rect(5600, 200, 5900, 800),
            galleryUnrotateRegion(area, 6000, 8000, ExifInterface.ORIENTATION_FLIP_HORIZONTAL))
        assertEquals(Rect(5200, 100, 5800, 400),
            galleryUnrotateRegion(area, 6000, 8000, ExifInterface.ORIENTATION_ROTATE_270))
    }

    @Test fun originalPillSitsAboveFilmstripAndRespectsSingleImageSpacing() {
        assertEquals(104.dp, galleryOriginalPillBottomMargin(true, 32.dp))
        assertEquals(24.dp, galleryOriginalPillBottomMargin(false, 32.dp))
        assertEquals(148.dp, galleryOriginalPillBottomMargin(true, 76.dp))
    }

    @Test fun explicitRetryStartsAnotherRequestGeneration() {
        val state = GalleryHiResState("test")
        assertFalse(state.requested)
        state.request()
        assertTrue(state.requested)
        state.retry()
        assertTrue(state.requested)
        assertEquals(1, state.generation)
    }
}
