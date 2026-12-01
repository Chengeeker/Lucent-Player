package com.lucent.player

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Intent
import android.graphics.Bitmap
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.result.IntentSenderRequest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.graphics.rememberGraphicsLayer
import dev.chengeeker.lucent.review.recordBackdrop
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.chengeeker.lucent.*
import dev.chengeeker.lucent.review.GalleryMedia
import dev.chengeeker.lucent.review.GalleryOrigin
import dev.chengeeker.lucent.review.PageStack
import dev.chengeeker.lucent.review.ReviewGallery
import dev.chengeeker.lucent.review.ReviewRoute
import dev.chengeeker.lucent.review.ReviewBottomBar
import dev.chengeeker.lucent.review.ReviewHapticKind
import dev.chengeeker.lucent.review.reviewHaptic
import dev.chengeeker.lucent.review.hapticClick
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@OptIn(ExperimentalAnimationApi::class, coil.annotation.ExperimentalCoilApi::class, androidx.media3.common.util.UnstableApi::class)
@Composable
fun AlbumScreen(app: AlbumApplication, prefs: AlbumPreferences, lock: AppLock, activity: MainActivity, session: LockSession) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var access by remember { mutableStateOf(readMediaAccess(context)) }
    var revision by remember { mutableIntStateOf(0) }
    var index by remember { mutableStateOf<List<IndexedMedia>?>(null) }
    var library by remember { mutableStateOf(MediaLibrary()) }
    var tab by rememberSaveable { mutableStateOf(prefs.defaultTab) }
    var selectedAlbum by rememberSaveable { mutableStateOf<String?>(null) }
    val location = LibraryLocation(tab, selectedAlbum)
    val entries = library.pages[location.page].orEmpty()
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val music = remember(app) { app.music }
    val musicState by music.state.collectAsState()
    var musicExpanded by remember { mutableStateOf(false) }
    // Session-only: swiping the bar down hides UI but does not stop MediaSession.
    var miniDismissed by rememberSaveable { mutableStateOf(false) }
    // A restored mini bar slides upwards; fullscreen-to-mini uses shared elements.
    var miniRevealFromBottom by remember { mutableStateOf(false) }
    var observedMusicTrack by remember { mutableStateOf(musicState.current?.scopeId) }
    var observedMusicPlaying by remember { mutableStateOf(musicState.playing) }
    // A mini-player dismissal is UI-only. Only the selected reappearance policy
    // (or a conscious tap on the top-bar action / new music file) may undo it.
    LaunchedEffect(musicState.current?.scopeId, musicState.playing, prefs.musicMiniRecovery) {
        val currentTrack = musicState.current?.scopeId
        val switched = observedMusicTrack != null && currentTrack != null &&
            observedMusicTrack != currentTrack
        val resumed = !observedMusicPlaying && musicState.playing && currentTrack != null
        if (shouldRestoreMini(prefs.musicMiniRecovery, miniDismissed, switched, resumed)) {
            miniRevealFromBottom = true
            miniDismissed = false
        }
        observedMusicTrack = currentTrack
        observedMusicPlaying = musicState.playing
    }
    LaunchedEffect(access.audio) {
        if (access.audio) music.connect() else music.stop(clear = true)
    }
    var gallery by remember { mutableStateOf<Pair<List<GalleryMedia>, Int>?>(null) }
    var origins by remember { mutableStateOf<Map<Int, GalleryOrigin>>(emptyMap()) }
    var galleryCurrentIndex by remember { mutableStateOf<Int?>(null) }
    var galleryPrepareReturn by remember {
        mutableStateOf<(suspend (Int) -> Unit)?>(null)
    }
    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    var rangeOriginal by remember { mutableStateOf<Set<String>>(emptySet()) }
    var properties by remember { mutableStateOf<List<LocalMedia>?>(null) }
    val routes = remember { mutableStateListOf(ReviewRoute(0, "root")) }
    var nextKey by remember { mutableLongStateOf(1) }
    var folderError by remember { mutableStateOf<String?>(null) }
    val locked = session.locked
    val motionDetector = remember(context) { MotionPhotoDetector(context) }
    val resolveMotion: suspend (GalleryMedia) -> String? = remember(motionDetector) { { motionDetector.find(it) } }
    LaunchedEffect(location) { selecting = false; selected.clear() }
    fun open(name: String) { if (routes.last().name != name) routes.add(ReviewRoute(nextKey++, name)) }
    fun back() { if (routes.size > 1) routes.removeAt(routes.lastIndex) }
    fun refreshLibrary() {
        val next = readMediaAccess(context)
        if (next != access) {
            access = next
            index = null
            library = MediaLibrary()
            selectedAlbum = null
            gallery = null; galleryCurrentIndex = null; galleryPrepareReturn = null
            properties = null; selected.clear(); selecting = false
            Coil.imageLoader(context).memoryCache?.clear()
        }
        revision++
    }
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshLibrary()
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(context, access) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { refreshLibrary() }
        }
        observedMediaCollections(access).forEach { uri -> resolver.registerContentObserver(uri, true, observer) }
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(access, revision, locked) {
        if (!locked && access.any) {
            loading = true
            folderError = null
            try {
                if (index != null) delay(120)
                val scanned = readMediaIndex(context, access)
                if (readMediaAccess(context) != access) refreshLibrary() else index = scanned
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { folderError = "暂时无法读取媒体库，请下拉重试或检查媒体权限。" }
            finally { loading = false }
        }
    }
    LaunchedEffect(index, prefs.mediaFolderRules) {
        val currentIndex = index ?: return@LaunchedEffect
        val rules = prefs.mediaFolderRules
        val view = withContext(Dispatchers.Default) { buildMediaLibrary(currentIndex, rules) }
        library = view
        if (selectedAlbum?.let { it !in view.pages } == true) selectedAlbum = null
        val currentPage = view.pages[selectedAlbum ?: tab.page].orEmpty()
        if (selected.isNotEmpty()) selected.retainAll(currentPage.asSequence().map { it.url }.toSet())
        if (gallery != null) {
            val available = currentPage.asSequence().map { it.url }.toHashSet()
            if (gallery?.first?.any { it.video.ifEmpty { it.url } !in available } == true) {
                gallery = null; galleryCurrentIndex = null; galleryPrepareReturn = null
            }
        }
        val queued = music.state.value.songs
        if (queued.isNotEmpty()) {
            val available = view.pages[LibraryTab.MUSIC.page].orEmpty().asSequence().map { it.url }.toHashSet()
            if (queued.any { it.url !in available }) music.stop(clear = true)
        }
    }
    LaunchedEffect(context) {
        withContext(Dispatchers.IO) {
            prefs.releaseLegacyStorageAccess()
            context.cacheDir.resolve("gallery-originals").deleteRecursively()
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refreshLibrary() }
    fun requestMediaAccess() {
        prefs.markMediaPermissionRequested()
        permission.launch(mediaReadPermissions())
    }
    fun openPermissionSettings() {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }
    LaunchedEffect(locked) {
        if (!locked) {
            if (!access.any && !prefs.mediaPermissionRequested) requestMediaAccess()
        }
    }
    var legacyDeletePreview by remember { mutableStateOf<List<LocalMedia>>(emptyList()) }
    var legacyDeleteQueue by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var legacyDeleteReady by rememberSaveable { mutableStateOf(false) }
    var legacyDeleteRetried by rememberSaveable { mutableStateOf(false) }
    var legacyDeleted by rememberSaveable { mutableIntStateOf(0) }
    var legacyDeleteIndex by rememberSaveable { mutableIntStateOf(0) }
    fun finishDelete(text: String? = null) {
        legacyDeleteReady = false
        legacyDeleteQueue = arrayListOf()
        legacyDeleteRetried = false
        selected.clear()
        selecting = false
        refreshLibrary()
        if (text != null) message = text
    }
    val deleteMedia = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (Build.VERSION.SDK_INT >= 30) {
            if (result.resultCode == Activity.RESULT_OK) finishDelete()
        } else if (result.resultCode == Activity.RESULT_OK) {
            legacyDeleteRetried = true
            legacyDeleteReady = true
        } else finishDelete("已删除 $legacyDeleted 个文件，已取消其余删除。")
    }
    val legacyWritePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) legacyDeleteReady = true else finishDelete("未获得写入权限，文件未删除。")
    }
    LaunchedEffect(legacyDeleteReady) {
        if (!legacyDeleteReady) return@LaunchedEffect
        while (legacyDeleteIndex < legacyDeleteQueue.size) {
            val uri = Uri.parse(legacyDeleteQueue[legacyDeleteIndex])
            try {
                if (isMediaItem(uri) && withContext(Dispatchers.IO) { context.contentResolver.delete(uri, null, null) > 0 })
                    legacyDeleted++
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (Build.VERSION.SDK_INT == 29 && failure is RecoverableSecurityException && !legacyDeleteRetried) {
                    legacyDeleteReady = false
                    val request = IntentSenderRequest.Builder(failure.userAction.actionIntent.intentSender).build()
                    try { deleteMedia.launch(request) }
                    catch (_: Exception) { finishDelete("已删除 $legacyDeleted 个文件，无法确认其余删除。") }
                    return@LaunchedEffect
                }
            }
            legacyDeleteRetried = false
            legacyDeleteIndex++
        }
        finishDelete("已删除 $legacyDeleted 个文件，${legacyDeleteQueue.size - legacyDeleted} 个未能删除。")
    }
    fun requestDelete(items: List<LocalMedia>) {
        if (legacyDeleteQueue.isNotEmpty()) return
        if (items.size > 2000) {
            message = "每次最多删除 2000 个文件。"
            return
        }
        if (Build.VERSION.SDK_INT < 30) {
            legacyDeletePreview = items
            return
        }
        runCatching {
            val uris = items.map { Uri.parse(it.url).also { uri -> check(isMediaItem(uri)) } }
            val request = MediaStore.createDeleteRequest(context.contentResolver, uris)
            deleteMedia.launch(IntentSenderRequest.Builder(request.intentSender).build())
        }.onFailure { message = "无法发起删除，请检查媒体权限。" }
    }
    val predictive = Build.VERSION.SDK_INT >= 34 && prefs.predictive && LocalLucentStyle.current.motion
    BackHandler(enabled = selecting && gallery == null && routes.size == 1) { selecting = false; selected.clear() }
    val canPageBack = !selecting && gallery == null && routes.size > 1
    BackHandler(enabled = !selecting && gallery == null &&
        (selectedAlbum != null || tab != LibraryTab.PHOTOS || routes.size > 1) && !(canPageBack && predictive)) {
        if (routes.size > 1) back()
        else if (selectedAlbum != null) selectedAlbum = null
        else tab = LibraryTab.PHOTOS
    }
    PredictiveBackHandler(enabled = canPageBack && predictive) { events ->
        val route = routes.last()
        try {
            events.collect { if (routes.lastOrNull() === route) route.backProgress = it.progress }
            if (routes.lastOrNull() === route) back()
        } finally { route.backProgress = null }
    }
    // Record only the page underneath the mini-player, never the mini
    // itself: the two glass modes now have a live source without feedback.
    val miniBackdropLayer = rememberGraphicsLayer()
    val miniBackdrop = remember(miniBackdropLayer) {
        dev.chengeeker.lucent.review.ReviewBackdrop(miniBackdropLayer)
    }
    val primaryBarVisible = access.any && !locked && routes.last().name == "root"
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxSize().recordBackdrop(miniBackdrop)) {
        PageStack(routes.toList()) { route ->
            when (route.name) {
                "root" -> {
                    if (!access.any) MediaPermissionPage(::requestMediaAccess, ::openPermissionSettings) { open("settings") }
                    else BrowsePage(location, library, prefs, prefs.showMediaNames, prefs.compactMediaNames,
                        resolveMotion, musicState.current != null && prefs.musicMiniPlayer && !miniDismissed && !musicExpanded,
                        music, loading, folderError, selecting, selected,
                        onBack = { selectedAlbum = null }, onFolder = { selectedAlbum = it.folder },
                        onRefresh = ::refreshLibrary, onSettings = { open("settings") },
                        onSelection = { item -> selecting = true; if (item.url in selected) selected.remove(item.url) else selected.add(item.url) },
                        onSelectMode = { selecting = !selecting; selected.clear() },
                        onRangeSelection = { media, start, end, fresh ->
                            if (fresh) rangeOriginal = selected.toSet()
                            val updated = rangeSelection(rangeOriginal, media, start, end)
                            selecting = true
                            selected.clear()
                            selected.addAll(updated)
                        },
                        onSelectAll = { selected.clear(); selected.addAll(entries.filter { it.image || it.video || it.audio }.map { it.url }) },
                        onAction = { action ->
                            val items = entries.filter { it.url in selected }
                            if (items.isNotEmpty()) when (action) {
                                0 -> properties = items
                                1 -> requestDelete(items)
                            }
                        },
                         galleryCurrentIndex = galleryCurrentIndex,
                        musicDismissed = miniDismissed && musicState.current != null && prefs.musicMiniPlayer,
                        onRestoreMusic = {
                            miniRevealFromBottom = true
                            miniDismissed = false
                            musicExpanded = false // restore the mini card, not fullscreen
                        },
                        onGallery = { media, index, source, prepare ->
                             origins = source
                             galleryPrepareReturn = prepare
                             galleryCurrentIndex = index
                             gallery = media to index
                         },
                        onAudio = { tracks, index ->
                            miniRevealFromBottom = miniDismissed
                            miniDismissed = false
                            if (!locked) {
                                scope.launch {
                                    try { music.playQueue(tracks, index) }
                                    catch (cancelled: CancellationException) { throw cancelled }
                                    catch (error: Exception) { message = error.message ?: "播放失败，请检查音频格式或文件访问权限" }
                                }
                            }
                        })
                }
                "settings" -> SettingsHome(prefs, access, lock, ::back, ::open)
                "library" -> LibrarySettingsPage(prefs, access, ::back,
                    ::requestMediaAccess, ::openPermissionSettings) { kind -> open("folders:${kind.key}") }
                "about" -> AboutLucentPlayerPage(::back)
                "musicSettings" -> MusicSettingsPage(prefs, ::back)
                "appearance" -> AppearancePage(prefs, locked, ::back, ::open)
                "columns" -> ColumnsPage(prefs, false, ::back)
                "folderColumns" -> ColumnsPage(prefs, true, ::back)
                "defaultTab" -> DefaultTabSettingsPage(prefs, ::back)
                "refresh" -> RefreshSettingsPage(prefs, activity, ::back)
                "lock" -> AppLockSettingsPage(lock, activity, locked, ::back) { message = it }
                else -> MediaKind.entries.firstOrNull { route.name == "folders:${it.key}" }?.let { kind ->
                    FolderRulesPage(prefs, kind, locked, ::back) { message = it }
                }
            }
        }
        }
        CompositionLocalProvider(
            dev.chengeeker.lucent.review.LocalBackdrop provides miniBackdrop,
        ) {
        if (primaryBarVisible && gallery == null && !musicExpanded && !selecting) {
            Box(Modifier.align(Alignment.BottomCenter)) {
                val style = LocalLucentStyle.current
                ReviewBottomBar(tab.ordinal, floating = true, glass = style.glass, translucent = style.translucent,
                    names = LibraryTab.entries.map { it.label },
                    inactive = listOf(Icons.Outlined.Photo, Icons.Outlined.PhotoLibrary, Icons.Outlined.LibraryMusic),
                    active = listOf(Icons.Filled.Photo, Icons.Filled.PhotoLibrary, Icons.Filled.LibraryMusic),
                ) { target ->
                    tab = LibraryTab.entries[target]
                    selectedAlbum = null
                }
            }
        }
        GreenMusicPlayerTransition(
            music = music, prefs = prefs, expanded = musicExpanded,
            available = !locked && gallery == null,
            miniDismissed = miniDismissed,
            bottomBarVisible = primaryBarVisible,
            revealFromBottom = miniRevealFromBottom,
            onExpand = {
                miniRevealFromBottom = false
                miniDismissed = false
                musicExpanded = true
            },
            onCollapse = {
                miniRevealFromBottom = false
                musicExpanded = false
            },
            onDismissMini = {
                miniRevealFromBottom = true
                miniDismissed = true
            },
            modifier = Modifier.fillMaxSize(),
        )
        }
    gallery?.takeIf { !locked }?.let { (media, index) ->
                ReviewGallery(media, index, origins,
                    onClose = {
                        gallery = null
                        galleryCurrentIndex = null
                        galleryPrepareReturn = null
                    },
                    resolveMotion = resolveMotion,
                    onPageSettled = { page -> galleryCurrentIndex = page },
                    prepareReturn = { page -> galleryPrepareReturn?.invoke(page) },
                )
        }
    }
    message?.takeIf { !locked }?.let { LucentResult("Lucent Player", it) { message = null } }
    properties?.takeIf { !locked }?.let { items ->
        var dimensions by remember(items) { mutableStateOf<String?>(null) }
        LaunchedEffect(items) {
            val item = items.singleOrNull()
            if (item?.image == true) dimensions = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(Uri.parse(item.url))?.use { input ->
                        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        android.graphics.BitmapFactory.decodeStream(input, null, opts)
                        if (opts.outWidth > 0 && opts.outHeight > 0) "${opts.outWidth} × ${opts.outHeight}" else null
                    }
                }.getOrNull()
            }
        }
        AlertDialog(onDismissRequest = { properties = null }, title = { Text(if (items.size == 1) "文件属性" else "已选择 ${items.size} 个文件") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { items.forEach { item ->
                val parts = item.version.split('|'); val size = parts.getOrNull(2)?.toLongOrNull()
                Text(item.name, style = MaterialTheme.typography.titleSmall)
                Text("格式：${item.name.substringAfterLast('.', "未知").uppercase()}\n大小：${size?.let { "${it} 字节" } ?: "未知"}\n修改时间：${modifiedTimestamp(item)?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)) } ?: "未知"}" +
                    if (items.size == 1 && item.image) "\n图片尺寸：${dimensions ?: "无法读取"}" else "", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
            } } }, confirmButton = { TextButton(onClick = hapticClick { properties = null }) { Text("关闭") } })
    }

    if (legacyDeletePreview.isNotEmpty() && !locked) {
        AlertDialog(onDismissRequest = { legacyDeletePreview = emptyList() },
            title = { Text("删除本地文件？") },
            text = { Text("将永久删除选中的 ${legacyDeletePreview.size} 个文件，此操作无法撤销。") },
            confirmButton = {
                TextButton(onClick = hapticClick {
                    legacyDeleteQueue = ArrayList(legacyDeletePreview.map { it.url })
                    legacyDeletePreview = emptyList()
                    legacyDeleted = 0
                    legacyDeleteIndex = 0
                    if (Build.VERSION.SDK_INT < 29 &&
                        context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                    ) legacyWritePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    else legacyDeleteReady = true
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = hapticClick { legacyDeletePreview = emptyList() }) { Text("取消") } })
    }

}

