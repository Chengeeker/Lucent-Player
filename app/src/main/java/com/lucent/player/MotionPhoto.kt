package com.lucent.player

import android.content.Context
import android.net.Uri
import android.util.LruCache
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.MetadataRetriever
import androidx.media3.extractor.metadata.mp4.MotionPhotoMetadata
import dev.chengeeker.lucent.review.GalleryMedia
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal fun hasMotionVideo(file: File, start: Long, size: Long): Boolean {
    if (start < 0 || size < 12 || start > file.length() || size > file.length() - start) return false
    return RandomAccessFile(file, "r").use { input ->
        input.seek(start + 4)
        val type = ByteArray(4)
        input.readFully(type)
        type.contentEquals(byteArrayOf(0x66, 0x74, 0x79, 0x70))
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MotionPhotoDetector(private val context: Context) {
    private val known = LruCache<String, Boolean>(256)
    private val slots = Semaphore(2)

    suspend fun find(media: GalleryMedia): String? {
        val uri = media.url
        val key = uri + "|" + media.sourceVersion
        val ext = media.description.substringAfterLast('.', "").lowercase()
        if (!uri.startsWith("content://") || ext !in setOf("jpg", "jpeg", "heic", "heif", "avif")) return null
        known.get(key)?.let { return uri.takeIf { _ -> it } }
        val result = withContext(Dispatchers.IO) {
            slots.withPermit {
            try {
                val retriever = MetadataRetriever.Builder(context, MediaItem.fromUri(uri)).build()
                val future = retriever.retrieveTrackGroups()
                try {
                    val groups = runInterruptible { future.get(6, TimeUnit.SECONDS) }
                    context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { file ->
                        val length = file.length
                        (0 until groups.length).any { index ->
                            val metadata = groups[index].getFormat(0).metadata
                            metadata != null && (0 until metadata.length()).any { entry ->
                                val motion = metadata[entry] as? MotionPhotoMetadata
                                motion != null && motion.videoStartPosition >= 0 && motion.videoSize >= 12 &&
                                    (length < 0 || (motion.videoStartPosition <= length && motion.videoSize <= length - motion.videoStartPosition)) &&
                                    file.createInputStream().use { input ->
                                        val offset = file.startOffset + motion.videoStartPosition + 4
                                        input.channel.position(offset)
                                        ByteArray(4).let { input.read(it) == 4 &&
                                            it.contentEquals(byteArrayOf(0x66, 0x74, 0x79, 0x70)) }
                                    }
                            }
                        }
                    }
                } finally { future.cancel(true); retriever.close() }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
            }
        }
        if (result != null) known.put(key, result)
        return uri.takeIf { result == true }
    }
}
