package com.lucent.player

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class LocalMediaTest {
    @Test fun modernPermissionAndUriScopesStayDistinct() {
        val app: Context = RuntimeEnvironment.getApplication()
        val context = object : ContextWrapper(app) {
            override fun checkSelfPermission(permission: String): Int =
                if (permission == Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED ||
                    permission == Manifest.permission.READ_MEDIA_AUDIO) PackageManager.PERMISSION_GRANTED
                else PackageManager.PERMISSION_DENIED
        }
        val access = readMediaAccess(context)
        assertEquals(MediaAccess(audio = true, selectedVisual = true), access)
        assertFalse(access.full)
        assertTrue(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED in mediaReadPermissions())
        assertEquals(listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI), observedMediaCollections(access))
        assertTrue(isMediaItem(Uri.parse("content://media/external_primary/audio/media/7"), "audio"))
        assertFalse(isMediaItem(Uri.parse("content://media/external_primary/images/media/7"), "audio"))
        assertFalse(isMediaItem(Uri.parse("content://local/external_primary/audio/media/7")))
    }

    @Test
    @Config(sdk = [28])
    fun preAndroid13UsesOneReadPermission() {
        val permission = Manifest.permission.READ_EXTERNAL_STORAGE
        assertArrayEquals(arrayOf(permission), mediaReadPermissions())
        val intent = LocalFolderPicker().createIntent(RuntimeEnvironment.getApplication(), null)
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
    }

    @Test fun queryUsesSystemIndexWithConcreteVolumeAndDates() = runBlocking {
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun getType(uri: Uri) = null
            override fun insert(uri: Uri, values: ContentValues?) = null
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
                assertEquals(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, uri)
                return MatrixCursor(requireNotNull(projection).map { it }.toTypedArray()).apply {
                    addRow(arrayOf<Any?>(7, "相片.jpg", "image/jpeg", 123L, 456L, "DCIM/Camera/", "external_primary", 199L, 12L))
                    addRow(arrayOf<Any?>(8, "截图.png", "image/png", 100L, 200L, "Pictures/Screenshots/", "sd-card", 200L, 15L))
                }
            }
        }
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)
        val files = readMediaIndex(RuntimeEnvironment.getApplication(), MediaAccess(images = true))
        assertEquals(listOf("external_primary:DCIM/Camera/", "sd-card:Pictures/Screenshots/"), files.map { it.folder })
        assertEquals("content://media/sd-card/images/media/8", files.last().item.url)
        assertEquals("12|123000|456", files.first().item.version)
        assertEquals(199L, files.first().item.takenAt)
    }

    @Test fun copyPickerUsesTheActualMediaTypeAndAName() {
        val file = LocalMedia("content://media/external_primary/audio/media/4", "歌曲.m4a", false, "", mimeType = "audio/mp4")
        val intent = localMediaSaveIntent(file)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
        assertEquals("audio/mp4", intent.type)
        assertEquals("歌曲.m4a", intent.getStringExtra(Intent.EXTRA_TITLE))
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
    }

    @Test fun blockingAParentHidesItsPhotosAndAudioOnlyOnThatVolume() {
        val hidden = mediaFolderKey("external_primary", "Android/media/App")
        val files = listOf(
            IndexedMedia(LocalMedia("photo", "cache.jpg", false, ""), hidden + "cache/"),
            IndexedMedia(LocalMedia("voice", "recording.m4a", false, ""), hidden + "录音/"),
            IndexedMedia(LocalMedia("song", "歌.flac", false, ""), "external_primary:Music/"),
            IndexedMedia(LocalMedia("lyrics", "歌.lrc", false, ""), "external_primary:Music/"),
            IndexedMedia(LocalMedia("neighbor", "album.jpg", false, ""), "external_primary:Android/media/AppBackup/"),
            IndexedMedia(LocalMedia("otherVolume", "album.jpg", false, ""), "card:Android/media/App/cache/"),
        )
        val full = buildMediaLibrary(files, emptySet())
        assertTrue(hidden in full.folders)
        assertEquals(2, full.pages.getValue(MUSIC_PAGE).size)
        val filtered = buildMediaLibrary(files, setOf(hidden))
        assertFalse(hidden + "cache/" in filtered.pages)
        assertTrue("external_primary:Android/media/AppBackup/" in filtered.pages)
        assertTrue("card:Android/media/App/cache/" in filtered.pages)
        assertTrue(hidden in filtered.folders)
        val music = filtered.pages.getValue(MUSIC_PAGE).single()
        assertEquals("song", music.url)
        assertEquals("lyrics", music.lyricsUrl)
        assertEquals(full, buildMediaLibrary(files, emptySet()))
    }
}
