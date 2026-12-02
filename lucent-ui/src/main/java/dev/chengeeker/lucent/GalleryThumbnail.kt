package dev.chengeeker.lucent

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import dev.chengeeker.lucent.review.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

const val PHOTO_GRID_IDLE_PARAMETER = "photoGridIdle"

/** Keep this source mounted underneath the gallery until its return flight completes. */
@Composable
fun GalleryThumbnail(
    media: GalleryMedia, source: GalleryOrigin, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null,
    motionPhoto: Boolean = false, previewUrl: String = "", gridIdle: StateFlow<Boolean>? = null, onClick: () -> Unit,
) {
    val context = LocalContext.current
    val progressive = previewUrl.isNotBlank() && media.preview.isNotBlank() && gridIdle != null
    val thumbnailUrl = if (progressive) media.preview else previewUrl.ifBlank { media.preview.ifBlank { media.url } }
    // Constraints select a thumbnail-sized decode of the source.
    val request = remember(context, thumbnailUrl, media.sourceVersion) { media.imageRequest(context, thumbnailUrl) }
    val sharpRequest = remember(context, progressive, previewUrl, media.sourceVersion, gridIdle) {
        if (progressive) media.imageRequest(context, previewUrl).newBuilder()
            .setParameter(PHOTO_GRID_IDLE_PARAMETER, gridIdle, memoryCacheKey = null).build()
        else null
    }
    var loading by remember(request) { mutableStateOf(true) }
    var failed by remember(request) { mutableStateOf(false) }
    var sharpReady by remember(sharpRequest) { mutableStateOf(false) }
    DisposableEffect(source) {
        onDispose {
            source.coordinates = null
            source.bitmap = null
        }
    }
    LaunchedEffect(media.hdrKey, media.localSource, media.video, gridIdle) {
        if (media.localSource && media.video.isBlank()) {
            if (progressive) gridIdle?.first { it }
            GalleryHdrRegistry.inspectLocalImage(context, media)
        }
    }
    fun showBitmap(bitmap: Bitmap) {
        source.bitmap = bitmap
        if (media.video.isBlank() && bitmapHasHdrGainmap(bitmap)) GalleryHdrRegistry.recordHdr(media.hdrKey)
    }
    Box(modifier.onGloballyPositioned { source.coordinates = it }
        .clip(RoundedCornerShape(source.radius))
        // Hide only the drawing; the source must still consume taps during a fast return/reopen.
        .graphicsLayer { alpha = if (source.covered) 0f else 1f }
        .then(if (onLongClick == null) Modifier.lucentClick(onClick = onClick) else Modifier.combinedClickable(hapticFeedbackEnabled = false, onClick = hapticClick(onClick), onLongClick = hapticClick(onLongClick)))) {
        val scale = if (source.crop) ContentScale.Crop else ContentScale.Fit
        if (!sharpReady && loading && media.localSource) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow))
        if (!sharpReady && media.url.isNotBlank()) AsyncImage(request, media.description, Modifier.fillMaxSize(),
            contentScale = scale,
            onLoading = { loading = true; failed = false; if (!sharpReady) source.bitmap = null },
            onError = { loading = false; failed = true },
            onSuccess = {
                loading = false; failed = false
                if (!sharpReady) showBitmap(it.result.drawable.galleryBitmap())
            })
        if (sharpRequest != null) {
            AsyncImage(sharpRequest, if (sharpReady) media.description else null, Modifier.fillMaxSize(),
                contentScale = scale, onSuccess = {
                    sharpReady = true
                    showBitmap(it.result.drawable.galleryBitmap())
                })
        }
        if (loading && !media.localSource && media.url.isNotBlank()) CircularProgressIndicator(Modifier.align(Alignment.Center).size(24.dp), strokeWidth = 2.dp)
        if (failed && !sharpReady && media.video.isBlank()) Icon(Icons.Outlined.BrokenImage, "图片加载失败，点击打开后重试", Modifier.align(Alignment.Center).size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (motionPhoto) Text(
            "实况",
            Modifier.align(Alignment.TopStart).padding(6.dp)
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = .58f), RoundedCornerShape(5.dp))
                .padding(horizontal = 5.dp, vertical = 2.dp),
            color = androidx.compose.ui.graphics.Color.White, fontSize = 10.sp,
        )
        if (media.video.isNotBlank()) {
            Icon(Icons.Rounded.PlayCircle, "播放视频", Modifier.align(Alignment.Center).size(44.dp), tint = androidx.compose.ui.graphics.Color.White)
            if (media.duration.isNotBlank()) Text(media.duration,
                Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = .72f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 5.dp, vertical = 2.dp), color = androidx.compose.ui.graphics.Color.White, fontSize = 10.sp)
        }
        val isHdr = media.hdr || GalleryHdrRegistry.observeHdr(media.hdrKey)
        if (isHdr) HdrBadge(
            Modifier.align(if (media.video.isNotBlank()) Alignment.TopEnd else Alignment.BottomEnd).padding(6.dp),
            description = if (media.video.isNotBlank()) "HDR 视频" else "HDR 图片",
        )
    }
}
