package com.lucent.player

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MusicPlayNextAvailabilityTest {
    private val current = MusicTrack("content://media/external/audio/media/1", "v1", "one.mp3")
    private val next = MusicTrack("content://media/external/audio/media/2", "v1", "two.mp3")
    private val items = mutableListOf(MediaItem.Builder().setMediaId(current.scopeId).build())
    private var mode = Player.STATE_READY
    private var editable = true
    private var shuffle = false
    private var repeat = Player.REPEAT_MODE_OFF
    private val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, params ->
        val args = params.orEmpty()
        when (method.name) {
            "getPlaybackState" -> mode
            "isCommandAvailable" -> editable && args[0] == Player.COMMAND_CHANGE_MEDIA_ITEMS
            "getShuffleModeEnabled" -> shuffle
            "getRepeatMode" -> repeat
            "getMediaItemCount" -> items.size
            "getCurrentMediaItemIndex" -> 0
            "getCurrentMediaItem" -> items.first()
            "getMediaItemAt" -> items[args[0] as Int]
            "addMediaItem" -> {
                items.add(args[0] as Int, args[1] as MediaItem)
                null
            }
            else -> error("Unexpected command: ${method.name}")
        }
    } as Player

    private fun snapshot() = MusicPlaybackState(listOf(current), 0, playing = false,
        repeat = player.repeatMode, shuffle = player.shuffleModeEnabled,
        queueEditable = player.musicQueueEditBlock() == null)

    private fun request(before: MusicPlaybackState, waiting: Boolean = false) =
        player.playNextInQueue(before, next, waiting) { MediaItem.Builder().setMediaId(next.scopeId).build() }

    @Test fun aRetainedTrackRequiresAnEditableSessionEvenAfterReconnect() {
        assertFalse(MusicPlaybackState(queueEditable = true).canOfferPlayNext(false))
        val retained = snapshot().copy(queueEditable = false)
        assertNotNull(retained.current)
        assertFalse(retained.canOfferPlayNext(false))
        for (state in listOf(Player.STATE_IDLE, Player.STATE_ENDED)) {
            mode = state
            assertFalse(snapshot().canOfferPlayNext(false))
            assertEquals("请先播放一首歌曲", request(retained))
        }
        mode = Player.STATE_BUFFERING
        assertTrue(snapshot().canOfferPlayNext(false))
        editable = false
        assertFalse(snapshot().canOfferPlayNext(false))
        assertEquals(queueChangedMessage, request(retained))
        editable = true
        mode = Player.STATE_READY
        assertTrue(snapshot().canOfferPlayNext(false))
    }

    @Test fun aVisibleButtonStillRechecksModeAndTimerWhenTapped() {
        val before = snapshot()
        assertTrue(before.canOfferPlayNext(false))
        shuffle = true
        assertFalse(snapshot().canOfferPlayNext(false))
        assertEquals("请先关闭随机播放", request(before))
        shuffle = false
        repeat = Player.REPEAT_MODE_ONE
        assertFalse(snapshot().canOfferPlayNext(false))
        assertEquals("请先关闭单曲循环", request(before))
        repeat = Player.REPEAT_MODE_ALL
        assertFalse(snapshot().canOfferPlayNext(true))
        assertEquals("定时将在本曲结束时暂停", request(before, waiting = true))
        assertEquals(1, items.size)
        assertTrue(snapshot().canOfferPlayNext(false))
        assertEquals(queuedNextMessage, request(snapshot()))
        assertEquals(listOf(current.scopeId, next.scopeId), items.map { it.mediaId })
    }
}
