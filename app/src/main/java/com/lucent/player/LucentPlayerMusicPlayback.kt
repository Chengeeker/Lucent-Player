package com.lucent.player

import android.content.ComponentName
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import android.net.Uri
import android.os.Bundle
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

internal fun PlaybackParameters.musicSpeed(value: Float) =
    PlaybackParameters(if (value.isFinite()) value.coerceIn(.5f, 2f) else 1f, pitch)

internal fun PlaybackParameters.musicPitch(semitones: Int) =
    PlaybackParameters(speed, 2.0.pow(semitones.coerceIn(-12, 12) / 12.0).toFloat())

internal fun musicPitchSemitones(pitch: Float): Int =
    if (pitch.isFinite() && pitch > 0f) (12f * log2(pitch)).roundToInt().coerceIn(-12, 12) else 0

// A failed player may still have playWhenReady set. Its next tap should prepare and retry.
internal fun Player.shouldPauseOnToggle(): Boolean =
    playWhenReady && (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)

/** Activity lifecycle and in-app controls run on main. A background pause retires
 * pending play requests without cancelling the connection shared with later taps. */
internal class MusicPlayRequests {
    private var generation = 0L

    fun invalidate() { generation++ }

    suspend fun <T> awaitReady(connect: suspend () -> T): T {
        val requested = generation
        val player = connect()
        if (requested != generation) throw CancellationException("Playback paused while connecting")
        return player
    }
}

/** Main-thread ownership matters even for a forced reload of the same song. The cancelled
 * reader may still be unwinding on IO when its replacement starts. */
internal class MusicMetadataRequests(private val scope: CoroutineScope) {
    val loading = MutableStateFlow(false)
    private var key: String? = null
    private var active: Job? = null
    private var needsLibraryCheck = false

    // Reconnection can precede unlock. Keep unfamiliar queues behind the filtered library
    // check, including any subsequent Media3 transition events or another reconnection.
    fun restored(previous: List<MusicTrack>, recovered: List<MusicTrack>) {
        if (needsLibraryCheck || previous === recovered || recovered.isEmpty()) return
        val known = previous.mapTo(hashSetOf()) { it.scopeId }
        needsLibraryCheck = recovered.any { it.scopeId !in known }
    }

    fun verifiedQueue() { needsLibraryCheck = false }

    fun mayRead(access: MediaAccess, enabled: Set<MediaKind>) =
        !needsLibraryCheck && access.audio && MediaKind.AUDIO in enabled

    fun clear() {
        key = null
        active?.cancel()
        active = null
        loading.value = false
    }

    fun load(id: String, force: Boolean = false, read: suspend CoroutineScope.() -> Unit) {
        if (!force && id == key) return
        key = id
        val previous = active
        val next = scope.launch(start = CoroutineStart.LAZY, block = read)
        active = next
        loading.value = true
        next.invokeOnCompletion {
            if (active === next) {
                active = null
                loading.value = false
            }
        }
        previous?.cancel()
        next.start()
    }
}

data class MusicPlaybackState(
    val songs: List<MusicTrack> = emptyList(), val index: Int = -1,
    val playing: Boolean = false, val loading: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF, val shuffle: Boolean = false,
    val speed: Float = 1f, val error: String? = null,
    val queueEditable: Boolean = false,
) { val current: MusicTrack? get() = songs.getOrNull(index) }

/** A missing URL invalidates the queue. Only sidecars may change while Media3 owns the source. */
internal fun MusicPlaybackState.withLibraryLyrics(visible: Map<String, LocalMedia>): MusicPlaybackState? {
    var revised: MutableList<MusicTrack>? = null
    for ((position, track) in songs.withIndex()) {
        val item = visible[track.url] ?: return null
        if (item.lyricsUrl == track.lyricsUrl && item.lyricFiles == track.lyricFiles) continue
        if (revised == null) revised = songs.toMutableList()
        revised[position] = track.copy(lyricsUrl = item.lyricsUrl, lyricFiles = item.lyricFiles)
    }
    return if (revised == null) this else copy(songs = revised)
}