@OptIn(ExperimentalAnimationApi::class, ExperimentalFoundationApi::class)
@Composable
private fun BrowsePage(location: LibraryLocation, library: MediaLibrary, prefs: AlbumPreferences,
    showMediaNames: Boolean, compactMediaNames: Boolean, resolveMotion: suspend (GalleryMedia) -> String?,
    miniVisible: Boolean, music: LucentPlayerMusicPlayback, loading: Boolean, folderError: String?, selecting: Boolean, selected: List<String>, onBack: () -> Unit, onFolder: (MediaAlbum) -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit,
    onSelection: (LocalMedia) -> Unit, onSelectMode: () -> Unit, onSelectAll: () -> Unit, onAction: (Int) -> Unit,
    onRangeSelection: (List<LocalMedia>, Int, Int, Boolean) -> Unit,
    galleryCurrentIndex: Int?,
    musicDismissed: Boolean,
    onRestoreMusic: () -> Unit,
    onGallery: (List<GalleryMedia>, Int, Map<Int, GalleryOrigin>, suspend (Int) -> Unit) -> Unit,
    onAudio: (List<MusicTrack>, Int) -> Unit) {
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val motion = LocalLucentStyle.current.motion
    val visibleMusicTags by music.discoveredTags.collectAsState()
    val saveableGrid = rememberSaveableStateHolder()
    var albumFlight by remember { mutableStateOf<AlbumPageFlight?>(null) }
    var flightProgress by remember { mutableFloatStateOf(1f) }
    var flightCanvasOrigin by remember { mutableStateOf(Offset.Zero) }
    var albumOpening by remember { mutableStateOf(false) }
    var capturePageFor by remember { mutableStateOf<String?>(null) }
    val pageLayers = remember { mutableMapOf<String, GraphicsLayer>() }
    val albumPageSortCache = remember { LinkedHashMap<String, AlbumPageSortCache>() }
    val albumSortSemaphore = remember { Semaphore(2) }
    suspend fun sortedAlbumPage(folder: String, sort: LibrarySort): List<LocalMedia> {
        val media = library.pages[folder].orEmpty()
        albumPageSortCache[folder]?.takeIf { it.matches(media, sort) }?.let { return it.ordered }
        return albumSortSemaphore.withPermit {
            albumPageSortCache[folder]?.takeIf { it.matches(media, sort) }?.let { return@withPermit it.ordered }
            withContext(Dispatchers.Default) { orderedMedia(media, sort.mode, sort.descending) }.also { ordered ->
                if (folder !in albumPageSortCache && albumPageSortCache.size >= 16)
                    albumPageSortCache.remove(albumPageSortCache.keys.first())
                albumPageSortCache[folder] = AlbumPageSortCache(media, sort, ordered)
            }
        }
    }
    suspend fun capturePage(page: String): Bitmap? {
        val layer = pageLayers[page] ?: return null
        capturePageFor = page
        try {
            repeat(2) { withFrameNanos { } }
            if (pageLayers[page] !== layer) return null
            val bitmap = try { layer.toImageBitmap().asAndroidBitmap() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
            return bitmap?.let(::limitAlbumPageBitmap)
        } finally {
            if (capturePageFor == page) capturePageFor = null
        }
    }
    Box(Modifier.fillMaxSize().onGloballyPositioned { flightCanvasOrigin = it.positionOnScreen() }) {
    AnimatedContent(targetState = location, transitionSpec = {
        if (!motion) EnterTransition.None togetherWith ExitTransition.None
        else if (targetState.album != null && albumFlight?.folder == targetState.album ||
            albumFlight?.closing == true && initialState.album == albumFlight?.folder && targetState.album == null)
            EnterTransition.None togetherWith ExitTransition.None
        else if (targetState.tab != initialState.tab) fadeIn(tween(180)) togetherWith fadeOut(tween(150))
        else if (targetState.album != null)
            (slideInHorizontally(tween(320, easing = CubicBezierEasing(.215f, .61f, .355f, 1f))) { it * direction } + fadeIn(tween(260))) togetherWith
                (slideOutHorizontally(tween(220, easing = CubicBezierEasing(.55f, .055f, .675f, .19f))) { -it / 6 * direction } + fadeOut(tween(220)))
        else
            (slideInHorizontally(tween(280, easing = CubicBezierEasing(.215f, .61f, .355f, 1f))) { -it / 6 * direction } + fadeIn(tween(220))) togetherWith
                (slideOutHorizontally(tween(260, easing = CubicBezierEasing(.55f, .055f, .675f, .19f))) { it * direction } + fadeOut(tween(220)))
    }, label = "library-transition") { path ->
        saveableGrid.SaveableStateProvider(path.page) {
            val albumIndex = path.tab == LibraryTab.ALBUMS && path.album == null
            val visualPage = path.tab == LibraryTab.PHOTOS || path.album != null
            val title = remember(library.albums, path) {
                path.album?.let { folder -> library.albums.firstOrNull { it.folder == folder }?.name } ?: path.title
            }
            val musicPage = path.tab == LibraryTab.MUSIC
            val list = library.pages[path.page].orEmpty()
            val sort = prefs.librarySort(path.sortTab)
            val columns = prefs.columns
            val folderColumns = prefs.folderColumns
            var folderItems by remember(library.albums, albumIndex) { mutableStateOf(emptyList<MediaAlbum>()) }
            LaunchedEffect(library.albums, sort, albumIndex) {
                if (albumIndex) folderItems = withContext(Dispatchers.Default) { orderedAlbums(library.albums, sort) }
            }
            var mediaItems by remember(list, visualPage) { mutableStateOf(emptyList<LocalMedia>()) }
            LaunchedEffect(list, sort, visualPage) {
                if (visualPage) mediaItems = path.album?.let { sortedAlbumPage(it, sort) }
                    ?: withContext(Dispatchers.Default) { orderedMedia(list, sort.mode, sort.descending) }
            }
            val photos = remember(mediaItems) { GalleryItems(mediaItems) }
            val openingAlbum = albumFlight?.takeIf { it.folder == path.album }
            var audioQueue by remember(list, musicPage) { mutableStateOf(emptyList<MusicTrack>()) }
            LaunchedEffect(list, sort, musicPage) {
                if (musicPage) audioQueue = withContext(Dispatchers.Default) {
                    folderAudioQueue(list, sort.mode, sort.descending)
                }
            }
            val audioRows = remember(list, audioQueue) {
                if (audioQueue.isEmpty()) emptyList() else {
                    val byUrl = list.associateBy { it.url }
                    audioQueue.mapIndexedNotNull { index, track -> byUrl[track.url]?.let { index to it } }
                }
            }
            val sourceMap = remember(photos) { mutableMapOf<Int, GalleryOrigin>() }
            val gridState = rememberLazyGridState()
            LaunchedEffect(openingAlbum?.folder, path) {
                val flight = openingAlbum ?: return@LaunchedEffect
                if (path.album != flight.folder) return@LaunchedEffect
                var opened = false
                try {
                    var frames = 0
                    while ((mediaItems.isEmpty() || gridState.layoutInfo.visibleItemsInfo.isEmpty()) && frames++ < 8)
                        withFrameNanos { }
                    if (mediaItems.isEmpty() || gridState.layoutInfo.visibleItemsInfo.isEmpty()) return@LaunchedEffect
                    val targetPage = capturePage(path.page) ?: return@LaunchedEffect
                    val active = albumFlight
                    if (active?.folder != flight.folder || active.source !== flight.source) {
                        targetPage.recycle()
                        return@LaunchedEffect
                    }
                    albumFlight = active.copy(targetPage = targetPage)
                    flightProgress = 0f
                    animate(0f, 1f, animationSpec = tween(if (motion) 320 else 0, easing = FastOutSlowInEasing)) { value, _ ->
                        flightProgress = value
                    }
                    opened = true
                } finally {
                    val active = albumFlight
                    if (active?.folder == flight.folder && active.source === flight.source && !active.closing) {
                        active.source.covered = false
                        flightProgress = 1f
                        withContext(NonCancellable) { withFrameNanos { } }
                        if (opened) {
                            albumFlight = active.copy(targetPage = null)
                            active.targetPage?.recycle()
                        } else {
                            albumFlight = null
                            active.sourcePage.recycle()
                            active.targetPage?.recycle()
                        }
                    }
                }
            }
            val closingAlbum = albumFlight?.takeIf { it.closing && albumIndex }
            LaunchedEffect(closingAlbum?.folder, path) {
                val flight = closingAlbum ?: return@LaunchedEffect
                if (path.album != null) return@LaunchedEffect
                try {
                    animate(1f, 0f, animationSpec = tween(if (motion) 320 else 0, easing = FastOutSlowInEasing)) { value, _ ->
                        flightProgress = value
                    }
                } finally {
                    val active = albumFlight
                    if (active?.closing == true && active.source === flight.source) {
                        active.source.covered = false
                        albumFlight = null
                        flightProgress = 1f
                        withContext(NonCancellable) { withFrameNanos { } }
                        active.sourcePage.recycle()
                        active.targetPage?.recycle()
                    }
                }
            }
            LaunchedEffect(location, albumFlight?.folder, albumFlight?.closing) {
                val flight = albumFlight ?: return@LaunchedEffect
                if (!flight.closing && location.album != flight.folder) {
                    flight.source.covered = false
                    albumFlight = null
                    flightProgress = 1f
                    withContext(NonCancellable) { withFrameNanos { } }
                    flight.sourcePage.recycle()
                    flight.targetPage?.recycle()
                }
            }
            suspend fun revealGalleryImage(index: Int, ensureAnchor: Boolean = false) {
                val target = galleryGridItemIndex(folderItems.size, photos.size, index)
                    ?: return
                if (path != location) return
                if (gridState.layoutInfo.visibleItemsInfo.none { it.index == target })
                    gridState.scrollToItem(target)
                // Follow EVERY current page without spending 12 frames waiting.
                // Only an actual return requests an attached thumbnail origin.
                if (ensureAnchor) repeat(4) {
                    withFrameNanos {}
                    if (gridState.layoutInfo.visibleItemsInfo.any { it.index == target } &&
                        sourceMap[index]?.coordinates?.isAttached == true) return
                }
            }
            LaunchedEffect(galleryCurrentIndex, photos, path, location) {
                val index = galleryCurrentIndex
                if (index != null && path == location)
                    revealGalleryImage(index)
            }
            val scope = rememberCoroutineScope()
            fun closeAlbum() {
                val flight = albumFlight
                if (!motion || path.album == null || flightProgress < 1f || flight?.folder != path.album || flight.closing) {
                    onBack()
                    return
                }
                scope.launch {
                    val detailPage = capturePage(path.page)
                    val active = albumFlight
                    if (detailPage != null && active?.folder == path.album && active.source === flight.source && !active.closing) {
                        active.targetPage?.takeIf { it !== detailPage }?.recycle()
                        albumFlight = active.copy(targetPage = detailPage, closing = true)
                        flightProgress = 1f
                    } else {
                        detailPage?.recycle()
                        if (active?.folder == path.album && active.source === flight.source) {
                            active.source.covered = false
                            albumFlight = null
                            flightProgress = 1f
                            withContext(NonCancellable) { withFrameNanos { } }
                            active.sourcePage.recycle()
                            active.targetPage?.recycle()
                        }
                    }
                    onBack()
                }
            }
            BackHandler(enabled = path == location && path.album != null && !selecting && !albumOpening) {
                closeAlbum()
            }
            var moreOpen by remember { mutableStateOf(false) }
            var columnsOpen by remember { mutableStateOf(false) }
            var sortOpen by remember { mutableStateOf(false) }
            val pressTick = reviewHaptic(ReviewHapticKind.LONG_PRESS)
            val audioTapTick = reviewHaptic()
            val selectionTick = reviewHaptic(ReviewHapticKind.SELECTION)
            val titleTick = reviewHaptic()
            val pageLayer = rememberGraphicsLayer()
            DisposableEffect(path.page, pageLayer) {
                pageLayers[path.page] = pageLayer
                onDispose { if (pageLayers[path.page] === pageLayer) pageLayers.remove(path.page) }
            }
            Box(Modifier.fillMaxSize().drawWithContent {
                if (capturePageFor == path.page) pageLayer.record { this@drawWithContent.drawContent() }
                drawContent()
            }) {
            BackdropHost(overlay = {
                LucentHeader(if (selecting) "已选择 ${selected.size} 项" else title,
                    onBack = if (path.album != null) ::closeAlbum else null,
                    onTitleDoubleTap = { titleTick(); scope.launch { gridState.animateScrollToItem(0) } },
                    actions = {
                        if (selecting) {
                            LucentIcon(Icons.Outlined.SelectAll, "全选", onClick = onSelectAll)
                            LucentIcon(Icons.Outlined.Close, "取消选择", onClick = onSelectMode)
                        } else {
                            if (musicDismissed) {
                                LucentIcon(Icons.Outlined.LibraryMusic, "重新打开音乐播放器", onClick = onRestoreMusic)
                            }
                            if (!musicPage) Box {
                                val currentColumns = if (albumIndex) folderColumns else columns
                                val columnLabel = if (albumIndex) "每行图集数量" else "每行图片与视频"
                                LucentIcon(Icons.Outlined.GridView, columnLabel, onClick = { columnsOpen = true })
                                DropdownMenu(expanded = columnsOpen, onDismissRequest = { columnsOpen = false },
                                    modifier = Modifier.widthIn(min = 188.dp, max = 240.dp),
                                    shape = RoundedCornerShape(22.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    Text(columnLabel, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium)
                                    (1..5).forEach { value ->
                                        DropdownMenuItem(text = { Text("${value} 列") },
                                            leadingIcon = { Icon(if (currentColumns == value) Icons.Outlined.RadioButtonChecked else Icons.Outlined.RadioButtonUnchecked, null) },
                                            onClick = hapticClick { columnsOpen = false; if (albumIndex) prefs.updateFolderColumns(value) else prefs.updateColumns(value) })
                                    }
                                }
                            }
                            Box {
                                LucentIcon(Icons.Outlined.MoreVert, "更多", onClick = { moreOpen = true; sortOpen = false })
                                DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false },
                                    modifier = Modifier.widthIn(min = 208.dp, max = 240.dp),
                                    shape = RoundedCornerShape(24.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    if (!albumIndex) DropdownMenuItem(text = { Text("多选") }, leadingIcon = { Icon(Icons.Outlined.Checklist, null) },
                                        onClick = hapticClick { moreOpen = false; onSelectMode() })
                                    DropdownMenuItem(text = { Text("刷新") }, leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                                        onClick = hapticClick { moreOpen = false; onRefresh() })
                                    HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                                    DropdownMenuItem(text = { Text("排序方式") },
                                        leadingIcon = { Icon(Icons.Outlined.Sort, null) },
                                        trailingIcon = { Icon(Icons.Outlined.ChevronRight, "进入排序菜单") },
                                        onClick = hapticClick { moreOpen = false; sortOpen = true })
                                    DropdownMenuItem(text = { Text("设置") }, leadingIcon = { Icon(Icons.Outlined.Settings, null) },
                                        onClick = hapticClick { moreOpen = false; onSettings() })
                                }
                                DropdownMenu(expanded = sortOpen, onDismissRequest = { sortOpen = false },
                                    modifier = Modifier.widthIn(min = 208.dp, max = 240.dp),
                                    shape = RoundedCornerShape(24.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    DropdownMenuItem(text = { Text("排序方式", style = MaterialTheme.typography.titleSmall) },
                                        leadingIcon = { Icon(Icons.Outlined.ArrowBack, null) },
                                        onClick = hapticClick { sortOpen = false; moreOpen = true })
                                    HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
                                    path.sortTab.sortModes.forEach { mode ->
                                        DropdownMenuItem(text = { Text(mode.label) },
                                            leadingIcon = { if (sort.mode == mode) Icon(Icons.Outlined.Check, null) },
                                            trailingIcon = {
                                                if (sort.mode == mode) Icon(
                                                    if (sort.descending) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward,
                                                    if (sort.descending) "降序" else "升序"
                                                )
                                            },
                                            onClick = hapticClick { sortOpen = false; prefs.updateLibrarySort(path.sortTab, mode) })
                                    }
                                }
                            }
                        }
                    })
                // The bottom action bar is stationary: MINI rises first, then this
                // bar fades in. On exit the bar fades out before MINI lowers.
                AnimatedVisibility(
                    visible = selecting && path == location,
                    modifier = Modifier.align(Alignment.BottomCenter),
                    enter = if (motion) fadeIn(tween(
                        MiniSelectionMotionTiming.BAR_FADE_IN_MS,
                        delayMillis = if (miniVisible) MiniSelectionMotionTiming.BAR_FADE_IN_DELAY_MS else 0,
                    )) else EnterTransition.None,
                    exit = if (motion) fadeOut(tween(
                        MiniSelectionMotionTiming.BAR_FADE_OUT_MS,
                    )) else ExitTransition.None,
                ) {
                        ReviewBottomBar(-1, floating = true,
                            glass = LocalLucentStyle.current.glass,
                            translucent = LocalLucentStyle.current.translucent,
                            names = listOf("属性", "删除"),
                            inactive = listOf(Icons.Outlined.Info, Icons.Outlined.Delete),
                            active = listOf(Icons.Outlined.Info, Icons.Outlined.Delete),
                            select = onAction,
                        )
                }
            }) {
                val mediaStart = folderItems.size + if (folderItems.isNotEmpty() && mediaItems.isNotEmpty()) 1 else 0
                PullToRefreshBox(
                    isRefreshing = loading && path == location,
                    onRefresh = { if (!loading && path == location) { titleTick(); onRefresh() } },
                    modifier = Modifier.fillMaxSize().statusBarsPadding().padding(top = 56.dp),
                ) {
                LazyVerticalGrid(columns = GridCells.Fixed(if (albumIndex) folderColumns else columns), state = gridState,
                    horizontalArrangement = Arrangement.spacedBy(if (albumIndex) 9.dp else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(if (albumIndex) 18.dp else 0.dp),
                    modifier = Modifier.fillMaxSize().pointerInput(path, mediaItems) {
                        fun mediaAt(position: androidx.compose.ui.geometry.Offset): Int? {
                            val cell = gridState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                position.x >= info.offset.x && position.x < info.offset.x + info.size.width &&
                                    position.y >= info.offset.y && position.y < info.offset.y + info.size.height
                            } ?: return null
                            return (cell.index - mediaStart).takeIf { it in mediaItems.indices }
                        }
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val pressed = awaitLongPressOrCancellation(down.id)
                            if (pressed != null && path == location) {
                                val anchor = mediaAt(pressed.position)
                                if (anchor != null) {
                                    pressed.consume()
                                    pressTick()
                                    onRangeSelection(mediaItems, anchor, anchor, true)
                                    var latest = anchor
                                    while (true) {
                                        // Consume UP before child click handlers run.
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            break
                                        }
                                        val index = mediaAt(change.position)
                                        if (index != null && index != latest) {
                                            latest = index
                                            selectionTick()
                                            onRangeSelection(mediaItems, anchor, latest, false)
                                        }
                                        change.consume()
                                    }
                                }
                            }
                        }
                    },
                    contentPadding = PaddingValues(start = 13.dp, end = 13.dp, top = 13.dp,
                        bottom = 96.dp + selectionBarClearance(miniVisible) +
                            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
                    items(folderItems, key = { it.folder }) { album ->
                        val albumMedia = library.pages[album.folder].orEmpty()
                        val albumMediaSort = prefs.librarySort(LibraryTab.PHOTOS)
                        LaunchedEffect(album.folder, albumMedia, albumMediaSort) {
                            sortedAlbumPage(album.folder, albumMediaSort)
                        }
                        val origin = remember(album.folder) { GalleryOrigin(16.dp) }
                        FolderCard(album, folderColumns, origin,
                            path == location && !albumOpening && albumFlight == null) {
                            if (!motion) {
                                onFolder(album)
                            } else {
                                albumOpening = true
                                scope.launch {
                                    val sourcePage = capturePage(path.page)
                                    val coordinates = origin.coordinates?.takeIf { it.isAttached }
                                    if (sourcePage != null && coordinates != null) {
                                        val position = coordinates.positionOnScreen()
                                        origin.covered = true
                                        albumFlight = AlbumPageFlight(
                                            album.folder, origin, sourcePage,
                                            Rect(position, Size(coordinates.size.width.toFloat(), coordinates.size.height.toFloat())),
                                        )
                                        flightProgress = 0f
                                    } else {
                                        sourcePage?.recycle()
                                    }
                                    albumOpening = false
                                    onFolder(album)
                                }
                            }
                        }
                    }
                    if (folderItems.isNotEmpty() && photos.isNotEmpty()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(2.dp)) }
                    items(photos.size, key = { mediaItems[it].url }) { index ->
                        val item = mediaItems[index]
                        val albumOrigin = sourceMap.getOrPut(index) { GalleryOrigin(12.dp) }
                        val motionPhoto by produceState(false, photos[index].url, photos[index].sourceVersion, resolveMotion) {
                            value = resolveMotion(photos[index]) != null
                        }
                        val namedCard = showMediaNames && columns <= 3
                        val openOrSelect: () -> Unit = {
                            if (path == location) {
                                if (selecting) onSelection(item)
                                else onGallery(photos, index, sourceMap) { target ->
                                    revealGalleryImage(target, ensureAnchor = true)
                                }
                            }
                        }
                        Column(
                            Modifier.padding(3.dp).then(
                                if (namedCard) Modifier.clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                else Modifier
                            )
                        ) {
                            Box {
                                GalleryThumbnail(
                                    photos[index],
                                    albumOrigin,
                                    Modifier.fillMaxWidth().aspectRatio(1f)
                                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)),
                                    onLongClick = null,
                                    motionPhoto = motionPhoto,
                                    onClick = openOrSelect,
                                )
                                if (selecting) Icon(
                                    if (item.url in selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                    "选择 ${item.name}",
                                    Modifier.align(Alignment.TopEnd).padding(6.dp).clip(CircleShape)
                                        .background(Color.Black.copy(alpha = .45f)).padding(2.dp),
                                    tint = Color.White,
                                )
                            }
                            if (namedCard) {
                                Box(
                                    Modifier.fillMaxWidth().height(if (columns <= 2) 54.dp else 33.dp)
                                        .lucentClick(onClick = openOrSelect)
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Text(
                                        displayMediaFilename(item.name, compactMediaNames),
                                        maxLines = if (columns <= 2) 2 else 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = if (columns <= 2) MaterialTheme.typography.bodySmall else MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                    }
                    if (audioRows.isNotEmpty()) {
                        item(key = "music-heading", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                            Row(Modifier.fillMaxWidth().padding(start = 7.dp, end = 7.dp, top = 14.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.LibraryMusic, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(10.dp))
                                Text("音乐 · " + audioRows.size + " 首",
                                    style = MaterialTheme.typography.titleSmall)
                            }
                        }
                        items(audioRows, key = { (_, item) -> item.url },
                            span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { (index, item) ->
                            val musicTrack = audioQueue[index]
                            val mediaTags = visibleMusicTags[musicTrack.scopeId]
                            LaunchedEffect(musicTrack.scopeId) { music.warmTags(musicTrack) }
                            val track = remember(musicTrack, mediaTags) { musicListTrack(musicTrack, mediaTags) }
                            val artworkBytes = mediaTags?.cover
                            var artwork by remember(artworkBytes) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
                            LaunchedEffect(artworkBytes) {
                                if (artworkBytes != null) artwork = withContext(Dispatchers.Default) { decodeMusicArtwork(artworkBytes) }
                            }
                            LucentCard(Modifier.padding(horizontal = 3.dp, vertical = 3.dp)) {
                                Row(
                                    Modifier.fillMaxWidth()
                                        .combinedClickable(
                                            onClick = {
                                                if (path == location) {
                                                    audioTapTick()
                                                    if (selecting) onSelection(item) else onAudio(audioQueue, index)
                                                }
                                            },
                                            onLongClick = { if (path == location) { pressTick(); onSelection(item) } }
                                        )
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    GreenMusicCover(track, Modifier.size(48.dp), 14.dp, decodedForList = artwork, listArtworkReady = true)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                                        Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodyLarge)
                                        Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Icon(if (selecting) {
                                        if (item.url in selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked
                                    } else Icons.Outlined.PlayArrow, "播放或选择")
                                }
                            }
                        }
                    }
                    if (!loading && folderError != null && path == location) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        LucentCard { Column(Modifier.padding(16.dp)) { Text("无法读取媒体库", style = MaterialTheme.typography.titleMedium); Text(folderError, color = MaterialTheme.colorScheme.error); LucentAction("重试", onClick = onRefresh) } }
                    }
                    if (!loading && folderError == null && list.isEmpty() && (!albumIndex || library.albums.isEmpty())) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        val emptyTitle = when {
                            albumIndex -> "暂无图集"
                            musicPage -> "暂无音乐"
                            else -> "暂无照片和视频"
                        }
                        LucentEmpty(emptyTitle, "可以在设置中检查媒体权限和文件夹屏蔽规则。")
                    }
                }
                }
            }
            }
        }
    }
    val flight = albumFlight
    if (flight != null && (flight.closing || flightProgress < 1f)) {
        val sourcePage = remember(flight.sourcePage) { flight.sourcePage.asImageBitmap() }
        val targetPage = remember(flight.targetPage) { flight.targetPage?.asImageBitmap() }
        Canvas(Modifier.fillMaxSize().clipToBounds()) {
            drawImage(sourcePage, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()))
            val page = targetPage ?: return@Canvas
            val progress = flightProgress.coerceIn(0f, 1f)
            val rect = albumPageFlightRect(flight.startBounds.translate(-flightCanvasOrigin), Size(size.width, size.height), progress)
            val path = Path().apply { addRoundRect(RoundRect(rect, CornerRadius(16.dp.toPx() * (1f - progress)))) }
            clipPath(path) {
                drawImage(page,
                    dstOffset = androidx.compose.ui.unit.IntOffset(rect.left.toInt(), rect.top.toInt()),
                    dstSize = androidx.compose.ui.unit.IntSize(rect.width.toInt().coerceAtLeast(1), rect.height.toInt().coerceAtLeast(1)))
            }
        }
    }
    }
}

private data class AlbumPageFlight(
    val folder: String,
    val source: GalleryOrigin,
    val sourcePage: Bitmap,
    val startBounds: Rect,
    val targetPage: Bitmap? = null,
    val closing: Boolean = false,
)

internal data class AlbumPageSortCache(
    val source: List<LocalMedia>,
    val sort: LibrarySort,
    val ordered: List<LocalMedia>,
) {
    fun matches(media: List<LocalMedia>, currentSort: LibrarySort) = source === media && sort == currentSort
}

internal fun albumPageFlightRect(start: Rect, canvas: Size, progress: Float): Rect {
    val t = progress.coerceIn(0f, 1f)
    fun mix(from: Float, to: Float) = from + (to - from) * t
    return Rect(Offset(mix(start.left, 0f), mix(start.top, 0f)),
        Offset(mix(start.right, canvas.width), mix(start.bottom, canvas.height)))
}

private fun limitAlbumPageBitmap(bitmap: Bitmap): Bitmap {
    val scale = minOf(1f, 1920f / maxOf(bitmap.width, bitmap.height))
    if (scale == 1f) return bitmap
    return Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
        (bitmap.height * scale).toInt().coerceAtLeast(1), true).also { bitmap.recycle() }
}

