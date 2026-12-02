package com.lucent.player

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.provider.OpenableColumns
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.size.Precision
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.math.roundToInt

internal data class PhotoAlbumTarget(val folder: String, val cover: String? = null, val tree: Uri? = null) {
    val volume get() = folder.substringBefore(':')
    val path get() = folder.substringAfter(':')

    fun needsTransfer(source: Uri) = tree != null || volume != source.pathSegments.first()
}

internal class PhotoOperationError(message: String) : IOException(message)

internal fun photoNamePart(name: String): Boolean =
    name.isNotBlank() && name != "." && name != ".." && !name.startsWith('.') && !name.endsWith('.') &&
        name.none { it.code < 32 || it in "/\\:*?\"<>|" } && name.toByteArray(Charsets.UTF_8).size <= 240

internal fun photoRenamedTo(current: String, stem: String): String? {
    val extension = current.substringAfterLast('.', "")
    val name = stem.trim() + if (extension.isEmpty()) "" else ".$extension"
    return name.takeIf { photoNamePart(stem.trim()) && photoNamePart(it) }
}

internal fun isPhotoAlbumPath(path: String): Boolean {
    val parts = path.trimEnd('/').split('/')
    return parts.firstOrNull().let { it.equals("DCIM", true) || it.equals("Pictures", true) } &&
        parts.none { it.isBlank() || it.startsWith('.') || '\\' in it }
}

internal fun legacyPhotoPath(context: Context, uri: Uri): File? {
    require(isMediaItem(uri))
    return context.contentResolver.query(uri, arrayOf(MediaColumns.DATA), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0)?.takeIf(String::isNotBlank)?.let(::File) else null
    }
}

internal fun photoOriginal(context: Context, uri: Uri): Uri =
    if (Build.VERSION.SDK_INT >= 29 && context.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
        == android.content.pm.PackageManager.PERMISSION_GRANTED) MediaStore.setRequireOriginal(uri) else uri

private data class PhotoRevision(val bytes: Long?, val modified: Long, val generation: Long?)

private fun photoRevision(context: Context, source: Uri): PhotoRevision? {
    val columns = if (Build.VERSION.SDK_INT >= 30)
        arrayOf(MediaColumns.SIZE, MediaColumns.DATE_MODIFIED, MediaColumns.GENERATION_MODIFIED)
    else arrayOf(MediaColumns.SIZE, MediaColumns.DATE_MODIFIED)
    return context.contentResolver.query(source, columns, null, null, null)?.use {
        if (!it.moveToFirst()) null
        else PhotoRevision(if (it.isNull(0)) null else it.getLong(0), it.getLong(1),
            if (it.columnCount < 3 || it.isNull(2)) null else it.getLong(2))
    }
}

internal suspend fun editPhotoFile(
    context: Context,
    item: LocalMedia,
    newName: String?,
    target: PhotoAlbumTarget?,
    move: Boolean,
): Boolean {
    val resolver = context.contentResolver
    val source = Uri.parse(item.url)
    require(isMediaItem(source, "images"))
    val name = newName ?: item.name
    require(name.isNotBlank() && name != "." && name != ".." && name.none { it == '/' || it == '\\' || it.code == 0 })
    if (newName != null) require(photoNamePart(newName))
    if (target == null && newName == item.name) throw PhotoOperationError("文件名未变更。")
    val mime = item.mimeType.takeIf { it.startsWith("image/") } ?: resolver.getType(source)
        ?.takeIf { it.startsWith("image/") } ?: "image/*"
    val removeSource = move || newName != null
    val revision = photoRevision(context, source) ?: throw PhotoOperationError("找不到原始照片。")
    if (Build.VERSION.SDK_INT >= 29) {
        val volume = MediaStore.getVolumeName(source)
        if (target != null) {
            require(target.tree != null || isPhotoAlbumPath(target.path))
            val current = resolver.query(source, arrayOf(MediaColumns.RELATIVE_PATH), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
            if (move && volume == target.volume && current?.trimEnd('/') == target.path.trimEnd('/'))
                throw PhotoOperationError("照片已经在这个图集中。")
        }
        if (target == null || (move && !target.needsTransfer(source))) {
            val changes = ContentValues().apply {
                if (newName != null) put(MediaColumns.DISPLAY_NAME, newName)
                else put(MediaColumns.RELATIVE_PATH, requireNotNull(target).path)
            }
            if (resolver.update(source, changes, null, null) != 1) throw PhotoOperationError("找不到要修改的照片。")
            return true
        }
        val original = if (move) MediaStore.setRequireOriginal(source) else photoOriginal(context, source)
        val opened = try { resolver.openInputStream(original) }
        catch (_: UnsupportedOperationException) {
            if (move) throw PhotoOperationError("系统无法提供原始照片，已取消移动。")
            resolver.openInputStream(source)
        }
        checkNotNull(opened).use { input ->
            if (target.tree == null) writeIndexedPhoto(context, name, mime, item.takenAt, target, input, revision.bytes)
            else writeDocumentPhoto(context, name, mime, target.tree, input, revision.bytes)
        }
    } else {
        val sourceFile = legacyPhotoPath(context, source) ?: throw PhotoOperationError("找不到原始照片。")
        val parent = if (target == null) sourceFile.parentFile
        else if (target.cover != null) legacyPhotoPath(context, Uri.parse(target.cover))?.parentFile
        else File(Environment.getExternalStorageDirectory(), target.path)
        val directory = parent ?: throw PhotoOperationError("目标图集不可用。")
        if (move && directory.canonicalFile == sourceFile.canonicalFile.parentFile)
            throw PhotoOperationError("照片已经在这个图集中。")
        check(directory.isDirectory || directory.mkdirs())
        val destination = File(directory, name)
        var created = false
        try {
            resolver.openInputStream(source).use { input ->
                checkNotNull(input)
                Files.newOutputStream(destination.toPath(), CREATE_NEW, WRITE).use { output ->
                    created = true
                    verifyPhotoBytes(input.copyTo(output, 64 * 1024), revision.bytes)
                }
            }
        } catch (_: FileAlreadyExistsException) {
            throw PhotoOperationError("图集中已有同名文件。")
        } catch (failure: Exception) {
            if (created) destination.delete()
            throw failure
        }
        destination.setLastModified(sourceFile.lastModified())
        val indexed = withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine { continuation ->
                MediaScannerConnection.scanFile(context, arrayOf(destination.path), arrayOf(mime)) { _, uri ->
                    if (continuation.isActive) continuation.resume(uri)
                }
            }
        }
        if (indexed == null) {
            // The file is complete, but the scanner did not acknowledge it. Preserve both files.
            throw PhotoOperationError("已写入目标文件，系统尚未完成媒体索引。原文件仍在。")
        }
    }
    if (!removeSource) return true
    coroutineContext.ensureActive()
    // Preserve a source that changed during transfer and keep a completed destination on delete failure.
    if (runCatching { photoRevision(context, source) }.getOrNull() != revision) return false
    return runCatching { resolver.delete(source, null, null) == 1 }.getOrDefault(false)
}

