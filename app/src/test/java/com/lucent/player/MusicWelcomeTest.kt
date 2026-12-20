package com.lucent.player

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicWelcomeTest {
    @Test fun bannerCornersStayAt16DpAcrossLandscapePhoneAndEditorSizes() {
        val sizes = listOf(Size(230f, 98f), Size(284f, 135f), Size(240f, 120f), Size(525f, 250f))
        for (scale in listOf(1f, 1.75f, 3f)) for (size in sizes) {
            val pixels = Size(size.width * scale, size.height * scale)
            val outline = musicBannerShape.createOutline(pixels, LayoutDirection.Ltr, Density(scale))
            val rect = (outline as Outline.Rounded).roundRect
            val radius = rect.topLeftCornerRadius
            assertEquals(16f * scale, radius.x, .01f)
            assertEquals(radius.x, radius.y, 0f)
            assertEquals(radius, rect.topRightCornerRadius)
            assertEquals(radius, rect.bottomRightCornerRadius)
            assertEquals(radius, rect.bottomLeftCornerRadius)
        }
    }
}
