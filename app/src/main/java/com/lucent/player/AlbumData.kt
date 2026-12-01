package com.lucent.player

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.activity.result.contract.ActivityResultContracts
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.DataSource
import coil.decode.GifDecoder
import coil.fetch.DrawableResult
import coil.fetch.Fetcher
import coil.request.Options
import coil.size.pxOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.coroutineContext

private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
private val videoExtensions = setOf("mp4", "m4v", "mov", "3gp", "3gpp", "webm", "mkv", "ts", "m2ts", "avi", "mpg", "mpeg")

data class LocalMedia(val url: String, val name: String, val directory: Boolean, val version: String, val canDelete: Boolean = false, val mimeType: String = "application/octet-stream") {
    private val extension = name.substringAfterLast('.', "").lowercase()
    val image = !directory && (mimeType.startsWith("image/") || extension in imageExtensions)
    val video = !directory && !image && (mimeType.startsWith("video/") || extension in videoExtensions)
    val audio = !directory && !image && !video && extension != "lrc" && (mimeType.startsWith("audio/") || isAudioFile(name))
    val imageUrl: String get() = if (video) "$url#video:$version" else url
}

internal class LocalFolderPicker : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

internal val treePermissions = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

internal fun treeContains(tree: Uri, document: Uri): Boolean =
    document.scheme == "content" && document.authority == tree.authority &&
        document.pathSegments.size == 4 && document.pathSegments[0] == "tree" &&
        document.pathSegments[2] == "document" && document.query == null && document.fragment == null &&
        document.pathSegments[1] == DocumentsContract.getTreeDocumentId(tree)

internal suspend fun listLocalFolder(context: Context, tree: Uri, folder: String?): List<LocalMedia> =
    withContext(Dispatchers.IO) {
        val parent = folder?.let(Uri::parse)
        require(parent == null || treeContains(tree, parent))
        val id = parent?.let(DocumentsContract::getDocumentId) ?: DocumentsContract.getTreeDocumentId(tree)
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE, Document.COLUMN_FLAGS)
        context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
            buildList {
                val seen = HashSet<String>()
                while (cursor.moveToNext()) {
                    coroutineContext.ensureActive()
                    val child = cursor.getString(0) ?: continue
                    val name = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                    if (child == id || !seen.add(child)) continue
                    val mime = cursor.getString(2).orEmpty()
                    val flags = cursor.getInt(5)
                    if (flags and Document.FLAG_VIRTUAL_DOCUMENT != 0) continue
                    val modified = cursor.getLong(3).takeIf { it > 0 }
                    val size = if (cursor.isNull(4)) null else cursor.getLong(4).takeIf { it >= 0 }
                    val item = LocalMedia(DocumentsContract.buildDocumentUriUsingTree(tree, child).toString(),
                        name, mime == Document.MIME_TYPE_DIR, "|${modified ?: ""}|${size ?: ""}",
                        flags and Document.FLAG_SUPPORTS_DELETE != 0, mime)
                    if (item.directory || item.image || item.video || item.audio || name.endsWith(".lrc", true)) add(item)
                }
            }
        } ?: throw IOException("无法读取文件夹，请检查目录是否仍可访问")
    }

class AlbumApplication : Application(), ImageLoaderFactory {
    val music by lazy { LucentPlayerMusicPlayback(this) }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .networkObserverEnabled(false)
        .components {
            add(LocalVideoThumbnailFactory())
            add(GifDecoder.Factory())
            if (Build.VERSION.SDK_INT >= 34) add(coil.decode.ImageDecoderDecoder.Factory())
        }
        .build()
}

private class LocalVideoThumbnailFactory : Fetcher.Factory<Uri> {
    private val slots = Semaphore(2)

    override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
        if (data.scheme != "content" || data.fragment?.startsWith("video:") != true) return null
        val uri = data.buildUpon().fragment(null).build()
        return object : Fetcher {
            override suspend fun fetch(): DrawableResult = slots.withPermit {
                val frame = MediaMetadataRetriever().let { retriever ->
                    try {
                        retriever.setDataSource(options.context, uri)
                        val width = options.size.width.pxOrElse { 512 }.coerceIn(1, 1024)
                        val height = options.size.height.pxOrElse { 512 }.coerceIn(1, 1024)
                        if (Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(
                            -1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, width, height,
                        ) else {
                            val sourceWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toLongOrNull()
                            val sourceHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toLongOrNull()
                            if (sourceWidth == null || sourceHeight == null ||
                                sourceWidth !in 1..12000 || sourceHeight !in 1..12000 || sourceWidth * sourceHeight > 12_000_000
                            ) throw IOException("视频分辨率过高，无法生成缩略图")
                            retriever.frameAtTime?.let { bitmap ->
                                val scale = minOf(1f, width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
                                val scaled = Bitmap.createScaledBitmap(bitmap,
                                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                                    (bitmap.height * scale).toInt().coerceAtLeast(1), true)
                                if (scaled !== bitmap) bitmap.recycle()
                                scaled
                            }
                        }
                    } finally { retriever.release() }
                } ?: throw IOException("无法读取视频缩略图")
                DrawableResult(BitmapDrawable(options.context.resources, frame), true, DataSource.DISK)
            }
        }
    }
}
