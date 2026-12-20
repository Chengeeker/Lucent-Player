package com.lucent.player

import android.content.Context
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.FlagSet
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import java.lang.reflect.Proxy
import java.time.Duration
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MusicPlayCountsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val first = "content://media/external_primary/audio/media/1"
    private val second = "content://media/external_primary/audio/media/2"
    private val third = "content://media/external_primary/audio/media/3"
    private lateinit var prefs: AlbumPreferences
    private lateinit var counter: MusicPlayCounter
    private var listener: Player.Listener? = null
    private var item: MediaItem? = null
    private var playing = true
    private var playWhenReady = true
    private var failure: PlaybackException? = null
    private var duration = 180_000L
    private var state = Player.STATE_READY
    // Reading position or issuing a playback command would be a test failure.
    private val player = Proxy.newProxyInstance(
        Player::class.java.classLoader, arrayOf(Player::class.java),
    ) { _, method, args ->
        when (method.name) {
            "getApplicationLooper" -> Looper.getMainLooper()
            "addListener" -> { listener = args!![0] as Player.Listener; null }
            "removeListener" -> { listener = null; null }
            "getCurrentMediaItem" -> item
            "getPlaybackState" -> state
            "getPlayWhenReady" -> playWhenReady
            "getPlayerError" -> failure
            "getDuration" -> duration
            "isPlaying" -> playing
            else -> error("Unexpected playback call ${method.name}")
        }
    } as Player

    @Before fun setUp() {
        for (name in listOf("appearance", "music-play-counts")) {
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        prefs = AlbumPreferences(context)
        prefs.setMediaEnabled(MediaKind.IMAGE, false)
        prefs.setMediaEnabled(MediaKind.VIDEO, false)
        prefs.updatePureMusic(true)
        counter = MusicPlayCounter(player, prefs)
    }

    @After fun release() {
        if (listener != null) counter.detach()
    }

    private fun event(code: Int) {
        listener!!.onEvents(player, Player.Events(FlagSet.Builder().add(code).build()))
    }

    private fun start(url: String, reason: Int = Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
        item = MediaItem.fromUri(url)
        listener!!.onMediaItemTransition(item, reason)
        event(Player.EVENT_MEDIA_ITEM_TRANSITION)
    }

    private fun advance(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    private fun failPlayback() {
        failure = PlaybackException("read failed", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        playing = false
        state = Player.STATE_IDLE
        event(Player.EVENT_PLAYBACK_STATE_CHANGED)
    }

    private fun retryPlayback() {
        failure = null
        state = Player.STATE_BUFFERING
        event(Player.EVENT_PLAYBACK_STATE_CHANGED)
        advance(60000)
        playing = true
        state = Player.STATE_READY
        event(Player.EVENT_IS_PLAYING_CHANGED)
    }

    @Test fun failedPlaybackRetriesWithoutLosingPartialTimeOrCountingOneListenTwice() {
        start(first)
        advance(20000)
        failPlayback()
        advance(60000)
        retryPlayback()
        advance(9999)
        assertTrue(prefs.playCounts.isEmpty())
        advance(1)
        assertEquals(mapOf(first to 1), prefs.playCounts)
        failPlayback()
        retryPlayback()
        advance(31000)
        assertEquals(mapOf(first to 1), prefs.playCounts)
    }

    @Test fun clearingWhileFailedInvalidatesRetriesAndAnOrdinaryStopStartsANewListen() {
        start(first)
        advance(20000)
        failPlayback()
        prefs.clearPlayCounts()
        retryPlayback()
        advance(35000)
        assertTrue(prefs.playCounts.isEmpty())
        playing = false
        state = Player.STATE_IDLE
        event(Player.EVENT_PLAYBACK_STATE_CHANGED)
        retryPlayback()
        advance(30000)
        assertEquals(mapOf(first to 1), prefs.playCounts)
    }

    @Test fun playButtonRetriesIdleErrorsAndPausesOnlyActiveOrBufferingPlayback() {
        for (mode in listOf(Player.STATE_IDLE, Player.STATE_BUFFERING, Player.STATE_READY, Player.STATE_ENDED)) {
            state = mode
            playWhenReady = false
            assertFalse(player.shouldPauseOnToggle())
            playWhenReady = true
            assertEquals(mode == Player.STATE_READY || mode == Player.STATE_BUFFERING, player.shouldPauseOnToggle())
        }
        failPlayback()
        assertFalse(player.shouldPauseOnToggle())
    }

    @Test fun thresholdUsesPlayedTimeAndAtLeastHalfOfShortSongs() {
        assertEquals(1L, listenThresholdMs(1L))
        assertEquals(5001L, listenThresholdMs(10001L))
        assertEquals(30000L, listenThresholdMs(C.TIME_UNSET))
        assertEquals(30000L, listenThresholdMs(120000L))
        duration = 10001L
        start(first)
        advance(5000)
        assertTrue(prefs.playCounts.isEmpty())
        advance(1)
        assertEquals(mapOf(first to 1), prefs.playCounts)
    }

    @Test fun bufferingPausesSeeksRepeatedCallbacksAndLoopsDoNotInflateCounts() {
        start(first)
        advance(10000)
        playing = false
        event(Player.EVENT_IS_PLAYING_CHANGED)
        advance(90000)
        state = Player.STATE_BUFFERING
        event(Player.EVENT_PLAYBACK_STATE_CHANGED)
        advance(20000)
        assertTrue(prefs.playCounts.isEmpty())
        playing = true
        state = Player.STATE_READY
        event(Player.EVENT_IS_PLAYING_CHANGED)
        advance(19999)
        event(Player.EVENT_POSITION_DISCONTINUITY)
        event(Player.EVENT_TIMELINE_CHANGED)
        assertTrue(prefs.playCounts.isEmpty())
        advance(1)
        assertEquals(1, prefs.playCounts[first])
        repeat(3) {
            start(first, Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            event(Player.EVENT_IS_PLAYING_CHANGED)
            event(Player.EVENT_TIMELINE_CHANGED)
            advance(40000)
        }
        assertEquals(mapOf(first to 1), prefs.playCounts)
    }

    @Test fun fastSkipsAndSkippedBackPartialPlaysDoNotCombine() {
        start(first)
        advance(20000)
        start(second, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
        advance(15000)
        start(first, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
        advance(15000)
        assertTrue(prefs.playCounts.isEmpty())
        start(third, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        advance(30000)
        assertEquals(mapOf(third to 1), prefs.playCounts)
    }

    @Test fun newlyStartedSameSongAndReplayAfterEndAreIndependent() {
        repeat(2) {
            start(first)
            advance(30000)
        }
        state = Player.STATE_ENDED
        playing = false
        event(Player.EVENT_PLAYBACK_STATE_CHANGED)
        state = Player.STATE_READY
        playing = true
        event(Player.EVENT_IS_PLAYING_CHANGED)
        advance(30000)
        assertEquals(mapOf(first to 3), AlbumPreferences(context).playCounts)
    }

    @Test fun optingOutInvalidatesPendingTimeEvenWhenEnabledAgainBeforeTheDeadline() {
        start(first)
        advance(20000)
        prefs.updatePureMusic(false)
        prefs.updatePureMusic(true)
        advance(30000)
        start(second)
        prefs.setMediaEnabled(MediaKind.VIDEO, true)
        advance(40000)
        start(third)
        advance(40000)
        assertTrue(prefs.playCounts.isEmpty())
        prefs.setMediaEnabled(MediaKind.VIDEO, false)
        start(first)
        advance(30000)
        assertEquals(mapOf(first to 1), prefs.playCounts)
    }

    @Test fun invalidOrUnplayedItemsAndServiceReleaseLeaveNoPendingCredit() {
        start("content://media/external_primary/images/media/4")
        advance(50000)
        playing = false
        start(second)
        advance(50000)
        playing = true
        event(Player.EVENT_IS_PLAYING_CHANGED)
        advance(10000)
        counter.detach()
        assertNull(listener)
        advance(50000)
        assertTrue(prefs.playCounts.isEmpty())
    }

    @Test fun clearingCountsKeepsRecentsFavoritesAndIgnoresTheInFlightSong() {
        prefs.recordListen(first)
        prefs.songPlayed(second)
        prefs.toggleFavoriteSong(third)
        start(second)
        advance(20000)
        prefs.clearPlayCounts()
        advance(40000)
        val restored = AlbumPreferences(context)
        assertTrue(restored.mostPlayedSongs.isEmpty())
        assertEquals(listOf(second), restored.recentSongs)
        assertEquals(setOf(third), restored.favoriteSongs)
        start(second)
        advance(30000)
        assertEquals(mapOf(second to 1), prefs.playCounts)
    }

    @Test fun rankingsAreResolvedAgainstVisibleMusicBeforeTruncation() {
        prefs.recordListen(second)
        prefs.recordListen(first)
        prefs.recordListen(third)
        prefs.recordListen(third)
        prefs.songPlayed(first)
        prefs.songPlayed(second)
        val restored = AlbumPreferences(context)
        assertEquals(listOf(third, second, first), restored.mostPlayedSongs)
        val visible = listOf(first, second).map { LocalMedia(it, "song.mp3", false, "1", "audio/mpeg") }
        val catalog = MusicCatalog(visible, emptyList(), LibrarySort(AlbumSort.NAME, false))
        assertEquals(listOf(second, first), catalog.resolve(restored.mostPlayedSongs).map { it.url })
        restored.clearRecentSongs()
        assertEquals(mapOf(first to 1, second to 1, third to 2), AlbumPreferences(context).playCounts)
    }

    @Test fun shuffleAllStartsAtTheBeginningOfACompletePermutationWithoutMutatingTheLibrary() {
        val tracks = (1..80).map { MusicTrack("song$it", "1", "$it.mp3") }
        val queue = initialMusicQueue(tracks, 17, shuffleAll = true, random = Random(51))
        assertEquals(0, queue.index)
        assertEquals(tracks.size, queue.songs.size)
        assertEquals(tracks.toSet(), queue.songs.toSet())
        assertNotEquals(tracks, queue.songs)
        assertEquals("song1", tracks.first().url)
        val ordinary = initialMusicQueue(tracks, 17, shuffleAll = false)
        assertSame(tracks, ordinary.songs)
        assertEquals(17, ordinary.index)
    }

    @Test fun shuffleAllSuspendsRepeatOneAndRestoresOnlyModesNotChangedByTheListener() {
        var shuffled = true
        var repeat = Player.REPEAT_MODE_ONE
        var attached: Player.Listener? = null
        val engine = Proxy.newProxyInstance(
            Player::class.java.classLoader, arrayOf(Player::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getShuffleModeEnabled" -> shuffled
                "setShuffleModeEnabled" -> { shuffled = args!![0] as Boolean; null }
                "getRepeatMode" -> repeat
                "getPlayerError" -> failure
                "setRepeatMode" -> { repeat = args!![0] as Int; null }
                "addListener" -> { attached = args!![0] as Player.Listener; null }
                "removeListener" -> { attached = null; null }
                else -> error("Unexpected player command ${method.name}")
            }
        } as Player
        val order = AlbumPlayOrder()
        order.forQueue(engine, albumOrder = false, shuffleAll = true)
        assertFalse(shuffled)
        assertEquals(Player.REPEAT_MODE_OFF, repeat)
        failure = PlaybackException("read failed", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        attached!!.onPlaybackStateChanged(Player.STATE_IDLE)
        failure = null
        attached!!.onPlaybackStateChanged(Player.STATE_BUFFERING)
        attached!!.onPlaybackStateChanged(Player.STATE_READY)
        assertFalse(shuffled)
        assertEquals(Player.REPEAT_MODE_OFF, repeat)
        attached!!.onPlaybackStateChanged(Player.STATE_ENDED)
        assertTrue(shuffled)
        assertEquals(Player.REPEAT_MODE_ONE, repeat)
        assertNull(attached)

        order.forQueue(engine, albumOrder = false, shuffleAll = true)
        repeat = Player.REPEAT_MODE_ALL
        attached!!.onRepeatModeChanged(repeat)
        order.forQueue(engine, albumOrder = false)
        assertTrue(shuffled)
        assertEquals(Player.REPEAT_MODE_ALL, repeat)

        shuffled = false
        repeat = Player.REPEAT_MODE_ONE
        order.forQueue(engine, albumOrder = false, shuffleAll = true)
        assertEquals(Player.REPEAT_MODE_OFF, repeat)
        order.forQueue(engine, albumOrder = false)
        assertFalse(shuffled)
        assertEquals(Player.REPEAT_MODE_ONE, repeat)
    }
}
