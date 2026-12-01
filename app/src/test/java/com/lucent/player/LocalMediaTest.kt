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
import android.provider.DocumentsContract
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
        assertArrayEquals(arrayOf(permission), mediaReadPermissions(setOf(MediaKind.VIDEO)))
        val intent = LocalFolderPicker().createIntent(RuntimeEnvironment.getApplication(), null)
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
    }

    @Test fun permissionsAndObserversFollowEnabledTypesWithPartialPhotoAccess() {
        val videos = setOf(MediaKind.VIDEO)
        val access = MediaAccess(audio = true, selectedVisual = true)
        assertArrayEquals(arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
            mediaReadPermissions(videos))
        assertEquals(listOf(MediaStore.Video.Media.EXTERNAL_CONTENT_URI), observedMediaCollections(access, videos))
        assertArrayEquals(arrayOf(Manifest.permission.READ_MEDIA_AUDIO), mediaReadPermissions(setOf(MediaKind.AUDIO)))
        assertEquals(listOf(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI), observedMediaCollections(access, setOf(MediaKind.AUDIO)))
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
                    addRow(arrayOf<Any?>(7, "相片.jpg", "image/jpeg", 123L, 456L, "DCIM/Weekend0Photos/", "external_primary", 199L, "Weekend Photos", 12L))
                    addRow(arrayOf<Any?>(8, "截图.png", "image/png", 100L, 200L, "Pictures/Batch 01/", "sd-card", 200L, "Batch001", 15L))
                    addRow(arrayOf<Any?>(9, "test.png", "image/png", 100L, 200L, "Pictures/Batch0002/", "sd-card", 180L, "Batch0002", 14L))
                    addRow(arrayOf<Any?>(10, "more.png", "image/png", 100L, 200L, "Pictures/Batch%20/", "sd-card", 170L, null, 13L))
                }
            }
        }
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)
        val files = readMediaIndex(RuntimeEnvironment.getApplication(), MediaAccess(images = true, videos = true, audio = true),
            setOf(MediaKind.IMAGE))
        assertEquals(listOf("external_primary:DCIM/Weekend0Photos/", "sd-card:Pictures/Batch 01/",
            "sd-card:Pictures/Batch0002/", "sd-card:Pictures/Batch%20/"), files.map { it.folder })
        assertEquals("content://media/sd-card/images/media/8", files[1].item.url)
        assertEquals(listOf("Weekend Photos", "Batch 01", "Batch0002", "Batch%20"),
            buildMediaLibrary(files, emptyMap()).albums.map { it.name })
        assertEquals("12|123000|456", files.first().item.version)
        assertEquals(199L, files.first().item.takenAt)
    }

    @Test fun selectedTreeMatchesMediaStoreFolderKeysBeforeAnyMediaAppears() {
        fun tree(id: String) = DocumentsContract.buildTreeDocumentUri(STORAGE_DOCUMENTS_AUTHORITY, id)
        val folder = "DCIM/手动选择"
        assertEquals("external_primary:$folder/", blockedFolderFromPicker(tree("primary:$folder")))
        assertEquals("external:$folder/", blockedFolderFromPicker(tree("primary:$folder"), modern = false))
        assertEquals("external_primary:Documents/录音/", blockedFolderFromPicker(tree("home:录音")))
        assertEquals("ab12-cd34:$folder/", blockedFolderFromPicker(tree("AB12-CD34:$folder")))
        assertEquals("external:storage/AB12-CD34/$folder/", blockedFolderFromPicker(tree("AB12-CD34:$folder"), modern = false))
        assertEquals("手动选择", mediaFolderTitle("external_primary:$folder/"))
        assertNull(blockedFolderFromPicker(tree("primary:DCIM/../Pictures")))
        assertNull(blockedFolderFromPicker(DocumentsContract.buildTreeDocumentUri("test.cloud", "primary:$folder")))
    }

    @Test fun albumChoosesNewestPhotoAndKeepsVideoOnlyFolders() {
        val photosFolder = "external_primary:DCIM/Camera/"
        val videosFolder = "external_primary:Movies/屏幕录制/"
        val old = LocalMedia("1", "old.jpg", false, "|50|10", takenAt = 5)
        val new = LocalMedia("2", "new.jpg", false, "|60|20", takenAt = 10)
        val video = LocalMedia("3", "video.mp4", false, "|200|40", takenAt = 200)
        val moreVideo = LocalMedia("4", "record.mp4", false, "|400|40", takenAt = 400)
        val library = buildMediaLibrary(listOf(IndexedMedia(old, photosFolder), IndexedMedia(new, photosFolder),
            IndexedMedia(video, photosFolder), IndexedMedia(moreVideo, videosFolder)), emptyMap())
        assertEquals(listOf(old, new, video, moreVideo), library.pages[LibraryTab.MIXED.page])
        assertEquals(listOf(old, new), library.pages[LibraryTab.PHOTOS.page])
        assertEquals(listOf(video, moreVideo), library.pages[LibraryTab.VIDEOS.page])
        assertEquals(listOf(old, new, video), library.pages[photosFolder])
        val camera = library.albums.first { it.folder == photosFolder }
        assertEquals("Camera", camera.name)
        assertEquals(new, camera.cover)
        assertEquals(3, camera.count)
        val newestFirst = orderedAlbums(library.albums, LibrarySort(AlbumSort.MODIFIED, true))
        assertEquals(moreVideo, newestFirst.first().cover)
        assertEquals(camera, orderedAlbums(library.albums, LibrarySort(AlbumSort.NAME, false)).first())
    }

    @Test fun rulesApplyToEachMediaTypeBeforeAlbumsAndPlaybackQueueAreBuilt() {
        val inside = "external_primary:Music/Album/"
        val other = "external_primary:Music recordings/"
        val card = "card:Music/Album/"
        val items = listOf(
            IndexedMedia(LocalMedia("photo", "photo.jpg", false, ""), inside),
            IndexedMedia(LocalMedia("video", "video.mp4", false, ""), inside),
            IndexedMedia(LocalMedia("song", "song.flac", false, ""), inside),
            IndexedMedia(LocalMedia("lyric", "song.lrc", false, ""), inside),
            IndexedMedia(LocalMedia("voice", "rec.m4a", false, ""), other),
            IndexedMedia(LocalMedia("sd", "song.flac", false, ""), card),
        )
        val rules = mapOf(
            MediaKind.IMAGE to MediaFolderRules(blacklist = setOf(inside)),
            MediaKind.AUDIO to MediaFolderRules(FolderListMode.WHITELIST, whitelist = setOf("external_primary:Music/")),
        )
        val library = buildMediaLibrary(items, rules)
        assertEquals("video", library.albums.single().cover.url)
        assertTrue(library.pages.getValue(LibraryTab.PHOTOS.page).isEmpty())
        assertEquals(listOf("video"), library.pages.getValue(LibraryTab.VIDEOS.page).map { it.url })
        val song = library.pages.getValue(LibraryTab.MUSIC.page).single()
        assertEquals("song", song.url)
        assertEquals("lyric", song.lyricsUrl)
        assertTrue(buildMediaLibrary(items, mapOf(MediaKind.AUDIO to MediaFolderRules(FolderListMode.WHITELIST)))
            .pages.getValue(LibraryTab.MUSIC.page).isEmpty())
        val videosOnly = buildMediaLibrary(items, rules, setOf(MediaKind.VIDEO))
        assertEquals("video", videosOnly.albums.single().cover.url)
        assertEquals(listOf("video"), videosOnly.pages.getValue(inside).map { it.url })
        assertTrue(videosOnly.pages.getValue(LibraryTab.MUSIC.page).isEmpty())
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
        val full = buildMediaLibrary(files, emptyMap())
        assertEquals(2, full.pages.getValue(LibraryTab.MUSIC.page).size)
        assertEquals(3, full.pages.getValue(LibraryTab.PHOTOS.page).size)
        val filtered = buildMediaLibrary(files, MediaKind.entries.associateWith { MediaFolderRules(blacklist = setOf(hidden)) })
        assertFalse(hidden + "cache/" in filtered.pages)
        assertTrue("external_primary:Android/media/AppBackup/" in filtered.pages)
        assertTrue("card:Android/media/App/cache/" in filtered.pages)
        assertEquals(setOf("neighbor", "otherVolume"), filtered.pages.getValue(LibraryTab.PHOTOS.page).map { it.url }.toSet())
        val music = filtered.pages.getValue(LibraryTab.MUSIC.page).single()
        assertEquals("song", music.url)
        assertEquals("lyrics", music.lyricsUrl)
        assertEquals(full, buildMediaLibrary(files, emptyMap()))
    }
}
