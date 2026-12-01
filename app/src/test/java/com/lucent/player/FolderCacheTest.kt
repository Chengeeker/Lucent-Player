package com.lucent.player

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class FolderCacheTest {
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
    @Test fun cacheIsBoundedExpiresAndCanBeInvalidated() {
        var time = 1000L
        val cache = FolderCache { time }
        val value = listOf(LocalMedia("https://example.com/f/a.jpg", "a.jpg", false, "v1"))
        repeat(6) { cache.put("$it", value) }
        assertEquals(value, cache.get("0"))
        cache.put("6", value)
        assertNull(cache.get("1"))
        assertEquals(value, cache.get("0"))
        time += 30_000
        assertNull(cache.get("0"))
        cache.put("new", value); cache.clear()
        assertNull(cache.get("new"))
    }

}