internal fun verifyPhotoBytes(transferred: Long, expected: Long?) {
    if (transferred <= 0 || (expected != null && expected > 0 && transferred != expected))
        throw PhotoOperationError("目标文件大小与原照片不一致，原文件仍在。")
}

private fun writeIndexedPhoto(
    context: Context, name: String, mime: String, takenAt: Long?,
    target: PhotoAlbumTarget, input: InputStream, expected: Long?,
) {
    val resolver = context.contentResolver
    val destination = checkNotNull(resolver.insert(MediaStore.Images.Media.getContentUri(target.volume), ContentValues().apply {
        put(MediaColumns.DISPLAY_NAME, name)
        put(MediaColumns.MIME_TYPE, mime)
        put(MediaColumns.RELATIVE_PATH, target.path)
        put(MediaColumns.IS_PENDING, 1)
        takenAt?.let { put(MediaColumns.DATE_TAKEN, it) }
    }))
    try {
        checkNotNull(resolver.openOutputStream(destination, "w")).use {
            verifyPhotoBytes(input.copyTo(it, 64 * 1024), expected)
        }
        check(resolver.update(destination, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null) == 1)
    } catch (failure: Exception) {
        runCatching { resolver.delete(destination, null, null) }
        throw failure
    }
}

private fun writeDocumentPhoto(context: Context, name: String, mime: String, tree: Uri, input: InputStream, expected: Long?) {
    require(tree.authority == STORAGE_DOCUMENTS_AUTHORITY && blockedFolderFromPicker(tree) != null)
    val resolver = context.contentResolver
    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val destination = checkNotNull(DocumentsContract.createDocument(resolver, parent, mime, name))
    try {
        val transferred = checkNotNull(resolver.openOutputStream(destination, "w")).use {
            input.copyTo(it, 64 * 1024).also { length -> verifyPhotoBytes(length, expected) }
        }
        val size = resolver.query(destination, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
        }
        if (size != transferred) throw PhotoOperationError("无法验证目标文件写入完整，原文件仍在。")
    } catch (failure: Exception) {
        runCatching { DocumentsContract.deleteDocument(resolver, destination) }
        throw failure
    }
}

internal fun fitPhotoSize(width: Int, height: Int, longEdge: Int): Pair<Int, Int> {
    require(width > 0 && height > 0 && longEdge > 0)
    val scale = (longEdge.toDouble() / maxOf(width, height)).coerceAtMost(1.0)
    return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
}

internal suspend fun decodePhotoForExport(context: Context, uri: Uri): Bitmap {
    require(isMediaItem(uri, "images"))
    val maxEdge = 2800
    return if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val size = info.size
            val (width, height) = fitPhotoSize(size.width, size.height, maxEdge)
            decoder.setTargetSize(width, height)
        }
    } else {
        val decoded = context.imageLoader.execute(ImageRequest.Builder(context).data(uri)
            .size(maxEdge).precision(Precision.EXACT).allowHardware(false).build())
        if (decoded is ErrorResult) throw IOException("无法读取照片", decoded.throwable)
        checkNotNull(decoded.drawable).let { drawable ->
            val (width, height) = fitPhotoSize(drawable.intrinsicWidth, drawable.intrinsicHeight, maxEdge)
            drawable.toBitmap(width, height, Bitmap.Config.ARGB_8888)
        }
    }
}

internal suspend fun exportPhotoPdf(context: Context, source: Uri, destination: Uri) {
    val resolver = context.contentResolver
    try {
        val bitmap = decodePhotoForExport(context, source)
        val (width, height) = fitPhotoSize(bitmap.width, bitmap.height, 842)
        val pdf = PdfDocument()
        try {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(width, height, 1).create())
            try {
                page.canvas.drawColor(android.graphics.Color.WHITE)
                page.canvas.drawBitmap(bitmap, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
            } finally { pdf.finishPage(page) }
            checkNotNull(resolver.openOutputStream(destination, "w")).use { pdf.writeTo(it) }
        } finally { pdf.close() }
    } catch (failure: Exception) {
        runCatching { DocumentsContract.deleteDocument(resolver, destination) }
        throw failure
    }
}