@Composable
private fun FolderCard(album: MediaAlbum, columns: Int, origin: GalleryOrigin, enabled: Boolean, onClick: () -> Unit) {
    val cover = album.cover
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .lucentClick(enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(if (columns == 1) 1.7f else 1f)
                .clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            GalleryThumbnail(
                GalleryItems(listOf(cover)).single(), origin, Modifier.fillMaxSize(),
                onClick = { if (enabled) onClick() },
            )
        }
        Text(album.name, Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp),
            style = if (columns >= 4) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(album.count.toString(), Modifier.padding(top = 2.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun MediaPermissionPage(onAuthorize: () -> Unit, onSystemSettings: () -> Unit, onSettings: () -> Unit) {
    BackdropHost(overlay = {
        LucentHeader("Lucent Player", actions = {
            IconButton(onClick = hapticClick { onSettings() }) {
                Icon(Icons.Outlined.Settings, "设置")
            }
        })
    }) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(24.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            LucentEmpty("允许访问本机媒体", "授权后自动显示本机相册、视频和音乐。")
            LucentAction("授权读取媒体", onClick = onAuthorize)
            TextButton(onClick = hapticClick { onSystemSettings() }) { Text("系统权限设置") }
        }
    }
}

internal fun galleryGridItemIndex(folderCount: Int, mediaCount: Int, mediaIndex: Int): Int? {
    if (folderCount < 0 || mediaCount <= 0 || mediaIndex !in 0 until mediaCount) return null
    val separator = if (folderCount > 0) 1 else 0
    return folderCount + separator + mediaIndex
}


/**
 * Compact mini content: 58dp row + 10dp surrounding vertical padding = 68dp.
 * Add enough grid scroll clearance behind the two stacked bottom surfaces.
 * Music progress style affects only FULLSCREEN and no longer changes this.
 */
internal fun selectionBarClearance(miniVisible: Boolean): androidx.compose.ui.unit.Dp =
    if (miniVisible) 86.dp else 0.dp
