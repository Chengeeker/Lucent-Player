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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import android.net.Uri
import android.os.Bundle
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

internal fun PlaybackParameters.musicSpeed(value: Float) =
    PlaybackParameters(if (value.isFinite()) value.coerceIn(.5f, 2f) else 1f, pitch)

internal fun PlaybackParameters.musicPitch(semitones: Int) =
    PlaybackParameters(speed, 2.0.pow(semitones.coerceIn(-12, 12) / 12.0).toFloat())

internal fun musicPitchSemitones(pitch: Float): Int =
    if (pitch.isFinite() && pitch > 0f) (12f * log2(pitch)).roundToInt().coerceIn(-12, 12) else 0

data class MusicPlaybackState(
    val songs: List<MusicTrack> = emptyList(), val index: Int = -1,
    val playing: Boolean = false, val loading: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF, val shuffle: Boolean = false,
    val speed: Float = 1f, val error: String? = null,
) { val current: MusicTrack? get() = songs.getOrNull(index) }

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
    val lyricsLoading = MutableStateFlow(false)
    // Cache small metadata/artwork for rows before the user starts playback.
    private val metadata = MutableStateFlow<Map<String, EmbeddedMusicTags>>(emptyMap())
    val discoveredTags = metadata.asStateFlow()
    private val metadataSlots = Semaphore(2)
    // Concurrent list rows and player callbacks must await the SAME probe,
    // rather than treating a second caller as already loaded.
    private val pendingTags = mutableMapOf<String, CompletableDeferred<Unit>>()
    private var controller: MediaController? = null
    private var insertingTrack: MusicTrack? = null
    private var positionJob: Job? = null
    private var connecting: Deferred<MediaController>? = null
    private var metadataJob: Job? = null
    private var lastMetadataKey: String? = null
    private val musicReader = LocalMusicMetadata(app)

    private fun media(track: MusicTrack): MediaItem = MediaItem.Builder()
        .setUri(track.url).setMediaId(track.scopeId)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist)
            .setAlbumTitle(track.album).setExtras(Bundle().apply {
                putString("filename", track.filename)
                putString("lyricsUrl", track.lyricsUrl)
            }).build()).build()

    private fun cachedTags(track: MusicTrack): EmbeddedMusicTags? = metadata.value[track.scopeId]

    private fun enriched(track: MusicTrack): MusicTrack {
        val tag = cachedTags(track) ?: return track
        return track.copy(
            title = tag.title.ifBlank { track.title },
            artist = tag.artist.ifBlank { track.artist },
            album = tag.album.ifBlank { track.album },
            artwork = tag.cover ?: track.artwork,
        )
    }

    /** Called only by visible list rows and the active track; bounded, deduplicated. */
    suspend fun warmTags(track: MusicTrack, updateQueue: Boolean = true) {
        val key = track.scopeId
        if (metadata.value.containsKey(key)) return
        val (probe, started) = synchronized(pendingTags) {
            val existing = pendingTags[key]
            if (existing != null) existing to false else {
                val created = CompletableDeferred<Unit>()
                pendingTags[key] = created
                created to true
            }
        }
        if (!started) {
            probe.await() // The display row must not reveal raw filenames too early.
            return
        }
        try {
            metadataSlots.withPermit {
                val tags = musicReader.read(track)
                val previous = metadata.value
                val updated = previous + (key to tags)
                metadata.value = if (updated.size > 64) updated.entries.toList().takeLast(64)
                    .associate { it.key to it.value } else updated
                // Update the current card without replacing the active ExoPlayer MediaItem:
                // replaceMediaItem() would reprepare the audio and interrupt playback.
                val playing = mutable.value
                // Scrolling a queue should keep artwork in the bounded metadata cache.
                if (updateQueue && playing.songs.any { it.scopeId == track.scopeId }) {
                    mutable.value = playing.copy(songs = playing.songs.map {
                        if (it.scopeId == track.scopeId) enriched(it) else it
                    })
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Artwork/tag probes also run from visible list-row LaunchedEffects.
            // Optional metadata failures must not become uncaught UI crashes.
            android.util.Log.w("LucentPlayerMusic", "Optional tag probe failed", error)
        } finally {
            probe.complete(Unit)
            synchronized(pendingTags) { pendingTags.remove(key) }
        }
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
                            playing = false, loading = false,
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
                                error = "播放状态更新失败：" + (error.localizedMessage ?: "请重试"),
                            )
                        }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        mutable.value = mutable.value.copy(error = error.localizedMessage ?: "无法播放此音频")
                    }
                })
                refresh(syncOrder = true)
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
                                    playing = false, loading = false,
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
            } catch (error: Exception) {
                mutable.value = mutable.value.copy(error = "无法连接播放服务：" + error.message)
                connecting = null
                ready.completeExceptionally(error)
            }
        }, ContextCompat.getMainExecutor(app))
    }

    private suspend fun ready(): MediaController {
        connect()
        return controller ?: requireNotNull(connecting).await()
    }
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
            playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED,
            loading = p.playbackState == Player.STATE_BUFFERING,
            repeat = p.repeatMode, shuffle = p.shuffleModeEnabled, speed = p.playbackParameters.speed,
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

    suspend fun playQueue(tracks: List<MusicTrack>, start: Int) {
        if (start !in tracks.indices) return
        if (!readMediaAccess(app).audio) return
        require(tracks.all(::playable))
        val p = ready()
        if (!readMediaAccess(app).audio) return
        lastMetadataKey = null
        mutable.value = MusicPlaybackState(songs = tracks, index = start, loading = true)
        val prepared = tracks.map { enriched(it) }
        mutable.value = MusicPlaybackState(songs = prepared, index = start, loading = true)
        p.switchTrack {
            setMediaItems(prepared.map(::media), start, 0L)
            prepare()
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
                loading = false,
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
        val p = ready()
        if (p.playWhenReady && p.playbackState != Player.STATE_ENDED) p.pause() else {
            if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            mutable.value = mutable.value.copy(error = null)
            p.play()
        }
        refresh()
    }
    suspend fun pause() = safeControl("pause") { controller?.pause(); refresh() }
    fun pauseForBackground() { scope.launch { pause() } }
    suspend fun seek(ms: Long) = safeControl("seek") {
        val p = ready()
        p.seekTo(ms.coerceIn(0L, duration.value.coerceAtLeast(0L)))
        refreshPosition()
    }
    suspend fun next() = safeControl("next") {
        val p = ready()
        if (p.mediaItemCount > 0) {
            p.switchTrack {
                if (hasNextMediaItem()) seekToNextMediaItem() else seekTo(0, 0L)
            }
            refresh(); updateMetadata()
        }
    }
    suspend fun previous() = safeControl("previous") {
        val p = ready()
        if (p.currentPosition > 3000L) p.seekTo(0L) else if (p.mediaItemCount > 0) {
            p.switchTrack {
                if (hasPreviousMediaItem()) seekToPreviousMediaItem() else seekTo(mediaItemCount - 1, 0L)
            }
        }
        refresh(); updateMetadata()
    }
    suspend fun select(index: Int) = safeControl("select") {
        val p = ready()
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
        if (clear) {
            controller?.clearMediaItems()
            metadataJob?.cancel()
            lastMetadataKey = null
            mutable.value = MusicPlaybackState()
            position.value = 0L; duration.value = 0L; lyrics.value = MusicLyrics()
        } else refresh()
    }
    private fun updateMetadata() {
        val track = mutable.value.current ?: return
        val key = track.scopeId
        if (key == lastMetadataKey) return
        lastMetadataKey = key
        metadataJob?.cancel()
        lyrics.value = MusicLyrics()
        metadataJob = scope.launch {
            lyricsLoading.value = true
            try {
                warmTags(track)
                val tags = cachedTags(track) ?: EmbeddedMusicTags()
                if (mutable.value.current?.scopeId != track.scopeId) return@launch
                val updated = track.copy(title = tags.title.ifBlank { track.title },
                    artist = tags.artist.ifBlank { track.artist }, album = tags.album.ifBlank { track.album },
                    artwork = tags.cover)
                val index = mutable.value.index
                mutable.value = mutable.value.copy(songs = mutable.value.songs.toMutableList().apply {
                    if (index in indices) set(index, updated)
                })
                // Never replace the currently playing MediaItem. Media3 would
                // reprepare its source, causing an audible pause on each song.
                val words = withContext(Dispatchers.IO) { musicReader.lyrics(track, tags) }
                if (mutable.value.current?.scopeId == track.scopeId) lyrics.value = words
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Missing tags or lyrics cannot prevent playback. */ }
            finally { lyricsLoading.value = false }
        }
    }
}
