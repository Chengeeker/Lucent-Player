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

    @Test fun albumPositionsSurviveMixedSnapshotsAndOldCacheDataIsIgnored() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val cache = MediaIndexCache(context)
        val stamp = "image,audio|volume:version:34"
        java.io.DataOutputStream(context.cacheDir.resolve("media-index-v1").outputStream()).use {
            it.writeUTF(stamp)
            it.writeInt(0)
        }
        assertNull(cache.read(stamp))
        val rows = listOf(
            IndexedMedia(LocalMedia("1", "first.mp3", false, "0", "audio/mpeg"), "disk:Music/", trackNumber = 2001),
            IndexedMedia(LocalMedia("2", "image.jpg", false, "0", "image/jpeg"), "disk:Pictures/"),
            IndexedMedia(LocalMedia("3", "other.mp3", false, "0", "audio/mpeg"), "disk:Music/"),
        )
        cache.write(stamp, rows)
        assertEquals(rows, cache.read(stamp))
    }

    @Test fun partiallyAuthorizedVisualCollectionsAreNotEligibleForCachedSnapshots() {
        val access = MediaAccess(images = true, audio = true, selectedVisual = true)
        assertTrue(access.hasPartialVisualAccess(setOf(MediaKind.IMAGE, MediaKind.VIDEO)))
        assertFalse(access.hasPartialVisualAccess(setOf(MediaKind.IMAGE, MediaKind.AUDIO)))
        assertFalse(access.copy(videos = true).hasPartialVisualAccess(MediaKind.all))
    }
}
