package com.lucent.player

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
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
    val genre: String = "", val year: Int? = null, val albumArtist: String = "",
    val addedAtSeconds: Long? = null,
)

// Some providers retain raw tags such as "3/12". Others already combine disc and track as 2003.
internal fun albumTrackPosition(track: String?, disc: String? = null, cdTrack: String? = null): Int? {
    fun number(value: String?) = value?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    val indexed = number(track)
    if (indexed != null && indexed in 1001..999999 && indexed % 1000 != 0) return indexed
    val position = indexed?.takeIf { it < 1000 } ?: number(cdTrack)?.takeIf { it < 1000 } ?: return null
    val discNumber = number(disc)?.takeIf { it < 1000 } ?: indexed?.div(1000)?.takeIf { it in 1..999 }
    return (discNumber ?: 0) * 1000 + position
}

private fun String.lyricExtension() = substringAfterLast('.', "").lowercase(Locale.ROOT)
private fun String.lyricStem() = substringBeforeLast('.').lowercase(Locale.ROOT)

private fun matchingLyrics(song: String, candidates: List<LyricFile>): List<LyricFile> {
    if (candidates.size <= 1) return candidates
    val stem = song.substringBeforeLast('.')
    // An ambiguous format must not hide a usable file of another format.
    return candidates.distinctBy { it.url }.groupBy { it.name.lyricExtension() }
        .mapNotNull { (_, files) ->
            files.singleOrNull() ?: files.filter { it.name.substringBeforeLast('.') == stem }.singleOrNull()
        }.sortedWith(compareBy<LyricFile> { it.name.lyricExtension() != "lrc" }.thenBy { it.name.lyricExtension() })
}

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

