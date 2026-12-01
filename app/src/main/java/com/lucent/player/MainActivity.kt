package com.lucent.player

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Intent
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
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.rememberGraphicsLayer
import dev.chengeeker.lucent.review.recordBackdrop
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.Coil
import dev.chengeeker.lucent.*
import dev.chengeeker.lucent.review.GalleryMedia
import dev.chengeeker.lucent.review.GalleryOrigin
import dev.chengeeker.lucent.review.PageStack
import dev.chengeeker.lucent.review.ReviewGallery
import dev.chengeeker.lucent.review.GalleryOriginalLoader
import dev.chengeeker.lucent.review.ReviewRoute
import dev.chengeeker.lucent.review.ReviewBottomBar
import dev.chengeeker.lucent.review.ReviewHapticKind
import dev.chengeeker.lucent.review.reviewHaptic
import dev.chengeeker.lucent.review.hapticClick
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A finished cover decode; null image means no supported artwork. */
internal data class MusicListArtwork(
    val image: androidx.compose.ui.graphics.ImageBitmap?,
)

@OptIn(ExperimentalAnimationApi::class, coil.annotation.ExperimentalCoilApi::class, androidx.media3.common.util.UnstableApi::class)
@Composable
fun AlbumScreen(app: AlbumApplication, prefs: AlbumPreferences, lock: AppLock, activity: MainActivity, session: LockSession) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var access by remember { mutableStateOf(readMediaAccess(context)) }
    var revision by remember { mutableIntStateOf(0) }
    var index by remember { mutableStateOf<List<IndexedMedia>?>(null) }
    var library by remember { mutableStateOf(MediaLibrary()) }
    var folders by remember { mutableStateOf(listOf<LocalMedia>()) }
    val entries = library.pages[folders.lastOrNull()?.url.orEmpty()].orEmpty()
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
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) message = "未获得通知权限，系统可能不会显示音乐通知；可在系统设置中重新授权。"
    }
    fun requestMusicNotification() {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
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
    var pending by remember { mutableStateOf<GalleryMedia?>(null) }
    var saving by remember { mutableStateOf(false) }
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
    val originalLoader: GalleryOriginalLoader = remember(context, entries) {
        val store = LocalGalleryOriginalLoader(context)
        val load: GalleryOriginalLoader = { item, report ->
            store.obtain(item, entries.firstOrNull { it.url == item.url }?.version.orEmpty(), report)
        }
        load
    }
    LaunchedEffect(folders) { selecting = false; selected.clear() }
    fun download(items: List<LocalMedia>) {
        if (saving || items.isEmpty()) return
        val kindsMissing = items.mapNotNull { item ->
            mediaSaveKind(item)?.takeIf { prefs.treeFor(it).isBlank() }
        }.distinct()
        if (kindsMissing.isNotEmpty()) {
            message = "请先在设置 → 存储设置中选择" +
                kindsMissing.joinToString("、") { it.label } + "保存目录。"
            return
        }
        saving = true
        scope.launch {
            var completed = 0
            val failures = mutableListOf<String>()
            items.forEach { item ->
                try {
                    val targetTree = prefs.treeFor(item)
                    require(targetTree.isNotBlank()) { "未设置对应媒体目录" }
                    withContext(Dispatchers.IO) { saveToTree(context, targetTree, item) }
                    completed++
                }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { failures += item.name }
            }
            saving = false
            message = if (failures.isEmpty()) "已保存 $completed 个文件。" else "已保存 $completed 个文件，${failures.size} 个失败。请检查目录授权和存储空间后重试。"
        }
    }
    fun open(name: String) { if (!loading && routes.last().name != name) routes.add(ReviewRoute(nextKey++, name)) }
    fun back() { if (!loading && routes.size > 1) routes.removeAt(routes.lastIndex) }
    fun refreshLibrary() {
        val next = readMediaAccess(context)
        if (next != access) {
            access = next
            index = null
            library = MediaLibrary()
            folders = emptyList()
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
    LaunchedEffect(access, revision, locked, session.cacheChecked) {
        if (!locked && session.cacheChecked && access.any) {
            loading = true
            folderError = null
            try {
                delay(120)
                val scanned = readMediaIndex(context, access)
                if (readMediaAccess(context) != access) refreshLibrary() else index = scanned
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { folderError = "暂时无法读取媒体库，请下拉重试或检查媒体权限。" }
            finally { loading = false }
        }
    }
    LaunchedEffect(index, prefs.blockedFolders) {
        val currentIndex = index ?: return@LaunchedEffect
        val excluded = prefs.blockedFolders
        val view = withContext(Dispatchers.Default) { buildMediaLibrary(currentIndex, excluded) }
        library = view
        if (folders.lastOrNull()?.url?.let { it !in view.pages } == true) folders = emptyList()
        val currentPage = view.pages[folders.lastOrNull()?.url.orEmpty()].orEmpty()
        if (selected.isNotEmpty()) selected.retainAll(currentPage.asSequence().map { it.url }.toSet())
        if (gallery != null) {
            val available = currentPage.asSequence().map { it.url }.toHashSet()
            if (gallery?.first?.any { it.video.ifEmpty { it.url } !in available } == true) {
                gallery = null; galleryCurrentIndex = null; galleryPrepareReturn = null
            }
        }
        val queued = music.state.value.songs
        if (queued.isNotEmpty()) {
            val available = view.pages[MUSIC_PAGE].orEmpty().asSequence().map { it.url }.toHashSet()
            if (queued.any { it.url !in available }) music.stop(clear = true)
        }
    }
    LaunchedEffect(locked) {
        if (!locked && !session.cacheChecked) {
            val threshold = prefs.cacheThreshold
            if (threshold > 0) try {
                withContext(Dispatchers.IO) {
                    val cache = Coil.imageLoader(context).diskCache
                    val originalDir = context.cacheDir.resolve("gallery-originals")
                    val originalBytes = originalDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L
                    if ((cache?.size ?: 0L) + originalBytes > threshold.toLong() * 1024 * 1024) {
                        cache?.clear()
                        originalDir.deleteRecursively()
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { message = "启动时清理缓存失败，已保留现有缓存。" }
            session.cacheChecked = true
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
    LaunchedEffect(locked, session.cacheChecked) {
        if (!locked && session.cacheChecked) {
            prefs.releasePreviousSourceFolder(context)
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
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val item = pending; pending = null
        if (uri != null && item != null) {
            saving = true
            scope.launch {
                val url = item.video.ifBlank { item.url }.substringBefore('#')
                val result = runCatching { withContext(Dispatchers.IO) {
                    copyLocalMedia(context, Uri.parse(url), uri)
                } }
                result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
                message = result.fold({ "文件已保存" }, { it.message ?: "保存失败，请重试" }); saving = false
            }
        }
    }
    val predictive = Build.VERSION.SDK_INT >= 34 && prefs.predictive && LocalLucentStyle.current.motion
    BackHandler(enabled = selecting && gallery == null && routes.size == 1) { selecting = false; selected.clear() }
    val canPageBack = !selecting && gallery == null && routes.size > 1 && !loading
    BackHandler(enabled = !selecting && gallery == null && (loading || folders.isNotEmpty() || routes.size > 1) && !(canPageBack && predictive)) {
        if (!loading && routes.size > 1) back() else if (routes.size == 1 && folders.isNotEmpty() && !loading) folders = folders.dropLast(1)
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
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxSize().recordBackdrop(miniBackdrop)) {
        PageStack(routes.toList()) { route ->
            when (route.name) {
                "root" -> {
                    if (!access.any) MediaPermissionPage(::requestMediaAccess, ::openPermissionSettings) { open("settings") }
                    else BrowsePage(folders, library.pages, prefs.columns, prefs.folderColumns, prefs.showMediaNames, prefs.compactMediaNames,
                        musicState.current != null && prefs.musicMiniPlayer && !miniDismissed && !musicExpanded, music, prefs.sortMode, prefs.sortDescending, loading, folderError, selecting, selected,
                         onBack = { folders = folders.dropLast(1) }, onFolder = { folders = listOf(it) },
                        onRefresh = { Coil.imageLoader(context).memoryCache?.clear(); refreshLibrary() }, onSettings = { open("settings") },
                        onSelection = { item -> selecting = true; if (item.url in selected) selected.remove(item.url) else selected.add(item.url) },
                        onSelectMode = { selecting = !selecting; selected.clear() },
                        onColumnsChange = { prefs.updateColumns(it) },
                        onSortChange = { prefs.updateSort(it) },
                        onRangeSelection = { start, end, fresh ->
                            if (!loading) {
                                if (fresh) rangeOriginal = selected.toSet()
                                val ordered = orderedMedia(entries.filter { it.image || it.video }, prefs.sortMode, prefs.sortDescending)
                                val updated = rangeSelection(rangeOriginal, ordered, start, end)
                                selecting = true
                                selected.clear()
                                selected.addAll(updated)
                            }
                        },
                        onSelectAll = { selected.clear(); selected.addAll(entries.filter { it.image || it.video || it.audio }.map { it.url }) },
                        onAction = { action ->
                            val items = entries.filter { it.url in selected }
                            if (!loading && !saving && items.isNotEmpty()) when (action) { 0 -> download(items); 1 -> properties = items; 2 -> requestDelete(items) }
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
                                requestMusicNotification()
                                scope.launch {
                                    try { music.playQueue(tracks, index) }
                                    catch (cancelled: CancellationException) { throw cancelled }
                                    catch (error: Exception) { message = error.message ?: "播放失败，请检查音频格式或文件访问权限" }
                                }
                            }
                        })
                }
                "settings" -> SettingsHome(prefs, access, lock, ::back, ::open)
                "library" -> LibrarySettingsPage(prefs, access, library.folders, ::back,
                    ::requestMediaAccess, ::openPermissionSettings) { message = it }
                "about" -> AboutLucentPlayerPage(::back)
                "musicSettings" -> MusicSettingsPage(prefs, ::back, ::requestMusicNotification)
                "appearance" -> AppearancePage(prefs, locked, ::back, ::open)
                "columns" -> ColumnsPage(prefs, false, ::back)
                "folderColumns" -> ColumnsPage(prefs, true, ::back)
                "icons" -> IconSettingsPage(prefs, ::back) { message = it }
                "refresh" -> RefreshSettingsPage(prefs, activity, ::back)
                "lock" -> AppLockSettingsPage(lock, activity, locked, ::back) { message = it }
                "storage" -> StorageSettingsPage(prefs, ::back) { message = it }
                "backup" -> SettingsBackupPage(prefs, locked, ::back) { message = it }
                "cache" -> CacheSettingsPage(prefs, locked, ::back) { finished ->
                    scope.launch {
                        val result = runCatching { withContext(Dispatchers.IO) { Coil.imageLoader(context).diskCache?.clear()
                            Coil.imageLoader(context).memoryCache?.clear()
                            context.cacheDir.resolve("gallery-originals").deleteRecursively() } }
                        message = result.fold({ "图片缓存已清理" }, { "清理失败，请稍后重试" })
                        finished(result.isSuccess)
                        if (result.isSuccess) refreshLibrary()
                    }
                }
            }
        }
        }
        CompositionLocalProvider(
            dev.chengeeker.lucent.review.LocalBackdrop provides miniBackdrop,
        ) {
        GreenMusicPlayerTransition(
            music = music, prefs = prefs, expanded = musicExpanded,
            available = !locked && gallery == null,
            miniDismissed = miniDismissed,
            selecting = selecting && routes.lastOrNull()?.name == "root",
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
                    saving = saving,
                    resolveMotion = resolveMotion, originalLoader = originalLoader,
                    onPageSettled = { page -> galleryCurrentIndex = page },
                    prepareReturn = { page -> galleryPrepareReturn?.invoke(page) },
                    onSave = { item ->
                    val entry = entries.firstOrNull { it.url == (item.video.ifBlank { item.url }).substringBefore('#') }
                    if (entry != null && prefs.treeFor(entry).isNotBlank()) download(listOf(entry))
                    else { pending = item; save.launch(item.description.ifBlank { "image.jpg" }) }
                })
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
private fun BrowsePage(folders: List<LocalMedia>, snapshots: Map<String, List<LocalMedia>>, columns: Int, folderColumns: Int,
    showMediaNames: Boolean, compactMediaNames: Boolean, miniVisible: Boolean, music: LucentPlayerMusicPlayback, sortMode: AlbumSort, sortDescending: Boolean, loading: Boolean, folderError: String?, selecting: Boolean, selected: List<String>, onBack: () -> Unit, onFolder: (LocalMedia) -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit,
    onSelection: (LocalMedia) -> Unit, onSelectMode: () -> Unit, onSelectAll: () -> Unit, onAction: (Int) -> Unit,
    onColumnsChange: (Int) -> Unit, onSortChange: (AlbumSort) -> Unit, onRangeSelection: (Int, Int, Boolean) -> Unit,
    galleryCurrentIndex: Int?,
    musicDismissed: Boolean,
    onRestoreMusic: () -> Unit,
    onGallery: (List<GalleryMedia>, Int, Map<Int, GalleryOrigin>, suspend (Int) -> Unit) -> Unit,
    onAudio: (List<MusicTrack>, Int) -> Unit) {
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val motion = LocalLucentStyle.current.motion
    val visibleMusicTags by music.discoveredTags.collectAsState()
    AnimatedContent(targetState = folders, transitionSpec = {
        if (!motion) EnterTransition.None togetherWith ExitTransition.None
        else if (targetState.size > initialState.size)
            (slideInHorizontally(tween(320, easing = CubicBezierEasing(.215f, .61f, .355f, 1f))) { it * direction } + fadeIn(tween(260))) togetherWith
                (slideOutHorizontally(tween(220, easing = CubicBezierEasing(.55f, .055f, .675f, .19f))) { -it / 6 * direction } + fadeOut(tween(220)))
        else
            (slideInHorizontally(tween(280, easing = CubicBezierEasing(.215f, .61f, .355f, 1f))) { -it / 6 * direction } + fadeIn(tween(220))) togetherWith
                (slideOutHorizontally(tween(260, easing = CubicBezierEasing(.55f, .055f, .675f, .19f))) { it * direction } + fadeOut(tween(220)))
    }, label = "folder-transition") { path ->
        val list = snapshots[path.lastOrNull()?.url.orEmpty()].orEmpty()
        val folderItems = remember(list) { list.filter { it.directory } }
        val mediaItems = remember(list, sortMode, sortDescending) {
            orderedMedia(list.filter { it.image || it.video }, sortMode, sortDescending)
        }
        val photos = remember(mediaItems) { GalleryItems(mediaItems) }
        val audioQueue = remember(list, sortMode, sortDescending) {
            folderAudioQueue(list, sortMode, sortDescending)
        }
        val audioEntries = remember(list, audioQueue) {
            val byUrl = list.asSequence().filter { it.audio }.associateBy { it.url }
            audioQueue.map { byUrl.getValue(it.url) }
        }
        val sourceMap = remember(photos) { mutableMapOf<Int, GalleryOrigin>() }
        val gridState = rememberLazyGridState()
        suspend fun revealGalleryImage(index: Int, ensureAnchor: Boolean = false) {
            val target = galleryGridItemIndex(folderItems.size, photos.size, index)
                ?: return
            if (path != folders) return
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
        LaunchedEffect(galleryCurrentIndex, photos, path, folders, loading) {
            val index = galleryCurrentIndex
            if (index != null && !loading && path == folders)
                revealGalleryImage(index)
        }
        val scope = rememberCoroutineScope()
        var moreOpen by remember { mutableStateOf(false) }
        var columnsOpen by remember { mutableStateOf(false) }
        var sortOpen by remember { mutableStateOf(false) }
        val pressTick = reviewHaptic(ReviewHapticKind.LONG_PRESS)
        val audioTapTick = reviewHaptic()
        val selectionTick = reviewHaptic(ReviewHapticKind.SELECTION)
        val titleTick = reviewHaptic()
        BackdropHost(overlay = {
            LucentHeader(if (selecting) "已选择 ${selected.size} 项" else if (path.isEmpty()) "Lucent Player" else path.last().name,
                onBack = if (path.isNotEmpty()) onBack else null,
                onTitleDoubleTap = { titleTick(); scope.launch { gridState.animateScrollToItem(0) } },
                actions = {
                    if (selecting) {
                        LucentIcon(Icons.Outlined.SelectAll, "全选", onClick = onSelectAll)
                        LucentIcon(Icons.Outlined.Close, "取消选择", onClick = onSelectMode)
                    } else {
                        if (musicDismissed) {
                            LucentIcon(Icons.Outlined.LibraryMusic, "重新打开音乐播放器", onClick = onRestoreMusic)
                        }
                        Box {
                            LucentIcon(Icons.Outlined.GridView, "每行媒体数量", onClick = { columnsOpen = true })
                            DropdownMenu(expanded = columnsOpen, onDismissRequest = { columnsOpen = false },
                                modifier = Modifier.widthIn(min = 188.dp, max = 240.dp),
                                shape = RoundedCornerShape(22.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                Text("每行图片与视频", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelMedium)
                                (1..5).forEach { value ->
                                    DropdownMenuItem(text = { Text("${value} 列") },
                                        leadingIcon = { Icon(if (columns == value) Icons.Outlined.RadioButtonChecked else Icons.Outlined.RadioButtonUnchecked, null) },
                                        onClick = hapticClick { columnsOpen = false; onColumnsChange(value) })
                                }
                            }
                        }
                        Box {
                            LucentIcon(Icons.Outlined.MoreVert, "更多", onClick = { moreOpen = true; sortOpen = false })
                            DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false },
                                modifier = Modifier.widthIn(min = 208.dp, max = 240.dp),
                                shape = RoundedCornerShape(24.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                DropdownMenuItem(text = { Text("多选") }, leadingIcon = { Icon(Icons.Outlined.Checklist, null) },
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
                                AlbumSort.entries.forEach { mode ->
                                    DropdownMenuItem(text = { Text(mode.label) },
                                        leadingIcon = { if (sortMode == mode) Icon(Icons.Outlined.Check, null) },
                                        trailingIcon = {
                                            if (sortMode == mode) Icon(
                                                if (sortDescending) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward,
                                                if (sortDescending) "降序" else "升序"
                                            )
                                        },
                                        onClick = hapticClick { sortOpen = false; onSortChange(mode) })
                                }
                            }
                        }
                    }
                })
            // The bottom action bar is stationary: MINI rises first, then this
            // bar fades in. On exit the bar fades out before MINI lowers.
            AnimatedVisibility(
                visible = selecting && path == folders,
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
                        names = listOf("下载", "属性", "删除"),
                        inactive = listOf(Icons.Outlined.Download, Icons.Outlined.Info, Icons.Outlined.Delete),
                        active = listOf(Icons.Outlined.Download, Icons.Outlined.Info, Icons.Outlined.Delete),
                        select = onAction,
                    )
            }
        }) {
            val gridUnits = (1..20).first { it % columns == 0 && it % folderColumns == 0 }
            val mediaStart = folderItems.size + if (folderItems.isNotEmpty() && mediaItems.isNotEmpty()) 1 else 0
            PullToRefreshBox(
                isRefreshing = loading && path == folders,
                onRefresh = { if (!loading && path == folders) { titleTick(); onRefresh() } },
                modifier = Modifier.fillMaxSize().statusBarsPadding().padding(top = 56.dp),
            ) {
            LazyVerticalGrid(columns = GridCells.Fixed(gridUnits), state = gridState,
                modifier = Modifier.fillMaxSize().pointerInput(path, mediaItems, loading) {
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
                        if (pressed != null && !loading && path == folders) {
                            val anchor = mediaAt(pressed.position)
                            if (anchor != null) {
                                pressed.consume()
                                pressTick()
                                onRangeSelection(anchor, anchor, true)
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
                                        onRangeSelection(anchor, latest, false)
                                    }
                                    change.consume()
                                }
                            }
                        }
                    }
                },
                contentPadding = PaddingValues(start = 13.dp, end = 13.dp, top = 13.dp,
                    bottom = (if (selecting) 96.dp + selectionBarClearance(miniVisible)
                            else if (miniVisible) 106.dp else 21.dp) +
                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
                items(folderItems, key = { it.url }, span = { androidx.compose.foundation.lazy.grid.GridItemSpan(gridUnits / folderColumns) }) { folder ->
                    FolderCard(folder, folderColumns, !loading && path == folders) { onFolder(folder) }
                }
                if (folderItems.isNotEmpty() && photos.isNotEmpty()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(2.dp)) }
                items(photos.size, key = { mediaItems[it].url }, span = { androidx.compose.foundation.lazy.grid.GridItemSpan(gridUnits / columns) }) { index ->
                    val item = mediaItems[index]
                    val namedCard = showMediaNames && columns <= 3
                    val openOrSelect: () -> Unit = {
                        if (!loading && path == folders) {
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
                                sourceMap.getOrPut(index) { GalleryOrigin(12.dp) },
                                Modifier.fillMaxWidth().aspectRatio(1f)
                                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)),
                                onLongClick = null,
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
                if (audioEntries.isNotEmpty()) {
                    item(key = "music-heading", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Row(Modifier.fillMaxWidth().padding(start = 7.dp, end = 7.dp, top = 14.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.LibraryMusic, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(10.dp))
                            Text("音乐 · " + audioEntries.size + " 首",
                                style = MaterialTheme.typography.titleSmall)
                        }
                    }
                    items(audioEntries.size, key = { "music-" + audioEntries[it].url },
                        span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { index ->
                        val item = audioEntries[index]
                        val musicTrack = audioQueue[index]
                        val mediaTags = visibleMusicTags[musicTrack.scopeId]
                        var tagProbeFinished by remember(musicTrack.scopeId) {
                            mutableStateOf(false)
                        }
                        LaunchedEffect(musicTrack.scopeId) {
                            try {
                                // Keep this card in its fixed-size placeholder state
                                // until its own or a coalesced metadata probe completes.
                                music.warmTags(musicTrack)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                // No tags / inaccessible document: readable filename fallback.
                            } finally {
                                tagProbeFinished = true
                            }
                        }
                        val track = remember(musicTrack, mediaTags) {
                            musicListTrack(musicTrack, mediaTags)
                        }
                        val artworkBytes = mediaTags?.cover
                        val artwork = remember(artworkBytes) {
                            mutableStateOf<MusicListArtwork?>(
                                if (artworkBytes == null) MusicListArtwork(null) else null,
                            )
                        }
                        LaunchedEffect(artworkBytes) {
                            if (artworkBytes != null) {
                                artwork.value = withContext(Dispatchers.Default) {
                                    MusicListArtwork(decodeMusicArtwork(artworkBytes))
                                }
                            }
                        }
                        // Render cover/title/artist as one settled card, never
                        // "MP3" then swap fields one by one.
                        val tagsReady = (mediaTags != null || tagProbeFinished) && artwork.value != null
                        LucentCard(Modifier.padding(horizontal = 3.dp, vertical = 3.dp)) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .combinedClickable(
                                        onClick = {
                                            if (!loading && path == folders) {
                                                audioTapTick()
                                                if (selecting) onSelection(item) else onAudio(audioQueue, index)
                                            }
                                        },
                                        onLongClick = { if (!loading) { pressTick(); onSelection(item) } }
                                    )
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (tagsReady) {
                                    GreenMusicCover(track, Modifier.size(48.dp), 14.dp,
                                        decodedForList = artwork.value?.image, listArtworkReady = true)
                                } else {
                                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant))
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                                    if (tagsReady) {
                                        Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodyLarge)
                                        Text(track.artist,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    } else {
                                        // Match the final two-line geometry with neutral
                                        // loading bars, not false codec metadata.
                                        Box(Modifier.fillMaxWidth(.68f).height(16.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant))
                                        Spacer(Modifier.height(6.dp))
                                        Box(Modifier.fillMaxWidth(.38f).height(13.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant))
                                    }
                                }
                                Icon(if (selecting) {
                                    if (item.url in selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked
                                } else Icons.Outlined.PlayArrow, "播放或选择")
                            }
                        }
                    }
                }
                if (!loading && folderError != null && path == folders) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                    LucentCard { Column(Modifier.padding(16.dp)) { Text("无法读取文件夹", style = MaterialTheme.typography.titleMedium); Text(folderError, color = MaterialTheme.colorScheme.error); LucentAction("重试", onClick = onRefresh) } }
                }
                if (!loading && folderError == null && list.none { it.directory || it.image || it.video || it.audio }) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                    LucentEmpty("暂无媒体", "可以在设置中检查媒体权限和文件夹屏蔽规则。")
                }
            }
            }
        }
    }
}

@Composable
private fun FolderCard(folder: LocalMedia, columns: Int, enabled: Boolean, onClick: () -> Unit) {
    val compact = columns >= 4
    val iconSize = when (columns) { 1 -> 34.dp; 2 -> 32.dp; 3 -> 28.dp; 4 -> 24.dp; else -> 21.dp }
    val textSize = when (columns) { 1 -> 15.sp; 2 -> 13.sp; 3 -> 12.sp; 4 -> 11.sp; else -> 10.sp }
    LucentCard(Modifier.padding(3.dp)) {
        val content = Modifier.fillMaxWidth().heightIn(min = if (columns == 1) 68.dp else if (compact) 80.dp else 104.dp)
            .lucentClick(enabled = enabled, onClick = onClick).padding(if (compact) 8.dp else 12.dp)
        if (columns == 1) Row(content, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Folder, null, Modifier.size(iconSize), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp)); Text(folder.name, maxLines = 2, fontSize = textSize, lineHeight = textSize * 1.3f)
        } else Column(content, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Outlined.Folder, null, Modifier.size(iconSize), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(if (compact) 5.dp else 8.dp)); Text(folder.name, maxLines = 2, fontSize = textSize, lineHeight = textSize * 1.3f)
        }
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
