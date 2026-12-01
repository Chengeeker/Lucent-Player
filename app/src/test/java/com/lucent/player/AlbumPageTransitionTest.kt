package com.lucent.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumPageTransitionTest {
    private val card = Rect(Offset(24f, 80f), Size(120f, 150f))
    private val page = Size(400f, 800f)

    @Test fun albumPageScreenshotStartsAtTheTappedCardAndExpandsAsAWhole() {
        assertEquals(card, albumPageFlightRect(card, page, 0f))
        assertEquals(Rect(Offset.Zero, page), albumPageFlightRect(card, page, 1f))
        assertEquals(Rect(Offset(12f, 40f), Offset(272f, 515f)), albumPageFlightRect(card, page, .5f))
    }
}
