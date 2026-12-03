package com.lucent.player

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class ExternalMediaTest {
    @Test fun resolvesAllThreeMediaTypesAndRejectsOtherSchemes() {
        val app = RuntimeEnvironment.getApplication()
        val uri = Uri.parse("content://example.documents/media/1")
        for ((type, kind) in listOf("image/jpeg" to MediaKind.IMAGE, "video/mp4" to MediaKind.VIDEO, "audio/mpeg" to MediaKind.AUDIO)) {
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).setPackage(app.packageName)
            assertEquals(kind, externalMediaKind(uri, type))
            assertTrue(app.packageManager.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY)
                .any { it.activityInfo.name == MainActivity::class.java.name })
        }
        assertNull(externalMediaKind(Uri.parse("file:///data/local/file.jpg"), "image/jpeg"))
        assertNull(externalMediaKind(Uri.parse("https://example.test/song.mp3"), "audio/mpeg"))
        assertNull(externalMediaKind(uri, "application/pdf"))
    }

    @Test fun photoFavoritesPersistAndCanBeRemoved() {
        val app = RuntimeEnvironment.getApplication()
        val uri = "content://media/external/images/media/5"
        AlbumPreferences(app).setFavoritePhoto(uri, true)
        assertTrue(uri in AlbumPreferences(app).favoritePhotos)
        AlbumPreferences(app).setFavoritePhoto(uri, false)
        assertFalse(uri in AlbumPreferences(app).favoritePhotos)
    }
}
