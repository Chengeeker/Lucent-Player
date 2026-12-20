package com.lucent.player

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chengeeker.lucent.LocalLucentStyle
import dev.chengeeker.lucent.LucentAction
import dev.chengeeker.lucent.LucentCard
import dev.chengeeker.lucent.LucentRow
import dev.chengeeker.lucent.LucentBackdrop
import dev.chengeeker.lucent.LucentEmpty
import dev.chengeeker.lucent.LucentTokens
import dev.chengeeker.lucent.lucentClick
import dev.chengeeker.lucent.review.LocalContentTop
import dev.chengeeker.lucent.review.hapticClick
import dev.chengeeker.lucent.review.reviewWeight
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun MusicHome(
    grid: LazyGridState, bottom: Dp, music: LucentPlayerMusicPlayback, mix: List<MusicTrack>,
    recent: List<MusicTrack>, library: MusicCatalog, error: String?, retry: () -> Unit,
    play: (List<MusicTrack>, Int, SongCardOrigin?) -> Unit, openGroup: (String) -> Unit, openSection: (MusicSection) -> Unit,
    suggestions: List<MusicTrack>, refreshSuggestions: () -> Unit, shuffle: (List<MusicTrack>) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val top = LocalContentTop.current
        val availableHeight = maxHeight - top
        val wide = maxWidth >= 700.dp || (maxWidth >= 540.dp && maxWidth > availableHeight)
        // Reserve the floating player's space even before playback, so the artwork stays put on tap.
        val heroHeight = availableHeight - WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() - 166.dp
        val padding = if (wide) 28.dp else 18.dp
        val tile = (maxWidth / (if (wide) 5.6f else 2.6f)).coerceIn(120.dp, 180.dp)
        val shelfWidth = maxWidth.coerceAtMost(1120.dp) - padding * 2
        val recentCards = recent.size == 1 || (wide && recent.size == 2)
        // Four suggestions leave a single song row under the three-cover mosaic.
        val cardBackdrop = musicCardBackdrop(recentCards || suggestions.size == 4)
        LazyVerticalGrid(
            columns = GridCells.Fixed(1), state = grid, modifier = Modifier.widthIn(max = 1120.dp).fillMaxSize(),
            contentPadding = PaddingValues(top = top, bottom = bottom), verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item(key = "welcome") {
                Box(Modifier.padding(start = padding, end = padding, top = if (heroHeight < 120.dp) 4.dp else 12.dp)) {
                    MusicWelcome(wide, heroHeight + 16.dp, library.tracks.isNotEmpty(), openGroup) { shuffle(library.tracks) }
                }
            }
            if (library.tracks.isEmpty()) {
                item(key = "empty") {
                    LucentEmpty(if (error == null) "暂无音乐" else "无法读取音乐",
                        error ?: "请检查音乐文件夹规则，或将歌曲添加到本机后刷新。", Icons.Outlined.LibraryMusic,
                        action = { LucentAction("刷新", retry, icon = Icons.Outlined.Refresh) })
                }
                return@LazyVerticalGrid
            }
            if (error != null) item { MusicScanError(error, retry) }
            item(key = "recommendations") {
                Row(Modifier.fillMaxWidth().padding(horizontal = padding),
                    horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        MusicSuggestions(music, suggestions, play, { openGroup(SUGGESTIONS_KEY) }, refreshSuggestions,
                            canReplace = canReplaceSuggestions(library.recentlyAdded, suggestions), cardBackdrop = cardBackdrop)
                    }
                    if (wide && mix.isNotEmpty()) Box(Modifier.weight(1f)) {
                        DailyMixHero(music, mix, heroHeight.coerceAtMost(412.dp), 0.dp, play, shuffle) { openGroup(MIX_KEY) }
                    }
                }
            }
            if (recent.isNotEmpty()) item(key = "recent") {
                MusicShelf("再听一遍", padding, { openGroup(HISTORY_KEY) }, "查看全部最近播放") {
                    itemsIndexed(recent.take(12), key = { _, song -> song.url }) { index, song ->
                        val track = rememberMusicRow(music, song)
                        if (recentCards) {
                            val width = if (recent.size == 1) shelfWidth else (shelfWidth - 14.dp) / 2
                            RecentSong(track, cardBackdrop, Modifier.width(width)) { origin -> play(recent, index, origin) }
                        } else {
                            val width = if (recent.size == 2) (shelfWidth - 14.dp) / 2 else tile * .82f
                            val anchor = rememberSongCardAnchor(collectionRadius, collectionRadius)
                            MusicTile(track, track.title, track.artist, Modifier.width(width).then(anchor.cardModifier),
                                artworkModifier = anchor.artworkModifier) {
                                play(recent, index, anchor.snapshot())
                            }
                        }
                    }
                }
            }
            if (!wide && mix.isNotEmpty()) item(key = "mix") {
                DailyMixHero(music, mix, heroHeight, padding, play, shuffle) { openGroup(MIX_KEY) }
            }
            item(key = "albums") {
                MusicShelf("专辑", padding, { openSection(MusicSection.ALBUMS) }) {
                    items(library.albums.take(12), key = { it.key }) { album ->
                        MusicTile(rememberMusicRow(music, album.tracks.first()), album.title, album.subtitle,
                            Modifier.width(tile)) { openGroup(album.key) }
                    }
                }
            }
            item(key = "artists") {
                MusicShelf("歌手", padding, { openSection(MusicSection.ARTISTS) }) {
                    items(library.artists.take(16), key = { it.key }) { artist ->
                        MusicTile(rememberGroupCover(music, artist), artist.title, artist.subtitle,
                            Modifier.width(tile)) { openGroup(artist.key) }
                    }
                }
            }
            item(key = "browse-by-tag") {
                Row(Modifier.fillMaxWidth().padding(horizontal = padding), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (category in listOf(MusicSection.GENRES, MusicSection.YEARS)) {
                        val icon = if (category == MusicSection.GENRES) Icons.Outlined.Category else Icons.Outlined.CalendarMonth
                        LucentCard(Modifier.weight(1f)) {
                            LucentRow(category.label, icon = icon, onClick = { openSection(category) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RecentSong(track: MusicTrack, backdrop: LucentBackdrop?, modifier: Modifier, onPlay: (SongCardOrigin?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val artworkRadius = 14.dp
    val anchor = rememberSongCardAnchor(LucentTokens.cardRadius, artworkRadius)
    MusicLibraryCard(backdrop, modifier.then(anchor.cardModifier)) {
        Row(Modifier.fillMaxWidth().lucentClick(role = Role.Button) { onPlay(anchor.snapshot()) }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MusicArtwork(track, Modifier.size(56.dp).then(anchor.artworkModifier).clip(RoundedCornerShape(artworkRadius)))
            Column(Modifier.weight(1f)) {
                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
            }
            Icon(Icons.Rounded.PlayArrow, "播放", Modifier.size(36.dp).padding(4.dp), tint = colors.primary)
        }
    }
}

@Composable
private fun MusicShelf(
    title: String, padding: Dp, open: () -> Unit, allLabel: String = "查看全部$title",
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = padding).heightIn(min = 48.dp)
            .lucentClick(role = Role.Button, onClick = open).padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                fontWeight = reviewWeight(FontWeight.Bold))
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, allLabel, tint = MaterialTheme.colorScheme.primary)
        }
        LazyRow(contentPadding = PaddingValues(horizontal = padding),
            horizontalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable
private fun DailyMixHero(
    music: LucentPlayerMusicPlayback, mix: List<MusicTrack>, heroHeight: Dp, padding: Dp,
    play: (List<MusicTrack>, Int, SongCardOrigin?) -> Unit, shuffle: (List<MusicTrack>) -> Unit, open: () -> Unit,
) {
    val covers = remember(mix) { mixCoverSongs(mix) }
    val lead = rememberMusicRow(music, covers.first())
    val theme = MaterialTheme.colorScheme
    val dark = theme.surface.luminance() < .5f
    val motion = LocalLucentStyle.current.motion
    val bytes = lead.artwork
    var palette by remember(lead.scopeId, bytes, dark) {
        mutableStateOf(bytes?.let { MusicArtworkPaletteCache.cached(lead.scopeId, it, dark) })
    }
    LaunchedEffect(lead.scopeId, bytes, dark) {
        if (bytes != null && palette == null) palette = MusicArtworkPaletteCache.getOrPrepare(lead.scopeId, bytes, dark)
    }
    val colors = palette ?: theme
    val accent by animateColorAsState(colors.primary, tween(if (motion) 320 else 0), label = "mix-accent")
    val button by animateColorAsState(colors.tertiaryContainer, tween(if (motion) 320 else 0), label = "mix-button")
    val headline: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val control = if (maxWidth >= 344.dp) 78.dp else 64.dp
            val size = with(LocalDensity.current) { ((maxWidth - control - 16.dp) / 4.15f).toSp().value.coerceIn(22f, 54f).sp }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).lucentClick(role = Role.Button, onClick = open)
                    .padding(vertical = 6.dp)) {
                    Text("今日混音", Modifier.semantics { heading() }, fontSize = size, lineHeight = size * 1.2f,
                        letterSpacing = (-1).sp, fontWeight = reviewWeight(FontWeight.Black), color = accent, maxLines = 1)
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${mix.size} 首 · ${dailyMixSummary(mix.size)}", style = MaterialTheme.typography.bodyMedium, color = theme.onSurfaceVariant)
                        Icon(Icons.Rounded.ChevronRight, "查看今日混音", Modifier.size(20.dp), tint = theme.onSurfaceVariant)
                    }
                }
                FilledIconButton(onClick = hapticClick { shuffle(mix) }, modifier = Modifier.size(control),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = button, contentColor = colors.onTertiaryContainer)) {
                    Icon(Icons.Rounded.Shuffle, "随机播放今日混音", Modifier.size(control * .43f))
                }
            }
        }
    }
    val compact = heroHeight < 374.dp
    val art: @Composable () -> Unit = {
        val maxArt = (heroHeight - (if (compact) 104.dp else 146.dp)) * 1.32f
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.widthIn(max = maxArt.coerceIn(216.dp, 480.dp))) {
                MixCollage(music, lead, covers, accent) { song, origin -> play(mix, mix.indexOf(song), origin) }
            }
        }
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = padding), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(top = if (compact) 2.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 22.dp)) {
            headline()
            art()
        }
    }
}

