package com.lucent.player

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.coroutineContext

internal data class MediaAccess(
    val images: Boolean = false,
    val videos: Boolean = false,
    val audio: Boolean = false,
    val selectedVisual: Boolean = false,
) {
    val full: Boolean get() = images && videos && audio

    fun hasFullAccess(kind: MediaKind): Boolean = when (kind) {
        MediaKind.IMAGE -> images
        MediaKind.VIDEO -> videos
        MediaKind.AUDIO -> audio
    }

    fun canRead(kind: MediaKind): Boolean =
        hasFullAccess(kind) || (selectedVisual && kind != MediaKind.AUDIO)
}

internal fun readMediaAccess(context: Context): MediaAccess {
    fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    if (Build.VERSION.SDK_INT < 33) {
        val granted = granted(Manifest.permission.READ_EXTERNAL_STORAGE)
        return MediaAccess(granted, granted, granted)
    }
    return MediaAccess(
        granted(Manifest.permission.READ_MEDIA_IMAGES),
        granted(Manifest.permission.READ_MEDIA_VIDEO),
        granted(Manifest.permission.READ_MEDIA_AUDIO),
        Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
    )
}

internal fun mediaReadPermissions(kinds: Set<MediaKind> = MediaKind.all): Array<String> =
    buildList {
        if (Build.VERSION.SDK_INT < 33) {
            if (kinds.isNotEmpty()) add(Manifest.permission.READ_EXTERNAL_STORAGE)
        } else {
            if (MediaKind.IMAGE in kinds) add(Manifest.permission.READ_MEDIA_IMAGES)
            if (MediaKind.VIDEO in kinds) add(Manifest.permission.READ_MEDIA_VIDEO)
            if (MediaKind.AUDIO in kinds) add(Manifest.permission.READ_MEDIA_AUDIO)
            if (Build.VERSION.SDK_INT >= 34 && kinds.any { it != MediaKind.AUDIO })
                add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        }
    }.toTypedArray()

internal enum class LibraryTab(val page: String, val label: String, val kinds: Set<MediaKind>) {
    MIXED("mixed", "混合", setOf(MediaKind.IMAGE, MediaKind.VIDEO)),
    PHOTOS("photos", "照片", setOf(MediaKind.IMAGE)),
    VIDEOS("videos", "视频", setOf(MediaKind.VIDEO)),
    ALBUMS("albums", "图集", setOf(MediaKind.IMAGE, MediaKind.VIDEO)),
    MUSIC("music", "音乐", setOf(MediaKind.AUDIO));

    val sortModes: List<AlbumSort> get() = if (this == MUSIC)
        listOf(AlbumSort.MODIFIED, AlbumSort.NAME) else AlbumSort.entries
}

internal enum class LibraryTabLayout(val key: String, val label: String) {
    COMBINED("combined", "合并显示"),
    SEPARATE("separate", "分开显示"),
    ALL("all", "全部入口"),
}

internal fun libraryTabs(enabled: Set<MediaKind>, layout: LibraryTabLayout): List<LibraryTab> {
    val bothVisualTypes = enabled.containsAll(LibraryTab.MIXED.kinds)
    val combineVisualTabs = bothVisualTypes && layout == LibraryTabLayout.COMBINED
    return LibraryTab.entries.filter { tab ->
        when (tab) {
            LibraryTab.MIXED -> bothVisualTypes && layout != LibraryTabLayout.SEPARATE
            LibraryTab.PHOTOS, LibraryTab.VIDEOS -> !combineVisualTabs && tab.kinds.any { it in enabled }
            LibraryTab.ALBUMS, LibraryTab.MUSIC -> tab.kinds.any { it in enabled }
        }
    }
}

internal data class LibraryLocation(val tab: LibraryTab, val album: String? = null) {
    val page: String get() = album ?: tab.page
    val title: String get() = album?.let(::mediaFolderTitle) ?: tab.label
    val sortTab: LibraryTab get() = if (album == null) tab else LibraryTab.MIXED
}

internal enum class MediaKind(val key: String, val label: String) {
    IMAGE("image", "图片"),
    VIDEO("video", "视频"),
    AUDIO("audio", "音乐");

    companion object {
        val all = entries.toSet()
    }
}

internal enum class FolderListMode(val key: String, val label: String) {
    BLACKLIST("blacklist", "黑名单"),
    WHITELIST("whitelist", "白名单"),
}

