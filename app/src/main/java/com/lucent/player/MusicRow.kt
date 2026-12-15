package com.lucent.player

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.LocalLucentStyle
import dev.chengeeker.lucent.review.hapticClick
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Keep the result while this row is visible, even if a different list evicts it. */
@Composable
internal fun rememberMusicRow(music: LucentPlayerMusicPlayback, song: MusicTrack): MusicTrack {
    var tags by remember(music, song.scopeId) { mutableStateOf(music.cachedTags(song)) }
    LaunchedEffect(music, song.scopeId) {
        if (tags == null && song.artwork == null) tags = music.warmTags(song)
    }
    return remember(song, tags) { musicListTrack(song, tags) }
}

internal const val locateSongLabel = "定位到当前歌曲"

/** Music is its own tab with a single heading. Queue order can differ after sorting or Play Next. */
internal fun musicGridIndex(rows: List<Pair<Int, LocalMedia>>, current: MusicTrack?): Int? {
    if (current == null) return null
    val row = rows.indexOfFirst { (_, media) -> media.url == current.url && media.version == current.version }
    return if (row < 0) null else row + 1
}

internal fun animateMusicLocate(motion: Boolean, first: Int, target: Int, visible: Int) =
    motion && abs(first - target) <= visible * 2

@Composable
internal fun LocateQueueSong(
    music: LucentPlayerMusicPlayback,
    list: LazyListState,
    tint: Color = LocalContentColor.current,
    size: Dp = 24.dp,
) {
    val scope = rememberCoroutineScope()
    val motion = LocalLucentStyle.current.motion
    IconButton(modifier = Modifier.size(48.dp), onClick = hapticClick {
        scope.launch {
            val playback = music.state.value
            if (playback.current == null) return@launch
            val target = playback.index
            if (animateMusicLocate(motion, list.firstVisibleItemIndex, target, list.layoutInfo.visibleItemsInfo.size))
                list.animateScrollToItem(target)
            else list.scrollToItem(target)
        }
    }) {
        Icon(Icons.Outlined.MyLocation, locateSongLabel, Modifier.size(size), tint = tint)
    }
}