internal fun initialMusicQueue(
    tracks: List<MusicTrack>, start: Int, shuffleAll: Boolean, random: Random = Random.Default,
): MusicPlaybackState = MusicPlaybackState(
    songs = if (shuffleAll) tracks.shuffled(random) else tracks,
    index = if (shuffleAll) 0 else start,
    loading = true,
)

/** Keep a preordered queue intact for one pass and restore the user's previous modes. */
internal class AlbumPlayOrder : Player.Listener {
    private var held: Player? = null
    private var restoreShuffle = false
    private var restoreRepeatOne = false

    fun forQueue(player: Player, albumOrder: Boolean, shuffleAll: Boolean = false) {
        val ordered = albumOrder || shuffleAll
        if (held === player && ordered && !player.shuffleModeEnabled) {
            val repeatMatches = if (shuffleAll) player.repeatMode != Player.REPEAT_MODE_ONE else !restoreRepeatOne
            if (repeatMatches) return
        }
        finish(restore = held === player)
        if (!ordered) return
        restoreShuffle = player.shuffleModeEnabled
        restoreRepeatOne = shuffleAll && player.repeatMode == Player.REPEAT_MODE_ONE
        if (!restoreShuffle && !restoreRepeatOne) return
        if (restoreShuffle) player.shuffleModeEnabled = false
        if (restoreRepeatOne) player.repeatMode = Player.REPEAT_MODE_OFF
        held = player
        player.addListener(this)
    }

    fun finish(restore: Boolean = true) {
        val player = held ?: return
        held = null
        player.removeListener(this)
        if (restore && restoreShuffle && !player.shuffleModeEnabled) player.shuffleModeEnabled = true
        if (restore && restoreRepeatOne && player.repeatMode == Player.REPEAT_MODE_OFF)
            player.repeatMode = Player.REPEAT_MODE_ONE
        restoreShuffle = false
        restoreRepeatOne = false
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        // A manual change supersedes this temporary override, including a second tap to turn it off.
        if (shuffleModeEnabled) restoreShuffle = false
        if (!restoreShuffle && !restoreRepeatOne) finish(restore = false)
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
        if (repeatMode != Player.REPEAT_MODE_OFF) restoreRepeatOne = false
        if (!restoreShuffle && !restoreRepeatOne) finish(restore = false)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED ||
            (playbackState == Player.STATE_IDLE && held?.playerError == null)) finish()
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
    ) {
        // Repeat-all wraps directly to the first track without entering STATE_ENDED.
        val player = held ?: return
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION &&
            oldPosition.mediaItemIndex == player.mediaItemCount - 1 && newPosition.mediaItemIndex == 0 &&
            player.repeatMode != Player.REPEAT_MODE_ONE) finish()
    }
}

