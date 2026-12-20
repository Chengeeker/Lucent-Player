package com.lucent.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.rememberGraphicsLayer
import dev.chengeeker.glass.currentGlass
import dev.chengeeker.lucent.LocalBackdrop
import dev.chengeeker.lucent.LocalLucentStyle
import dev.chengeeker.lucent.LucentBackdrop
import dev.chengeeker.lucent.LucentCard
import dev.chengeeker.lucent.LucentTokens
import dev.chengeeker.lucent.review.galleryGlassSurface
import dev.chengeeker.lucent.review.recordBackdrop

/** One static source per list. The header's live backdrop already contains these cards. */
@Composable
internal fun BoxScope.musicCardBackdrop(hasCards: Boolean): LucentBackdrop? {
    if (!hasCards || !LocalLucentStyle.current.glass) return null
    val layer = rememberGraphicsLayer()
    val backdrop = remember(layer) { LucentBackdrop(layer) }
    Box(Modifier.matchParentSize().recordBackdrop(backdrop).background(MaterialTheme.colorScheme.background))
    return backdrop
}

@Composable
internal fun MusicLibraryCard(
    backdrop: LucentBackdrop?, modifier: Modifier = Modifier, content: @Composable () -> Unit,
) {
    if (backdrop == null) {
        LucentCard(modifier) { content() }
        return
    }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(LucentTokens.cardRadius)
    val tint = if (LocalLucentStyle.current.translucent || currentGlass() != null) .64f else .90f
    CompositionLocalProvider(LocalBackdrop provides backdrop, LocalContentColor provides colors.onSurface) {
        Box(modifier.fillMaxWidth().galleryGlassSurface(shape, colors.surfaceContainerHigh, tint).clip(shape)) {
            content()
        }
    }
}
