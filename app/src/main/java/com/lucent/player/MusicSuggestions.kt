package com.lucent.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chengeeker.lucent.LocalLucentStyle
import dev.chengeeker.lucent.LucentBackdrop
import dev.chengeeker.lucent.LucentIcon
import dev.chengeeker.lucent.lucentClick
import dev.chengeeker.lucent.review.reviewWeight

internal fun canReplaceSuggestions(newest: List<MusicTrack>, picks: List<MusicTrack>): Boolean {
    if (picks.size < 2 || newest.size <= picks.size) return false
    val shown = picks.mapTo(hashSetOf()) { it.url }
    // songSuggestions rotates only the first 40 entries, including any duplicate URLs.
    return newest.asSequence().take(40).any { it.url !in shown }
}

@Composable
internal fun MusicSuggestions(
    music: LucentPlayerMusicPlayback, picks: List<MusicTrack>, play: (List<MusicTrack>, Int, SongCardOrigin?) -> Unit,
    open: () -> Unit, refresh: () -> Unit, canReplace: Boolean, cardBackdrop: LucentBackdrop?,
) {
    if (picks.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val motion = LocalLucentStyle.current.motion
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("建议", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                fontWeight = reviewWeight(FontWeight.Bold))
            if (picks.size > 1) {
                var turns by remember { mutableIntStateOf(0) }
                val angle by animateFloatAsState(turns * 360f, tween(if (motion) 350 else 0), label = "refresh-mix")
                LucentIcon(if (canReplace) Icons.Outlined.Refresh else Icons.Outlined.SwapHoriz,
                    if (canReplace) "换一组推荐" else "调整推荐顺序",
                    Modifier.graphicsLayer { rotationZ = angle }) {
                    turns++
                    refresh()
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = maxWidth
            val gap = (width / 24).coerceIn(6.dp, 16.dp)
            val cell = (width - gap * 4) / 5
            val wide = if (picks.size >= 3) cell * 2 + gap else (width - gap * picks.size) / (picks.size + 1)
            val cornerPercent = 19
            val shape = RoundedCornerShape(cornerPercent)
            val size = with(LocalDensity.current) { (wide * .36f).toSp() }
            @Composable fun cover(index: Int, side: Dp) {
                val song = picks[index]
                key(song.scopeId) {
                    val track = rememberMusicRow(music, song)
                    val radius = side * cornerPercent / 100
                    val anchor = rememberSongCardAnchor(radius, radius)
                    MusicArtwork(track, Modifier.size(side).then(anchor.cardModifier).clip(shape)
                        .lucentClick(role = Role.Button) { play(picks, index, anchor.snapshot()) }
                        .semantics { contentDescription = "播放${track.title}，${track.artist}" })
                }
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Box(Modifier.size(wide).clip(shape)
                        .background(lerp(colors.surfaceContainerHigh, colors.primary, .065f))
                        .lucentClick(role = Role.Button, onClick = open)
                        .semantics { contentDescription = "查看新歌混音" }, contentAlignment = Alignment.Center) {
                        Text("新歌\n混音", fontWeight = reviewWeight(FontWeight.Black), letterSpacing = 0.sp,
                            fontSize = size, lineHeight = size * 1.12f, color = colors.primary, maxLines = 2,
                            modifier = Modifier.clearAndSetSemantics {})
                    }
                    if (picks.size < 3) {
                        repeat(picks.size) { cover(it, wide) }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                            cover(0, cell)
                            cover(1, cell)
                        }
                        cover(2, wide)
                    }
                }
                val remaining = picks.size - 3
                if (remaining == 1) {
                    RecentSong(rememberMusicRow(music, picks.last()), cardBackdrop, Modifier.fillMaxWidth()) { origin ->
                        play(picks, 3, origin)
                    }
                } else if (remaining > 1) {
                    val side = (width - gap * (remaining - 1)) / remaining
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        repeat(remaining) { cover(it + 3, side) }
                    }
                }
            }
        }
    }
}
