package dev.chengeeker.lucent

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import dev.chengeeker.lucent.review.glassReleaseTarget
import org.junit.Assert.*
import org.junit.Test

class ContractsTest {
    @Test fun twoActionGlassBarAcceptsOnlyTapsOnPropertiesAndDelete() {
        for (action in 0..1) {
            assertEquals(action, glassReleaseTarget(-1, action, 0f, false, false, false, false, 2))
            assertNull(glassReleaseTarget(-1, action, 180f, false, true, true, false, 2))
            assertNull(glassReleaseTarget(-1, action, 1200f, false, true, true, false, 2))
            assertNull(glassReleaseTarget(-1, action, 0f, true, true, false, false, 2))
        }
        assertNull(glassReleaseTarget(1, 2, 1200f, false, true, true, false, 2))
        assertEquals(2, glassReleaseTarget(1, 2, 1200f, false, true, true, false))
    }

    @Test fun slowDragsSelectTheReleaseTabButFlingsMoveAtMostOneTab() {
        for (count in 2..5) {
            val last = count - 1
            // GlassNavigation passes its moved flag as vertical, including on horizontal drags.
            fun drag(start: Int, end: Int, velocity: Float) = glassReleaseTarget(
                start, end, velocity, longPress = false, dragged = true, vertical = true,
                cancelled = false, itemCount = count,
            )
            assertEquals(last, drag(0, last, 180f))
            assertEquals(0, drag(last, 0, -180f))
            assertEquals(1, drag(0, last, 1200f))
            assertEquals(last - 1, drag(last, 0, -1200f))
            assertEquals(last, drag(last - 1, last, 1200f))
            assertNull(drag(0, 0, -1200f))
            assertNull(drag(last, last, 1200f))
        }
    }

    @Test fun retappingTheActiveTabCanScrollToTopButVerticalAndCancelledDragsDoNothing() {
        for (count in 2..5) {
            val last = count - 1
            assertEquals(last, glassReleaseTarget(last, last, 0f, false, false, false, false, count))
            assertNull(glassReleaseTarget(0, last, 0f, false, false, true, false, count))
            assertNull(glassReleaseTarget(0, last, 1200f, false, true, true, true, count))
        }
    }

    @Test
    fun allStaticPalettesMeetTextContrast() {
        for (pair in dev.chengeeker.lucent.review.ReviewPalettes) for (c in listOf(pair.first, pair.second)) {
            assertTrue(contrast(c.primary, c.onPrimary) >= 4.5f)
            assertTrue(contrast(c.onSurface, c.background) >= 4.5f)
            assertTrue(contrast(c.onSurfaceVariant, c.cardColor()) >= 4.5f)
        }
    }

    @Test
    fun fontsAreFiniteClampedAndStepped() {
        assertEquals(1f, normalizeFont(Float.NaN), 0f)
        assertEquals(.85f, normalizeFont(.2f), .001f)
        assertEquals(1.5f, normalizeFont(8f), .001f)
        assertEquals(1.15f, normalizeFont(1.13f), .001f)
    }

    @Test
    fun cardsRemainOpaqueWhenDynamicPaletteCollapses() {
        for (base in listOf(Color.White, Color.Black, Color(0xff202020))) {
            val scheme =
                if (base == Color.White)
                    lightColorScheme(background = base, surfaceContainerHigh = base)
                else darkColorScheme(background = base, surfaceContainerHigh = base)
            val card = scheme.cardColor()
            assertEquals(1f, card.alpha, 0f)
            assertTrue(contrast(card, base) > 1.1f)
        }
    }

    @Test
    fun onlyDistinctKnownManualSourcesEnableQualityMenu() {
        val list =
            listOf(
                VideoSource("", "x"),
                VideoSource("未知", "u"),
                VideoSource("720p", "a"),
                VideoSource("720p duplicate", "a"),
                VideoSource("480p", "b"),
                VideoSource("480p", "another-address"),
            )
        assertEquals(listOf("a", "b"), manualQualities(list).map { it.uri })
        assertEquals(
            1,
            manualQualities(listOf(VideoSource("720p", "a"), VideoSource("duplicate", "a"))).size,
        )
    }

    @Test fun referenceGalleryZoomAndFlightKeepTheirContracts() {
        assertEquals(2.5f, dev.chengeeker.lucent.review.galleryDoubleTapScale(1f, false), 0f)
        assertEquals(3.5f, dev.chengeeker.lucent.review.galleryDoubleTapScale(1f, true), 0f)
        assertEquals(6f, dev.chengeeker.lucent.review.galleryDoubleTapScale(2.5f, false), 0f)
        assertEquals(1f, dev.chengeeker.lucent.review.galleryDoubleTapScale(6f, false), 0f)
        val viewport=androidx.compose.ui.geometry.Rect(0f,0f,400f,800f)
        assertEquals(androidx.compose.ui.geometry.Rect(0f,300f,400f,500f),dev.chengeeker.lucent.review.galleryImagePlane(viewport,androidx.compose.ui.geometry.Size(800f,400f),false))
        assertEquals(androidx.compose.ui.geometry.Rect(-600f,0f,1000f,800f),dev.chengeeker.lucent.review.galleryImagePlane(viewport,androidx.compose.ui.geometry.Size(800f,400f),true))
    }

    @Test fun galleryDoubleTapUsesImageBoundsAndCentersBlackBars() {
        val viewport = androidx.compose.ui.geometry.Size(1000f, 1000f)
        val image = androidx.compose.ui.geometry.Size(500f, 1000f)
        assertEquals(androidx.compose.ui.geometry.Offset.Zero, dev.chengeeker.lucent.review.galleryDoubleTapFocus(viewport, image, 1f,
            androidx.compose.ui.geometry.Offset.Zero, 0f, androidx.compose.ui.geometry.Offset(100f, 500f)))
        assertEquals(androidx.compose.ui.geometry.Offset(-100f, 0f), dev.chengeeker.lucent.review.galleryDoubleTapFocus(viewport, image, 1f,
            androidx.compose.ui.geometry.Offset.Zero, 0f, androidx.compose.ui.geometry.Offset(400f, 500f)))
        assertEquals(androidx.compose.ui.geometry.Offset(-400f, 0f), dev.chengeeker.lucent.review.galleryDoubleTapFocus(viewport, image, 2f,
            androidx.compose.ui.geometry.Offset.Zero, 0f, androidx.compose.ui.geometry.Offset(100f, 500f)))
        assertEquals(androidx.compose.ui.geometry.Offset.Zero, dev.chengeeker.lucent.review.galleryDoubleTapFocus(viewport, null, 1f,
            androidx.compose.ui.geometry.Offset.Zero, 0f, androidx.compose.ui.geometry.Offset(100f, 500f)))
    }
}