internal data class MediaFolderRules(
    val mode: FolderListMode = FolderListMode.BLACKLIST,
    val blacklist: Set<String> = emptySet(),
    val whitelist: Set<String> = emptySet(),
) {
    val activeFolders: Set<String> get() = if (mode == FolderListMode.WHITELIST) whitelist else blacklist

    fun shows(folder: String): Boolean {
        val listed = isFolderListed(folder, activeFolders)
        return if (mode == FolderListMode.WHITELIST) listed else !listed
    }

    fun withFolders(mode: FolderListMode, folders: Set<String>): MediaFolderRules =
        if (mode == FolderListMode.WHITELIST) copy(whitelist = folders) else copy(blacklist = folders)
}

internal data class IndexedMedia(
    val item: LocalMedia, val folder: String, val bucketName: String? = null, val trackNumber: Int? = null,
)

internal data class MediaAlbum(
    val folder: String,
    val cover: LocalMedia,
    val newestCapture: Long?,
    val newestModified: Long?,
    val name: String,
    val count: Int,
)

internal fun mediaStoreAlbumArtworkUri(volume: String, albumId: Long): String? =
    albumId.takeIf { it > 0 }?.let { "content://media/$volume/audio/albums/$it" }

internal data class MediaLibrary(
    val albums: List<MediaAlbum> = emptyList(),
    val pages: Map<String, List<LocalMedia>> = emptyMap(),
)

internal fun mediaFolderKey(volume: String, path: String): String = "$volume:" + path.trim('/').let {
    if (it.isEmpty()) "" else "$it/"
}

internal fun mediaFolderTitle(folder: String): String =
    folder.substringAfter(':').trimEnd('/').substringAfterLast('/').ifEmpty { "存储根目录" }

internal const val STORAGE_DOCUMENTS_AUTHORITY = "com.android.externalstorage.documents"

internal fun blockedFolderFromPicker(uri: Uri, modern: Boolean = Build.VERSION.SDK_INT >= 29): String? {
    if (uri.scheme != "content" || !DocumentsContract.isTreeUri(uri)) return null
    val id = DocumentsContract.getTreeDocumentId(uri)
    val root = id.substringBefore(':')
    if (':' !in id) return null
    val path = id.substringAfter(':')
    val primary = if (modern) "external_primary" else "external"
    if (path.split('/').any { it == "." || it == ".." }) return null
    return when (uri.authority) {
        STORAGE_DOCUMENTS_AUTHORITY -> when {
            path.startsWith('/') -> null
            root == "primary" -> mediaFolderKey(primary, path)
            root == "home" -> mediaFolderKey(primary, "Documents/$path")
            root.matches(Regex("[0-9a-fA-F]+(?:-[0-9a-fA-F]+)*")) ->
                if (modern) mediaFolderKey(root.lowercase(), path) else mediaFolderKey("external", "storage/$root/$path")
            else -> null
        }
        "com.android.providers.downloads.documents" -> {
            val base = Environment.getExternalStorageDirectory().path.trimEnd('/') + "/"
            if (root != "raw" || !path.startsWith(base)) null
            else mediaFolderKey(primary, path.removePrefix(base))
        }
        else -> null
    }
}

internal fun isFolderListed(folder: String, folders: Set<String>): Boolean {
    if (folders.isEmpty()) return false
    var parent = folder
    while (true) {
        if (parent in folders) return true
        val childStart = parent.dropLast(1).lastIndexOf('/')
        if (childStart >= 0) parent = parent.substring(0, childStart + 1)
        else return parent.substringBefore(':') + ":" in folders
    }
}

