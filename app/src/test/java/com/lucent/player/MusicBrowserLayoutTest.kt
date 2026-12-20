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
    @Test fun clearanceIsInsideThePinnedFiltersAndCountedExactlyOnce() {
        val safeAreaAndTitle = 24.dp + 64.dp
        assertEquals(12.dp, musicFilterClearance)
        for (tabHeight in listOf(48.dp, 56.dp, 72.dp)) {
            val header = safeAreaAndTitle + tabHeight + musicFilterClearance
            assertEquals(header, musicGridTop(header, filtersVisible = true))
        }
        assertEquals(100.dp, musicGridTop(safeAreaAndTitle, filtersVisible = false))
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
