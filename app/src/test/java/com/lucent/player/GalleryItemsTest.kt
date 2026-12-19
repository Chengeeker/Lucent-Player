package com.lucent.player

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.net.Uri
import coil.request.Options
import coil.size.Size
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class GalleryItemsTest {
    @Test fun resizingTheGalleryAcrossScreenLayoutClassesIsHandledInPlace() {
        val app = RuntimeEnvironment.getApplication()
        val activity = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        // A window resize may change large/xlarge as well as the dimensions.
        val resize = ActivityInfo.CONFIG_ORIENTATION or ActivityInfo.CONFIG_SCREEN_SIZE or
            ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or ActivityInfo.CONFIG_SCREEN_LAYOUT
        assertEquals(resize, activity.configChanges and resize)
    }

    @Test fun mediaStorePreviewDoesNotReplaceTheOriginal() {
        val photo = LocalMedia("content://media/external_primary/images/media/8", "photo.jpg", false, "v1")
        val media = GalleryItems(listOf(photo)).single()
        assertEquals(photo.url, media.url)
        assertEquals(photo.url + "#photo-thumbnail", media.preview)
        assertEquals(photo.url + "#photo-grid-preview", photo.gridPreviewUrl)
        assertEquals(photo.version, media.sourceVersion)
    }

    @Test @Config(sdk = [27])
    fun legacyPhotosRetainSampledOriginalDecode() {
        val photo = LocalMedia("content://media/external/images/media/8", "photo.jpg", false, "v1")
        val media = GalleryItems(listOf(photo)).single()
        assertEquals(photo.url, media.url)
        assertEquals("", media.preview)
        assertEquals("", photo.gridPreviewUrl)
    }

    @Test fun gridDecodeCoversTheTileWithoutUpscalingOrUnboundedAllocation() {
        assertEquals(android.util.Size(480, 360), photoGridDecodeSize(4000, 3000, 360, 360))
        assertEquals(android.util.Size(360, 480), photoGridDecodeSize(3000, 4000, 360, 360))
        assertEquals(android.util.Size(100, 80), photoGridDecodeSize(100, 80, 360, 360))
        assertEquals(android.util.Size(154, 1536), photoGridDecodeSize(1000, 10000, 360, 360))
        val gif = LocalMedia("content://media/external/images/media/8", "animated.GIF", false, "v1")
        assertEquals("", gif.gridPreviewUrl)
    }

    @Test fun gridCacheSeparatesQualityAndTileSizes() {
        val photo = LocalMedia("content://media/external/images/media/8", "photo.jpg", false, "v1")
        val context = RuntimeEnvironment.getApplication()
        val keyer = LocalPhotoPreviewKeyer()
        val smallGrid = Options(context, size = Size(240, 240))
        val largeGrid = Options(context, size = Size(480, 480))
        val sharp = Uri.parse(photo.gridPreviewUrl)
        val quick = Uri.parse(photo.thumbnailUrl)
        assertNotNull(keyer.key(sharp, smallGrid))
        assertEquals(keyer.key(sharp, smallGrid), keyer.key(sharp, Options(context, size = Size(240, 240))))
        assertNotEquals(keyer.key(sharp, smallGrid), keyer.key(sharp, largeGrid))
        assertNotEquals(keyer.key(sharp, smallGrid), keyer.key(quick, smallGrid))
        assertNull(keyer.key(Uri.parse(photo.url), smallGrid))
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
