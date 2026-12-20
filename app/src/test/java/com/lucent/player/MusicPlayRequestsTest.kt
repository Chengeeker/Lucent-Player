package com.lucent.player

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicPlayRequestsTest {
    @Test fun backgroundPauseRetiresAllCommandsWaitingForTheSameConnection() = runBlocking {
        val requests = MusicPlayRequests()
        val connection = CompletableDeferred<Unit>()
        var plays = 0
        val stale = List(3) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                requests.awaitReady { connection.await() }
                plays++
            }
        }
        requests.invalidate()
        connection.complete(Unit)
        stale.joinAll()
        assertTrue(stale.all { it.isCancelled })
        assertEquals(0, plays)
    }

    @Test fun returningBeforeConnectionCompletesOnlyRunsTheNewTap() = runBlocking {
        val requests = MusicPlayRequests()
        val connection = CompletableDeferred<String>()
        val commands = mutableListOf<String>()
        fun tap(song: String) = launch(start = CoroutineStart.UNDISPATCHED) {
            val player = requests.awaitReady { connection.await() }
            commands.add("$player/$song")
        }
        val previous = tap("previous")
        requests.invalidate()
        val current = tap("current")
        assertFalse(connection.isCancelled)
        connection.complete("session")
        joinAll(previous, current)
        assertTrue(previous.isCancelled)
        assertFalse(current.isCancelled)
        assertEquals(listOf("session/current"), commands)
    }

    @Test fun allowedBackgroundPlaybackAndLaterConnectedTapsAreUnaffected() = runBlocking {
        val requests = MusicPlayRequests()
        val connection = CompletableDeferred<Unit>()
        var plays = 0
        val pending = launch(start = CoroutineStart.UNDISPATCHED) {
            requests.awaitReady { connection.await() }
            plays++
        }
        // Background playback enabled: onStop does not request a pause.
        connection.complete(Unit)
        pending.join()
        assertEquals(1, plays)
        requests.invalidate()
        requests.awaitReady { connection.await() }
        plays++
        assertEquals(2, plays)
    }
}
