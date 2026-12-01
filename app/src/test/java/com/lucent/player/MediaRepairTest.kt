package com.lucent.player

import java.io.IOException
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import android.net.Uri
import android.os.Looper
import android.view.LayoutInflater
import android.view.TextureView
import android.view.SurfaceView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.MetadataRetriever
import androidx.media3.extractor.metadata.mp4.MotionPhotoMetadata
import coil.Coil
import dev.chengeeker.lucent.review.GalleryMedia
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
@LooperMode(LooperMode.Mode.PAUSED)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MediaRepairTest {
    @Test fun playerUsesTextureViewSoGalleryChromeCanDrawAboveVideo() {
        val context = RuntimeEnvironment.getApplication() as AlbumApplication
        val player = LayoutInflater.from(context).inflate(dev.chengeeker.lucent.R.layout.lucent_video_texture, null, false)
        assertTrue(player.javaClass.getMethod("getVideoSurfaceView").invoke(player) is TextureView)
    }
    @Test fun hdrPlayerUsesSurfaceViewWhileOrdinaryPlaybackKeepsTextureView() {
        val context = RuntimeEnvironment.getApplication() as AlbumApplication
        val view = LayoutInflater.from(context).inflate(dev.chengeeker.lucent.R.layout.lucent_video_hdr_surface, null, false)
        assertTrue(view.javaClass.getMethod("getVideoSurfaceView").invoke(view) is SurfaceView)
    }

    private fun motionFixture(): ByteArray {
        val jpeg = requireNotNull(javaClass.getResourceAsStream("/landscape.jpg")).use { it.readBytes() }
        val video = requireNotNull(javaClass.getResourceAsStream("/motion-fixture.mp4")).use { it.readBytes() }
        val xml = """<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><rdf:Description xmlns:GCamera="http://ns.google.com/photos/1.0/camera/" GCamera:MicroVideo="1" GCamera:MicroVideoOffset="${video.size}"/></rdf:RDF></x:xmpmeta>"""
        val xmp = ("http://ns.adobe.com/xap/1.0/\u0000" + xml).toByteArray()
        val segmentLength = xmp.size + 2
        return ByteArrayOutputStream().use { out ->
            out.write(jpeg, 0, 2); out.write(byteArrayOf(0xff.toByte(), 0xe1.toByte(), (segmentLength shr 8).toByte(), segmentLength.toByte()))
            out.write(xmp); out.write(jpeg, 2, jpeg.size - 2); out.write(video)
            out.toByteArray()
        }
    }
    @Test fun media3FindsMotionMetadataInSyntheticPhotoWithRealVideo() {
        val file = Files.createTempFile("live-photo", ".data").toFile()
        file.writeBytes(motionFixture())
        val retriever = MetadataRetriever.Builder(RuntimeEnvironment.getApplication(), MediaItem.fromUri(Uri.fromFile(file))).build()
        val future = retriever.retrieveTrackGroups()
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
            while (!future.isDone && System.nanoTime() < deadline) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
            val groups = future.get(1, TimeUnit.SECONDS)
            val found = (0 until groups.length).flatMap { index ->
                val metadata = groups[index].getFormat(0).metadata
                if (metadata == null) emptyList() else (0 until metadata.length()).mapNotNull { metadata[it] as? MotionPhotoMetadata }
            }
            assertTrue("Expected real embedded video metadata", found.any { hasMotionVideo(file, it.videoStartPosition, it.videoSize) })
        } finally { future.cancel(true); retriever.close(); file.delete() }
    }
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    @Test fun motionMetadataMustPointToAnExistingVideoContainer() {
        val file = Files.createTempFile("motion", ".jpg").toFile()
        try {
            file.writeBytes(byteArrayOf(1, 2, 3, 4, 0, 0, 0, 16, 0x66, 0x74, 0x79, 0x70, 0, 0, 0, 0, 0, 0, 0, 0))
            assertTrue(hasMotionVideo(file, 4, 16))
            assertFalse(hasMotionVideo(file, 0, 16))
            assertFalse(hasMotionVideo(file, 4, 17))
            assertFalse(hasMotionVideo(file, Long.MAX_VALUE, 20))
            file.setWritable(true); file.writeBytes(byteArrayOf(1, 2, 3, 4))
            assertFalse(hasMotionVideo(file, 4, 16))
        } finally { file.delete() }
    }

}
