package com.lucent.player

import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import dev.chengeeker.lucent.LucentIcon
import dev.chengeeker.lucent.lucentClick
import dev.chengeeker.lucent.review.reviewWeight

// The home hit area and the editor preview share one radius at every banner height.
internal val musicBannerShape = RoundedCornerShape(16.dp)

@Composable
internal fun MusicHomeHeader(
    search: () -> Unit, favorites: () -> Unit, restore: (() -> Unit)?, settings: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center) {
        val colors = MaterialTheme.colorScheme
        val density = LocalDensity.current
        // On narrow phones use the free space next to Search before shortening the title.
        val shift = if (restore == null && maxWidth - 196.dp < with(density) { 16.sp.toDp() * 6.8f }) 24.dp else 0.dp
        val available = (maxWidth - 196.dp + shift * 2).coerceAtLeast(48.dp)
        val compactTitle = available < with(density) { 12.sp.toDp() * 6.8f }
        val typeSize = with(density) {
            (available / if (compactTitle) 3.7f else 6.8f).toSp().value.coerceIn(11f, 24f).sp
        }
        Row(Modifier.align(Alignment.CenterStart)) {
            LucentIcon(Icons.Outlined.Search, "搜索音乐", onClick = search)
            if (restore != null) LucentIcon(Icons.Outlined.LibraryMusic, "重新打开音乐播放器", onClick = restore)
        }
        Text(
            buildAnnotatedString {
                append("Lucent")
                if (!compactTitle) withStyle(SpanStyle(color = colors.primary)) { append(" Player") }
            },
            modifier = Modifier.offset(x = -shift).widthIn(max = available).semantics { heading() },
            fontWeight = reviewWeight(FontWeight.Medium), color = colors.onSurface,
            fontSize = typeSize, lineHeight = typeSize * 1.25f, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Row(Modifier.align(Alignment.CenterEnd)) {
            LucentIcon(Icons.Outlined.FavoriteBorder, "我的收藏", onClick = favorites)
            LucentIcon(Icons.Outlined.Settings, "设置", onClick = settings)
        }
    }
}

