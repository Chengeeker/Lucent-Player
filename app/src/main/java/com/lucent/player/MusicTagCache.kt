package com.lucent.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** List rows, both queues and the player share a bounded cache, never a playlist of bitmaps. */
internal class MusicTagCache(private val read: suspend (MusicTrack) -> EmbeddedMusicTags) {
    private val slots = Semaphore(2)
    private val entries = object : LinkedHashMap<String, EmbeddedMusicTags>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, EmbeddedMusicTags>?) =
            size > 64
    }
    private val pending = mutableMapOf<String, CompletableDeferred<EmbeddedMusicTags?>>()

    fun peek(track: MusicTrack) = synchronized(entries) { entries[track.scopeId] }

    suspend fun load(track: MusicTrack): EmbeddedMusicTags {
        val key = track.scopeId
        while (true) {
            currentCoroutineContext().ensureActive()
            val (probe, owner) = synchronized(entries) {
                entries[key]?.let { return it }
                pending[key]?.let { it to false } ?: run {
                    val created = CompletableDeferred<EmbeddedMusicTags?>()
                    pending[key] = created
                    created to true
                }
            }
            if (!owner) {
                probe.await()?.let { return it }
                // The original row left composition. A remaining caller takes over.
                continue
            }
            try {
                val tags = slots.withPermit { read(track) }
                synchronized(entries) { entries[key] = tags }
                probe.complete(tags)
                return tags
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                probe.completeExceptionally(error)
                throw error
            } finally {
                synchronized(entries) { pending.remove(key) }
                probe.complete(null) // Only cancellation leaves the result unresolved.
            }
        }
    }
}
