package com.lucent.player

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class MusicRowTest {
    private fun song(n: Int) = MusicTrack("content://media/external/audio/media/$n", "v1", "Song.mp3")

    @Test fun locateUsesVisibleSortAndHeadingNotQueuePositionOrTitle() {
        val rows = listOf(3, 2, 1).mapIndexed { index, id ->
            val track = song(id)
            index to LocalMedia(track.url, track.filename, false, track.version)
        }
        assertEquals(3, musicGridIndex(rows, song(1)))
        assertEquals(1, musicGridIndex(rows, song(3)))
        assertNull(musicGridIndex(rows, song(2).copy(version = "v2")))
        assertNull(musicGridIndex(rows, song(4)))
        assertNull(musicGridIndex(rows, null))
        assertTrue(animateMusicLocate(true, 12, 8, 5))
        assertFalse(animateMusicLocate(false, 12, 8, 5))
        assertFalse(animateMusicLocate(true, 95, 0, 5))
    }

    @Test fun artistCoverKeepsReleaseOrderWhenOnlyTheSecondAlbumWasCached() = runBlocking {
        val candidates = artistArtworkCandidates(listOf(song(1), song(2), song(3)))
        val reads = mutableListOf<MusicTrack>()
        val cache = MusicTagCache {
            reads += it
            EmbeddedMusicTags(cover = byteArrayOf(it.url.last().digitToInt().toByte()))
        }
        cache.load(song(2))
        assertNull(artistCover(candidates, cacheOnly = true, read = cache::peek))
        val grid = artistCover(candidates, cacheOnly = false) { cache.load(it) }
        assertArrayEquals(byteArrayOf(1), grid?.artwork)
        cache.load(song(3))
        assertEquals(grid, artistCover(candidates, cacheOnly = true, read = cache::peek))
        assertEquals(listOf(song(2), song(1), song(3)), reads)
    }

    @Test fun artistCoverSkipsConfirmedMissingArtworkAndStopsAtTheFirstUsableRelease() = runBlocking {
        val candidates = artistArtworkCandidates(listOf(song(1), song(2), song(3)))
        val cache = MusicTagCache {
            if (it == song(1)) EmbeddedMusicTags() else EmbeddedMusicTags(cover = byteArrayOf(2))
        }
        cache.load(song(2))
        val grid = artistCover(candidates, cacheOnly = false) { cache.load(it) }
        assertArrayEquals(byteArrayOf(2), grid?.artwork)
        assertEquals(grid, artistCover(candidates, cacheOnly = true, read = cache::peek))
        assertNull(cache.peek(song(3)))
        assertEquals(grid, artistCover(candidates, cacheOnly = false) {
            if (it == song(1)) null else cache.peek(it)
        })
        assertSame(candidates.first(), artistCover(candidates, cacheOnly = false) { null })
    }

    @Test fun existingArtistArtworkNeverRequiresATagRead() {
        val first = song(1).copy(artwork = byteArrayOf(1))
        val candidates = artistArtworkCandidates(listOf(first, song(2)))
        for (cacheOnly in listOf(true, false)) {
            assertSame(first, artistCover(candidates, cacheOnly) { error("Already has artwork") })
        }
    }

    @Test fun coldQueueRowsHaveTheirOwnCoversAndBoundedStorage() = runBlocking {
        var reads = 0
        val cache = MusicTagCache {
            reads++
            EmbeddedMusicTags(cover = byteArrayOf(it.url.substringAfterLast('/').toByte()))
        }
        for (id in 1..96) {
            val track = song(id)
            val row = musicListTrack(track, cache.load(track))
            assertArrayEquals(byteArrayOf(id.toByte()), row.artwork)
            assertNull(track.artwork)
        }
        assertNull(cache.peek(song(32)))
        assertNotNull(cache.peek(song(33)))
        cache.load(song(96))
        assertEquals(96, reads)
        cache.load(song(96).copy(version = "v2"))
        cache.load(song(1))
        assertEquals(98, reads)
    }

    @Test fun cancellationHandsOffToOneRemainingVisibleRow() = runBlocking {
        var calls = 0
        val cover = byteArrayOf(1, 2)
        val cache = MusicTagCache {
            if (++calls == 1) awaitCancellation()
            yield()
            EmbeddedMusicTags(cover = cover)
        }
        val original = launch(start = CoroutineStart.UNDISPATCHED) { cache.load(song(7)) }
        val waiters = List(3) {
            async(start = CoroutineStart.UNDISPATCHED) { cache.load(song(7)) }
        }
        original.cancelAndJoin()
        withTimeout(2000) { waiters.awaitAll() }.forEach { assertSame(cover, it.cover) }
        assertEquals(2, calls)
    }

    @Test fun optionalFailuresDoNotLoopAndLaterVisitsCanRetry() = runBlocking {
        var calls = 0
        val cache = MusicTagCache {
            if (++calls == 1) throw java.io.IOException()
            EmbeddedMusicTags()
        }
        assertTrue(runCatching { cache.load(song(3)) }.exceptionOrNull() is java.io.IOException)
        assertNull(cache.peek(song(3)))
        assertEquals(EmbeddedMusicTags(), cache.load(song(3)))
        assertEquals(EmbeddedMusicTags(), cache.load(song(3)))
        assertEquals(2, calls)
    }
}
