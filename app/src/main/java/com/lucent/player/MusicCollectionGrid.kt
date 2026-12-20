package com.lucent.player

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.*
import dev.chengeeker.lucent.review.ReviewAlertDialog
import dev.chengeeker.lucent.review.ReviewHapticKind
import dev.chengeeker.lucent.review.hapticClick
import dev.chengeeker.lucent.review.reviewHaptic
import dev.chengeeker.lucent.review.reviewWeight

@Composable
internal fun MusicCollectionGrid(
    grid: LazyGridState, bottom: Dp, music: LucentPlayerMusicPlayback, prefs: AlbumPreferences,
    section: MusicSection?, groups: List<MusicGroup>?, group: MusicGroup?, tracks: List<MusicTrack>,
    searching: Boolean, query: String, pending: Boolean, error: String?, retry: () -> Unit,
    currentId: String?, showPlayNext: Boolean, selecting: Boolean, selected: List<String>,
    onSelect: (String) -> Unit, onAudio: (List<MusicTrack>, Int) -> Unit,
    onPlayAlbum: (List<MusicTrack>) -> Unit, onShuffle: (List<MusicTrack>) -> Unit, openGroup: (String) -> Unit,
) {
    if (groups == null && tracks.isEmpty() && error == null) {
        when {
            searching && query.isEmpty() -> MusicBrowserMessage("搜索本机音乐", "输入歌名、歌手、专辑或文件名。")
            searching && pending -> MusicBrowserMessage("正在搜索", busy = true)
            searching -> MusicBrowserMessage("没有匹配的歌曲", "试试更短的关键词或其他写法。")
            section == MusicSection.FAVORITES -> MusicBrowserMessage("还没有收藏", "轻点歌曲旁的爱心，就能在这里找到它。")
            section == MusicSection.RECENT || group?.key == HISTORY_KEY ->
                MusicBrowserMessage("暂无播放记录", if (prefs.recentSongs.isEmpty()) "这里会显示最近听过的 100 首歌曲。"
                    else "最近听过的歌曲不在当前曲库中。")
            group?.key == TOP_KEY -> MusicBrowserMessage("还没有常听的歌曲",
                if (prefs.playCounts.isEmpty()) "听满 30 秒记一次。不到 1 分钟的歌曲，听满一半记一次。"
                else "有播放次数的歌曲不在当前曲库中。")
            else -> MusicBrowserMessage("没有可用的歌曲", "请检查媒体库中的文件夹规则。", onRefresh = retry)
        }
        return
    }
    val folders = section == MusicSection.FOLDERS
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = when {
            folders -> GridCells.Adaptive(280.dp)
            groups != null -> GridCells.Adaptive(132.dp)
            else -> GridCells.Fixed(if (maxWidth >= 780.dp) 2 else 1)
        }
        LazyVerticalGrid(
            columns = columns, state = grid, modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(if (groups != null) 12.dp else 3.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottom),
        ) {
            item(key = "heading", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    if (error != null) MusicScanError(error, retry)
                    if (group != null && tracks.isNotEmpty() && group.key != HISTORY_KEY && group.key != TOP_KEY) {
                        MusicGroupHeading(group, music, onAudio, onPlayAlbum, onShuffle, selecting)
                    } else if (groups == null && tracks.isNotEmpty()) {
                        MusicQueueActions(
                            tracks, prefs, if (group?.key == HISTORY_KEY) MusicSection.RECENT else section,
                            searching && query.isEmpty(), group?.key == TOP_KEY, selecting, onShuffle,
                        )
                    } else if (groups != null) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${groups.size} ${when (section) {
                                MusicSection.ARTISTS -> "位歌手"
                                MusicSection.FOLDERS -> "个文件夹"
                                MusicSection.GENRES -> "种流派"
                                MusicSection.YEARS -> "个年份"
                                else -> "张专辑"
                            }}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
                            MusicSortMenu(prefs)
                        }
                    }
                }
            }
            if (groups != null) {
                items(groups, key = { it.key }) { item ->
                    val cover = rememberMusicRow(music, item.tracks.first())
                    if (folders) {
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainer)
                            .lucentClick(role = Role.Button) { openGroup(item.key) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            MusicArtwork(cover, Modifier.size(54.dp).clip(RoundedCornerShape(12.dp)))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                                Text(item.subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                            Text("${item.tracks.size} 首", style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                        MusicTile(cover, item.title, item.subtitle, Modifier.fillMaxWidth(),
                            round = section == MusicSection.ARTISTS) { openGroup(item.key) }
                    }
                }
            } else itemsIndexed(tracks, key = { _, track -> track.url }) { position, song ->
                MusicSongRow(music, prefs, song, song.scopeId == currentId, selecting,
                    selecting && song.url in selected, showPlayNext,
                    playCount = if (group?.key == TOP_KEY) prefs.playCounts[song.url] else null,
                    onSelect = { onSelect(song.url) }, onPlay = { onAudio(tracks, position) })
            }
        }
    }
}

@Composable
internal fun MusicScanError(error: String, retry: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(error, Modifier.weight(1f), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        LucentAction("重试", retry, primary = false)
    }
}

