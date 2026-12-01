package com.lucent.player

import android.content.Context
import android.net.Uri
import dev.chengeeker.lucent.review.GalleryMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

private const val MAX_ORIGINAL_BYTES = 1024L * 1024 * 1024
private const val RESERVED_SPACE_BYTES = 32L * 1024 * 1024

/** Complete local source bytes for region decoding, not a preview bitmap. */
internal class LocalGalleryOriginalLoader(private val context: Context) {
    suspend fun obtain(media: GalleryMedia, version: String, progress: (Long, Long?) -> Unit): File =
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(media.url)
            require(isMediaItem(uri, "images") && (readMediaAccess(context).let { it.images || it.selectedVisual })) { "无法访问此图片" }
            val hash = MessageDigest.getInstance("SHA-256").digest(
                (media.url + "|" + version).toByteArray()
            ).joinToString("") { "%02x".format(it) }
            val dir = File(context.cacheDir, "gallery-originals").also {
                if (!it.isDirectory && !it.mkdirs()) throw IOException("无法创建原图缓存目录")
            }
            val target = File(dir, "$hash.original")
            if (target.isFile && target.length() > 0) {
                target.setLastModified(System.currentTimeMillis())
                progress(target.length(), target.length())
                return@withContext target
            }
            val temp = File.createTempFile("original-", ".partial", dir)
            try {
                val descriptor = context.contentResolver.openAssetFileDescriptor(uri, "r")
                    ?: throw IOException("无法读取原图")
                descriptor.use {
                    val total = it.length.takeIf { size -> size >= 0 }
                    if (total != null) {
                        if (total > MAX_ORIGINAL_BYTES) throw IOException("原图超过 1 GiB 安全上限")
                        ensureStorage(temp, total)
                    }
                    it.createInputStream().buffered().use { input ->
                        temp.outputStream().buffered().use { output ->
                            copyWithProgress(input, output, total, progress)
                        }
                    }
                }
                coroutineContext.ensureActive()
                if (temp.length() <= 0L) throw IOException("原图文件为空")
                if (!temp.renameTo(target)) throw IOException("无法写入原图缓存")
                pruneOriginalCache(dir, target)
                target
            } finally { temp.delete() }
        }

    private fun ensureStorage(target: File, size: Long) {
        if (size > 0 && (target.parentFile?.usableSpace ?: 0L) < size + RESERVED_SPACE_BYTES)
            throw IOException("存储空间不足，无法缓存完整原图")
    }
}

private suspend fun copyWithProgress(
    source: java.io.InputStream,
    target: java.io.OutputStream,
    expected: Long?,
    progress: (Long, Long?) -> Unit,
) {
    val block = ByteArray(128 * 1024)
    var copied = 0L
    while (true) {
        coroutineContext.ensureActive()
        val read = source.read(block)
        if (read < 0) break
        if (read == 0) continue
        copied += read
        if (expected != null && copied > expected) throw IOException("原图数据超过文件声明的大小")
        if (copied > MAX_ORIGINAL_BYTES) throw IOException("原图超过 1 GiB 安全上限")
        target.write(block, 0, read)
        progress(copied, expected)
    }
    if (expected != null && expected != copied)
        throw IOException("原图读取不完整：$copied/$expected")
    progress(copied, expected)
}

private fun pruneOriginalCache(directory: File, keep: File) {
    val maxBytes = 768L * 1024 * 1024
    val files = directory.listFiles()?.filter { it.isFile && it.extension == "original" } ?: return
    var total = files.sumOf { it.length() }
    if (total <= maxBytes) return
    files.sortedBy { it.lastModified() }.forEach { file ->
        if (total <= maxBytes || file == keep) return@forEach
        val bytes = file.length()
        if (file.delete()) total -= bytes
    }
}
