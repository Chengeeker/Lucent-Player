package com.lucent.player

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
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
    @Test fun pickerRequestsLocalFilesAndTracksOnlyAcceptTheSelectedTree() {
        val intent = LocalFolderPicker().createIntent(RuntimeEnvironment.getApplication(), null)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, intent.action)
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        val root = DocumentsContract.buildTreeDocumentUri("test.documents", "media:本机")
        val valid = DocumentsContract.buildDocumentUriUsingTree(root, "opaque/document 音乐")
        val other = DocumentsContract.buildTreeDocumentUri("test.documents", "media:另一目录")
        assertTrue(treeContains(root, valid))
        assertFalse(treeContains(root, DocumentsContract.buildDocumentUriUsingTree(other, "opaque/document 音乐")))
        assertFalse(treeContains(root, valid.buildUpon().fragment("video").build()))
        assertFalse(treeContains(root, Uri.parse("https://example.test/song.mp3")))
    }

    @Test fun directoryListingUsesDocumentIdsAndSkipsUnsupportedFiles() = runBlocking {
        val authority = "test.local-media"
        val tree = DocumentsContract.buildTreeDocumentUri(authority, "外置盘:音乐")
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, "opaque:专辑")
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun getType(uri: Uri) = null
            override fun insert(uri: Uri, values: ContentValues?) = null
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
                assertEquals(DocumentsContract.buildChildDocumentsUriUsingTree(tree, "opaque:专辑"), uri)
                return MatrixCursor(requireNotNull(projection).map { it }.toTypedArray()).apply {
                    addRow(arrayOf<Any?>("opaque:歌", "歌.flac", "audio/flac", 123L, 456L,
                        DocumentsContract.Document.FLAG_SUPPORTS_DELETE))
                    addRow(arrayOf<Any?>("opaque:歌词", "歌.lrc", "text/plain", null, null, 0))
                    addRow(arrayOf<Any?>("opaque:歌", "重复.flac", "audio/flac", 123L, 456L, 0))
                    addRow(arrayOf<Any?>("opaque:文字", "说明.txt", "text/plain", null, null, 0))
                }
            }
        }
        ShadowContentResolver.registerProviderInternal(authority, provider)
        val files = listLocalFolder(RuntimeEnvironment.getApplication(), tree, parent.toString())
        assertEquals(listOf("歌.flac", "歌.lrc"), files.map { it.name })
        assertEquals("opaque:歌", DocumentsContract.getDocumentId(Uri.parse(files.first().url)))
        assertEquals("|123|456", files.first().version)
        assertTrue(files.first().canDelete)
    }

    @Test fun sidecarMatchesOneFileWithoutAppearingInTheAudioQueue() {
        val song = LocalMedia("content://test/song", "歌.flac", false, "|1720000000000|42")
        val lrc = LocalMedia("content://test/lyrics", "歌.LRC", false, "", mimeType = "audio/unknown")
        val items = listOf(lrc, song)
        val track = folderAudioQueue(items, AlbumSort.MODIFIED, true).single()
        assertEquals(song.url, track.url)
        assertEquals(lrc.url, track.lyricsUrl)
        assertEquals(1720000000000L, modifiedTimestamp(song))
        assertNull(folderAudioQueue(items + lrc.copy(url = "content://test/duplicate"), AlbumSort.NAME, false).single().lyricsUrl)
    }
}
