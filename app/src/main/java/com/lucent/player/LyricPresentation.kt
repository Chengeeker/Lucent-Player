package com.lucent.player

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chengeeker.lucent.review.hapticClick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val LocalOpenLyrics = staticCompositionLocalOf<() -> Unit> { {} }
internal val LocalOpenLyricDirectory = staticCompositionLocalOf<() -> Unit> { {} }

@Composable
internal fun PlayerTheme(scheme: ColorScheme, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalContentColor provides scheme.onSurface, content = content)
    }
}

/** DocumentsUI can lock the player, which disposes the full player and all of its sheets. */
@Composable
internal fun SongLyricHost(
    app: AlbumApplication, prefs: AlbumPreferences, locked: Boolean, content: @Composable () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val show = remember { { open = true } }
    var pendingFolder by rememberSaveable { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(remember { LocalFolderPicker() }) { pendingFolder = it }
    val chooseFolder: () -> Unit = remember(picker, locked) {
        {
            if (!locked) runCatching { picker.launch(null) }.onFailure {
                Toast.makeText(app, "无法打开目录选择器", Toast.LENGTH_SHORT).show()
            }
        }
    }
    LaunchedEffect(locked, pendingFolder) {
        if (locked) return@LaunchedEffect
        val folder = pendingFolder ?: return@LaunchedEffect
        pendingFolder = null
        runCatching { prefs.lyricOptions.useDirectory(app, folder) }
            .onSuccess { app.music.reloadLyrics() }
            .onFailure { Toast.makeText(app, "无法保留该目录的读取权限，请重新选择。", Toast.LENGTH_SHORT).show() }
    }
    CompositionLocalProvider(
        LocalOpenLyrics provides show,
        LocalOpenLyricDirectory provides chooseFolder,
        LocalLyricsLocked provides locked,
    ) {
        content()
        if (open) {
            val state by app.music.state.collectAsState()
            val track = state.current
            if (track != null) SongLyricDialog(app, track, prefs) { open = false }
            else SideEffect { open = false }
        }
    }
}

/** Smooth normal player ticks only. Never sweep backwards over a freshly selected line. */
@Composable
internal fun karaokeClock(position: Long, motion: Boolean): Float {
    val target = position.toFloat()
    if (!motion) return target
    val time = remember { Animatable(target) }
    LaunchedEffect(position) {
        if (target - time.value in 0f..800f) time.animateTo(target, tween(220, easing = LinearEasing))
        else time.snapTo(target)
    }
    return time.value.takeIf { target - it in 0f..800f } ?: target
}

internal fun immersiveLyricScheme(base: ColorScheme): ColorScheme {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(base.primary.toArgb(), hsv)
    val hue = hsv[0]
    val top = Color.hsv(hue, .64f, .39f)
    val bottom = Color.hsv((hue + 349f) % 360f, .86f, .31f)
    return darkColorScheme(
        background = bottom, surface = bottom, primaryContainer = Color.hsv(hue, .71f, .55f),
        onSurface = Color.White, onSurfaceVariant = Color(0xFFE6E6F1), primary = Color(0xFFFFE4AC),
        onPrimary = top, secondaryContainer = top, onSecondaryContainer = Color.White,
    )
}

@Composable
internal fun MusicLyrics.lyricAccent(line: MusicLyricLine, colorful: Boolean, immersive: Boolean): Color {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < .45f
    if (!line.marks.hasAccent) return scheme.primary
    if (!colorful) return if (immersive) scheme.onSurface else scheme.primary
    val raw = line.marks.color?.let { Color(it) }
    if (raw != null) {
        return if (dark && raw.luminance() < .4f || !dark && raw.luminance() > .24f)
            lerp(raw, scheme.onSurface, .58f) else raw
    }
    val singer = line.marks.singer
    if (singer.isBlank()) return scheme.primary
    val index = singerOrder[singer] ?: return scheme.primary
    return when (index % 4) {
        0 -> if (dark) Color(0xFFB7E6FF) else Color(0xFF15599B)
        1 -> if (dark) Color(0xFFFFC3DC) else Color(0xFF963469)
        2 -> if (dark) Color(0xFFFFE4A8) else Color(0xFF865006)
        else -> if (dark) Color(0xFFA7F6E5) else Color(0xFF00695F)
    }
}

@Composable
internal fun LyricHints(line: MusicLyricLine, options: LyricOptions, centered: Boolean, accent: Color) {
    val marks = line.marks
    if (marks == LyricMarks.Empty) return
    val align = if (centered) TextAlign.Center else TextAlign.Start
    if (options.annotations) {
        val caption = remember(marks) { listOf(marks.section, marks.singer, marks.chords,
            marks.melody.takeIf { it.isNotBlank() }?.let { "♪ $it" }.orEmpty())
            .filter { it.isNotBlank() }.joinToString("   ·   ") }
        if (caption.isNotBlank()) Text(caption, Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold, color = accent, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (options.pronunciation && marks.pronunciation.isNotBlank())
        Text(marks.pronunciation, Modifier.fillMaxWidth(), textAlign = align,
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

internal fun interludeProgress(lines: List<MusicLyricLine>, time: Long): Float? {
    if (time < 0L || lines.isEmpty()) return null
    val index = lines.lyricAnchor(time) + 1
    val start = lines.interludeStartBefore(index) ?: return null
    val next = lines[index].timeMs
    if (time !in start until next) return null
    return (time - start).toFloat() / (next - start)
}

@Composable
internal fun LyricToolbar(
    lyrics: MusicLyrics, features: LyricDisplayFeatures, time: Long, prefs: AlbumPreferences,
    compact: Boolean, manage: () -> Unit,
) {
    val opts = prefs.lyricOptions
    val colors = MaterialTheme.colorScheme
    val next = opts.pictureSwitchTarget
    val translated = features.hasTranslation
    val progress = if (features.hasInterlude && opts.interlude) interludeProgress(lyrics.lines, time) else null
    val source = lyrics.lyricSourceLabel("导入歌词")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
            .clickable(onClick = hapticClick(manage)).padding(horizontal = 8.dp),
            contentAlignment = Alignment.CenterStart) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.Lyrics, "管理本曲歌词", Modifier.size(17.dp), tint = colors.onSurfaceVariant)
                Text(if (progress == null) source else "${instrumentalLabel(lyrics.lines, time)} · $source",
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant,
                    style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium)
            }
            if (progress != null) LinearProgressIndicator(progress = { progress },
                modifier = Modifier.align(Alignment.BottomStart).padding(bottom = 4.dp).fillMaxWidth().height(3.dp),
                color = colors.primary)
        }
        if (lyrics.hasText) IconButton(onClick = hapticClick { opts.setMode(next) }) {
            Icon(if (next == LyricStyle.PICTURE) Icons.Outlined.Image else Icons.Outlined.ViewList,
                "切换到${next.resolved(prefs.pureMusic).label}歌词", Modifier.size(21.dp))
        }
        if (translated) IconButton(onClick = hapticClick { prefs.updateMusicShowTranslation(!prefs.musicShowTranslation) }) {
            Icon(Icons.Outlined.Translate, if (prefs.musicShowTranslation) "隐藏译文" else "显示译文",
                Modifier.size(21.dp), tint = if (prefs.musicShowTranslation) colors.primary else colors.onSurfaceVariant.copy(.6f))
        }
    }
}

