package com.lucent.player

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class MediaIndexCacheTest {
    @Test fun cachedMetadataIsReusedOnlyForTheMatchingSnapshot() = runBlocking {
        val cache = MediaIndexCache(RuntimeEnvironment.getApplication())
        val row = IndexedMedia(
            LocalMedia("content://media/external_primary/images/media/4", "照片.jpg", false,
                "1|12|300", "image/jpeg", takenAt = 18),
            "external_primary:DCIM/Camera/", "相机",
        )
        cache.write("image|volume:version:16", listOf(row))
        assertEquals(listOf(row), cache.read("image|volume:version:16"))
        assertNull(cache.read("image|volume:version:17"))
        assertNull(cache.read("video|volume:version:16"))
    }

    @Test fun partiallyAuthorizedVisualCollectionsAreNotEligibleForCachedSnapshots() {
        val access = MediaAccess(images = true, audio = true, selectedVisual = true)
        assertTrue(access.hasPartialVisualAccess(setOf(MediaKind.IMAGE, MediaKind.VIDEO)))
        assertFalse(access.hasPartialVisualAccess(setOf(MediaKind.IMAGE, MediaKind.AUDIO)))
        assertFalse(access.copy(videos = true).hasPartialVisualAccess(MediaKind.all))
    }
}
