package com.lucent.player

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class LocalPlaybackToolsTest {
    private val app = RuntimeEnvironment.getApplication()
    private var item = MediaItem.Builder().setMediaId("first").build()
    private var seekable = true
    private var position = 0L
    private var duration = 15_000L
    private var timer: SleepTimerState? = null
    private var volume = -1f
    private var listener: Player.Listener? = null
    private var end: (() -> Unit)? = null
    private var deadline: Long? = null
    private val seeks = mutableListOf<Long>()
    // Only the local player's gain may change. Neither play(), pause(), device volume,
    // playlist operations nor any changes to shuffle/repeat are permitted here.
    private val engine = Proxy.newProxyInstance(
        ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java),
    ) { _, method, args ->
        when (method.name) {
            "addListener" -> { listener = args!![0] as Player.Listener; null }
            "removeListener" -> { listener = null; null }
            "getCurrentMediaItem" -> item
            "isCurrentMediaItemSeekable" -> seekable
            "getPlaybackState" -> Player.STATE_READY
            "getCurrentPosition" -> position
            "getDuration" -> duration
            "seekTo" -> { position = args!![0] as Long; seeks.add(position); null }
            "setVolume" -> { volume = args!![0] as Float; null }
            else -> error("Unexpected player command ${method.name}")
        }
    } as ExoPlayer
    private val tools = LocalPlaybackTools(app) { player, time, callback ->
        assertSame(engine, player)
        assertNull(end)
        deadline = time
        end = callback
        val cancel: () -> Unit = { end = null; deadline = null }
        cancel
    }

    @Before fun attach() = tools.attach(engine) { timer }

    private fun mark(at: Long, start: Boolean): String? {
        position = at
        return tools.mark("first", start)
    }

    private fun loop() {
        assertNull(mark(2000L, true))
        assertNull(mark(3000L, false))
    }

    private fun info(at: Long) = Player.PositionInfo(null, 0, item, null, 0, at, at, -1, -1)

    @Test fun minimumFragmentIsOneSecondAndDoesNotRequireKnownDuration() {
        assertNotNull(mark(5000, false))
        assertNotNull(mark(14001, true))
        assertNull(tools.marks)
        duration = C.TIME_UNSET
        assertNull(mark(1234, true))
        assertNotNull(mark(1180, false))
        assertNotNull(mark(2233, false))
        assertEquals(LoopMarks("first", 1234L), tools.marks)
        assertTrue(seeks.isEmpty())
        assertNull(mark(2234, false))
        assertEquals(2234L, deadline)
        assertEquals(listOf(1234L), seeks)
    }

    @Test fun repeatUsesTheEnginePositionAndLeavesPlaybackIntentAlone() {
        loop()
        repeat(3) {
            position = 3001L
            end!!.invoke()
            assertEquals(2000L, position)
        }
        assertEquals(4, seeks.size)
        assertEquals(LoopMarks("first", 2000L, 3000L), tools.marks)
        val late = end!!
        tools.clearLoop()
        late()
        assertEquals(4, seeks.size)
        assertNull(end)
        assertNull(tools.marks)
    }

    @Test fun seekInsidePreservesTheLoopAndSeekingOutCancelsIt() {
        for (outside in listOf(1999L, 3000L, 4000L)) {
            loop()
            listener!!.onPositionDiscontinuity(info(2000), info(2600), Player.DISCONTINUITY_REASON_SEEK)
            assertNotNull(tools.marks)
            listener!!.onPositionDiscontinuity(info(2600), info(outside), Player.DISCONTINUITY_REASON_SEEK)
            assertNull(tools.marks)
            assertNull(end)
        }
    }

    @Test fun staleCallbacksCannotSeekANewTrackOrAReplacedSelection() {
        loop()
        val late = end!!
        loop()
        late()
        assertEquals(2, seeks.size)
        val old = end!!
        item = MediaItem.Builder().setMediaId("second").build()
        old()
        assertEquals(2, seeks.size)
        assertNull(tools.marks)
        assertNotNull(mark(300, true))
        assertNull(tools.mark("second", true))
        listener!!.onMediaItemTransition(item, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
        assertNull(tools.marks)
    }

    @Test fun serviceReleaseStopAndPlayerEndAllDisarmTheBoundary() {
        for (state in listOf(Player.STATE_ENDED, Player.STATE_IDLE)) {
            loop()
            listener!!.onPlaybackStateChanged(state)
            assertNull(end)
            assertNull(tools.marks)
        }
        loop()
        val late = end!!
        tools.detach(engine)
        late()
        assertNull(listener)
        assertNull(end)
        assertNull(tools.marks)
        assertEquals(3, seeks.size)
        assertNotNull(mark(1000, true))
    }

    @Test fun sleepDeadlineWinsEvenIfTheRenderersPauseHasNotArrivedYet() {
        timer = SleepTimerState(SystemClock.elapsedRealtime() + 60_000, true)
        loop()
        timer = timer!!.copy(waitingForEnd = true)
        end!!.invoke()
        assertNull(tools.marks)
        assertNull(end)
        assertNotNull(mark(1000, true))
        timer = null
        loop()
        timer = SleepTimerState(SystemClock.elapsedRealtime(), false)
        end!!.invoke()
        assertNull(tools.marks)
        assertEquals(2, seeks.size)
    }

    @Test fun unseekableSourcesCannotArmAnABLoop() {
        seekable = false
        assertNotNull(mark(0, true))
        assertNull(tools.marks)
        assertTrue(seeks.isEmpty())
    }

    @Test fun gainPreviewIsLocalAndOnlyCommittedValuesSurviveServiceRecreation() {
        assertEquals(1f, volume, 0f)
        tools.previewVolume(28)
        assertEquals(.28f, volume, 0f)
        assertEquals(100, tools.volumePercent)
        tools.saveVolume(-1)
        assertEquals(0f, volume, 0f)
        tools.saveVolume(53)
        tools.chooseStep(1)
        tools.previewVolume(115)
        assertEquals(1f, volume, 0f)
        tools.detach(engine)
        val restored = LocalPlaybackTools(app)
        restored.attach(engine) { null }
        assertEquals(.53f, volume, 0f)
        assertEquals(53, restored.volumePercent)
        assertEquals(1, restored.step)
        restored.chooseStep(3)
        assertEquals(5, restored.step)
        restored.saveVolume(110)
        assertEquals(100, restored.volumePercent)
        restored.detach(engine)
    }

    @Test fun timeLabelsPreserveTenthsWhenMarkingShortPhrases() {
        assertEquals("0:00.0", loopTime(-12))
        assertEquals("1:02.3", loopTime(62349))
        assertEquals("61:02.9", loopTime(3662999))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class QueueLyricsSyncTest {
    private val first = MusicTrack("a", "original", "a.mp3", title = "A", artwork = byteArrayOf(1))
    private val old = LyricFile("old", "b.lrc", "1")
    private val second = MusicTrack("b", "original", "b.mp3", lyricsUrl = old.url, lyricFiles = listOf(old))
    private val state = MusicPlaybackState(listOf(first, second), 0, playing = true, shuffle = true, speed = 1.25f)
    private val added = LyricFile("new", "a.ttml", "2")
    private fun source(track: MusicTrack, vararg files: LyricFile) = LocalMedia(
        track.url, track.filename, false, "rescanned", lyricsUrl = files.firstOrNull()?.url, lyricFiles = files.toList(),
    )

    @Test fun additionsAndRemovalsUpdateAllRowsWithoutReplacingThePlayingSource() {
        val available = mapOf("a" to source(first, added), "b" to source(second))
        val after = state.withLibraryLyrics(available)!!
        assertEquals(state.copy(songs = listOf(
            first.copy(lyricsUrl = added.url, lyricFiles = listOf(added)),
            second.copy(lyricsUrl = null, lyricFiles = emptyList()),
        )), after)
        assertNotSame(state.current, after.current)
        assertSame(first.artwork, after.current!!.artwork)
        assertEquals(first.scopeId, after.current!!.scopeId)
        assertSame(after, after.withLibraryLyrics(available))
    }

    @Test fun versionOnlyUpdateOfAnotherTrackLeavesCurrentLyricsAlone() {
        val changed = old.copy(version = "2")
        val after = state.withLibraryLyrics(mapOf("b" to source(second, changed), "a" to source(first)))!!
        assertSame(state.current, after.current)
        assertEquals(listOf(changed), after.songs.last().lyricFiles)
    }

    @Test fun hiddenSongStillInvalidatesWholeQueueWithoutPartialChanges() {
        assertNull(state.withLibraryLyrics(mapOf("a" to source(first, added))))
        assertSame(first, state.current)
        assertNull(first.lyricsUrl)
    }

    @Test fun timelineRefreshAndReorderingKeepNewCandidatesOverStaleMediaExtras() {
        val after = state.withLibraryLyrics(mapOf("a" to source(first, added), "b" to source(second)))!!
        val items = state.songs.map { MediaItem.Builder().setMediaId(it.scopeId).build() }.toMutableList()
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
            when (method.name) {
                "getMediaItemCount" -> items.size
                "getMediaItemAt" -> items[args!![0] as Int]
                else -> error("Unexpected player command ${method.name}")
            }
        } as Player
        assertSame(after.songs, player.recoverMusicQueue(after.songs, null))
        items.reverse()
        val reordered = player.recoverMusicQueue(after.songs, null)
        assertSame(after.current, reordered.last())
        assertEquals(listOf(added), reordered.last().lyricFiles)
        assertNull(reordered.first().lyricsUrl)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AlbumPlayOrderTest {
    private var shuffle = true
    private var listener: Player.Listener? = null
    private val player = Proxy.newProxyInstance(
        Player::class.java.classLoader, arrayOf(Player::class.java),
    ) { _, method, args ->
        when (method.name) {
            "addListener" -> { listener = args!![0] as Player.Listener; null }
            "removeListener" -> { listener = null; null }
            "getShuffleModeEnabled" -> shuffle
            "setShuffleModeEnabled" -> { shuffle = args!![0] as Boolean; null }
            "getMediaItemCount" -> 3
            "getRepeatMode" -> Player.REPEAT_MODE_ALL
            else -> error("Unexpected player command ${method.name}")
        }
    } as Player
    private val order = AlbumPlayOrder()

    @Test fun consecutiveAlbumsStayOrderedUntilNextOrdinaryOrShuffledQueue() {
        order.forQueue(player, albumOrder = false)
        assertTrue(shuffle)
        order.forQueue(player, albumOrder = true)
        assertFalse(shuffle)
        order.forQueue(player, albumOrder = true)
        assertFalse(shuffle)
        order.forQueue(player, albumOrder = false)
        assertTrue(shuffle)
        assertNull(listener)
    }

    @Test fun priorShuffleIsRestoredOnlyWhenTheAlbumEnds() {
        order.forQueue(player, albumOrder = true)
        listener!!.onPlaybackStateChanged(Player.STATE_READY)
        listener!!.onPlaybackStateChanged(Player.STATE_BUFFERING)
        assertFalse(shuffle)
        listener!!.onPlaybackStateChanged(Player.STATE_ENDED)
        assertTrue(shuffle)
        assertNull(listener)
        shuffle = false
        order.forQueue(player, albumOrder = true)
        order.finish()
        assertFalse(shuffle)
    }

    @Test fun repeatAllRestoresShuffleOnWrapButNotOnASeekOrAnOrdinaryTransition() {
        fun at(index: Int) = Player.PositionInfo(null, index, null, null, 0, 0L, 0L, -1, -1)
        order.forQueue(player, albumOrder = true)
        listener!!.onPositionDiscontinuity(at(0), at(1), Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        listener!!.onPositionDiscontinuity(at(2), at(0), Player.DISCONTINUITY_REASON_SEEK)
        assertFalse(shuffle)
        listener!!.onPositionDiscontinuity(at(2), at(0), Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        assertTrue(shuffle)
        assertNull(listener)
    }

    @Test fun aManualChoiceWinsOverTheOriginalShuffleSetting() {
        order.forQueue(player, albumOrder = true)
        shuffle = true
        listener!!.onShuffleModeEnabledChanged(true)
        assertNull(listener)
        shuffle = false
        order.forQueue(player, albumOrder = false)
        assertFalse(shuffle)
    }
}