@Composable
private fun MusicGroupHeading(
    group: MusicGroup, music: LucentPlayerMusicPlayback, play: (List<MusicTrack>, Int) -> Unit,
    playAlbum: (List<MusicTrack>) -> Unit, shuffle: (List<MusicTrack>) -> Unit, selecting: Boolean,
) {
    val artist = group.key.startsWith("artist:")
    val subtitle = if (artist || group.key.startsWith("genre:") || group.key.startsWith("year:"))
        group.subtitle else "${group.subtitle} · ${group.tracks.size} 首"
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        MusicArtwork(rememberMusicRow(music, group.tracks.first()),
            Modifier.size(96.dp).clip(if (artist) CircleShape else RoundedCornerShape(22.dp)))
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            if (!selecting) Row(verticalAlignment = Alignment.CenterVertically) {
                FilledIconButton(onClick = hapticClick {
                    // MusicCatalog already orders album tracks by disc and track number.
                    if (group.key.startsWith("album:")) playAlbum(group.tracks) else play(group.tracks, 0)
                }, modifier = Modifier.size(54.dp)) {
                    Icon(Icons.Rounded.PlayArrow, "播放全部", Modifier.size(30.dp))
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalIconButton(onClick = hapticClick { shuffle(group.tracks) },
                    modifier = Modifier.size(54.dp)) { Icon(Icons.Rounded.Shuffle, "随机播放") }
            }
        }
    }
}

@Composable
private fun MusicQueueActions(
    tracks: List<MusicTrack>, prefs: AlbumPreferences, section: MusicSection?, recentSearch: Boolean,
    top: Boolean, selecting: Boolean, shuffle: (List<MusicTrack>) -> Unit,
) {
    var clearing by remember(top, section, recentSearch) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (recentSearch) "最近播放" else "${tracks.size} 首", Modifier.weight(1f).padding(start = 6.dp),
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!selecting) {
            FilledTonalButton(
                onClick = hapticClick { shuffle(tracks) },
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Icon(Icons.Rounded.Shuffle, null, Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("随机播放")
            }
            if (top || section == MusicSection.RECENT || recentSearch) {
                TextButton(onClick = hapticClick { clearing = true },
                    modifier = Modifier.heightIn(min = 48.dp).semantics {
                        contentDescription = if (top) "清空播放次数" else "清空最近播放"
                    }) { Text("清空") }
            } else if (section != null) MusicSortMenu(prefs)
        }
    }
    if (clearing) ClearMusicHistoryDialog(prefs, top) { clearing = false }
}

@Composable
internal fun ClearMusicHistoryDialog(prefs: AlbumPreferences, top: Boolean, dismiss: () -> Unit) {
    if (LocalLyricsLocked.current) return
    ReviewAlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (top) "清空播放次数？" else "清空最近播放？") },
        text = { Text(if (top) "清除本机所有歌曲的播放次数，保留最近播放和收藏。"
            else "只清除本机的最近播放，播放次数、歌曲文件、收藏和当前队列会保留。") },
        confirmButton = { LucentAction("清空", {
            if (top) prefs.clearPlayCounts() else prefs.clearRecentSongs()
            dismiss()
        }, primary = false) },
        dismissButton = { LucentAction("取消", dismiss, primary = false) },
    )
}

@Composable
private fun MusicSortMenu(prefs: AlbumPreferences) {
    var expanded by remember { mutableStateOf(false) }
    val sort = prefs.librarySort(LibraryTab.MUSIC)
    Box {
        LucentIcon(Icons.AutoMirrored.Outlined.Sort, "排序方式") { expanded = true }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            LibraryTab.MUSIC.sortModes.forEach { mode ->
                DropdownMenuItem(
                    text = { Text("按${mode.label}") },
                    trailingIcon = if (sort.mode != mode) null else ({
                        Icon(if (sort.descending) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward,
                            if (sort.descending) "降序" else "升序")
                    }),
                    onClick = hapticClick { prefs.updateLibrarySort(LibraryTab.MUSIC, mode); expanded = false },
                )
            }
        }
    }
}

@Composable
private fun MusicSongRow(
    music: LucentPlayerMusicPlayback, prefs: AlbumPreferences, song: MusicTrack, current: Boolean,
    selecting: Boolean, checked: Boolean, showPlayNext: Boolean, playCount: Int?,
    onSelect: () -> Unit, onPlay: () -> Unit,
) {
    val context = LocalContext.current
    val track = rememberMusicRow(music, song)
    val colors = MaterialTheme.colorScheme
    val longPress = reviewHaptic(ReviewHapticKind.LONG_PRESS)
    val background = when {
        checked -> colors.primaryContainer
        current && !selecting -> colors.secondaryContainer
        else -> colors.surfaceContainerLow
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(background)
        .then(if (selecting) Modifier.semantics { selected = checked } else Modifier)
        .combinedClickable(
            role = Role.Button, onClickLabel = if (selecting) "选择" else "播放",
            onClick = hapticClick(if (selecting) onSelect else onPlay),
            onLongClickLabel = "多选", onLongClick = { longPress(); onSelect() },
        ).padding(start = 10.dp, end = 4.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        MusicArtwork(track, Modifier.size(50.dp).clip(RoundedCornerShape(12.dp)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(if (prefs.musicListFilename) track.filename.ifBlank { track.title } else track.title,
                style = MaterialTheme.typography.bodyLarge, fontWeight = reviewWeight(FontWeight.Medium),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (current && !selecting) {
                    Icon(Icons.Rounded.GraphicEq, "当前歌曲", Modifier.size(17.dp), tint = colors.primary)
                    Spacer(Modifier.width(5.dp))
                }
                if (playCount != null) Text("$playCount 次 · ", style = MaterialTheme.typography.bodySmall,
                    color = colors.primary, maxLines = 1)
                Text(track.artist, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (selecting) {
            Icon(if (checked) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                if (checked) "已选" else "未选", Modifier.padding(12.dp))
        } else {
            FavoriteSongButton(track, prefs)
            if (showPlayNext && !current) IconButton(onClick = hapticClick {
                Toast.makeText(context, music.playNext(track), Toast.LENGTH_SHORT).show()
            }) { Icon(Icons.AutoMirrored.Outlined.PlaylistPlay, "下一首播放，${track.title}") }
        }
    }
}
