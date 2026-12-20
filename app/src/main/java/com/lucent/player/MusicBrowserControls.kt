package com.lucent.player

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.LocalLucentStyle
import dev.chengeeker.lucent.LucentAction
import dev.chengeeker.lucent.LucentEmpty
import dev.chengeeker.lucent.LucentIcon
import dev.chengeeker.lucent.review.LocalContentTop
import dev.chengeeker.lucent.review.hapticClick
import dev.chengeeker.lucent.review.reviewWeight
import kotlinx.coroutines.flow.first

@Composable
internal fun MusicBrowserHeader(
    title: String, back: (() -> Unit)?, selectedCount: Int?,
    onSelectAll: () -> Unit, onCancelSelection: () -> Unit, onRestore: (() -> Unit)?,
    onLocate: (() -> Unit)?, onSettings: () -> Unit, onSearch: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = if (back != null) 6.dp else 22.dp, end = 12.dp)
        .heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        if (selectedCount != null) {
            Text("已选择 $selectedCount 项", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            LucentIcon(Icons.Outlined.SelectAll, "全选", onClick = onSelectAll)
            LucentIcon(Icons.Outlined.Close, "取消选择", onClick = onCancelSelection)
            return@Row
        }
        if (back != null) LucentIcon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", onClick = back)
        Text(title, Modifier.weight(1f).semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = if (back != null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
            fontWeight = reviewWeight(FontWeight.Bold))
        if (onSearch != null) LucentIcon(Icons.Outlined.Search, "搜索音乐", onClick = onSearch)
        if (onLocate != null) LucentIcon(Icons.Outlined.MyLocation, locateSongLabel, onClick = onLocate)
        if (onRestore != null) LucentIcon(Icons.Outlined.LibraryMusic, "重新打开音乐播放器", onClick = onRestore)
        IconButton(onClick = hapticClick(onSettings),
            colors = IconButtonDefaults.iconButtonColors(containerColor = colors.surfaceContainerHigh)) {
            Icon(Icons.Outlined.Settings, "设置")
        }
    }
}

@Composable
internal fun MusicSectionTabs(
    sections: List<MusicSection>, selected: MusicSection, list: LazyListState, onSelect: (MusicSection) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = LocalLucentStyle.current.motion
    LaunchedEffect(selected, sections) {
        val selectedIndex = sections.indexOf(selected).takeIf { it >= 0 } ?: return@LaunchedEffect
        val info = snapshotFlow { list.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        val tab = info.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
        if (tab == null) {
            list.scrollToItem(selectedIndex)
        } else {
            val end = info.viewportEndOffset - info.afterContentPadding
            val delta = if (tab.offset < 0) tab.offset else (tab.offset + tab.size - end).coerceAtLeast(0)
            if (delta != 0) {
                if (motion) list.animateScrollBy(delta.toFloat()) else list.scrollBy(delta.toFloat())
            }
        }
    }
    // Keep the gap inside the pinned surface, even after the grid's first row scrolls away.
    LazyRow(Modifier.fillMaxWidth().selectableGroup(), state = list,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = musicFilterClearance),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(sections, key = { it.name }) { section ->
            val active = selected == section
            Box(Modifier.heightIn(min = 48.dp).clip(CircleShape)
                .background(if (active) colors.primary else colors.surfaceContainer)
                .selectable(active, role = Role.Tab, onClick = hapticClick { onSelect(section) })
                .padding(horizontal = 18.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(section.label, color = if (active) colors.onPrimary else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.titleSmall, fontWeight = reviewWeight(FontWeight.SemiBold))
            }
        }
    }
}

@Composable
internal fun MusicSearchField(
    query: String, update: (String) -> Unit, active: Boolean, requestFocus: Boolean,
    onFocusRequested: () -> Unit, close: () -> Unit,
) {
    val requester = rememberEditorFocus(active && requestFocus, onFocusRequested)
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val surface = MaterialTheme.colorScheme.surfaceContainerHigh
    TextField(
        value = query, onValueChange = { if (active) update(it.take(200)) },
        readOnly = !active,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .focusProperties { canFocus = active }.focusRequester(requester)
            .semantics { contentDescription = "搜索本机音乐" },
        singleLine = true, shape = RoundedCornerShape(28.dp),
        leadingIcon = {
            LucentIcon(Icons.AutoMirrored.Outlined.ArrowBack, "退出搜索",
                Modifier.focusProperties { canFocus = active }) { if (active) close() }
        },
        placeholder = { Text("歌名、歌手、专辑或文件名", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = if (query.isEmpty()) null else ({
            LucentIcon(Icons.Outlined.Close, "清空搜索", Modifier.focusProperties { canFocus = active }) {
                if (active) {
                    update("")
                    requester.requestFocus()
                    keyboard?.show()
                }
            }
        }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = surface, unfocusedContainerColor = surface,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

@Composable
internal fun FavoriteSongButton(track: MusicTrack, prefs: AlbumPreferences) {
    val favorite = track.url in prefs.favoriteSongs
    IconToggleButton(checked = favorite, onCheckedChange = dev.chengeeker.lucent.review.hapticChange {
        prefs.toggleFavoriteSong(track.url)
    }) {
        Icon(if (favorite) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            if (favorite) "取消收藏，${track.title}" else "收藏，${track.title}",
            tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun MusicBrowserMessage(
    title: String, description: String = "", busy: Boolean = false, onRefresh: (() -> Unit)? = null,
) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(top = LocalContentTop.current, bottom = LocalMusicContentBottom.current),
        contentAlignment = Alignment.Center) {
        if (busy) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator()
                Text(title, style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            LucentEmpty(title, description, Icons.Outlined.LibraryMusic, action = onRefresh?.let { retry ->
                { LucentAction("刷新", retry, icon = Icons.Outlined.Refresh) }
            })
        }
    }
}
