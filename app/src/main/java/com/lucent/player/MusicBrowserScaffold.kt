package com.lucent.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.LocalBackdrop
import dev.chengeeker.lucent.LucentBackdrop
import dev.chengeeker.lucent.LucentHeaderSurface
import dev.chengeeker.lucent.LucentTokens
import dev.chengeeker.lucent.review.GalleryPhotoMenu
import dev.chengeeker.lucent.review.GalleryPhotoMenuItem
import dev.chengeeker.lucent.review.LocalContentTop
import dev.chengeeker.lucent.review.recordBackdrop

internal val musicFilterClearance = 12.dp
internal val LocalMusicContentBottom = compositionLocalOf { 0.dp }

internal fun musicGridTop(headerHeight: Dp, filtersVisible: Boolean) =
    if (filtersVisible) headerHeight else headerHeight + musicFilterClearance

// Prefer below the 48 dp LucentIcon. Open above it on short displays before resorting to a scrollable menu.
internal fun musicSortMenuTop(anchorBottom: Dp, safeTop: Dp, availableBottom: Dp): Dp {
    val menuHeight = 48.dp * LibraryTab.MUSIC.sortModes.size + 8.dp
    val lastTop = (availableBottom - menuHeight - 8.dp).coerceAtLeast(safeTop)
    val below = anchorBottom + 4.dp
    if (below <= lastTop) return below.coerceAtLeast(safeTop)
    return (anchorBottom - 48.dp - 4.dp - menuHeight).coerceIn(safeTop, lastTop)
}

/** Measure both header rows before composing the grid. Only the scrolling body feeds the two glass surfaces. */
@Composable
internal fun MusicBrowserScaffold(
    prefs: AlbumPreferences, bottom: Dp, interactive: Boolean, modifier: Modifier = Modifier,
    topRequest: Int = 0, header: @Composable ColumnScope.() -> Unit,
    content: @Composable (top: Dp, sorting: Boolean, openSort: (Float) -> Unit) -> Unit,
) {
    val layer = rememberGraphicsLayer()
    val backdrop = remember(layer) { LucentBackdrop(layer) }
    val density = LocalDensity.current
    val menu = remember(interactive, topRequest) { MutableTransitionState(false) }
    var anchor by remember { mutableStateOf(0.dp) }
    val sorting = menu.currentState || menu.targetState
    BackHandler(enabled = sorting) { menu.targetState = false }
    CompositionLocalProvider(LocalBackdrop provides backdrop) {
        Box(modifier.fillMaxSize()) {
            Scaffold(modifier = if (sorting) Modifier.clearAndSetSemantics { } else Modifier,
                contentWindowInsets = WindowInsets(0), topBar = {
                // Even gaps between filters must block taps on the scrolling rows behind the glass.
                LucentHeaderSurface(Modifier.pointerInput(Unit) { detectTapGestures { } }) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
                        content = header)
                }
            }) { insets ->
                val top = insets.calculateTopPadding()
                CompositionLocalProvider(LocalContentTop provides top, LocalMusicContentBottom provides bottom) {
                    Box(Modifier.fillMaxSize().recordBackdrop(backdrop).background(MaterialTheme.colorScheme.background)) {
                        content(top, sorting) { buttonBottom ->
                            if (interactive && !sorting) {
                                anchor = with(density) { (buttonBottom - backdrop.origin.y).toDp() }
                                menu.targetState = true
                            }
                        }
                    }
                }
            }
            if (sorting) BoxWithConstraints(Modifier.fillMaxSize()) {
                val sort = prefs.librarySort(LibraryTab.MUSIC)
                val safeTop = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
                val items = LibraryTab.MUSIC.sortModes.map { mode ->
                    GalleryPhotoMenuItem("按${mode.label}", trailingIcon = if (sort.mode != mode) null else ({
                        Icon(if (sort.descending) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward,
                            if (sort.descending) "降序" else "升序")
                    })) { prefs.updateLibrarySort(LibraryTab.MUSIC, mode) }
                }
                // Song rows and the solid menu use the same container color. Separate the
                // floating menu from them without changing the selected glass material.
                val shape = RoundedCornerShape(LucentTokens.cardRadius)
                GalleryPhotoMenu(
                    menu, items, topInsets = WindowInsets(0), bottomInsets = WindowInsets(bottom = bottom),
                    anchorTopOffset = musicSortMenuTop(anchor, safeTop, maxHeight - bottom),
                    surfaceModifier = Modifier.shadow(10.dp, shape, clip = false)
                        .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = .10f), shape),
                    onDismiss = { menu.targetState = false },
                    onSelect = { action -> menu.targetState = false; action() }, paneLabel = "排序方式",
                )
            }
        }
    }
}
