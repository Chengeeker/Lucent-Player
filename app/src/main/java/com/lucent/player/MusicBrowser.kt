package com.lucent.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.chengeeker.lucent.LocalLucentStyle
import dev.chengeeker.lucent.review.ReviewBottomBar
import dev.chengeeker.lucent.review.hapticClick
import dev.chengeeker.refresh.ReadingRefresh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

internal const val MIX_KEY = "daily"
internal const val HISTORY_KEY = "history"
internal const val ADDED_KEY = "added"
internal const val TOP_KEY = "top"
internal const val SUGGESTIONS_KEY = "suggestions"

internal fun dailyMixSummary(count: Int): String = if (count > 1) "每天更新" else "本机歌曲"

// The catalog puts unknown dates last. Only check its first visible track, never a hidden song.
internal fun MusicCatalog.hasVisibleAddedDate(index: List<IndexedMedia>): Boolean {
    val newest = recentlyAdded.firstOrNull()?.url ?: return false
    return index.any { it.item.url == newest && (it.addedAtSeconds ?: 0L) > 0L }
}

internal fun MusicSection.shortcutIcon(active: Boolean) = when (this) {
    MusicSection.ALBUMS -> if (active) Icons.Filled.Album else Icons.Outlined.Album
    MusicSection.ARTISTS -> if (active) Icons.Filled.Person else Icons.Outlined.Person
    MusicSection.FOLDERS -> if (active) Icons.Filled.Folder else Icons.Outlined.Folder
    MusicSection.FAVORITES -> if (active) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder
    MusicSection.RECENT -> if (active) Icons.Filled.History else Icons.Outlined.History
    MusicSection.GENRES -> if (active) Icons.Filled.Category else Icons.Outlined.Category
    MusicSection.YEARS -> if (active) Icons.Filled.CalendarMonth else Icons.Outlined.CalendarMonth
    MusicSection.SONGS -> if (active) Icons.Filled.LibraryMusic else Icons.Outlined.LibraryMusic
}

@Composable
internal fun MusicModeBar(navigation: MusicNavigation, selecting: Boolean, onAction: (Int) -> Unit) {
    val style = LocalLucentStyle.current
    val focus = LocalFocusManager.current
    // Lucent's 56 dp capsule has one label line below its icons. Keep all three
    // characters of 文件夹 visible without changing the scale of any page or preference.
    val density = LocalDensity.current
    // The solid bar also has 4 dp of padding on each edge, leaving just 24 dp for text.
    val limit = if (style.glass && LocalConfiguration.current.screenWidthDp >= 320) 1.5f else 1.25f
    val barDensity = remember(density, limit) {
        if (density.fontScale <= limit) density else Density(density.density, limit)
    }
    CompositionLocalProvider(
        LocalDensity provides barDensity,
        LocalTextStyle provides LocalTextStyle.current.copy(lineHeight = 13.sp),
    ) {
        if (selecting) {
            val actions = listOf(Icons.Outlined.Info, Icons.Outlined.Delete)
            ReviewBottomBar(-1, true, style.glass, style.translucent, listOf("属性", "删除"), actions, actions, onAction)
        } else {
            val tabs = navigation.destinations
            // The glass bar caches its gesture targets and artwork. Invalidate both on a same-size swap too.
            key(tabs) {
                ReviewBottomBar(tabs.indexOf(navigation.destination), true, style.glass, style.translucent,
                    names = tabs.map { it.barLabel },
                    inactive = tabs.map { it.section?.shortcutIcon(false) ?: Icons.Outlined.Home },
                    active = tabs.map { it.section?.shortcutIcon(true) ?: Icons.Filled.Home },
                ) { target ->
                    focus.clearFocus()
                    tabs.getOrNull(target)?.let(navigation::select)
                }
            }
        }
    }
}

