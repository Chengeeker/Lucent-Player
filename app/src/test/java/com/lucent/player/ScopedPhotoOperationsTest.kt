package com.lucent.player

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class ScopedPhotoOperationsTest {
    @get:Rule val files = TemporaryFolder()
    private val source = Uri.parse("content://media/external_primary/images/media/3")
    private var data = byteArrayOf(1, 3, 5, 7)
    private val item = LocalMedia(source.toString(), "photo.jpg", false, "1|1000|4", "image/jpeg")

    @Test fun renameAndSameVolumeMoveUpdateTheOriginalRow() = runBlocking {
        val provider = installProvider()
        val context = RuntimeEnvironment.getApplication()
        assertTrue(editPhotoFile(context, item, "renamed.jpg", null, move = false))
        assertTrue(editPhotoFile(context, item, null, PhotoAlbumTarget("external_primary:DCIM/Trip/"), move = true))
        assertEquals(listOf("rename:renamed.jpg", "move:DCIM/Trip/"), provider.events)
    }

    @Test fun copyPublishesOnlyAfterEveryByteIsWritten() = runBlocking {
        val provider = installProvider()
        val target = PhotoAlbumTarget("external_primary:Pictures/Trip/")
        assertTrue(editPhotoFile(RuntimeEnvironment.getApplication(), item, null, target, move = false))
        assertEquals(listOf("insert:1", "publish:0"), provider.events)
        assertArrayEquals(data, provider.destinationBytes())
    }

    @Test fun crossVolumeMoveKeepsTheSourceIfItChangedDuringCopy() = runBlocking {
        val provider = installProvider(changeSourceOnPublish = true)
        val target = PhotoAlbumTarget("abcd-1234:Pictures/Trip/")
        assertFalse(editPhotoFile(RuntimeEnvironment.getApplication(), item, null, target, move = true))
        assertEquals(listOf("insert:1", "publish:0"), provider.events)
        assertArrayEquals(data, provider.destinationBytes())
    }

    @Test fun crossVolumeMoveRemovesOnlyTheUnchangedSource() = runBlocking {
        val provider = installProvider()
        val target = PhotoAlbumTarget("abcd-1234:Pictures/Trip/")
        assertTrue(editPhotoFile(RuntimeEnvironment.getApplication(), item, null, target, move = true))
        assertEquals(listOf("insert:1", "publish:0", "delete:3"), provider.events)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun photoDetailsReadCameraAndExposureFromTheFile() {
        val jpeg = files.newFile("camera.jpg")
        val captured = Bitmap.createBitmap(400, 250, Bitmap.Config.ARGB_8888)
        jpeg.outputStream().use { assertTrue(captured.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
        ExifInterface(jpeg).apply {
            setAttribute(ExifInterface.TAG_MAKE, "Lucent")
            setAttribute(ExifInterface.TAG_MODEL, "Lucent Camera")
            setAttribute(ExifInterface.TAG_LENS_MODEL, "Wide")
            setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, "2000")
            setAttribute(ExifInterface.TAG_SHUTTER_SPEED_VALUE, "6644/1000")
            setAttribute(ExifInterface.TAG_APERTURE_VALUE, "2/1")
            setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "35/1")
            saveAttributes()
        }
        data = jpeg.readBytes()
        installProvider()
        val details = readMediaDetails(RuntimeEnvironment.getApplication(), item)
        assertEquals(400, details.width)
        assertEquals(250, details.height)
        assertEquals("Camera", details.album)
        assertEquals("Lucent Camera", details.camera)
        assertEquals("Wide", details.lens)
        assertEquals("2000", details.exposure.toMap()["ISO"])
        assertEquals("1/100 s", details.exposure.toMap()["快门"])
        assertEquals("ƒ/2", details.exposure.toMap()["光圈"])
        assertEquals("35 mm", details.exposure.toMap()["焦距"])
    }

    @Test fun xmpReadsCameraAndLensAttributesButIgnoresLocation() {
        val packet = """
            <rdf:Description xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"
              xmlns:tiff="http://ns.adobe.com/tiff/1.0/" xmlns:aux="http://ns.adobe.com/exif/1.0/aux/"
              tiff:Model="Compact Camera" tiff:GPSLatitude="25">
              <aux:Lens>Wide Lens</aux:Lens>
            </rdf:Description>
        """.trimIndent().toByteArray()
        assertEquals(mapOf("Model" to "Compact Camera", "Lens" to "Wide Lens"), captureXmp(packet))
    }

    private fun installProvider(changeSourceOnPublish: Boolean = false) = TestPhotoProvider(changeSourceOnPublish).also {
        it.attachInfo(RuntimeEnvironment.getApplication(), ProviderInfo().apply {
            authority = MediaStore.AUTHORITY
            exported = true
        })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, it)
    }

    private inner class TestPhotoProvider(private val changeSourceOnPublish: Boolean) : ContentProvider() {
        val events = mutableListOf<String>()
        private val input = files.newFile().apply { writeBytes(data) }
        private val output = files.newFile()
        private var generation = 1L
        fun destinationBytes() = output.readBytes()

        override fun onCreate() = true
        override fun getType(uri: Uri) = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            events.add("insert:" + values?.getAsInteger(MediaColumns.IS_PENDING))
            return Uri.withAppendedPath(uri, "4")
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
            if (uri.lastPathSegment == "4") {
                assertArrayEquals(data, destinationBytes())
                events.add("publish:" + values?.getAsInteger(MediaColumns.IS_PENDING))
                if (changeSourceOnPublish) generation++
            } else {
                assertEquals(source, uri)
                values?.getAsString(MediaColumns.DISPLAY_NAME)?.let { events.add("rename:$it") }
                values?.getAsString(MediaColumns.RELATIVE_PATH)?.let { events.add("move:$it") }
            }
            return 1
        }

        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int {
            events.add("delete:" + uri.lastPathSegment)
            return 1
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            if (uri.lastPathSegment == "3") ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY)
            else ParcelFileDescriptor.open(output, ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE)

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
            args: Array<out String>?, sortOrder: String?): MatrixCursor {
            val columns = requireNotNull(projection)
            return MatrixCursor(columns).apply {
                addRow(columns.map { column ->
                    when (column) {
                        MediaColumns.SIZE -> data.size
                        MediaColumns.DATE_MODIFIED -> 1L
                        MediaColumns.GENERATION_MODIFIED -> generation
                        MediaColumns.RELATIVE_PATH -> "DCIM/Camera/"
                        MediaColumns.BUCKET_DISPLAY_NAME -> "Camera"
                        MediaColumns.WIDTH -> 400
                        MediaColumns.HEIGHT -> 250
                        else -> error(column)
                    }
                })
            }
        }
    }
}
