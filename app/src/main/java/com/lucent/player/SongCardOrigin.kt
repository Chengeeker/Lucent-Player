package com.lucent.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

/** Immutable root coordinates captured by the click, before focus, queue or list changes. */
internal data class SongCardOrigin(
    val card: Rect,
    val artwork: Rect,
    val cardRadius: Float,
    val artworkRadius: Float,
) : PlayerOpenOrigin

/** No state writes on scroll. Coordinates stay with this item and never enter playback state. */
internal class SongCardAnchor(private val cardRadius: Float, private val artworkRadius: Float) {
    private var row: LayoutCoordinates? = null
    private var cover: LayoutCoordinates? = null
    val cardModifier = Modifier.onGloballyPositioned { row = it }
    val artworkModifier = Modifier.onGloballyPositioned { cover = it }

    fun snapshot(): SongCardOrigin? {
        val item = row?.takeIf { it.isAttached && !it.boundsInRoot().isEmpty } ?: return null
        val image = cover ?: item
        if (!image.isAttached) return null
        // A partially scrolled item still has its original thumbnail size and aspect ratio.
        val root = item.findRootCoordinates()
        val card = root.localBoundingBoxOf(item, clipBounds = false)
        val artwork = if (image === item) card else root.localBoundingBoxOf(image, clipBounds = false)
        if (card.isEmpty || artwork.isEmpty || !card.isFinite || !artwork.isFinite) return null
        return SongCardOrigin(card, artwork, cardRadius, artworkRadius)
    }
}

@Composable
internal fun rememberSongCardAnchor(cardRadius: Dp, artworkRadius: Dp): SongCardAnchor {
    val density = LocalDensity.current
    return remember(cardRadius, artworkRadius, density.density) {
        with(density) { SongCardAnchor(cardRadius.toPx(), artworkRadius.toPx()) }
    }
}
