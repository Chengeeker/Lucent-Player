package com.lucent.player

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import dev.chengeeker.lucent.LucentHeader
import dev.chengeeker.lucent.review.GalleryMedia
import dev.chengeeker.lucent.review.ReviewGallery
import dev.chengeeker.lucent.review.hapticClick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal fun externalMediaKind(uri: Uri?, type: String?): MediaKind? {
    if (uri?.scheme != "content" || uri.authority.isNullOrBlank()) return null
    return when (type?.substringBefore('/')?.lowercase()) {
        "image" -> MediaKind.IMAGE
        "video" -> MediaKind.VIDEO
        "audio" -> MediaKind.AUDIO
        else -> null
    }
}

private data class IncomingMedia(val uri: Uri, val name: String, val mime: String, val kind: MediaKind)

@Composable
internal fun ExternalMediaScreen(intent: Intent, close: () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    var loading by remember(intent) { mutableStateOf(true) }
    val media by produceState<IncomingMedia?>(null, intent) {
        value = withContext(Dispatchers.IO) {
            val uri = intent.data?.takeIf { it.scheme == "content" && !it.authority.isNullOrBlank() } ?: return@withContext null
            val providedType = runCatching { resolver.getType(uri) }.getOrNull()
            val mime = providedType?.takeIf { externalMediaKind(uri, it) != null } ?: intent.type.orEmpty()
            val kind = externalMediaKind(uri, mime) ?: return@withContext null
            val name = runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "外部媒体"
            IncomingMedia(uri, name, mime, kind)
        }
        loading = false
    }
    BackHandler(onBack = close)
    val item = media
    if (item == null) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (loading) CircularProgressIndicator()
                else Text("无法打开此文件，请从来源应用重新打开。")
                TextButton(onClick = hapticClick(close)) { Text("返回") }
            }
        }
    } else if (item.kind == MediaKind.AUDIO) {
        ExternalAudioPlayer(item, close)
    } else {
        val url = item.uri.toString()
        val gallery = remember(item) {
            listOf(GalleryMedia(url, description = item.name,
                gif = item.mime.equals("image/gif", true) || item.name.endsWith(".gif", true),
                video = if (item.kind == MediaKind.VIDEO) url else ""))
        }
        ReviewGallery(gallery, start = 0, onClose = close)
    }
}

@Composable
private fun ExternalAudioPlayer(item: IncomingMedia, close: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(item.uri) {
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            setHandleAudioBecomingNoisy(true)
        }
    }
    var playing by remember(player) { mutableStateOf(false) }
    var failed by remember(player) { mutableStateOf(false) }
    var position by remember(player) { mutableLongStateOf(0L) }
    var duration by remember(player) { mutableLongStateOf(0L) }
    var scrub by remember(player) { mutableStateOf<Float?>(null) }
    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { failed = true }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        player.addListener(listener)
        lifecycle.addObserver(observer)
        player.setMediaItem(MediaItem.fromUri(item.uri))
        player.prepare()
        player.play()
        onDispose {
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player) {
        while (true) {
            duration = player.duration.coerceAtLeast(0)
            position = player.currentPosition.coerceIn(0, duration)
            delay(250)
        }
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        LucentHeader("音乐播放", onBack = close)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 440.dp).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(Icons.Outlined.MusicNote, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
                Text(item.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (failed) Text("播放失败，请重新打开文件。")
                else {
                    Slider(value = scrub ?: position.toFloat(), onValueChange = { scrub = it },
                        onValueChangeFinished = {
                            scrub?.let { player.seekTo(it.toLong()) }
                            scrub = null
                        }, valueRange = 0f..duration.toFloat().coerceAtLeast(1f), enabled = duration > 0)
                    Button(onClick = hapticClick {
                        if (playing) player.pause()
                        else {
                            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                            player.play()
                        }
                    }) { Text(if (playing) "暂停" else "播放") }
                }
            }
        }
    }
}