internal fun pictureLyricTextStyle(size: Int, weight: Int) = TextStyle(
    fontSize = size.sp, lineHeight = (size * 1.3f).sp, fontWeight = FontWeight(weight),
    color = Color.White, textAlign = TextAlign.Center,
)

// Fade in above the measured text block rather than at a fixed fraction of the image.
// On narrow screens the block can scroll all the way to the top of a light cover.
private fun Modifier.pictureLyricBackdrop() = drawWithCache {
    val fade = 48.dp.toPx()
    val height = size.height + fade
    val gradient = Brush.verticalGradient(
        0f to Color.Transparent, (fade / height).coerceAtMost(.99f) to Color(0xC2101B2D),
        1f to Color(0xF70C1726), startY = -fade, endY = size.height,
    )
    onDrawBehind { drawRect(gradient, topLeft = Offset(0f, -fade), size = Size(size.width, height)) }
}

@Composable
private fun PictureImportError() {
    TextButton(onClick = hapticClick(LocalOpenLyrics.current)) {
        Text("配图无法读取，点此管理配图", color = Color.White, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun PictureLyrics(
    track: MusicTrack, lyrics: MusicLyrics, time: Long, duration: Long, prefs: AlbumPreferences,
    modifier: Modifier, seek: (Long) -> Unit,
) {
    val bytes = lyrics.picture ?: track.artwork
    // Reset synchronously when the bytes change, including while the next song's image is being read.
    var art by remember(bytes) { mutableStateOf<ImageBitmap?>(null) }
    var decoding by remember(bytes) { mutableStateOf(bytes != null) }
    LaunchedEffect(bytes) {
        art = withContext(Dispatchers.Default) { decodeMusicArtwork(bytes) }
        decoding = false
    }
    val current = lyrics.lines.lyricAnchor(time)
    val line = lyrics.lines.getOrNull(current)?.takeIf { it.singingAt(time) }
    val words = remember(lyrics.lines, line, duration, prefs.musicLyricKaraoke) {
        if (line != null) musicKaraokeWords(lyrics.lines, current, duration, prefs.musicLyricKaraoke)
        else emptyList()
    }
    val position = karaokeClock(time, prefs.style.motion && words.isNotEmpty())
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, maxHeight, 540.dp)
        val small = side < 230.dp
        val textSize = prefs.musicLyricsFontSize
        val imageOnly = lyrics.isPictureOnly
        val frame = if (imageOnly) Modifier.fillMaxSize()
            else Modifier.size(side).clip(RoundedCornerShape(if (small) 14.dp else 22.dp)).background(Color(0xFF112137))
        Box(frame, contentAlignment = if (imageOnly) Alignment.Center else Alignment.BottomCenter) {
            val bitmap = art
            when {
                bitmap != null -> Image(bitmap, if (imageOnly) "本曲图片歌词" else null,
                    Modifier.fillMaxSize(), contentScale = if (imageOnly) ContentScale.Fit else ContentScale.Crop)
                !imageOnly -> MusicArtwork(track, Modifier.fillMaxSize())
                decoding -> CircularProgressIndicator(Modifier.size(24.dp))
                else -> PictureImportError()
            }
            if (!imageOnly) {
                key(track.scopeId, lyrics.source, current) {
                    Column(Modifier.fillMaxWidth().pictureLyricBackdrop().verticalScroll(rememberScrollState())
                        .padding(horizontal = if (small) 10.dp else 18.dp, vertical = if (small) 8.dp else 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(if (small) 3.dp else 8.dp)) {
                        if (lyrics.picture != null && !decoding && bitmap == null) PictureImportError()
                        if (line == null) {
                            Text(if (lyrics.isTimed) instrumentalLabel(lyrics.lines, time)
                                else lyrics.plain.ifBlank { "暂无歌词，可在下方导入" },
                                style = pictureLyricTextStyle(textSize, prefs.musicLyricsWeight))
                        } else {
                            val accent = if (!line.marks.hasAccent)
                                Color(0xFFFFD994) else lyrics.lyricAccent(line, prefs.lyricOptions.color, true)
                            LyricHints(line, prefs.lyricOptions, true, accent)
                            Box(Modifier.clickable(onClick = hapticClick { seek(line.timeMs) })) {
                                KaraokeMusicLine(line.text, words, position, textSize, prefs.musicLyricsWeight, true,
                                    if (words.isEmpty() && line.marks.hasAccent) accent else Color.White, accent)
                            }
                            if (prefs.lyricOptions.harmony && line.marks.harmony.isNotBlank())
                                Text(line.marks.harmony, color = accent, textAlign = TextAlign.Center, fontSize = (textSize * .64f).sp)
                            if (line.translation.isNotBlank()) Text(line.translation, textAlign = TextAlign.Center,
                                color = Color(0xFFE2EFF9), fontSize = (textSize * .66f).sp, lineHeight = (textSize * .9f).sp)
                            if (!small && lyrics.lines.size > 1) {
                                val steps = minOf(lyrics.lines.size, 8)
                                val active = current * (steps - 1) / lyrics.lines.lastIndex
                                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    repeat(steps) { i -> Box(Modifier.size(12.dp, 3.dp)
                                        .background(if (i == active) accent else Color.White.copy(.32f), RoundedCornerShape(50))) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