internal fun mediaStorageTitle(folder: String): String =
    when (val volume = folder.substringBefore(':')) {
        "external_primary", "external" -> "内部共享存储"
        else -> "存储卷 $volume"
    }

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
    val lyricFiles = mutableMapOf<Pair<String, String>, MutableList<LyricFile>>()
    val visibility = MediaKind.entries.associateWith { HashMap<String, Boolean>() }
    for (entry in index) {
        val (item, folder) = entry
        val lyric = !item.directory && !item.image && !item.video && !item.audio && item.name.lyricExtension() in sidecarExtensions
        val kind = when {
            lyric -> MediaKind.AUDIO
            item.image -> MediaKind.IMAGE
            item.video -> MediaKind.VIDEO
            item.audio -> MediaKind.AUDIO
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
            lyric -> {
                val stem = item.name.lyricStem()
                if (stem.isNotBlank()) lyricFiles.getOrPut(folder to stem) { mutableListOf() }
                    .add(LyricFile(item.url, item.name, item.version))
            }
            else -> audio.add(entry)
        }
    }
    val pages = linkedMapOf<String, List<LocalMedia>>(
        LibraryTab.PHOTOS.page to photos,
        LibraryTab.VIDEOS.page to videos,
        LibraryTab.MIXED.page to (mixed ?: photos.ifEmpty { videos }),
    )
    pages[LibraryTab.MUSIC.page] = audio.map { (item, folder) ->
        if (lyricFiles.isEmpty()) return@map item
        val key = folder to item.name.lyricStem()
        val matches = matchingLyrics(item.name, lyricFiles[key] ?: return@map item)
        if (matches.isEmpty()) item else item.copy(lyricsUrl = matches.first().url, lyricFiles = matches)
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

private fun mountedMediaVolumes(context: Context): Set<String>? = try {
    if (Build.VERSION.SDK_INT >= 29) MediaStore.getExternalVolumeNames(context).toSet()
    else context.getSystemService(StorageManager::class.java)?.storageVolumes?.mapNotNull { volume ->
        when (volume.state) {
            Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY ->
                if (volume.isPrimary) "primary" else volume.uuid
            else -> null
        }
    }?.toSet()
} catch (_: RuntimeException) {
    null
}

internal fun verifyScanVolumes(initial: Set<String>, current: Set<String>?) {
    if (initial != current) throw IOException("存储设备已变化，请重新扫描。")
}

internal suspend fun readMediaIndex(context: Context, access: MediaAccess, enabled: Set<MediaKind> = MediaKind.all): List<IndexedMedia> =
    withContext(Dispatchers.IO) {
        val modern = Build.VERSION.SDK_INT >= 29
        val resolver = context.contentResolver
        val collections = observedMediaCollections(access, enabled)
        val scanVolumes = if (access.audio && MediaKind.AUDIO in enabled) mountedMediaVolumes(context) else null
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
                    MediaStore.Audio.AudioColumns.ALBUM, MediaStore.Audio.AudioColumns.ALBUM_ID))
            }.toTypedArray()
            val selection = if (sidecars) sidecarExtensions.joinToString(" OR ", "(", ")") {
                "${MediaColumns.DISPLAY_NAME} LIKE ?"
            } else null
            val args = if (sidecars) sidecarExtensions.map { "%.$it" }.toTypedArray() else null
            // Some vendor providers reject newer projection columns instead of returning null fields.
            fun queryAudio(columns: Array<String>) = try {
                resolver.query(collection, columns, null, null, null)
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: SQLiteException) {
                null
            }
            val extra = if (audio) {
                val base = projection + arrayOf(MediaStore.Audio.AudioColumns.TRACK, MediaStore.Audio.AudioColumns.YEAR)
                val rich = if (Build.VERSION.SDK_INT >= 30) base + arrayOf(MediaColumns.GENRE,
                    MediaColumns.ALBUM_ARTIST, MediaColumns.DISC_NUMBER, MediaColumns.CD_TRACK_NUMBER) else null
                // Keep the previous metadata projections available even if a provider rejects DATE_ADDED.
                rich?.let { queryAudio(it + MediaColumns.DATE_ADDED) }
                    ?: queryAudio(base + MediaColumns.DATE_ADDED)
                    ?: rich?.let(::queryAudio) ?: queryAudio(base)
                    ?: queryAudio(projection + MediaColumns.DATE_ADDED)
            } else null
            // Scoped storage often returns no sidecars. Build a lookup only after seeing the first one.
            val audioStems by lazy(LazyThreadSafetyMode.NONE) {
                asSequence().filter { it.item.audio }.map { it.folder to it.item.name.lyricStem() }.toHashSet()
            }
            (extra ?: resolver.query(collection, projection, selection, args, null))?.use { cursor ->
                val dateIndex = cursor.getColumnIndex(MediaStore.Images.ImageColumns.DATE_TAKEN)
                val bucketIndex = cursor.getColumnIndex(MediaColumns.BUCKET_DISPLAY_NAME)
                val generationIndex = cursor.getColumnIndex(MediaColumns.GENERATION_MODIFIED)
                val titleIndex = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.TITLE)
                val artistIndex = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.ARTIST)
                val albumIndex = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.ALBUM)
                val albumIdIndex = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.ALBUM_ID)
                val trackIndex = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.TRACK)
                val yearIndex = cursor.getColumnIndex(MediaStore.Audio.AudioColumns.YEAR)
                val addedIndex = if (audio) cursor.getColumnIndex(MediaColumns.DATE_ADDED) else -1
                val genreIndex = if (Build.VERSION.SDK_INT >= 30) cursor.getColumnIndex(MediaColumns.GENRE) else -1
                val albumArtistIndex = if (Build.VERSION.SDK_INT >= 30) cursor.getColumnIndex(MediaColumns.ALBUM_ARTIST) else -1
                val discIndex = if (Build.VERSION.SDK_INT >= 30) cursor.getColumnIndex(MediaColumns.DISC_NUMBER) else -1
                val cdTrackIndex = if (Build.VERSION.SDK_INT >= 30) cursor.getColumnIndex(MediaColumns.CD_TRACK_NUMBER) else -1
                fun audioText(column: Int): String =
                    if (column == -1) "" else cursor.getString(column)
                        ?.trim()?.takeUnless { it == MediaStore.UNKNOWN_STRING }.orEmpty()
                val volumeCollections = HashMap<String, Uri>()
                while (cursor.moveToNext()) {
                    coroutineContext.ensureActive()
                    val id = cursor.getLong(0).takeIf { it > 0 } ?: continue
                    val name = cursor.getString(1)?.takeIf(String::isNotBlank) ?: continue
                    if (sidecars && name.lyricExtension() !in sidecarExtensions) continue
                    val mime = if (sidecars) "text/plain" else cursor.getString(2).orEmpty()
                    val modified = cursor.getLong(3).takeIf { it > 0 }?.times(1000)
                    val size = if (cursor.isNull(4)) null else cursor.getLong(4).takeIf { it >= 0 }
                    if (sidecars && size != null && size > MAX_LYRIC_BYTES) continue
                    val taken = if (dateIndex < 0) null else cursor.getLong(dateIndex).takeIf { it > 0 }
                    val generation = if (generationIndex < 0 || cursor.isNull(generationIndex)) "" else cursor.getLong(generationIndex).toString()
                    val path = cursor.getString(5).orEmpty()
                    val volume = if (modern) cursor.getString(6) ?: MediaStore.VOLUME_EXTERNAL else "external"
                    val albumArtUri = if (audio && albumIdIndex >= 0 && !cursor.isNull(albumIdIndex))
                        mediaStoreAlbumArtworkUri(volume, cursor.getLong(albumIdIndex)) else null
                    val trackNumber = if (audio) albumTrackPosition(audioText(trackIndex),
                        audioText(discIndex), audioText(cdTrackIndex)) else null
                    val year = if (audio) audioText(yearIndex).toIntOrNull()?.takeIf { it in 1000..9999 } else null
                    val folder = if (modern) mediaFolderKey(volume, path)
                    else mediaFolderKey(volume, path.removePrefix(legacyRoot).substringBeforeLast('/', ""))
                    if (sidecars && (folder to name.lyricStem()) !in audioStems) continue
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
                        musicAlbumArtUri = albumArtUri), folder, bucket, trackNumber,
                        genre = audioText(genreIndex), year = year, albumArtist = audioText(albumArtistIndex),
                        addedAtSeconds = audioText(addedIndex).toLongOrNull()?.takeIf { it > 0L }))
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
            if (access.audio && MediaKind.AUDIO in enabled && any { it.item.audio }) try {
                read(MediaStore.Files.getContentUri("external"), sidecars = true)
            }
            catch (_: SecurityException) { }
            catch (_: IllegalArgumentException) { }
            catch (_: SQLiteException) { }
            // Discard partial scans before they can replace the live library or the previous disk snapshot.
            if (scanVolumes != null) verifyScanVolumes(scanVolumes, mountedMediaVolumes(context))
        }
    }
