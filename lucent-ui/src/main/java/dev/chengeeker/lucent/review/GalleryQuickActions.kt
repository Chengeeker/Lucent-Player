package dev.chengeeker.lucent.review

import dev.chengeeker.glass.currentGlass
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.LocalLucentStyle

class GalleryPhotoActions(
    val favorite: Boolean,
    val share: () -> Unit,
    val toggleFavorite: () -> Unit,
    val delete: () -> Unit,
)

internal fun galleryActionsAfterSwipe(expanded: Boolean, dy: Float, threshold: Float): Boolean =
    when {
        dy >= threshold -> false
        dy <= -threshold -> true
        else -> expanded
    }

@Composable
internal fun GalleryQuickActions(
    actions: GalleryPhotoActions, enabled: Boolean, onDetails: (() -> Unit)?,
) {
    val style = LocalLucentStyle.current
    val shape = RoundedCornerShape(50)
    val tint = if (style.glass) galleryGlassForeground() else Color.White
    val darkSurface = tint == Color.White
    val favoriteTint = if (darkSurface) Color(0xFFFFAC57) else Color(0xFF924500)
    val deleteTint = if (darkSurface) Color(0xFFFFA5A5) else Color(0xFFA0252D)
    val material = Modifier.galleryGlassSurface(shape, Color(0xAA202025),
        if (style.translucent || (style.glass && currentGlass() != null)) .56f else .76f).clip(shape)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(material) { GalleryQuickButton(Icons.Rounded.IosShare, "分享", enabled, tint, actions.share) }
        Spacer(Modifier.weight(1f))
        Row(material.padding(horizontal = 4.dp)) {
            GalleryQuickButton(if (actions.favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                if (actions.favorite) "取消收藏" else "收藏", enabled,
                if (actions.favorite) favoriteTint else tint, actions.toggleFavorite)
            GalleryQuickButton(Icons.Outlined.DeleteOutline, "删除", enabled, deleteTint, actions.delete)
        }
        Spacer(Modifier.weight(1f))
        Box(material) {
            GalleryQuickButton(Icons.Rounded.Info, "查看属性", enabled && onDetails != null, tint) { onDetails?.invoke() }
        }
    }
}

@Composable
private fun GalleryQuickButton(icon: ImageVector, label: String, enabled: Boolean, tint: Color, click: () -> Unit) {
    IconButton(onClick = hapticClick(click), enabled = enabled) {
        Icon(icon, label, Modifier.size(24.dp), tint = tint.copy(alpha = if (enabled) 1f else .38f))
    }
}