// Clip the art itself, so the photograph inside the diagonal capsule stays upright.
private val diagonalCover = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    moveTo(.10f*w, .42f*h)
    lineTo(.42f*w, .10f*h)
    cubicTo(.55f*w, -.03f*h, .77f*w, -.03f*h, .90f*w, .10f*h)
    cubicTo(1.03f*w, .23f*h, 1.03f*w, .45f*h, .90f*w, .58f*h)
    lineTo(.58f*w, .90f*h)
    cubicTo(.45f*w, 1.03f*h, .23f*w, 1.03f*h, .10f*w, .90f*h)
    cubicTo(-.03f*w, .77f*h, -.03f*w, .55f*h, .10f*w, .42f*h)
    close()
}

private val flowerCover = GenericShape { size, _ ->
    for (step in 0..144) {
        val angle = step * PI / 72
        val r = .465f + .033f * cos(9 * angle).toFloat()
        val x = size.width * (.5f + r * cos(angle).toFloat())
        val y = size.height * (.5f + r * sin(angle).toFloat())
        if (step == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

@Composable
private fun MixCollage(
    music: LucentPlayerMusicPlayback, lead: MusicTrack, covers: List<MusicTrack>, accent: Color,
    onSong: (MusicTrack, SongCardOrigin?) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1.32f)) {
        val width = maxWidth
        val height = maxHeight
        Canvas(Modifier.fillMaxSize()) {
            fun star(x: Float, y: Float, radius: Float) {
                val cx = size.width * x
                val cy = size.height * y
                val r = size.width * radius
                drawPath(Path().apply {
                    moveTo(cx, cy - r)
                    quadraticTo(cx, cy, cx + r, cy)
                    quadraticTo(cx, cy, cx, cy + r)
                    quadraticTo(cx, cy, cx - r, cy)
                    quadraticTo(cx, cy, cx, cy - r)
                    close()
                }, accent)
            }
            star(.305f, .11f, .038f)
            star(.66f, .84f, .032f)
            star(.11f, .52f, .023f)
            if (covers.size < 3) star(.87f, .33f, .06f)
            if (covers.size < 2) star(.19f, .7f, .055f)
        }
        @Composable fun cover(
            index: Int, x: Float, y: Float, fraction: Float, cornerPercent: Int,
            shape: Shape = RoundedCornerShape(cornerPercent), rotation: Float = 0f,
        ) {
            val song = covers.getOrNull(index) ?: return
            val track = if (index == 0) lead else rememberMusicRow(music, song)
            val side = (width * fraction).coerceAtLeast(48.dp)
            // The transition uses the rounded envelope of the capsule and flower.
            val radius = side * cornerPercent / 100
            val anchor = rememberSongCardAnchor(radius, radius)
            MusicArtwork(track, Modifier.offset(x = width * x - side / 2, y = height * y - side / 2)
                .size(side).graphicsLayer { rotationZ = rotation }.then(anchor.cardModifier).clip(shape)
                .lucentClick(role = Role.Button) { onSong(song, anchor.snapshot()) }
                .semantics { contentDescription = "播放${track.title}，${track.artist}" })
        }
        if (covers.size == 1) cover(0, .5f, .5f, .65f, 34, diagonalCover)
        else cover(0, .51f, .42f, .505f, 34, diagonalCover)
        cover(1, .155f, .802f, .244f, 26, rotation = -15f)
        cover(2, .85f, .73f, .30f, 50, flowerCover)
        cover(3, .112f, .205f, .205f, 50, CircleShape)
        cover(4, .90f, .235f, .172f, 50, CircleShape)
    }
}

private val collectionRadius = 18.dp
internal val musicCollectionCover = RoundedCornerShape(collectionRadius)

@Composable
internal fun MusicTile(
    track: MusicTrack, title: String, subtitle: String, modifier: Modifier,
    artworkModifier: Modifier = Modifier, open: () -> Unit,
) {
    Column(modifier.clip(musicCollectionCover).lucentClick(role = Role.Button, onClick = open)
        .padding(bottom = 6.dp)) {
        MusicArtwork(track, Modifier.fillMaxWidth().aspectRatio(1f).then(artworkModifier).clip(musicCollectionCover))
        Spacer(Modifier.height(9.dp))
        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
            fontWeight = reviewWeight(FontWeight.SemiBold))
        Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun MusicArtwork(track: MusicTrack, modifier: Modifier) {
    if (track.artwork != null) {
        GreenMusicCover(track, modifier, 0.dp, fadeArtwork = LocalLucentStyle.current.motion, recordFallback = true)
        return
    }
    MusicFallbackArtwork(track, modifier)
}

@Composable
internal fun MusicFallbackArtwork(track: MusicTrack, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val (paper, ink) = when (Math.floorMod(track.album.ifBlank { track.title }.hashCode(), 3)) {
        0 -> colors.primaryContainer to colors.primary
        1 -> colors.secondaryContainer to colors.secondary
        else -> colors.tertiaryContainer to colors.tertiary
    }
    Canvas(modifier.background(paper)) {
        val unit = size.minDimension
        drawCircle(ink, unit * .385f)
        repeat(5) { drawCircle(paper.copy(alpha = .24f), unit * (.21f + it * .035f), style = Stroke(unit * .006f)) }
        drawCircle(paper, unit * .149f)
        drawCircle(ink, unit * .035f)
    }
}
