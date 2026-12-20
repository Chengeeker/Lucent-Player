package com.lucent.player

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

internal data class LoopMarks(val trackId: String, val aMs: Long, val bMs: Long? = null)

internal fun speedStep(value: Int): Int = if (value == 1) 1 else 5

/** Media-time callbacks follow speed, buffering and pauses without a foreground polling job. */
@UnstableApi
private fun watchLoopEnd(engine: ExoPlayer, endMs: Long, reached: () -> Unit): () -> Unit {
    val message = engine.createMessage { _, _ -> reached() }
        .setLooper(engine.applicationLooper)
        .setPosition(endMs)
        .setDeleteAfterDelivery(false)
        .send()
    return { message.cancel() }
}

@UnstableApi
internal class LocalPlaybackTools(
    context: Context,
    private val watchEnd: (ExoPlayer, Long, () -> Unit) -> () -> Unit = ::watchLoopEnd,
) : Player.Listener {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private var player: ExoPlayer? = null
    private var timer: () -> SleepTimerState? = { null }
    private var cancelEnd: (() -> Unit)? = null

    var marks by mutableStateOf<LoopMarks?>(null)
        private set
    var volumePercent by mutableIntStateOf(prefs.getInt("localMusicVolume", 100).coerceIn(0, 100))
        private set
    var step by mutableIntStateOf(speedStep(prefs.getInt("localMusicSpeedStep", 5)))
        private set

    fun attach(engine: ExoPlayer, sleepTimer: () -> SleepTimerState?) {
        player?.let { detach(it) }
        player = engine
        timer = sleepTimer
        engine.addListener(this)
        previewVolume(volumePercent)
    }

    fun detach(engine: Player) {
        if (player !== engine) return
        clearLoop()
        engine.removeListener(this)
        player = null
        timer = { null }
    }

    fun chooseStep(hundredths: Int) {
        step = speedStep(hundredths)
        prefs.edit().putInt("localMusicSpeedStep", step).apply()
    }

    fun previewVolume(percent: Int) {
        player?.volume = percent.coerceIn(0, 100) / 100f
    }

    fun saveVolume(percent: Int) {
        volumePercent = percent.coerceIn(0, 100)
        previewVolume(volumePercent)
        prefs.edit().putInt("localMusicVolume", volumePercent).apply()
    }

    fun clearLoop() {
        marks = null
        cancelEnd?.invoke()
        cancelEnd = null
    }

    private fun timerExpired(): Boolean {
        val state = timer() ?: return false
        return state.waitingForEnd || SystemClock.elapsedRealtime() >= state.deadlineMs
    }

    /** Null denotes success. Capture positions from the engine, not from the UI's last tick. */
    fun mark(trackId: String, start: Boolean): String? {
        val engine = player ?: return "播放服务已断开，请重新播放"
        if (engine.currentMediaItem?.mediaId != trackId) return "歌曲已切换，请重新标记"
        if (timerExpired()) return "睡眠定时已到，暂时无法设置循环"
        if (!engine.isCurrentMediaItemSeekable || engine.playbackState == Player.STATE_IDLE)
            return "当前歌曲暂时无法定位"
        val position = engine.currentPosition.coerceAtLeast(0L)
        val duration = engine.duration
        if (start) {
            if (duration > 0 && duration - position < 1000L) return "请在曲末至少一秒前设置起点"
            clearLoop()
            marks = LoopMarks(trackId, position)
            return null
        }
        val pending = marks?.takeIf { it.trackId == trackId } ?: return "请先标记起点 A"
        if (position - pending.aMs < 1000L) return "终点 B 需比起点 A 晚至少一秒"
        val loop = pending.copy(bMs = position)
        clearLoop()
        marks = loop
        return try {
            engine.seekTo(loop.aMs)
            cancelEnd = watchEnd(engine, position) { returnToStart(engine, loop) }
            null
        } catch (_: RuntimeException) {
            clearLoop()
            "当前歌曲暂时无法循环"
        }
    }

    private fun returnToStart(engine: ExoPlayer, loop: LoopMarks) {
        // A queued callback can arrive after a manual seek, song change or service replacement.
        if (player !== engine || marks !== loop) return
        if (timerExpired() || engine.currentMediaItem?.mediaId != loop.trackId ||
            !engine.isCurrentMediaItemSeekable) return clearLoop()
        // Seeking does not request playback. A pause or focus loss must stay in effect.
        engine.seekTo(loop.aMs)
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
    ) {
        if (reason != Player.DISCONTINUITY_REASON_SEEK) return
        val loop = marks ?: return
        val end = loop.bMs ?: return
        if (newPosition.positionMs !in loop.aMs until end) clearLoop()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = clearLoop()

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) clearLoop()
    }
}
