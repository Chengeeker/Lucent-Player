package com.lucent.player

import org.junit.Assert.*
import org.junit.Test

class PhotoFilesTest {
    @Test fun renameKeepsTheExtensionAndRejectsUnsafeNames() {
        assertEquals("度假照.HEIC", photoRenamedTo("IMG.HEIC", " 度假照 "))
        assertEquals("度假照", photoRenamedTo("IMG", "度假照"))
        assertNull(photoRenamedTo("IMG.jpg", "../other"))
        assertNull(photoRenamedTo("IMG.jpg", ".hidden"))
        assertNull(photoRenamedTo("IMG.jpg", "a\\b"))
        assertNull(photoRenamedTo("IMG.jpg", "照".repeat(90)))
    }

    @Test fun albumPathStaysWithinWritableMediaDirectories() {
        assertTrue(isPhotoAlbumPath("DCIM/Camera/"))
        assertTrue(isPhotoAlbumPath("Pictures/旅行/"))
        assertFalse(isPhotoAlbumPath("Pictures/../Android/"))
        assertFalse(isPhotoAlbumPath("PicturesElsewhere/"))
    }

    @Test fun photoExportKeepsAspectRatioAndBoundsMemory() {
        assertEquals(2800 to 2100, fitPhotoSize(8000, 6000, 2800))
        assertEquals(1 to 842, fitPhotoSize(1, 10_000, 842))
        assertEquals(480 to 640, fitPhotoSize(480, 640, 842))
    }

    @Test fun shutterUsesAReadableReciprocal() {
        assertEquals("1/100 s", shutterLabel(.01))
        assertEquals(java.text.DecimalFormat("0.#").format(.4) + " s", shutterLabel(.4))
    }

    @Test fun transferRejectsEmptyAndTruncatedCopies() {
        verifyPhotoBytes(1024, 1024)
        verifyPhotoBytes(1024, null)
        assertThrows(PhotoOperationError::class.java) { verifyPhotoBytes(0, null) }
        assertThrows(PhotoOperationError::class.java) { verifyPhotoBytes(1000, 1024) }
    }
}
