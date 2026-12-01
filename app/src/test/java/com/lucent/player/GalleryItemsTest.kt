package com.lucent.player

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class GalleryItemsTest {
    @Test fun mediaStorePreviewDoesNotReplaceTheOriginal() {
        val photo = LocalMedia("content://media/external_primary/images/media/8", "photo.jpg", false, "v1")
        val media = GalleryItems(listOf(photo)).single()
        assertEquals(photo.url, media.url)
        assertEquals(photo.url + "#photo-thumbnail", media.preview)
        assertEquals(photo.version, media.sourceVersion)
    }

    @Test @Config(sdk = [28])
    fun legacyPhotosRetainSampledOriginalDecode() {
        val photo = LocalMedia("content://media/external/images/media/8", "photo.jpg", false, "v1")
        val media = GalleryItems(listOf(photo)).single()
        assertEquals(photo.url, media.url)
        assertEquals("", media.preview)
    }

    @Test fun galleryItemsPreserveOrderIdentityAndVideoPlaybackUrl() {
        val items = listOf(LocalMedia("https://example.com/dav/a.gif", "a.gif", false, "v1"),
            LocalMedia("https://example.com/dav/b.mp4", "b.mp4", false, "v2"))
        val media = GalleryItems(items)
        assertEquals(2, media.size)
        assertTrue(media[0].gif)
        assertEquals("a.gif", media[0].description)
        assertEquals(items[1].url, media[1].video)
        assertEquals(items[1].url + "#video:v2", media[1].url)
        assertSame(media[1], media[1])
    }
}