internal fun buildMediaLibrary(
    index: List<IndexedMedia>, rules: Map<MediaKind, MediaFolderRules>, enabled: Set<MediaKind> = MediaKind.all,
): MediaLibrary {
    val folders = linkedMapOf<String, MutableList<IndexedMedia>>()
    val photos = mutableListOf<LocalMedia>()
    val videos = mutableListOf<LocalMedia>()
    val mixed = if (enabled.containsAll(LibraryTab.MIXED.kinds)) mutableListOf<LocalMedia>() else null
    val audio = mutableListOf<IndexedMedia>()
    val lyricFiles = mutableMapOf<Pair<String, String>, MutableList<String>>()
    val visibility = MediaKind.entries.associateWith { HashMap<String, Boolean>() }
    for (entry in index) {
        val (item, folder) = entry
        val kind = when {
            item.image -> MediaKind.IMAGE
            item.video -> MediaKind.VIDEO
            item.audio || item.name.endsWith(".lrc", ignoreCase = true) -> MediaKind.AUDIO
            else -> continue
        }
        if (kind !in enabled) continue
        val rule = rules[kind]
        if (rule != null && !visibility.getValue(kind).getOrPut(folder) { rule.shows(folder) }) continue
        when {
            kind == MediaKind.IMAGE || kind == MediaKind.VIDEO -> {
                (if (kind == MediaKind.IMAGE) photos else videos).add(item)
                mixed?.add(item)
                folders.getOrPut(folder) { mutableListOf() }.add(entry)
            }
            item.audio -> audio.add(entry)
            else -> lyricFiles.getOrPut(folder to item.name.substringBeforeLast('.')) { mutableListOf() }.add(item.url)
        }
    }
    val pages = linkedMapOf<String, List<LocalMedia>>(
        LibraryTab.PHOTOS.page to photos,
        LibraryTab.VIDEOS.page to videos,
        LibraryTab.MIXED.page to (mixed ?: photos.ifEmpty { videos }),
    )
    pages[LibraryTab.MUSIC.page] = audio.map { (item, folder) ->
        val lyric = lyricFiles[folder to item.name.substringBeforeLast('.')]?.singleOrNull()
        if (lyric == null) item else item.copy(lyricsUrl = lyric)
    }
    val albums = folders.map { (folder, entries) ->
        val items = entries.map { it.item }
        pages[folder] = items
        var cover = items.first()
        var coverTime = Long.MIN_VALUE
        var newestCapture: Long? = null
        var newestModified: Long? = null
        for (item in items) {
            val modified = modifiedTimestamp(item)
            val capture = item.takenAt ?: modified
            if (modified != null && modified > (newestModified ?: Long.MIN_VALUE)) newestModified = modified
            if (capture != null && capture > (newestCapture ?: Long.MIN_VALUE)) newestCapture = capture
            val time = capture ?: Long.MIN_VALUE
            if ((item.image && !cover.image) || (item.image == cover.image &&
                    (time > coverTime || (time == coverTime && item.url < cover.url)))) {
                cover = item
                coverTime = time
            }
        }
        val leaf = mediaFolderTitle(folder)
        val bucket = entries.firstNotNullOfOrNull { it.bucketName }
        val name = if (bucket == null || (' ' in leaf && ' ' !in bucket)) leaf else bucket
        MediaAlbum(folder, cover, newestCapture, newestModified, name, items.size)
    }
    return MediaLibrary(albums, pages)
}

internal fun isMediaItem(uri: Uri, kind: String? = null): Boolean {
    if (uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY ||
        uri.query != null || uri.fragment != null) return false
    val parts = uri.pathSegments
    if (parts.size == 3 && parts[1] == "file")
        return kind == "file" && parts[2].toLongOrNull()?.let { it > 0 } == true
    return parts.size == 4 && parts[1] in setOf("images", "video", "audio") &&
        (kind == null || kind == parts[1]) && parts[2] == "media" &&
        parts[3].toLongOrNull()?.let { it > 0 } == true
}