@Composable
private fun musicDay(): LocalDate {
    val context = LocalContext.current
    var date by remember { mutableStateOf(LocalDate.now()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { date = LocalDate.now() }
        }
        val filter = IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
    return date
}

private data class MusicPage(val destination: MusicDestination, val section: MusicSection?, val detail: String?) {
    // Pinning a section moves it to another tab without replacing the visible grid.
    val contentKey get() = detail ?: section?.name ?: MusicDestination.HOME.name
}

@Composable
internal fun MusicBrowser(
    navigation: MusicNavigation, prefs: AlbumPreferences, music: LucentPlayerMusicPlayback,
    media: List<LocalMedia>, index: List<IndexedMedia>, loading: Boolean, error: String?, active: Boolean,
    miniVisible: Boolean, musicDismissed: Boolean, currentId: String?, showPlayNext: Boolean,
    selecting: Boolean, selected: List<String>, onRefresh: () -> Unit, onSettings: () -> Unit,
    onSelect: (String) -> Unit, onSelectAll: (List<MusicTrack>) -> Unit, onCancelSelection: () -> Unit,
    onSelectionScope: (Set<String>?) -> Unit, onRestoreMusic: () -> Unit,
    onAudio: (List<MusicTrack>, Int, Boolean, Boolean, SongCardOrigin?) -> Unit,
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val motion = LocalLucentStyle.current.motion
    val day = musicDay()
    val sort = prefs.musicBrowserSort
    var catalog by remember(media) { mutableStateOf<MusicCatalog?>(null) }
    var mix by remember(media) { mutableStateOf(emptyList<MusicTrack>()) }
    var hasAddedDates by remember(media) { mutableStateOf(false) }
    LaunchedEffect(media, index, sort, day) {
        val (library, picks, dated) = withContext(Dispatchers.Default) {
            val result = MusicCatalog(media, index, sort)
            Triple(result, dailyMix(result.tracks, day), result.hasVisibleAddedDate(index))
        }
        catalog = library
        mix = picks
        hasAddedDates = dated
    }
    val library = catalog
    var suggestionRound by rememberSaveable(day) { mutableIntStateOf(0) }
    val suggestions = remember(library, day, suggestionRound) {
        songSuggestions(library?.recentlyAdded.orEmpty(), day, suggestionRound)
    }
    val recent = remember(library, prefs.recentSongs) { library?.resolve(prefs.recentSongs).orEmpty() }
    val favoriteUrls = prefs.favoriteSongs
    var favorites by remember(library, favoriteUrls) { mutableStateOf<List<MusicTrack>?>(null) }
    LaunchedEffect(library, favoriteUrls) {
        favorites = withContext(Dispatchers.Default) { library?.tracks.orEmpty().filter { it.url in favoriteUrls } }
    }
    val query = navigation.query.trim()
    var results by remember(library, query) { mutableStateOf<List<MusicTrack>?>(null) }
    LaunchedEffect(library, query) {
        if (library != null && query.isNotEmpty()) {
            delay(125)
            results = withContext(Dispatchers.Default) { searchMusic(library.tracks, query) }
        }
    }

    val destination = navigation.destination
    LaunchedEffect(active, selecting) {
        if ((!active || selecting) && navigation.searching) {
            navigation.consumeSearchFocus()
            focus.clearFocus()
        }
    }
    val detail = navigation.detail
    val page = MusicPage(destination, navigation.section, detail)
    val holder = rememberSaveableStateHolder()
    BackHandler(enabled = active && !selecting && (navigation.searching || detail != null ||
        navigation.section != null || destination != MusicDestination.HOME)) {
        focus.clearFocus()
        navigation.back()
    }
    val barClearance = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
        96.dp + selectionBarClearance(miniVisible)
    AnimatedContent(
        targetState = page,
        contentKey = { it.contentKey },
        modifier = Modifier.fillMaxSize().clipToBounds()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        transitionSpec = {
            val direction = when {
                targetState.detail != null -> 1
                initialState.detail != null -> -1
                else -> navigation.destinations.indexOf(targetState.destination)
                    .compareTo(navigation.destinations.indexOf(initialState.destination))
            }
            if (!motion) EnterTransition.None togetherWith ExitTransition.None
            else (fadeIn(tween(190)) + slideInHorizontally(tween(220)) { it * direction / 8 }) togetherWith
                (fadeOut(tween(130)) + slideOutHorizontally(tween(190)) { -it * direction / 10 })
        }, label = "music-browser",
    ) { screen ->
        val searching = navigation.searching && screen == page && screen.detail == null
        val showingResults = searching && query.isNotEmpty()
        // imePadding already reduces the viewport. Only reserve the still-visible part of the bars.
        val contentBottom = if (searching)
            (barClearance - WindowInsets.ime.asPaddingValues().calculateBottomPadding()).coerceAtLeast(16.dp)
        else barClearance
        val homeChild = screen.destination == MusicDestination.HOME && screen.section != null
        val home = screen.destination == MusicDestination.HOME && !homeChild && screen.detail == null && !showingResults
        val section = screen.section.takeIf { screen.detail == null && !showingResults }
        val ranked = if (screen.detail == TOP_KEY) prefs.mostPlayedSongs else emptyList()
        val group = remember(library, screen.detail, mix, recent, ranked, suggestions, hasAddedDates) {
            when (val key = screen.detail) {
                null -> null
                MIX_KEY -> MusicGroup(MIX_KEY, "今日混音", dailyMixSummary(mix.size), mix)
                HISTORY_KEY -> MusicGroup(key, MusicSection.RECENT.label, "按最近收听排序", recent)
                ADDED_KEY -> MusicGroup(key, "最近添加", if (hasAddedDates) "按入库时间排列" else "未获取到入库时间",
                    library?.recentlyAdded.orEmpty())
                TOP_KEY -> MusicGroup(key, "最常播放", "按播放次数排列", library?.resolve(ranked).orEmpty())
                SUGGESTIONS_KEY -> MusicGroup(key, "新歌混音",
                    if (hasAddedDates) "优先挑选最近入库的歌曲" else "从本机曲库中挑选", suggestions)
                else -> library?.group(key)
            }
        }
        val groups = when (section) {
            MusicSection.ALBUMS -> library?.albums
            MusicSection.ARTISTS -> library?.artists
            MusicSection.FOLDERS -> library?.folders
            MusicSection.GENRES -> library?.genres
            MusicSection.YEARS -> library?.years
            else -> null
        }
        val tracks = when {
            screen.detail != null -> group?.tracks.orEmpty()
            showingResults -> results.orEmpty()
            section == MusicSection.FAVORITES -> favorites.orEmpty()
            section == MusicSection.RECENT -> recent
            section == MusicSection.SONGS -> library?.tracks.orEmpty()
            else -> emptyList()
        }
        if (screen == page) {
            val ready = library != null && (!showingResults || results != null) &&
                (section != MusicSection.FAVORITES || favorites != null)
            val allowed = if (selecting && ready) remember(tracks) { tracks.mapTo(hashSetOf()) { it.url } } else null
            SideEffect { onSelectionScope(allowed) }
        }
        val scope = rememberCoroutineScope()
        val interactive = active && page == screen
        fun requestPlayback(
            queue: List<MusicTrack>, start: Int, albumOrder: Boolean, shuffleAll: Boolean = false,
            origin: SongCardOrigin? = null,
        ) {
            if (interactive && !selecting) {
                focus.clearFocus()
                onAudio(queue, start, albumOrder, shuffleAll, origin)
            }
        }
        val play: (List<MusicTrack>, Int, SongCardOrigin?) -> Unit = { queue, start, origin ->
            requestPlayback(queue, start, albumOrder = false, origin = origin)
        }
        val shuffle: (List<MusicTrack>) -> Unit = { queue ->
            requestPlayback(queue, 0, albumOrder = false, shuffleAll = true)
        }
        fun openGroup(key: String) {
            if (!interactive || selecting) return
            focus.clearFocus()
            navigation.closeSearch()
            if (key == HISTORY_KEY && MusicDestination.RECENT in navigation.destinations)
                navigation.select(MusicDestination.RECENT)
            else navigation.detail = key
        }
        val body: @Composable () -> Unit = {
            // Typing must never scroll the library or home shelf out of place.
            val originalGrid = rememberLazyGridState()
            val grid = if (showingResults) rememberLazyGridState() else originalGrid
            var lastTop by remember { mutableIntStateOf(navigation.topRequest) }
            LaunchedEffect(navigation.topRequest) {
                if (screen == page && lastTop != navigation.topRequest) {
                    lastTop = navigation.topRequest
                    if (motion) grid.animateScrollToItem(0) else grid.scrollToItem(0)
                }
            }
            if (showingResults) {
                var previous by remember { mutableStateOf(query) }
                LaunchedEffect(query) {
                    if (previous != query) grid.scrollToItem(0)
                    previous = query
                }
            }
            MusicBrowserScaffold(prefs, contentBottom, interactive && !selecting, topRequest = navigation.topRequest,
                modifier = if (searching) Modifier.imePadding() else Modifier, header = {
                if (searching && !selecting) MusicSearchField(
                    navigation.query, update = { navigation.query = it },
                    active = interactive, requestFocus = navigation.searchFocusRequested,
                    onFocusRequested = navigation::consumeSearchFocus,
                    close = { focus.clearFocus(); navigation.closeSearch() },
                ) else if (home && !selecting) MusicHomeHeader(
                    search = navigation::startSearch,
                    favorites = { navigation.library(MusicSection.FAVORITES) },
                    restore = onRestoreMusic.takeIf { musicDismissed }, settings = onSettings,
                ) else MusicBrowserHeader(
                    title = group?.title ?: if (homeChild) screen.section.label
                        else screen.destination.label,
                    back = if (screen.detail != null || homeChild) navigation::back else null,
                    onSearch = if (screen.detail == null && !homeChild) navigation::startSearch else null,
                    selectedCount = if (selecting) selected.size else null,
                    onSelectAll = { if (interactive && tracks.isNotEmpty()) onSelectAll(tracks) }, onCancelSelection = onCancelSelection,
                    onRestore = onRestoreMusic.takeIf { musicDismissed }, onSettings = { focus.clearFocus(); onSettings() },
                    onLocate = if (currentId == null || tracks.isEmpty()) null else ({
                        scope.launch {
                            val row = tracks.indexOfFirst { it.scopeId == currentId }
                            if (row < 0) Toast.makeText(context, "当前歌曲不在此列表中", Toast.LENGTH_SHORT).show()
                            else {
                                // The actions or collection heading takes exactly one full-width slot.
                                val target = row + 1
                                if (animateMusicLocate(motion, grid.firstVisibleItemIndex, target, grid.layoutInfo.visibleItemsInfo.size))
                                    grid.animateScrollToItem(target)
                                else grid.scrollToItem(target)
                            }
                        }
                    }),
                )
            }) { top, sorting, openSort ->
                ReadingRefresh(
                    isRefreshing = loading, onRefresh = hapticClick(onRefresh), modifier = Modifier.fillMaxSize(),
                    topInset = top, failed = error != null, enabled = interactive && !selecting && !loading && !sorting,
                    resetKey = screen,
                ) {
                    when {
                        library == null || (loading && library.tracks.isEmpty()) ->
                            MusicBrowserMessage("正在读取音乐", busy = true)
                        home -> MusicHome(
                            grid, contentBottom, music, mix, recent, library, error, onRefresh, play,
                            openGroup = ::openGroup, openSection = navigation::library,
                            suggestions = suggestions, refreshSuggestions = { suggestionRound++ },
                            shuffle = shuffle,
                        )
                        error != null && library.tracks.isEmpty() ->
                            MusicBrowserMessage("无法读取音乐", error, onRefresh = onRefresh)
                        library.tracks.isEmpty() ->
                            MusicBrowserMessage("暂无音乐", "请检查音乐文件夹规则，或将歌曲添加到本机后刷新。", onRefresh = onRefresh)
                        else -> MusicCollectionGrid(
                            grid, contentBottom, music, prefs, section, groups, group, tracks,
                            showingResults, results == null, error, onRefresh,
                            currentId, showPlayNext, selecting, selected, onSelect = {
                                if (interactive) { focus.clearFocus(); onSelect(it) }
                            },
                            onAudio = play, onPlayAlbum = { requestPlayback(it, 0, albumOrder = true) }, onShuffle = shuffle,
                            openGroup = ::openGroup, onSort = openSort,
                        )
                    }
                }
            }
        }
        // Preserve each top-level scroll position without retaining an entry for every album opened.
        if (screen.detail == null) holder.SaveableStateProvider(screen.contentKey, body)
        else body()
    }
}
