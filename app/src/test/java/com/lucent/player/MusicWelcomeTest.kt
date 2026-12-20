package com.lucent.player

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicWelcomeTest {
    @Test fun bannerCornersScaleWithHeightAcrossLandscapePhoneAndEditorSizes() {
        for (size in listOf(Size(230f, 98f), Size(284f, 135f), Size(240f, 120f), Size(525f, 250f))) {
            val outline = musicBannerShape.createOutline(size, LayoutDirection.Ltr, Density(1f))
            val rect = (outline as Outline.Rounded).roundRect
            val radius = rect.topLeftCornerRadius
            assertEquals(size.height * .22f, radius.x, .01f)
            assertEquals(radius.x, radius.y, 0f)
            assertEquals(radius, rect.topRightCornerRadius)
            assertEquals(radius, rect.bottomRightCornerRadius)
            assertEquals(radius, rect.bottomLeftCornerRadius)
        }
    }
}
