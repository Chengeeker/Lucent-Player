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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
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

@Stable
internal class MusicNavigation(start: MusicDestination) {
    var destination by mutableStateOf(start)
        private set
    var section by mutableStateOf(MusicSection.SONGS)
        private set
    var detail by mutableStateOf<String?>(null)
    var query by mutableStateOf("")
    var topRequest by mutableIntStateOf(0)
        private set

    fun select(next: MusicDestination) {
        if (destination == next && detail == null) topRequest++
        detail = null
        destination = next
    }

    fun library(next: MusicSection) {
        if (destination == MusicDestination.LIBRARY && detail == null && section == next) topRequest++
        section = next
        detail = null
        destination = MusicDestination.LIBRARY
    }

    fun back() {
        when {
            detail != null -> detail = null
            destination == MusicDestination.SEARCH && query.isNotEmpty() -> query = ""
            else -> select(MusicDestination.HOME)
        }
    }

    companion object {
        val Saver = listSaver<MusicNavigation, String>(
            save = { listOf(it.destination.name, it.section.name, it.detail.orEmpty(), it.query) },
            restore = { data ->
                MusicNavigation(MusicDestination.valueOf(data[0])).apply {
                    section = MusicSection.valueOf(data[1])
                    detail = data[2].ifEmpty { null }
                    query = data[3]
                }
            },
        )
    }
}

