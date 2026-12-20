package com.lucent.player

import androidx.media3.common.MediaItem
import androidx.media3.common.Player

internal const val queueChangedMessage = "队列已变化，请重试"
internal const val queuedNextMessage = "已设为下一首"

// A paused queue can still be edited. A retained track after an error or at the end cannot.
internal fun Player.musicQueueEditBlock(): String? = when {
    playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED -> "请先播放一首歌曲"
    !isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) -> queueChangedMessage
    else -> null
}

private fun playNextModeBlock(waitingForEnd: Boolean, shuffle: Boolean, repeat: Int): String? = when {
    waitingForEnd -> "定时将在本曲结束时暂停"
    shuffle -> "请先关闭随机播放"
    repeat == Player.REPEAT_MODE_ONE -> "请先关闭单曲循环"
    else -> null
}

internal fun MusicPlaybackState.canOfferPlayNext(waitingForEnd: Boolean): Boolean =
    current != null && queueEditable && playNextModeBlock(waitingForEnd, shuffle, repeat) == null

/** Edit the queue in place so playback, focus and the current position are left alone. */
internal fun Player.playNextInQueue(
    state: MusicPlaybackState,
    target: MusicTrack,
    waitingForEnd: Boolean,
    newItem: () -> MediaItem,
): String {
    val current = state.current ?: return "请先播放一首歌曲"
    musicQueueEditBlock()?.let { return it }
    playNextModeBlock(waitingForEnd, shuffleModeEnabled, repeatMode)?.let { return it }
    val index = currentMediaItemIndex
    val count = mediaItemCount
    if (index != state.index || count != state.songs.size || currentMediaItem?.mediaId != current.scopeId)
        return queueChangedMessage

    // A MediaStore row may have a new version since the queue was assembled.
    // Never add a second copy of that URI or move a stale row by index.
    val from = state.songs.indexOfFirst { it.url == target.url }
    if (from >= 0 && (state.songs[from].scopeId != target.scopeId ||
            getMediaItemAt(from).mediaId != target.scopeId)) return queueChangedMessage
    if (from == index) return "这首歌正在播放"
    if (from == index + 1 ||
        (repeatMode == Player.REPEAT_MODE_ALL && index == count - 1 && from == 0)
    ) return "已经是下一首"

    when {
        from < 0 -> {
            if ((0 until count).any { getMediaItemAt(it).mediaId == target.scopeId }) return queueChangedMessage
            addMediaItem(index + 1, newItem())
        }
        from < index -> {
            // Media3 1.9.2 masks a single move to the old current index without
            // shifting that index. Move the intervening range forward instead.
            moveMediaItems(from + 1, index + 1, from)
        }
        else -> moveMediaItem(from, index + 1)
    }
    val next = currentMediaItemIndex + 1
    return if (currentMediaItem?.mediaId == current.scopeId && next in 1 until mediaItemCount &&
        getMediaItemAt(next).mediaId == target.scopeId) queuedNextMessage else queueChangedMessage
}

/** MediaController can report a new order with the same size and current item.
 * Preserve enriched tags and covers that never travel across MediaSession. */
internal fun Player.recoverMusicQueue(previous: List<MusicTrack>, adding: MusicTrack?): List<MusicTrack> {
    val count = mediaItemCount
    if (count == 0) return emptyList()
    if (count == previous.size && previous.indices.all { getMediaItemAt(it).mediaId == previous[it].scopeId })
        return previous
    val known = previous.associateBy { it.scopeId }
    return List(count) { n ->
        val item = getMediaItemAt(n)
        known[item.mediaId] ?: adding?.takeIf { it.scopeId == item.mediaId } ?: run {
            val url = item.localConfiguration?.uri?.toString() ?: item.mediaId.substringBefore('|')
            val rawName = item.mediaMetadata.extras?.getString("filename")
                ?: android.net.Uri.decode(url.substringAfterLast('/'))
            MusicTrack(url, item.mediaId.removePrefix(url + "|"), rawName,
                item.mediaMetadata.title?.toString()?.ifBlank { rawName } ?: rawName,
                item.mediaMetadata.artist?.toString().orEmpty(),
                item.mediaMetadata.albumTitle?.toString().orEmpty(),
                lyricsUrl = item.mediaMetadata.extras?.getString("lyricsUrl"))
        }
    }
}