internal fun observedMediaCollections(access: MediaAccess, enabled: Set<MediaKind> = MediaKind.all): List<Uri> = buildList {
    if (MediaKind.IMAGE in enabled && access.canRead(MediaKind.IMAGE)) add(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
    if (MediaKind.VIDEO in enabled && access.canRead(MediaKind.VIDEO)) add(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
    if (MediaKind.AUDIO in enabled && access.canRead(MediaKind.AUDIO)) add(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
}

internal suspend fun readMediaIndex(context: Context, access: MediaAccess, enabled: Set<MediaKind> = MediaKind.all): List<IndexedMedia> =
    withContext(Dispatchers.IO) {
        val modern = Build.VERSION.SDK_INT >= 29
        val resolver = context.contentResolver
        val collections = observedMediaCollections(access, enabled)
        val legacyRoot = if (modern) "" else Environment.getExternalStorageDirectory().path.trimEnd('/') + "/"

        suspend fun MutableList<IndexedMedia>.read(collection: Uri, sidecars: Boolean = false) {
            coroutineContext.ensureActive()
            val category = collection.pathSegments.getOrNull(1)
            val visual = category == "images" || category == "video"
            val audio = category == "audio"
            val projection = buildList {
                addAll(listOf(MediaColumns._ID, MediaColumns.DISPLAY_NAME, MediaColumns.MIME_TYPE,
                    MediaColumns.DATE_MODIFIED, MediaColumns.SIZE))
                if (modern) { add(MediaColumns.RELATIVE_PATH); add(MediaColumns.VOLUME_NAME) }
                else add(MediaColumns.DATA)
                if (visual) add(MediaStore.Images.ImageColumns.DATE_TAKEN)
                if (visual && modern) add(MediaColumns.BUCKET_DISPLAY_NAME)
                if (Build.VERSION.SDK_INT >= 30) add(MediaColumns.GENERATION_MODIFIED)
                if (audio) addAll(listOf(MediaStore.Audio.AudioColumns.TITLE, MediaStore.Audio.AudioColumns.ARTIST,
                    MediaStore.Audio.AudioColumns.ALBUM, MediaStore.Audio.AudioColumns.ALBUM_ID,
                    MediaStore.Audio.AudioColumns.TRACK))
            }.toTypedArray()
            val selection = if (sidecars) "${MediaColumns.DISPLAY_NAME} LIKE ?" else null
            val args = if (sidecars) arrayOf("%.lrc") else null
            resolver.query(collection, projection, selection, args, null)?.use { cursor ->
                val dateIndex = cursor.getColumnIndex(MediaStore.Images.ImageColumns.DATE_TAKEN)
                val bucketIndex = cursor.getColumnIndex(MediaColumns.BUCKET_DISPLAY_NAME)
                val generationIndex = cursor.getColumnIndex(MediaColumns.GENERATION_MODIFIED)
                val titleIndex = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.TITLE)
                val artistIndex = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.ARTIST)
                val albumIndex = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.ALBUM)
                val albumIdIndex = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.ALBUM_ID)
                val trackIndex = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.TRACK)
                fun audioText(column: Int): String =
                    if (column == -1) "" else cursor.getString(column)
                        ?.trim()?.takeUnless { it == MediaStore.UNKNOWN_STRING }.orEmpty()
                val volumeCollections = HashMap<String, Uri>()
                while (cursor.moveToNext()) {
                    coroutineContext.ensureActive()
                    val id = cursor.getLong(0).takeIf { it > 0 } ?: continue
                    val name = cursor.getString(1)?.takeIf(String::isNotBlank) ?: continue
                    val mime = cursor.getString(2).orEmpty()
                    val modified = cursor.getLong(3).takeIf { it > 0 }?.times(1000)
                    val size = if (cursor.isNull(4)) null else cursor.getLong(4).takeIf { it >= 0 }
                    val taken = if (dateIndex < 0) null else cursor.getLong(dateIndex).takeIf { it > 0 }
                    val generation = if (generationIndex < 0 || cursor.isNull(generationIndex)) "" else cursor.getLong(generationIndex).toString()
                    val path = cursor.getString(5).orEmpty()
                    val volume = if (modern) cursor.getString(6) ?: MediaStore.VOLUME_EXTERNAL else "external"
                    val albumArtUri = if (audio && albumIdIndex >= 0 && !cursor.isNull(albumIdIndex))
                        mediaStoreAlbumArtworkUri(volume, cursor.getLong(albumIdIndex)) else null
                    val trackNumber = if (trackIndex < 0 || cursor.isNull(trackIndex)) null
                        else cursor.getInt(trackIndex).takeIf { it > 0 }
                    val folder = if (modern) mediaFolderKey(volume, path)
                    else mediaFolderKey(volume, path.removePrefix(legacyRoot).substringBeforeLast('/', ""))
                    val bucket = if (bucketIndex < 0 || path.isBlank()) null else
                        cursor.getString(bucketIndex)?.takeIf { it.isNotBlank() && '/' !in it }
                    val base = if (modern) volumeCollections.getOrPut(volume) {
                        collection.buildUpon().path(
                            collection.pathSegments.drop(1).joinToString("/", prefix = "/$volume/")
                        ).build()
                    } else collection
                    add(IndexedMedia(LocalMedia(ContentUris.withAppendedId(base, id).toString(), name, false,
                        "$generation|${modified ?: ""}|${size ?: ""}", mimeType = mime, takenAt = taken,
                        musicTitle = audioText(titleIndex), musicArtist = audioText(artistIndex), musicAlbum = audioText(albumIndex),
                        musicAlbumArtUri = albumArtUri), folder, bucket, trackNumber))
                }
            } ?: if (!sidecars) throw IOException("媒体库暂时无法读取") else Unit
        }
        buildList {
            for (collection in collections) {
                try { read(collection) }
                catch (denied: SecurityException) {
                    if (readMediaAccess(context) == access && !access.selectedVisual) throw denied
                }
            }
            // Scoped storage may omit non-media entries. The audio library still works with embedded lyrics.
            if (access.audio && MediaKind.AUDIO in enabled) try { read(MediaStore.Files.getContentUri("external"), sidecars = true) }
            catch (_: SecurityException) { }
            catch (_: IllegalArgumentException) { }
        }
    }
