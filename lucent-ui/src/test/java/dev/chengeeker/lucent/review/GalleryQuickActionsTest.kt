package dev.chengeeker.lucent.review

import org.junit.Assert.*
import org.junit.Test

class GalleryQuickActionsTest {
    @Test fun verticalTravelOnlyChangesModesAfterThreshold() {
        assertTrue(galleryActionsAfterSwipe(true, 23f, 24f))
        assertFalse(galleryActionsAfterSwipe(true, 24f, 24f))
        assertFalse(galleryActionsAfterSwipe(false, -23f, 24f))
        assertTrue(galleryActionsAfterSwipe(false, -24f, 24f))
    }
}
