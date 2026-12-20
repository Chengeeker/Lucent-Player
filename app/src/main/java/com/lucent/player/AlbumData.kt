package com.lucent.player

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.Size
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.DataSource
import coil.decode.GifDecoder
import coil.decode.ImageSource
import coil.fetch.DrawableResult
import coil.fetch.Fetcher
import coil.fetch.FetchResult
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import coil.size.pxOrElse
import dev.chengeeker.lucent.PHOTO_GRID_IDLE_PARAMETER
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okio.buffer
import okio.source
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

private const val PHOTO_THUMBNAIL = "photo-thumbnail"
private const val PHOTO_GRID_PREVIEW = "photo-grid-preview"

internal class LocalPhotoPreviewKeyer : Keyer<Uri> {
    override fun key(data: Uri, options: Options): String? =
        if (data.scheme == "content" && data.authority == MediaStore.AUTHORITY &&
            (data.fragment == PHOTO_GRID_PREVIEW || data.fragment == PHOTO_THUMBNAIL))
            "$data:${options.size}:${options.scale}"
        else null
}

private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
private val videoExtensions = setOf("mp4", "m4v", "mov", "3gp", "3gpp", "webm", "mkv", "ts", "m2ts", "avi", "mpg", "mpeg")

data class LocalMedia(val url: String, val name: String, val directory: Boolean, val version: String, val mimeType: String = "application/octet-stream", val takenAt: Long? = null, val lyricsUrl: String? = null,
    val musicTitle: String = "", val musicArtist: String = "", val musicAlbum: String = "", val musicAlbumArtUri: String? = null,
    val lyricFiles: List<LyricFile> = emptyList()) {
    private val extension = name.substringAfterLast('.', "").lowercase()
    val image = !directory && (mimeType.startsWith("image/") || extension in imageExtensions)
    val video = !directory && !image && (mimeType.startsWith("video/") || extension in videoExtensions)
    val audio = !directory && !image && !video && extension !in sidecarExtensions && (mimeType.startsWith("audio/") || isAudioFile(name))
    val imageUrl: String get() = if (video) "$url#video:$version" else url
    val thumbnailUrl: String get() = if (image && Build.VERSION.SDK_INT >= 29 && url.startsWith("content://media/"))
        "$url#$PHOTO_THUMBNAIL" else imageUrl
    val gridPreviewUrl: String get() = if (image && Build.VERSION.SDK_INT >= 28 && url.startsWith("content://media/") &&
        extension != "gif" && !mimeType.equals("image/gif", ignoreCase = true))
        "$url#$PHOTO_GRID_PREVIEW" else ""
}

internal class LocalFolderPicker : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

class AlbumApplication : Application(), ImageLoaderFactory {
    internal val playbackTools by lazy { LocalPlaybackTools(this) }
    internal val preferences by lazy { AlbumPreferences(this) }
    val music by lazy { LucentPlayerMusicPlayback(this) }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .diskCache { null }
        .components {
            add(LocalPhotoPreviewKeyer())
            add(LocalMediaThumbnailFactory())
            add(GifDecoder.Factory())
            if (Build.VERSION.SDK_INT >= 34) add(coil.decode.ImageDecoderDecoder.Factory())
        }
        .build()
}

private class LocalMediaThumbnailFactory : Fetcher.Factory<Uri> {
    private val systemSlots = Semaphore(4)
    private val photoGridSlots = Semaphore(2)
    private val videoFallbackSlots = Semaphore(2)

    override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
        if (data.scheme != "content") return null
        val video = data.fragment?.startsWith("video:") == true
        val sharpPhoto = Build.VERSION.SDK_INT >= 28 && data.authority == MediaStore.AUTHORITY &&
            data.fragment == PHOTO_GRID_PREVIEW
        val systemThumbnail = Build.VERSION.SDK_INT >= 29 && data.authority == MediaStore.AUTHORITY
        if (!video && !sharpPhoto && (!systemThumbnail || data.fragment != PHOTO_THUMBNAIL)) return null
        val uri = data.buildUpon().fragment(null).build()
        return object : Fetcher {
            override suspend fun fetch(): FetchResult {
                val width = options.size.width.pxOrElse { 512 }.coerceIn(1, 1024)
                val height = options.size.height.pxOrElse { 512 }.coerceIn(1, 1024)
                val resolver = options.context.contentResolver
                fun drawable(bitmap: Bitmap, sampled: Boolean) =
                    DrawableResult(BitmapDrawable(options.context.resources, bitmap), sampled, DataSource.DISK)

                if (sharpPhoto && Build.VERSION.SDK_INT >= 28) {
                    val idle = options.parameters.value<StateFlow<Boolean>>(PHOTO_GRID_IDLE_PARAMETER)
                    idle?.first { it }
                    val bitmap = photoGridSlots.withPermit {
                        idle?.first { it }
                        decodePhotoGridPreview(resolver, uri, width, height)
                    }
                    if (bitmap != null) {
                        bitmap.density = options.context.resources.displayMetrics.densityDpi
                        // These preview URIs are keyed by request size, even when the bitmap is capped.
                        return drawable(bitmap, false)
                    }
                }
                if (systemThumbnail && Build.VERSION.SDK_INT >= 29) {
                    val thumbnail = systemSlots.withPermit {
                        suspendCancellableCoroutine { continuation ->
                            val signal = CancellationSignal()
                            continuation.invokeOnCancellation { signal.cancel() }
                            try {
                                val bitmap = resolver.loadThumbnail(uri, Size(width, height), signal)
                                continuation.resume(bitmap) { _, unused, _ -> unused.recycle() }
                            } catch (_: IOException) {
                                continuation.resume(null)
                            } catch (_: IllegalArgumentException) {
                                continuation.resume(null)
                            } catch (error: Exception) {
                                continuation.resumeWithException(error)
                            }
                        }
                    }
                    if (thumbnail != null) return drawable(thumbnail, sampled = video)
                }
                if (!video) {
                    val mime = resolver.getType(uri)
                    val stream = resolver.openInputStream(uri) ?: throw IOException("无法读取图片缩略图")
                    return SourceResult(ImageSource(stream.source().buffer(), options.context), mime, DataSource.DISK)
                }
                return drawable(videoFallbackSlots.withPermit { videoFrame(uri, options.context, width, height) }, true)
            }
        }
    }

    @RequiresApi(28)
    private suspend fun decodePhotoGridPreview(
        resolver: ContentResolver, uri: Uri, width: Int, height: Int,
    ): Bitmap? {
        val job = currentCoroutineContext()
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                job.ensureActive()
                val size = photoGridDecodeSize(info.size.width, info.size.height, width, height)
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
                decoder.setTargetSize(size.width, size.height)
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        if (!job.isActive) bitmap?.recycle()
        job.ensureActive()
        return bitmap
    }

    private fun videoFrame(uri: Uri, context: Context, width: Int, height: Int): Bitmap {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val frame =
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
            return frame ?: throw IOException("无法读取视频缩略图")
        } finally { retriever.release() }
    }
}

internal fun photoGridDecodeSize(sourceWidth: Int, sourceHeight: Int, targetWidth: Int, targetHeight: Int): Size {
    // Cover the tile at screen resolution while capping allocations for panoramas and long screenshots.
    val fill = maxOf(targetWidth.toDouble() / sourceWidth, targetHeight.toDouble() / sourceHeight)
    val scale = minOf(1.0, fill, 1536.0 / maxOf(sourceWidth, sourceHeight))
    return Size((sourceWidth * scale).roundToInt().coerceAtLeast(1), (sourceHeight * scale).roundToInt().coerceAtLeast(1))
}
