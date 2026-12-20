package com.lucent.player

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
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
class MusicIndexMetadataTest {
    private class Provider(
        val rejectExtraColumns: Boolean = false, val rejectAdded: Boolean = false,
        val added: Any? = 1_720_000_010L,
    ) : ContentProvider() {
        var richQueries = 0
        var sidecarQueries = 0
        override fun onCreate() = true
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
            val columns = requireNotNull(projection)
            val audio = uri == MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            if (rejectAdded && MediaColumns.DATE_ADDED in columns) throw IllegalArgumentException("Missing date_added")
            if (MediaColumns.GENRE in columns) {
                richQueries++
                if (rejectExtraColumns) throw IllegalArgumentException("Unknown column")
            }
            if (!audio) {
                assertEquals(MediaStore.Files.getContentUri("external"), uri)
                assertFalse(MediaColumns.DATE_ADDED in columns)
                sidecarQueries++
                val patterns = requireNotNull(selectionArgs).toSet()
                assertTrue("%.ttml" in patterns && "%.lrc" in patterns)
                assertFalse("%.txt" in patterns)
            }
            val cursor = MatrixCursor(columns)
            fun add(id: Int, name: String, folder: String = "Music/", bytes: Int = 2048) {
                cursor.addRow(columns.map { column ->
                    when (column) {
                        MediaColumns._ID -> id
                        MediaColumns.DISPLAY_NAME -> name
                        MediaColumns.MIME_TYPE -> if (audio) "audio/mpeg" else "text/plain"
                        MediaColumns.DATE_MODIFIED -> 456L
                        MediaColumns.DATE_ADDED -> added
                        MediaColumns.SIZE -> bytes
                        MediaColumns.GENERATION_MODIFIED -> 10L
                        MediaColumns.RELATIVE_PATH -> folder
                        MediaColumns.VOLUME_NAME -> "external_primary"
                        MediaColumns.DATA -> "/storage/emulated/0/$folder$name"
                        MediaStore.Audio.AudioColumns.TITLE -> "同名"
                        MediaStore.Audio.AudioColumns.ARTIST -> "合唱者"
                        MediaStore.Audio.AudioColumns.ALBUM -> "春"
                        MediaStore.Audio.AudioColumns.ALBUM_ID -> 18L
                        MediaStore.Audio.AudioColumns.TRACK -> "3/12"
                        MediaStore.Audio.AudioColumns.YEAR -> 2024
                        MediaColumns.DISC_NUMBER -> "2/2"
                        MediaColumns.CD_TRACK_NUMBER -> "3/12"
                        MediaColumns.GENRE -> "Jazz"
                        MediaColumns.ALBUM_ARTIST -> "合辑"
                        else -> error(column)
                    }
                })
            }
            if (audio) add(1, "Sample.mp3") else {
                add(2, "sample.TTML")
                add(3, "unmatched.srt")
                add(4, "Sample.lrc", "Music/Other/")
                add(5, "Sample.spl", bytes = MAX_LYRIC_BYTES + 1)
                add(6, "Sample.txt")
            }
            return cursor
        }
    }

    private suspend fun scan(provider: Provider): List<IndexedMedia> {
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)
        return readMediaIndex(RuntimeEnvironment.getApplication(), MediaAccess(audio = true), LibraryTab.MUSIC.kinds)
    }

    @Test fun modernMetadataAndMatchedLyricsAreRebuiltFromTheCache() = runBlocking {
        val provider = Provider()
        val rows = scan(provider)
        assertEquals(1, provider.richQueries)
        assertEquals(1, provider.sidecarQueries)
        assertEquals(listOf("Sample.mp3", "sample.TTML"), rows.map { it.item.name })
        val audio = rows.first()
        assertEquals(2003, audio.trackNumber)
        assertEquals(2024, audio.year)
        assertEquals("Jazz", audio.genre)
        assertEquals("合辑", audio.albumArtist)
        assertEquals(1_720_000_010L, audio.addedAtSeconds)
        assertNull(rows.last().addedAtSeconds)
        val cache = MediaIndexCache(RuntimeEnvironment.getApplication())
        val stamp = "audio|test:1:4"
        cache.write(stamp, rows)
        val cached = requireNotNull(cache.read(stamp))
        assertEquals(rows, cached)
        val track = buildMediaLibrary(cached, emptyMap()).pages.getValue("music").single()
        assertEquals("sample.TTML", track.lyricFiles.single().name)
        assertEquals("content://media/external_primary/file/2", track.lyricsUrl)
    }

    @Test fun vendorProjectionFailureFallsBackToTheBasicAlbumColumns() = runBlocking {
        val provider = Provider(rejectExtraColumns = true)
        val audio = scan(provider).first()
        assertEquals(1, provider.richQueries)
        assertEquals(3, audio.trackNumber)
        assertEquals(2024, audio.year)
        assertEquals(1_720_000_010L, audio.addedAtSeconds)
        assertEquals("", audio.genre)
    }

    @Test fun missingDateAddedKeepsTheOtherTagsAndNeverUsesTheModificationDate() = runBlocking {
        val unsupported = scan(Provider(rejectAdded = true)).first()
        assertNull(unsupported.addedAtSeconds)
        assertEquals("Jazz", unsupported.genre)
        assertEquals(2003, unsupported.trackNumber)
        assertEquals("10|456000|2048", unsupported.item.version)
        for (value in listOf(null, -1L, 0L, "unknown")) {
            assertNull(scan(Provider(added = value)).first().addedAtSeconds)
        }
    }

    @Test fun aPreviousSnapshotWithAudioIsRescannedButVisualOnlyDataIsStillReadable() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val file = app.cacheDir.resolve("media-index-v1")
        val cache = MediaIndexCache(app)
        fun writeV3(stamp: String, audio: Boolean) {
            java.io.DataOutputStream(file.outputStream()).use { out ->
                out.writeUTF("v3|$stamp")
                out.writeInt(1)
                out.writeUTF("disk:Folder/")
                out.writeUTF("")
                out.writeUTF("url")
                out.writeUTF(if (audio) "sample.mp3" else "sample.jpg")
                out.writeUTF("1|456000|0")
                out.writeUTF(if (audio) "audio/mpeg" else "image/jpeg")
                out.writeLong(0)
                repeat(4) { out.writeUTF("") }
                if (audio) {
                    out.writeInt(3)
                    out.writeUTF("Jazz")
                    out.writeInt(2024)
                    out.writeUTF("合辑")
                }
            }
        }
        val visual = "image|disk:ver:6"
        writeV3(visual, audio = false)
        assertEquals("sample.jpg", cache.read(visual)?.single()?.item?.name)
        val audio = "audio|disk:ver:6"
        writeV3(audio, audio = true)
        val original = file.readBytes()
        assertNull(cache.read(audio))
        assertArrayEquals(original, file.readBytes())
    }

    @Test @Config(sdk = [28]) fun legacyScanDoesNotRequestModernMetadata() = runBlocking {
        val provider = Provider()
        val rows = scan(provider)
        assertEquals(0, provider.richQueries)
        assertEquals(3, rows.first().trackNumber)
        assertEquals(2024, rows.first().year)
        assertEquals(1_720_000_010L, rows.first().addedAtSeconds)
        assertEquals(2, rows.size)
    }
}