/** The same crop and contrast treatment are used in the editor and on Home. */
@Composable
internal fun MusicProfilePreview(
    profile: MusicProfile, modifier: Modifier = Modifier, heightLimit: Dp = 250.dp,
    onEditName: (() -> Unit)? = null,
) {
    BoxWithConstraints(modifier) {
        val small = maxWidth < 300.dp
        val height = (maxWidth / 2.1f).coerceAtLeast(120.dp).coerceAtMost(heightLimit)
            .coerceAtLeast(74.dp * LocalDensity.current.fontScale.coerceAtMost(1.65f))
        val scrim = Color(0xFF120F1C)
        val shadow = Shadow(Color.Black.copy(alpha = .48f), Offset(0f, 1.5f), 5f)
        Box(Modifier.fillMaxWidth().height(height).clip(musicBannerShape)
            .background(MaterialTheme.colorScheme.primaryContainer)) {
            val custom = profile.banner
            if (custom != null) {
                Image(bitmap = custom, contentDescription = null,
                    modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            } else {
                AsyncImage(model = R.drawable.music_summer_fields, contentDescription = null,
                    modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            }
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                0f to Color.Transparent, .36f to Color.Transparent, .78f to scrim.copy(alpha = .34f),
                1f to scrim.copy(alpha = .62f))))
            Canvas(Modifier.matchParentSize()) {
                drawRect(Brush.radialGradient(listOf(scrim.copy(alpha = .34f), Color.Transparent),
                    center = Offset(size.width * .22f, size.height * .86f), radius = size.height * .75f))
            }
            Row(Modifier.fillMaxWidth().align(Alignment.BottomStart)
                .padding(start = if (small) 16.dp else 22.dp, end = 20.dp, bottom = if (small) 10.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (small) 12.dp else 16.dp)) {
                val avatar = profile.avatar
                val image = Modifier.size(if (small) 40.dp else 48.dp)
                if (avatar != null) Image(bitmap = avatar, contentDescription = null,
                    modifier = image.clip(CircleShape), contentScale = ContentScale.Crop)
                else Icon(Icons.Outlined.AccountCircle, null, image, tint = Color.White)
                val edit = if (onEditName == null) Modifier else Modifier.heightIn(min = 48.dp)
                    .lucentClick(role = Role.Button, onClick = onEditName)
                    .semantics { contentDescription = "编辑昵称，${profile.displayName}" }
                Column(Modifier.weight(1f).then(edit), verticalArrangement = Arrangement.Center) {
                    Text("欢迎，", color = Color.White, style = MaterialTheme.typography.bodyMedium.copy(shadow = shadow),
                        maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(profile.displayName, modifier = Modifier.weight(1f, fill = false),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = Color.White, style = MaterialTheme.typography.titleLarge.copy(shadow = shadow),
                            fontWeight = reviewWeight(FontWeight.Bold))
                        if (onEditName != null) Icon(Icons.Outlined.Edit, null, Modifier.size(17.dp), tint = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
internal fun MusicWelcome(
    wide: Boolean, headroom: Dp, hasSongs: Boolean, open: (String) -> Unit, shuffleAll: () -> Unit,
) {
    val profile = LocalMusicProfile.current
    val edit = LocalMusicProfileEditor.current
    val compact = headroom < 190.dp
    val heightLimit = if (wide) headroom.coerceIn(98.dp, 250.dp) else 250.dp
    val banner: @Composable () -> Unit = {
        MusicProfilePreview(profile, Modifier.fillMaxWidth().clip(musicBannerShape)
            .lucentClick(role = Role.Button, onClick = edit)
            .semantics { contentDescription = "编辑昵称、头像和首页封面" }, heightLimit)
    }
    if (!hasSongs) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.widthIn(max = heightLimit * 2.24f)) { banner() }
        }
        return
    }
    val actions: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 262.dp * LocalDensity.current.fontScale
            val gutter = if (compact) 8.dp else if (maxWidth < 320.dp) 10.dp else 16.dp
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gutter)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gutter)) {
                    Shortcut(Icons.Outlined.History, MusicSection.RECENT.label, stacked, compact) { open(HISTORY_KEY) }
                    Shortcut(Icons.Outlined.LibraryAdd, "最近添加", stacked, compact) { open(ADDED_KEY) }
                }
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gutter)) {
                    Shortcut(Icons.AutoMirrored.Outlined.TrendingUp, "最常播放", stacked, compact) { open(TOP_KEY) }
                    Shortcut(Icons.Rounded.Shuffle, "随机播放", stacked, compact, shuffleAll)
                }
            }
        }
    }
    if (wide) BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = ((maxWidth - 24.dp) / 2).coerceAtMost(heightLimit * 2.36f)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Box(Modifier.width(width)) { banner() }
            Box(Modifier.weight(1f)) { actions() }
        }
    } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 20.dp)) {
        banner()
        actions()
    }
}

@Composable
private fun RowScope.Shortcut(icon: ImageVector, label: String, stacked: Boolean, compact: Boolean, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val content: @Composable () -> Unit = {
        Icon(icon, null, Modifier.size(21.dp), tint = colors.primary)
        Text(label, color = colors.onSurface, style = MaterialTheme.typography.titleMedium,
            fontWeight = reviewWeight(FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Box(Modifier.weight(1f).heightIn(min = if (compact) 48.dp else 56.dp).fillMaxHeight().clip(RoundedCornerShape(18.dp))
        .background(colors.surfaceContainer).lucentClick(role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center) {
        if (stacked) Column(Modifier.padding(horizontal = 6.dp, vertical = if (compact) 5.dp else 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) { content() }
        else Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) { content() }
    }
}
