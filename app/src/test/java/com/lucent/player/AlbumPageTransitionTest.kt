package com.lucent.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.runtime.MonotonicFrameClock
import dev.chengeeker.lucent.review.GalleryOpeningMotion
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumPageTransitionTest {
    private val card = Rect(Offset(24f, 80f), Size(120f, 150f))
    private val page = Size(400f, 800f)

    @Test fun albumPageStartsAtTheTappedCardAndExpandsAsAWhole() {
        assertEquals(card, albumPageFlightRect(card, page, 0f))
        assertEquals(Rect(Offset.Zero, page), albumPageFlightRect(card, page, 1f))
        assertEquals(Rect(Offset(12f, 40f), Offset(272f, 515f)), albumPageFlightRect(card, page, .5f))
    }

    @Test fun fastBackAndReopenContinueFromTheCurrentFrame() = runBlocking {
        withTimeout(5_000) {
            val frames = Channel<Long>()
            val clock = object : MonotonicFrameClock {
                override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = onFrame(frames.receive())
            }
            suspend fun frame(milliseconds: Long) {
                frames.send(milliseconds * 1_000_000)
                yield()
            }
            val motion = GalleryOpeningMotion(this + clock, 0f)
            var closed = false
            motion.open()
            frame(0)
            frame(132)
            val expanding = motion.position
            assertEquals(.4f, expanding, .0001f)

            motion.returnToSource { closed = true }
            assertEquals(expanding, motion.position, 0f)
            frame(172)
            val shrinking = motion.position
            assertEquals(.2f, shrinking, .0001f)

            motion.open()
            assertEquals(shrinking, motion.position, 0f)
            frame(502)
            assertEquals(1f, motion.position, 0f)
            assertFalse(closed)
        }
    }

    @Test fun albumSortCacheOnlyMatchesTheSameMediaSnapshotAndSort() {
        val media = emptyList<LocalMedia>()
        val cache = AlbumPageSortCache(media, LibrarySort(), media)
        assertTrue(cache.matches(media, LibrarySort()))
        assertFalse(cache.matches(ArrayList(media), LibrarySort()))
        assertFalse(cache.matches(media, LibrarySort(AlbumSort.NAME, true)))
    }
}
