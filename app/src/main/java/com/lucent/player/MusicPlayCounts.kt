package com.lucent.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.Player

/** Kept separately so clearing play counts never clears recent songs or favorites. */
internal class MusicPlayCounts(context: Context) {
    private val storage = context.getSharedPreferences("music-play-counts", Context.MODE_PRIVATE)
    var values by mutableStateOf(storage.all.mapNotNull { (url, count) ->
        if (count is Int && count > 0 && isMediaItem(Uri.parse(url), "audio")) url to count else null
    }.toMap())
        private set

    fun increment(url: String) {
        if (!isMediaItem(Uri.parse(url), "audio")) return
        val current = values[url] ?: 0
        if (current == Int.MAX_VALUE) return
        val next = current + 1
        storage.edit().putInt(url, next).apply()
        values = values + (url to next)
    }

    fun clear() {
        storage.edit().clear().apply()
        values = emptyMap()
    }
}

/** Resolve against the current visible catalog before taking the first N entries. */
internal fun rankedSongUrls(counts: Map<String, Int>, recent: List<String>): List<String> {
    val recency = recent.withIndex().associate { it.value to it.index }
    return counts.keys.sortedWith(compareByDescending<String> { counts.getValue(it) }
        .thenBy { recency[it] ?: Int.MAX_VALUE }.thenBy { it })
}

internal fun listenThresholdMs(durationMs: Long): Long =
    if (durationMs in 1L..60_000L) (durationMs + 1L) / 2 else 30_000L

/**
 * Count actual playing time on the service clock, independent of player position.
 * One delayed callback per active listen, no polling, no credit for seeking or buffering.
 */
internal class MusicPlayCounter(
    private val player: Player,
    private val prefs: AlbumPreferences,
) : Player.Listener {
    private val handler = Handler(player.applicationLooper)
    private val deadline = Runnable { sync() }
    private var currentUrl: String? = null
    private var epoch: Long? = null
    private var since: Long? = null
    private var heardMs = 0L
    private var thresholdMs = 30_000L

    init { player.addListener(this) }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // Rebuilding the queue is an independent play even when its first URI
        // matches the old one. A repeat or a seek inside this song is not.
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED ||
            mediaItem?.localConfiguration?.uri?.toString() != currentUrl) finish()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_TIMELINE_CHANGED)) sync()
    }

    private fun sync() {
        val uri = player.currentMediaItem?.localConfiguration?.uri
        if (player.playbackState == Player.STATE_ENDED || uri == null || !isMediaItem(uri, "audio")) return finish()
        val url = uri.toString()
        if (player.playbackState == Player.STATE_IDLE) {
            // A failed item can be prepared again in place. Freeze its clock and keep any prior credit.
            if (url == currentUrl && player.playerError != null) return account(SystemClock.elapsedRealtime())
            return finish()
        }
        if (url != currentUrl) {
            finish()
            if (!player.isPlaying) return
            currentUrl = url
            epoch = prefs.playCountEpoch.takeIf { prefs.pureMusic }
            thresholdMs = listenThresholdMs(player.duration)
        } else if (player.duration > 0) thresholdMs = listenThresholdMs(player.duration)
        val now = SystemClock.elapsedRealtime()
        account(now)
        if (player.isPlaying && epoch != null) {
            since = now
            handler.postDelayed(deadline, thresholdMs - heardMs)
        }
    }

    private fun account(now: Long) {
        handler.removeCallbacks(deadline)
        val start = since
        since = null
        if (epoch == null || epoch != prefs.playCountEpoch || !prefs.pureMusic) {
            epoch = null
            return
        }
        if (start != null) heardMs += (now - start).coerceAtLeast(0L)
        if (heardMs >= thresholdMs) {
            epoch = null
            currentUrl?.let(prefs::recordListen)
        }
    }

    private fun finish() {
        account(SystemClock.elapsedRealtime())
        currentUrl = null
        epoch = null
        heardMs = 0L
    }

    fun detach() {
        player.removeListener(this)
        finish()
    }
}