/** GreenMusic MediaController controls for selected local audio. */
@UnstableApi
class LucentPlayerMusicPlayback(private val app: AlbumApplication) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(MusicPlaybackState())
    val state = mutable.asStateFlow()
    internal val timer = MusicSleepTimer()
    val sleepTimer: SleepTimerState? get() = timer.state
    fun startSleepTimer(minutes: Int, finishTrack: Boolean) = timer.start(minutes, finishTrack)
    fun cancelSleepTimer() = timer.cancel()
    var pitchSemitones by mutableIntStateOf(0)
        private set
    val position = MutableStateFlow(0L)
    val duration = MutableStateFlow(0L)
    val lyrics = MutableStateFlow(MusicLyrics())
    private val metadata = MusicMetadataRequests(scope)
    val lyricsLoading = metadata.loading.asStateFlow()
    private var controller: MediaController? = null
    private var insertingTrack: MusicTrack? = null
    private var positionJob: Job? = null
    private var connecting: Deferred<MediaController>? = null
    private val musicReader = LocalMusicMetadata(app)

    private fun media(track: MusicTrack): MediaItem = MediaItem.Builder()
        .setUri(track.url).setMediaId(track.scopeId)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist)
            .setAlbumTitle(track.album).setExtras(Bundle().apply {
                putString("filename", track.filename)
                putString("lyricsUrl", track.lyricsUrl)
            }).build()).build()

    private val tags = MusicTagCache(musicReader::read)

    internal fun cachedTags(track: MusicTrack) = tags.peek(track)

    private fun enriched(track: MusicTrack): MusicTrack =
        cachedTags(track)?.let { musicListTrack(track, it) } ?: track

    /** Only visible rows and the active track request tags. Never replace a Media3 item. */
    internal suspend fun warmTags(track: MusicTrack): EmbeddedMusicTags? = try {
        tags.load(track)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        android.util.Log.w("LucentPlayerMusic", "Optional tag probe failed", error)
        null
    }

    fun connect() {
        if (controller != null || connecting != null) return
        val future = MediaController.Builder(app, SessionToken(app,
            ComponentName(app, LucentPlayerMusicService::class.java)))
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(player: MediaController) {
                    if (controller === player) {
                        controller = null
                        connecting = null
                        positionJob?.cancel()
                        mutable.value = mutable.value.copy(
                            playing = false, loading = false, queueEditable = false,
                            error = "播放服务连接中断，点击播放可重新连接",
                        )
                    }
                }
            }).buildAsync()
        val ready = CompletableDeferred<MediaController>()
        connecting = ready
        future.addListener({
            try {
                val player = future.get()
                controller = player
                player.addListener(object : Player.Listener {
                    private var playlistChanged = false
                    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) playlistChanged = true
                    }
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (player !== controller) return
                        try {
                            refresh(syncOrder = playlistChanged)
                            playlistChanged = false
                            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                                updateMetadata()
                            }
                        } catch (error: Exception) {
                            android.util.Log.e("LucentPlayerMusic", "MediaController event failed", error)
                            mutable.value = mutable.value.copy(
                                queueEditable = false,
                                error = "播放状态更新失败：" + (error.localizedMessage ?: "请重试"),
                            )
                        }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        if (controller !== player) return
                        mutable.value = mutable.value.copy(queueEditable = false,
                            error = error.localizedMessage ?: "无法播放此音频")
                    }
                })
                val previous = mutable.value.songs
                refresh(syncOrder = true)
                metadata.restored(previous, mutable.value.songs)
                val recovered = mutable.value.current
                positionJob?.cancel()
                positionJob = scope.launch {
                    while (isActive) {
                        try {
                            if (controller === player) refreshPosition()
                            else break
                        } catch (error: Exception) {
                            // A stale controller may disconnect between frames:
                            // this poller must never take down the main process.
                            android.util.Log.w("LucentPlayerMusic",
                                "Playback position poll failed", error)
                            if (controller === player) {
                                controller = null
                                connecting = null
                                mutable.value = mutable.value.copy(
                                    playing = false, loading = false, queueEditable = false,
                                    error = "播放服务暂时不可用，请重试",
                                )
                            }
                            break
                        }
                        delay(250)
                    }
                }
                connecting = null
                ready.complete(player)
                // A waiting play command may already have replaced the restored queue.
                if (controller === player && mutable.value.current === recovered) updateMetadata()
            } catch (error: Exception) {
                val failed = controller
                controller = null
                runCatching { failed?.release() }
                mutable.value = mutable.value.copy(queueEditable = false, error = "无法连接播放服务：" + error.message)
                connecting = null
                ready.completeExceptionally(error)
            }
        }, ContextCompat.getMainExecutor(app))
    }

    private suspend fun ready(): MediaController {
        connect()
        return controller ?: requireNotNull(connecting).await()
    }

    private val playRequests = MusicPlayRequests()
    private suspend fun readyForPlayback() = playRequests.awaitReady(::ready)

    private fun refreshPosition() {
        val p = controller ?: return
        position.value = p.currentPosition.coerceAtLeast(0)
        duration.value = p.duration.takeIf { it > 0 } ?: 0
    }
    private fun refresh(syncOrder: Boolean = false) {
        val p = controller ?: return
        val previous = mutable.value
        val recovered = if (syncOrder || p.mediaItemCount != previous.songs.size ||
            (p.mediaItemCount > 0 && previous.songs.getOrNull(p.currentMediaItemIndex)?.scopeId != p.currentMediaItem?.mediaId)) {
            p.recoverMusicQueue(previous.songs, insertingTrack)
        } else previous.songs
        val index = if (p.mediaItemCount == 0) -1 else p.currentMediaItemIndex
        pitchSemitones = musicPitchSemitones(p.playbackParameters.pitch)
        mutable.value = previous.copy(songs = recovered,
            index = index.coerceIn(-1, recovered.lastIndex),
            playing = p.shouldPauseOnToggle(),
            loading = p.playbackState == Player.STATE_BUFFERING,
            repeat = p.repeatMode, shuffle = p.shuffleModeEnabled, speed = p.playbackParameters.speed,
            queueEditable = p.isConnected && p.musicQueueEditBlock() == null,
        )
        refreshPosition()
    }

    private fun playable(track: MusicTrack) = isMediaItem(Uri.parse(track.url), "audio") &&
        (track.lyricsUrl == null || isMediaItem(Uri.parse(track.lyricsUrl), "file"))

    fun playNext(track: MusicTrack): String {
        val p = controller ?: return "请先播放一首歌曲"
        return try {
            if (!p.isConnected || !readMediaAccess(app).audio || !playable(track)) return queueChangedMessage
            val before = mutable.value
            val result = p.playNextInQueue(before, track, sleepTimer?.waitingForEnd == true) {
                // addMediaItem may synchronously dispatch a timeline event.
                insertingTrack = track
                media(track)
            }
            // onEvents may be deferred until the end of this looper iteration.
            if (result == queueChangedMessage || (result == queuedNextMessage && mutable.value.songs === before.songs))
                refresh(syncOrder = true)
            result
        } catch (error: RuntimeException) {
            android.util.Log.w("LucentPlayerMusic", "Could not edit playback queue", error)
            queueChangedMessage
        } finally {
            insertingTrack = null
        }
    }

    private val albumPlayOrder = AlbumPlayOrder()

    suspend fun playQueue(
        tracks: List<MusicTrack>, start: Int, albumOrder: Boolean = false, shuffleAll: Boolean = false,
    ) {
        if (start !in tracks.indices) return
        if (!readMediaAccess(app).audio) return
        require(tracks.all(::playable))
        val p = readyForPlayback()
        if (!readMediaAccess(app).audio) return
        // A second shuffle by Media3 could start partway through its own permutation.
        albumPlayOrder.forQueue(p, albumOrder, shuffleAll)
        clearMetadata()
        metadata.verifiedQueue()
        val queue = initialMusicQueue(tracks, start, shuffleAll)
        mutable.value = queue
        val prepared = queue.songs.map { enriched(it) }
        mutable.value = queue.copy(songs = prepared)
        try {
            p.switchTrack {
                setMediaItems(prepared.map(::media), queue.index, 0L)
                prepare()
            }
        } catch (error: RuntimeException) {
            albumPlayOrder.finish()
            throw error
        }
        refresh()
        updateMetadata()
    }

    /** A user skip after the deadline ends the grace period. Avoid sending a
     * second play command behind the service's end-of-item pause. */
    private inline fun MediaController.switchTrack(change: MediaController.() -> Unit) {
        val expired = sleepTimer?.waitingForEnd == true
        if (expired) {
            cancelSleepTimer()
            pause()
        }
        change()
        if (playbackState == Player.STATE_IDLE) prepare()
        if (!expired) play()
    }
    /** MediaController can disconnect during foreground/background transitions.
     * Never let a Media3 command exception escape an onClick coroutine on main. */
    private suspend fun safeControl(action: String, operation: suspend () -> Unit) {
        try {
            operation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.e("LucentPlayerMusic", "MediaController action failed: $action", error)
            mutable.value = mutable.value.copy(
                loading = false, queueEditable = false,
                error = "播放控制失败，请重试：" + (error.localizedMessage ?: error.javaClass.simpleName),
            )
            // Reconnect on the NEXT action instead of reusing a disconnected
            // controller. A stale completed Deferred must be cleared as well.
            positionJob?.cancel()
            runCatching { controller?.release() }
            controller = null
            connecting = null
        }
    }

    suspend fun toggle() = safeControl("toggle") {
        val p = readyForPlayback()
        if (p.shouldPauseOnToggle()) p.pause() else {
            if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            mutable.value = mutable.value.copy(error = null)
            p.play()
        }
        refresh()
    }
    suspend fun pause() = safeControl("pause") { controller?.pause(); refresh() }
    fun pauseForBackground() {
        playRequests.invalidate()
        scope.launch { pause() }
    }
    suspend fun seek(ms: Long) = safeControl("seek") {
        val p = readyForPlayback()
        p.seekTo(ms.coerceIn(0L, duration.value.coerceAtLeast(0L)))
        refreshPosition()
    }
    suspend fun next() = safeControl("next") {
        val p = readyForPlayback()
        if (p.mediaItemCount > 0) {
            p.switchTrack {
                if (hasNextMediaItem()) seekToNextMediaItem() else seekTo(0, 0L)
            }
            refresh(); updateMetadata()
        }
    }
    suspend fun previous() = safeControl("previous") {
        val p = readyForPlayback()
        if (p.currentPosition > 3000L) p.seekTo(0L) else if (p.mediaItemCount > 0) {
            p.switchTrack {
                if (hasPreviousMediaItem()) seekToPreviousMediaItem() else seekTo(mediaItemCount - 1, 0L)
            }
        }
        refresh(); updateMetadata()
    }
    suspend fun select(index: Int) = safeControl("select") {
        val p = readyForPlayback()
        if (index in 0 until p.mediaItemCount) {
            p.switchTrack { seekTo(index, 0L) }
            refresh(); updateMetadata()
        }
    }
    suspend fun cycleRepeat() = safeControl("repeat") {
        val p = ready()
        p.repeatMode = when (p.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        refresh()
    }
    suspend fun toggleShuffle() = safeControl("shuffle") {
        val p = ready()
        p.shuffleModeEnabled = !p.shuffleModeEnabled
        refresh()
    }
    suspend fun setSpeed(value: Float) = safeControl("speed") {
        val p = ready()
        p.playbackParameters = p.playbackParameters.musicSpeed(value)
        refresh()
    }
    suspend fun setPitchSemitones(value: Int) = safeControl("pitch") {
        val p = ready()
        p.playbackParameters = p.playbackParameters.musicPitch(value)
        refresh()
    }
    suspend fun stop(clear: Boolean = false) = safeControl("stop") {
        cancelSleepTimer()
        controller?.stop()
        // A stop issued while already idle after a failure need not trigger a state change.
        albumPlayOrder.finish(restore = controller != null)
        if (clear) {
            controller?.clearMediaItems()
            clearMetadata()
            mutable.value = MusicPlaybackState()
            position.value = 0L; duration.value = 0L
        } else refresh()
    }
    internal fun syncQueueLyrics(visible: Map<String, LocalMedia>): Boolean {
        val before = mutable.value
        val after = before.withLibraryLyrics(visible) ?: return false
        if (after !== before) mutable.value = after
        // A recovered queue can now be read even if none of its sidecar names changed.
        metadata.verifiedQueue()
        updateMetadata(force = after.current !== before.current)
        return true
    }

    internal fun reloadLyrics() = updateMetadata(force = true)

    private fun clearMetadata() {
        metadata.clear()
        lyrics.value = MusicLyrics()
    }

    private fun mayReadMetadata() = metadata.mayRead(readMediaAccess(app), app.preferences.enabledMedia)

    private fun updateMetadata(force: Boolean = false) {
        val track = mutable.value.current
        if (track == null || !mayReadMetadata() || !playable(track)) {
            clearMetadata()
            return
        }
        metadata.load(track.scopeId, force) {
            lyrics.value = MusicLyrics()
            try {
                val tags = warmTags(track) ?: EmbeddedMusicTags()
                ensureActive()
                if (mutable.value.current?.scopeId != track.scopeId || !mayReadMetadata()) return@load
                val updated = track.copy(title = tags.title.ifBlank { track.title },
                    artist = tags.artist.ifBlank { track.artist }, album = tags.album.ifBlank { track.album },
                    artwork = tags.cover ?: track.artwork)
                val index = mutable.value.index
                mutable.value = mutable.value.copy(songs = mutable.value.songs.toMutableList().apply {
                    if (index in indices) set(index, updated)
                })
                // Never replace the currently playing MediaItem. Media3 would
                // reprepare its source, causing an audible pause on each song.
                val words = withContext(Dispatchers.IO) { musicReader.lyrics(track, tags) }
                ensureActive()
                if (mutable.value.current?.scopeId == track.scopeId && mayReadMetadata()) lyrics.value = words
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Missing tags or lyrics cannot prevent playback. */ }
        }
    }
}
