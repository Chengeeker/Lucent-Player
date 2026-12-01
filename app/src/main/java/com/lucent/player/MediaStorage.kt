package com.lucent.player

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import java.io.IOException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

suspend fun saveToTree(context: Context, tree: String, item: LocalMedia) {
    val resolver = context.contentResolver
    val uri = Uri.parse(tree)
    val parent = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
    val names = mutableSetOf<String>()
    resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
        while (cursor.moveToNext()) names += cursor.getString(0).orEmpty()
    } ?: throw IOException("无法读取保存目录，请重新授权")
    val name = item.name.replace('/', '_').replace('\\', '_').ifBlank { "media" }
    val stem = name.substringBeforeLast('.', name)
    val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
    var unique = name
    var index = 1
    while (unique in names) unique = "$stem (${index++})$ext"
    val mime = item.mimeType.takeIf { it.isNotBlank() && it != "application/octet-stream" } ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.removePrefix(".").lowercase()) ?: "application/octet-stream"
    val target = DocumentsContract.createDocument(resolver, parent, mime, unique) ?: throw IOException("无法创建目标文件")
    try {
        copyLocalMedia(context, Uri.parse(item.url), target)
    } catch (error: Exception) {
        runCatching { DocumentsContract.deleteDocument(resolver, target) }
        throw error
    }
}

internal suspend fun copyLocalMedia(context: Context, source: Uri, target: Uri) {
    val resolver = context.contentResolver
    check(source != target && !(source.authority == target.authority &&
        DocumentsContract.isDocumentUri(context, source) && DocumentsContract.isDocumentUri(context, target) &&
        DocumentsContract.getDocumentId(source) == DocumentsContract.getDocumentId(target))) { "请选择不同的保存文件" }
    val input = resolver.openInputStream(source) ?: throw IOException("无法读取原文件")
    input.use {
        val output = resolver.openOutputStream(target, "w") ?: throw IOException("无法写入目标文件")
        output.use {
            val buffer = ByteArray(65536)
            while (true) {
                coroutineContext.ensureActive()
                val count = input.read(buffer)
                if (count == -1) break
                output.write(buffer, 0, count)
            }
        }
    }
}
