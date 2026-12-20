package com.lucent.player

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicBrowserLayoutTest {
    @Test fun onlyTheMeasuredTitleAndOneGapSeparateTheGridFromTheTop() {
        for (titleHeight in listOf(64.dp, 72.dp, 88.dp)) {
            assertEquals(24.dp + titleHeight + 12.dp, musicGridTop(24.dp + titleHeight))
        }
    }

    @Test fun menuFollowsTheButtonAndFitsBetweenTheStatusBarAndPlaybackControls() {
        assertEquals(209.dp, musicSortMenuTop(205.dp, 24.dp, 700.dp))
        assertEquals(168.dp, musicSortMenuTop(164.dp, 24.dp, 700.dp))
        assertEquals(28.dp, musicSortMenuTop(184.dp, 24.dp, 200.dp))
        assertEquals(24.dp, musicSortMenuTop(170.dp, 24.dp, 80.dp))
    }

    @Test fun collectionAndDetailCoversHaveRoundedCornersAndStraightEdges() {
        for (size in listOf(96f, 132f, 200f)) {
            val shape = musicCollectionCover.createOutline(Size(size, size), LayoutDirection.Ltr, Density(1f))
            val rect = (shape as Outline.Rounded).roundRect
            assertEquals(18f, rect.topLeftCornerRadius.x, 0f)
            assertEquals(rect.topLeftCornerRadius, rect.bottomRightCornerRadius)
            assertTrue(rect.topLeftCornerRadius.x < size / 2)
        }
    }
}
