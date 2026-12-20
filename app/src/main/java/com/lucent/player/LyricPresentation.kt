package com.lucent.player

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.review.hapticClick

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

// A lyric file may request white on a pale cover, or dark ink on a dark cover.
// Adjust only the text. The controls and gradient always retain the player's palette.
internal fun ColorScheme.lyricInk(requested: Color): Color {
    val top = playerGradientTop.luminance()
    val bottom = surface.luminance()
    fun readable(color: Color): Boolean {
        val ink = color.luminance()
        fun contrast(paper: Float) = (maxOf(ink, paper) + .05f) / (minOf(ink, paper) + .05f)
        return minOf(contrast(top), contrast(bottom)) >= 4.5f
    }
    val opaque = requested.copy(alpha = 1f)
    if (readable(opaque)) return opaque
    for (step in 1..9) {
        val adjusted = lerp(opaque, onSurface, step / 10f)
        if (readable(adjusted)) return adjusted
    }
    return onSurface
}

@Composable
internal fun MusicLyrics.lyricAccent(line: MusicLyricLine, colorful: Boolean): Color {
    val scheme = MaterialTheme.colorScheme
    val marks = line.marks
    val requested = when {
        !colorful || !marks.hasAccent -> scheme.primary
        marks.color != null -> Color(marks.color)
        else -> {
            val dark = scheme.surface.luminance() < .5f
            when (singerOrder[marks.singer]?.rem(4)) {
                0 -> if (dark) Color(0xFFB7E6FF) else Color(0xFF15599B)
                1 -> if (dark) Color(0xFFFFC3DC) else Color(0xFF963469)
                2 -> if (dark) Color(0xFFFFE4A8) else Color(0xFF865006)
                3 -> if (dark) Color(0xFFA7F6E5) else Color(0xFF00695F)
                else -> scheme.primary
            }
        }
    }
    return remember(scheme, requested) { scheme.lyricInk(requested) }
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
        if (translated) IconButton(onClick = hapticClick { prefs.updateMusicShowTranslation(!prefs.musicShowTranslation) }) {
            Icon(Icons.Outlined.Translate, if (prefs.musicShowTranslation) "隐藏译文" else "显示译文",
                Modifier.size(21.dp), tint = if (prefs.musicShowTranslation) colors.primary else colors.onSurfaceVariant.copy(.6f))
        }
    }
}
