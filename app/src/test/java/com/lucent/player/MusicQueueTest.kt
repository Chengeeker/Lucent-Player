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
class MusicQueueTest {
    private val tracks = (1..5).map { n ->
        MusicTrack("content://media/external/audio/media/$n", "v1", "$n.mp3",
            title = "tag $n", artwork = byteArrayOf(n.toByte()))
    }

    private fun item(track: MusicTrack) = MediaItem.Builder().setMediaId(track.scopeId).build()

    // An in-memory Media3 timeline. Unexpected commands (including play, seek,
    // prepare, and replacing the playlist) fail even if the final order is right.
    private inner class Queue(val initial: MusicPlaybackState) {
        val items = initial.songs.map { item(it) }.toMutableList()
        private val current = items[initial.index]
        var editable = true
        var edits = 0
        var shuffle = false
        var repeat = Player.REPEAT_MODE_OFF
        var playbackState = Player.STATE_READY
        var onTimelineChanged: () -> Unit = {}

        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, params ->
            val args = params.orEmpty()
            when (method.name) {
                "getMediaItemCount" -> items.size
                "getCurrentMediaItemIndex" -> items.indexOf(current)
                "getCurrentMediaItem" -> current
                "getMediaItemAt" -> items[args[0] as Int]
                "getShuffleModeEnabled" -> shuffle
                "getRepeatMode" -> repeat
                "getPlaybackState" -> playbackState
                "isCommandAvailable" -> editable && args[0] == Player.COMMAND_CHANGE_MEDIA_ITEMS
                "moveMediaItem", "moveMediaItems", "addMediaItem" -> {
                    val from = args[0] as Int
                    when (method.name) {
                        "moveMediaItem" -> {
                            assertTrue(from > items.indexOf(current))
                            items.add(args[1] as Int, items.removeAt(from))
                        }
                        "moveMediaItems" -> {
                            val moved = items.subList(from, args[1] as Int)
                            val copy = moved.toList()
                            moved.clear()
                            items.addAll(args[2] as Int, copy)
                        }
                        else -> items.add(from, args[1] as MediaItem)
                    }
                    edits++
                    onTimelineChanged()
                    null
                }
                else -> error("Unexpected player command: ${method.name}")
            }
        } as Player

        fun request(track: MusicTrack, waiting: Boolean = false) =
            player.playNextInQueue(initial, track, waiting) { item(track) }
    }

    @Test fun movingFromEitherSideKeepsEveryOtherSongInOrderAndPreservesEnrichedTracks() {
        for (i in tracks.indices) for (target in tracks) {
            val queue = Queue(MusicPlaybackState(tracks, i, playing = i % 2 == 0))
            val result = queue.request(target)
            val expected = tracks.toMutableList()
            when (target) {
                tracks[i] -> assertEquals("这首歌正在播放", result)
                tracks.getOrNull(i + 1) -> assertEquals("已经是下一首", result)
                else -> {
                    assertEquals("已设为下一首", result)
                    expected.remove(target)
                    expected.add(expected.indexOf(tracks[i]) + 1, target)
                }
            }
            val actual = queue.player.recoverMusicQueue(tracks, null)
            assertEquals(expected, actual)
            assertSame(tracks[i], actual[queue.player.currentMediaItemIndex])
            assertEquals(if (expected == tracks) 0 else 1, queue.edits)
        }
    }

    @Test fun newSongCanBeRecoveredDuringSynchronousAddCallback() {
        val original = tracks.dropLast(1)
        val queue = Queue(MusicPlaybackState(original, 1))
        val added = tracks.last()
        var seen = emptyList<MusicTrack>()
        queue.onTimelineChanged = { seen = queue.player.recoverMusicQueue(original, added) }
        assertEquals("已设为下一首", queue.request(added))
        assertSame(added, seen[2])
        assertEquals(original, seen.filterNot { it == added })
        assertSame(seen, queue.player.recoverMusicQueue(seen, null))
        assertEquals("已经是下一首", Queue(MusicPlaybackState(seen, 1)).request(added))
    }

    @Test fun repeatAllWrapsNaturallyButOtherIncompatibleModesNeverChangeTheQueue() {
        val queue = Queue(MusicPlaybackState(tracks, tracks.lastIndex))
        queue.repeat = Player.REPEAT_MODE_ALL
        assertEquals("已经是下一首", queue.request(tracks.first()))
        queue.repeat = Player.REPEAT_MODE_ONE
        assertEquals("请先关闭单曲循环", queue.request(tracks[1]))
        queue.repeat = Player.REPEAT_MODE_OFF
        queue.shuffle = true
        assertEquals("请先关闭随机播放", queue.request(tracks[1]))
        queue.shuffle = false
        assertEquals("定时将在本曲结束时暂停", queue.request(tracks[1], waiting = true))
        queue.playbackState = Player.STATE_ENDED
        assertEquals("请先播放一首歌曲", queue.request(tracks[1]))
        assertEquals(0, queue.edits)
    }

    @Test fun staleIdsVersionsAndReadOnlySessionsAreRejected() {
        val queue = Queue(MusicPlaybackState(tracks, 0))
        queue.editable = false
        assertEquals(queueChangedMessage, queue.request(tracks[2]))
        queue.editable = true
        assertEquals(queueChangedMessage, queue.request(tracks[2].copy(version = "v2")))
        queue.items.reverse()
        assertEquals(queueChangedMessage, queue.request(tracks[1]))
        assertEquals(0, queue.edits)
    }
}