@Composable
internal fun MusicModeBar(navigation: MusicNavigation, selecting: Boolean, onAction: (Int) -> Unit) {
    val style = LocalLucentStyle.current
    val focus = LocalFocusManager.current
    if (selecting) {
        val actions = listOf(Icons.Outlined.Info, Icons.Outlined.Delete)
        ReviewBottomBar(-1, true, style.glass, style.translucent, listOf("属性", "删除"), actions, actions, onAction)
    } else {
        ReviewBottomBar(navigation.destination.ordinal, true, style.glass, style.translucent,
            names = MusicDestination.entries.map { it.label },
            inactive = listOf(Icons.Outlined.Home, Icons.Outlined.Search, Icons.Outlined.LibraryMusic),
            active = listOf(Icons.Filled.Home, Icons.Filled.Search, Icons.Filled.LibraryMusic),
        ) { target ->
            focus.clearFocus()
            navigation.select(MusicDestination.entries[target])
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

private data class MusicPage(val destination: MusicDestination, val section: MusicSection?, val detail: String?)

@Composable
internal fun MusicBrowser(
    navigation: MusicNavigation, prefs: AlbumPreferences, music: LucentPlayerMusicPlayback,
    media: List<LocalMedia>, index: List<IndexedMedia>, loading: Boolean, error: String?, active: Boolean,
    miniVisible: Boolean, musicDismissed: Boolean, currentId: String?, showPlayNext: Boolean,
    selecting: Boolean, selected: List<String>, onRefresh: () -> Unit, onSettings: () -> Unit,
    onSelect: (String) -> Unit, onSelectAll: (List<MusicTrack>) -> Unit, onCancelSelection: () -> Unit,
    onRestoreMusic: () -> Unit, onAudio: (List<MusicTrack>, Int, Boolean, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val motion = LocalLucentStyle.current.motion
    val day = musicDay()
    val sort = prefs.librarySort(LibraryTab.MUSIC)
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
    var favorites by remember(library) { mutableStateOf(emptyList<MusicTrack>()) }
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
    LaunchedEffect(active) {
        // The mini player can open directly above a focused search field.
        if (!active && destination == MusicDestination.SEARCH) focus.clearFocus()
    }
    val detail = navigation.detail
    val page = MusicPage(destination, navigation.section.takeIf { destination == MusicDestination.LIBRARY }, detail)
    val holder = rememberSaveableStateHolder()
    val tabs = rememberLazyListState()
    BackHandler(enabled = active && !selecting && (detail != null || destination != MusicDestination.HOME)) {
        focus.clearFocus()
        navigation.back()
    }
    val contentBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
        96.dp + selectionBarClearance(miniVisible)
    AnimatedContent(
        targetState = page,
        contentKey = { it.destination to it.detail },
        modifier = Modifier.fillMaxSize().clipToBounds()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
        transitionSpec = {
            val direction = when {
                targetState.detail != null -> 1
                initialState.detail != null -> -1
                else -> targetState.destination.ordinal.compareTo(initialState.destination.ordinal)
            }
            if (!motion) EnterTransition.None togetherWith ExitTransition.None
            else (fadeIn(tween(190)) + slideInHorizontally(tween(220)) { it * direction / 8 }) togetherWith
                (fadeOut(tween(130)) + slideOutHorizontally(tween(190)) { -it * direction / 10 })
        }, label = "music-browser",
    ) { screen ->
        val home = screen.destination == MusicDestination.HOME && screen.detail == null
        val searching = screen.destination == MusicDestination.SEARCH && screen.detail == null
        val section = screen.section.takeIf { screen.detail == null }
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
            searching -> if (query.isEmpty()) recent else results.orEmpty()
            section == MusicSection.FAVORITES -> favorites
            section == MusicSection.RECENT -> recent
            section == MusicSection.SONGS -> library?.tracks.orEmpty()
            else -> emptyList()
        }
        val scope = rememberCoroutineScope()
        val interactive = active && page == screen
        fun requestPlayback(queue: List<MusicTrack>, start: Int, albumOrder: Boolean, shuffleAll: Boolean = false) {
            if (interactive && !selecting) {
                focus.clearFocus()
                onAudio(queue, start, albumOrder, shuffleAll)
            }
        }
        val play: (List<MusicTrack>, Int) -> Unit = { queue, start -> requestPlayback(queue, start, albumOrder = false) }
        val shuffle: (List<MusicTrack>) -> Unit = { queue ->
            requestPlayback(queue, 0, albumOrder = false, shuffleAll = true)
        }
        val body: @Composable () -> Unit = {
            val grid = rememberLazyGridState()
            var lastTop by remember { mutableIntStateOf(navigation.topRequest) }
            LaunchedEffect(navigation.topRequest) {
                if (screen == page && lastTop != navigation.topRequest) {
                    lastTop = navigation.topRequest
                    if (motion) grid.animateScrollToItem(0) else grid.scrollToItem(0)
                }
            }
            if (searching) {
                var previous by remember { mutableStateOf(query) }
                LaunchedEffect(query) {
                    if (previous != query) grid.scrollToItem(0)
                    previous = query
                }
            }
            Column(Modifier.fillMaxSize().then(if (searching) Modifier.imePadding() else Modifier)) {
                if (home && !selecting) MusicHomeHeader(
                    search = { navigation.select(MusicDestination.SEARCH) },
                    favorites = { navigation.library(MusicSection.FAVORITES) },
                    restore = onRestoreMusic.takeIf { musicDismissed }, settings = onSettings,
                ) else MusicBrowserHeader(
                    title = group?.title ?: screen.destination.label,
                    back = if (screen.detail != null) navigation::back else null,
                    selectedCount = if (selecting) selected.size else null,
                    onSelectAll = { onSelectAll(tracks) }, onCancelSelection = onCancelSelection,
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
                if (!selecting && section != null) MusicSectionTabs(section, tabs, navigation::library)
                if (!selecting && searching) MusicSearchField(navigation.query) { navigation.query = it }
                ReadingRefresh(
                    isRefreshing = loading, onRefresh = hapticClick(onRefresh), modifier = Modifier.fillMaxSize(),
                    topInset = 0.dp, failed = error != null, enabled = interactive && !selecting && !loading,
                    resetKey = screen,
                ) {
                    when {
                        library == null || (loading && library.tracks.isEmpty()) ->
                            MusicBrowserMessage("正在读取音乐", busy = true)
                        home -> MusicHome(
                            grid, contentBottom, music, mix, recent, library, error, onRefresh, play,
                            openGroup = { navigation.detail = it }, openSection = navigation::library,
                            suggestions = suggestions, refreshSuggestions = { suggestionRound++ },
                            shuffle = shuffle,
                        )
                        error != null && library.tracks.isEmpty() ->
                            MusicBrowserMessage("无法读取音乐", error, onRefresh = onRefresh)
                        library.tracks.isEmpty() ->
                            MusicBrowserMessage("暂无音乐", "请检查音乐文件夹规则，或将歌曲添加到本机后刷新。", onRefresh = onRefresh)
                        else -> MusicCollectionGrid(
                            grid, contentBottom, music, prefs, section, groups, group, tracks,
                            searching, query, results == null, error, onRefresh,
                            currentId, showPlayNext, selecting, selected, onSelect = {
                                if (interactive) { focus.clearFocus(); onSelect(it) }
                            },
                            onAudio = play, onPlayAlbum = { requestPlayback(it, 0, albumOrder = true) }, onShuffle = shuffle,
                            openGroup = { navigation.detail = it },
                        )
                    }
                }
            }
        }
        // Preserve each top-level scroll position without retaining an entry for every album opened.
        if (screen.detail == null) holder.SaveableStateProvider("${screen.destination}:${screen.section}", body)
        else body()
    }
}
