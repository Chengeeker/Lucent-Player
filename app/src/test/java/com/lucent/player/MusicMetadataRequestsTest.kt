package com.lucent.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicMetadataRequestsTest {
    @Test(timeout = 5_000L) fun cancelledReaderCannotHideLoadingForAnotherSongOrSameSongReload() = runBlocking {
        for (replacement in listOf("a", "b")) {
            val requests = MusicMetadataRequests(this)
            val started = CompletableDeferred<Job>()
            requests.load("a") {
                started.complete(coroutineContext.job)
                awaitCancellation()
            }
            val previous = started.await()
            val finish = CompletableDeferred<Unit>()
            var reads = 0
            requests.load(replacement, force = replacement == "a") { reads++; finish.await() }
            requests.load(replacement) { reads++ } // Matching Media3 transition event.
            previous.join()
            yield()
            assertTrue(previous.isCancelled)
            assertEquals(1, reads)
            assertTrue(requests.loading.value)
            finish.complete(Unit)
            yield()
            assertFalse(requests.loading.value)
            requests.load(replacement) { reads++ }
            yield()
            assertEquals(1, reads)
        }
    }

    @Test(timeout = 5_000L) fun clearingTheQueueRetiresTheReaderAndAllowsTheSameSongLater() = runBlocking {
        val requests = MusicMetadataRequests(this)
        val started = CompletableDeferred<Job>()
        requests.load("a") {
            started.complete(coroutineContext.job)
            awaitCancellation()
        }
        val previous = started.await()
        requests.clear()
        assertFalse(requests.loading.value)
        var reloaded = false
        requests.load("a") { reloaded = true }
        previous.join()
        yield()
        assertTrue(previous.isCancelled)
        assertTrue(reloaded)
        assertFalse(requests.loading.value)
    }

    @Test fun reconnectCanOnlyResumePreviouslyVisibleAudioWithCurrentPermission() = runBlocking {
        val requests = MusicMetadataRequests(this)
        val track = MusicTrack("content://media/external/audio/media/1", "v1", "a.mp3")
        val known = listOf(track)
        val enabled = setOf(MediaKind.AUDIO)
        val granted = MediaAccess(audio = true)
        requests.restored(known, listOf(track.copy(title = "new title")))
        assertTrue(requests.mayRead(granted, enabled))
        assertFalse(requests.mayRead(MediaAccess(selectedVisual = true), enabled))
        assertFalse(requests.mayRead(granted, setOf(MediaKind.IMAGE)))
        val changed = listOf(track.copy(version = "v2"))
        requests.restored(known, changed)
        requests.clear()
        requests.restored(changed, changed)
        assertFalse(requests.mayRead(granted, enabled))
        requests.verifiedQueue()
        assertTrue(requests.mayRead(granted, enabled))
        requests.restored(known, known + track.copy(url = "content://media/external/audio/media/2"))
        assertFalse(requests.mayRead(granted, enabled))
    }
}
