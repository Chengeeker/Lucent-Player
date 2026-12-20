package com.lucent.player

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Intent
import android.content.ClipData
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.GraphicEq
import dev.chengeeker.lucent.review.GalleryPhotoMenu
import dev.chengeeker.lucent.review.GalleryPhotoActions
import dev.chengeeker.lucent.review.GalleryPropertiesPanel
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.VideoLibrary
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
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.rememberGraphicsLayer
import dev.chengeeker.lucent.review.recordBackdrop
import dev.chengeeker.lucent.review.LocalBackdrop
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.Coil
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.chengeeker.lucent.*
import dev.chengeeker.lucent.review.GalleryMedia
import dev.chengeeker.lucent.review.GalleryOrigin
import dev.chengeeker.lucent.review.GalleryOpeningMotion
import dev.chengeeker.lucent.review.GalleryPhotoMenuItem
import dev.chengeeker.lucent.review.galleryOverlayInput
import dev.chengeeker.lucent.review.PageStack
import dev.chengeeker.lucent.review.ReviewGallery
import dev.chengeeker.lucent.review.ReviewRoute
import dev.chengeeker.lucent.review.ReviewBottomBar
import dev.chengeeker.lucent.review.ReviewHapticKind
import dev.chengeeker.lucent.review.reviewHaptic
import dev.chengeeker.lucent.review.hapticClick
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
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
    var forceScan by remember { mutableStateOf(false) }
    var index by remember { mutableStateOf<List<IndexedMedia>?>(null) }
    var indexStamp by remember { mutableStateOf<String?>(null) }
    val indexCache = remember(context) { MediaIndexCache(context.applicationContext) }
    var library by remember { mutableStateOf(MediaLibrary()) }
    var libraryReady by remember { mutableStateOf(false) }
    val enabledMedia = prefs.enabledMedia
    val pureMusic = prefs.pureMusic
    val musicNavigation = rememberSaveable(pureMusic, saver = MusicNavigation.Saver) {
        MusicNavigation(prefs.musicStart, prefs.musicShortcuts)
    }
    LaunchedEffect(musicNavigation, prefs.musicShortcuts) { musicNavigation.updateShortcuts(prefs.musicShortcuts) }
    val tabs = remember(enabledMedia, prefs.tabLayout) { prefs.visibleTabs }
    val readableMedia = remember(access, enabledMedia) { enabledMedia.filterTo(mutableSetOf<MediaKind>(), access::canRead) }
    val canPlayMusic = MediaKind.AUDIO in readableMedia
    var requestedTab by rememberSaveable { mutableStateOf(prefs.effectiveDefaultTab) }
    val tab = requestedTab.takeIf { it in tabs } ?: tabs.first()
    val currentTab by rememberUpdatedState(tab)
    var selectedAlbum by rememberSaveable { mutableStateOf<String?>(null) }
    var albumBackRequest by remember { mutableIntStateOf(0) }
    val location = LibraryLocation(tab, selectedAlbum.takeIf { tab == LibraryTab.ALBUMS })
    val entries = library.pages[location.page].orEmpty()
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val music = remember(app) { app.music }
    val musicState by music.state.collectAsState()
    var musicExpanded by rememberSaveable { mutableStateOf(false) }
    // A tap is consumed by the animation controller once the queue is ready. Restoring
    // an already open player must not replay this transition on rotation or unlock.
    var songOpen by remember { mutableStateOf<PlayerOpenOrigin?>(null) }
    var playRequest by remember { mutableStateOf<Job?>(null) }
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
        // A saved fullscreen flag can outlive the in-process queue after process death.
        if (currentTrack == null) {
            musicExpanded = false
            if (music.state.value.current == null) songOpen = null
        }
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
    LaunchedEffect(canPlayMusic) {
        if (canPlayMusic) music.connect()
        else {
            playRequest?.cancel()
            songOpen = null
            musicExpanded = false
            music.stop(clear = true)
        }
    }
    var gallery by remember { mutableStateOf<Pair<List<GalleryMedia>, Int>?>(null) }
    var origins by remember { mutableStateOf<Map<Int, GalleryOrigin>>(emptyMap()) }
    var galleryCurrentIndex by remember { mutableStateOf<Int?>(null) }
    var galleryPrepareReturn by remember {
        mutableStateOf<(suspend (Int) -> Unit)?>(null)
    }
    var selecting by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    val musicSelection = remember(musicNavigation) { MusicSelectionScope() }
    var rangeOriginal by remember { mutableStateOf<Set<String>>(emptySet()) }
    val routes = rememberSaveable(saver = settingsStackSaver) { mutableStateListOf(ReviewRoute(0, "root")) }
    var nextKey by remember { mutableLongStateOf(routes.last().key + 1) }
    var folderError by remember { mutableStateOf<String?>(null) }
    val locked = session.locked
    var properties by remember(locked, access) { mutableStateOf<List<LocalMedia>?>(null) }
    val propertiesPanel = remember(locked, access) { MutableTransitionState(false) }
    val motionDetector = remember(context) { MotionPhotoDetector(context) }
    val resolveMotion: suspend (GalleryMedia) -> String? = remember(motionDetector) { { motionDetector.find(it) } }
    LaunchedEffect(tab) {
        if (requestedTab != tab) requestedTab = tab
        if (tab != LibraryTab.ALBUMS) selectedAlbum = null
    }
    LaunchedEffect(location, pureMusic) { selecting = false; selected.clear() }
    fun open(name: String) { if (routes.last().name != name) routes.add(ReviewRoute(nextKey++, name)) }
    fun back() { if (routes.size > 1) routes.removeAt(routes.lastIndex) }
    fun refreshLibrary(force: Boolean = false, recheckSelection: Boolean = false) {
        val next = readMediaAccess(context)
        if (next != access || (recheckSelection && next.hasPartialVisualAccess(prefs.enabledMedia))) {
            access = next
            index = null
            indexStamp = null
            library = MediaLibrary()
            libraryReady = false
            selectedAlbum = null
            gallery = null; galleryCurrentIndex = null; galleryPrepareReturn = null
            properties = null; selected.clear(); selecting = false
            Coil.imageLoader(context).memoryCache?.clear()
        }
        if (force) {
            forceScan = true
            if (readableMedia.isNotEmpty() && !locked) loading = true
        }
        revision++
    }
    DisposableEffect(activity) {
        var firstResume = true
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (!firstResume) refreshLibrary(recheckSelection = true)
                firstResume = false
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(context, access, enabledMedia) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { refreshLibrary() }
        }
        observedMediaCollections(access, enabledMedia).forEach { uri -> resolver.registerContentObserver(uri, true, observer) }
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    LaunchedEffect(access, enabledMedia, revision, locked) {
        if (!locked && readableMedia.isNotEmpty()) {
            val scanAccess = access
            try {
                val stamp = mediaIndexStamp(context, scanAccess, enabledMedia)
                if (!forceScan && stamp != null && stamp == indexStamp && index != null) return@LaunchedEffect
                loading = true
                folderError = null
                val cached = if (!forceScan && index == null && stamp != null) indexCache.read(stamp) else null
                if (cached != null && stamp == mediaIndexStamp(context, scanAccess, enabledMedia) &&
                    readMediaAccess(context) == scanAccess) {
                    index = cached
                    indexStamp = stamp
                } else {
                    if (index != null) delay(120)
                    val scanStamp = if (cached == null) stamp else mediaIndexStamp(context, scanAccess, enabledMedia)
                    val scanned = readMediaIndex(context, scanAccess, enabledMedia)
                    if (readMediaAccess(context) != scanAccess) refreshLibrary()
                    else {
                        index = scanned
                        indexStamp = null
                        forceScan = false
                        if (scanStamp != null && scanStamp == mediaIndexStamp(context, scanAccess, enabledMedia) &&
                            readMediaAccess(context) == scanAccess) {
                            indexStamp = scanStamp
                            indexCache.write(scanStamp, scanned)
                        }
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { folderError = "暂时无法读取媒体库，请下拉重试或检查媒体权限。" }
            finally { loading = false }
        } else if (readableMedia.isEmpty()) {
            index = null
            indexStamp = null
            library = MediaLibrary()
            libraryReady = false
        }
    }
    LaunchedEffect(index, prefs.mediaFolderRules, enabledMedia) {
        val currentIndex = index ?: return@LaunchedEffect
        val rules = prefs.mediaFolderRules
        val view = withContext(Dispatchers.Default) { buildMediaLibrary(currentIndex, rules, enabledMedia) }
        library = view
        libraryReady = true
        if (selectedAlbum?.let { it !in view.pages } == true) selectedAlbum = null
        val currentPage = view.pages[selectedAlbum.takeIf { currentTab == LibraryTab.ALBUMS } ?: currentTab.page].orEmpty()
        if (selected.isNotEmpty()) selected.retainAll(currentPage.asSequence().map { it.url }.toSet())
        if (gallery != null) {
            val available = currentPage.asSequence().map { it.url }.toHashSet()
            if (gallery?.first?.any { it.video.ifEmpty { it.url } !in available } == true) {
                gallery = null; galleryCurrentIndex = null; galleryPrepareReturn = null
            }
        }
        if (music.state.value.songs.isNotEmpty()) {
            val visible = view.pages[LibraryTab.MUSIC.page].orEmpty()
            val available = withContext(Dispatchers.Default) { visible.associateBy { it.url } }
            if (!canPlayMusic || !music.syncQueueLyrics(available)) {
                playRequest?.cancel()
                music.stop(clear = true)
            }
        }
    }
    LaunchedEffect(context) {
        withContext(Dispatchers.IO) {
            prefs.releaseLegacyStorageAccess()
            context.cacheDir.resolve("gallery-originals").deleteRecursively()
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshLibrary(force = true, recheckSelection = true)
    }
    fun requestMediaAccess(kinds: Set<MediaKind>) {
        prefs.markMediaPermissionRequested()
        permission.launch(mediaReadPermissions(kinds))
    }
    val requestEnabledAccess = { requestMediaAccess(enabledMedia) }
    fun openPermissionSettings() {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }
    LaunchedEffect(locked) {
        if (locked) songOpen = null
        else if (readableMedia.isEmpty() && !prefs.mediaPermissionRequested) requestEnabledAccess()
    }
    var legacyDeletePreview by remember { mutableStateOf<List<LocalMedia>>(emptyList()) }
    var legacyDeleteQueue by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var legacyDeleteReady by rememberSaveable { mutableStateOf(false) }
    var legacyDeleteRetried by rememberSaveable { mutableStateOf(false) }
    var legacyDeleted by rememberSaveable { mutableIntStateOf(0) }
    var legacyDeleteIndex by rememberSaveable { mutableIntStateOf(0) }
    var deletingGalleryPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    fun closeGallery() {
        gallery = null
        galleryCurrentIndex = null
        galleryPrepareReturn = null
    }
    fun finishDelete(text: String? = null, deleted: Boolean = legacyDeleted > 0) {
        deletingGalleryPhoto?.takeIf { deleted }?.let {
            prefs.setFavoritePhoto(it, false)
            closeGallery()
        }
        deletingGalleryPhoto = null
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
            if (result.resultCode == Activity.RESULT_OK) finishDelete(deleted = true)
            else deletingGalleryPhoto = null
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
    fun requestDelete(items: List<LocalMedia>, fromGallery: Boolean = false) {
        if (legacyDeleteQueue.isNotEmpty()) return
        if (items.size > 2000) {
            message = "每次最多删除 2000 个文件。"
            return
        }
        deletingGalleryPhoto = if (fromGallery) items.single().url else null
        if (Build.VERSION.SDK_INT < 30) {
            legacyDeletePreview = items
            return
        }
        runCatching {
            val uris = items.map { Uri.parse(it.url).also { uri -> check(isMediaItem(uri)) } }
            val request = MediaStore.createDeleteRequest(context.contentResolver, uris)
            deleteMedia.launch(IntentSenderRequest.Builder(request.intentSender).build())
        }.onFailure {
            deletingGalleryPhoto = null
            message = "无法发起删除，请检查媒体权限。"
        }
    }
    fun selectMedia(url: String) {
        if (url in selected) selected.remove(url) else selected.add(url)
        selecting = !pureMusic || selected.isNotEmpty()
    }
    fun selectionAction(action: Int) {
        val urls = selected.toHashSet()
        if (pureMusic && !musicSelection.accepts(urls)) return
        val items = entries.filter { it.url in urls }
        if (items.isEmpty()) return
        when (action) {
            0 -> {
                properties = items
                propertiesPanel.targetState = true
            }
            1 -> requestDelete(items)
        }
    }
    fun restoreMusic() {
        miniRevealFromBottom = prefs.musicMiniPlayer
        miniDismissed = false
        if (!prefs.musicMiniPlayer) songOpen = PlayerOpenOrigin.BROWSER
    }
    fun playSongs(
        tracks: List<MusicTrack>, start: Int, albumOrder: Boolean, shuffleAll: Boolean = false,
        card: SongCardOrigin? = null,
    ) {
        if (locked || !canPlayMusic || start !in tracks.indices) return
        val entry = MusicPlayerEntry.from(prefs.musicMiniPlayer, prefs.musicOpenPlayer)
        val origin = songOpenOrigin(entry, musicState.current != null, miniDismissed, card)
        songOpen = null
        if (origin == null) {
            miniRevealFromBottom = miniDismissed
            miniDismissed = false
        }
        playRequest?.cancel()
        playRequest = scope.launch {
            try {
                music.playQueue(tracks, start, albumOrder, shuffleAll)
                val current = music.state.value.current
                if (origin != null && !musicExpanded && !session.locked && gallery == null &&
                    current != null && (shuffleAll || current.scopeId == tracks[start].scopeId)) {
                    songOpen = origin
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { message = error.message ?: "播放失败，请检查音频格式或文件访问权限" }
        }
    }
    val musicDismissed = canPlayMusic && musicState.current != null && (miniDismissed || !prefs.musicMiniPlayer)
    val currentMusicId = if (canPlayMusic && !locked) musicState.current?.scopeId else null
    val showPlayNext = currentMusicId != null && prefs.musicShowPlayNext &&
        musicState.canOfferPlayNext(music.sleepTimer?.waitingForEnd == true)
    val predictive = Build.VERSION.SDK_INT >= 34 && prefs.predictive && LocalLucentStyle.current.motion
    BackHandler(enabled = selecting && gallery == null && routes.size == 1) { selecting = false; selected.clear() }
    val canPageBack = !selecting && gallery == null && routes.size > 1
    BackHandler(enabled = !selecting && gallery == null &&
        (location.album != null || tab != tabs.first() || routes.size > 1) && !(canPageBack && predictive)) {
        if (routes.size > 1) back()
        else if (location.album != null) selectedAlbum = null
        else requestedTab = tabs.first()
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
    val primaryBarVisible = (tabs.size > 1 || pureMusic) && readableMedia.isNotEmpty() && !locked && routes.last().name == "root"
    val playerVisible = musicExpanded && canPlayMusic && musicState.current != null && !locked && gallery == null
    // Preserve the underlying list's bottom clearance while a player is covering it.
    // Removing that space at the last row moves the card after we captured its position.
    val miniVisible = shouldShowMiniPlayer(canPlayMusic, musicState.current != null,
        prefs.musicMiniPlayer, expanded = false, dismissed = miniDismissed)
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val paneWidth = maxWidth
        val wide = supportsMediaPanes(paneWidth, maxHeight)
        val split = wide && location.album != null
        val albumWidth by animateFloatAsState(
            if (split) .4f else 1f,
            tween(if (wide && LocalLucentStyle.current.motion) 260 else 0, easing = FastOutSlowInEasing),
            label = "album-index-width",
        )
        Box(Modifier.fillMaxSize()
            .then(if (!locked && (gallery != null || properties != null || playerVisible)) Modifier.clearAndSetSemantics { } else Modifier)
            .recordBackdrop(miniBackdrop)) {
        CompositionLocalProvider(LocalSettingsMiniVisible provides miniVisible) {
            PageStack(routes.toList()) { route ->
            when (route.name) {
                "root" -> {
                    if (readableMedia.isEmpty()) MediaPermissionPage(requestEnabledAccess, ::openPermissionSettings) { open("settings") }
                    else if (pureMusic) MusicBrowser(
                        navigation = musicNavigation, prefs = prefs, music = music, media = entries, index = index.orEmpty(),
                        loading = loading || (!libraryReady && folderError == null), error = folderError,
                        active = !locked && routes.size == 1 && !musicExpanded && properties == null,
                        miniVisible = miniVisible, musicDismissed = musicDismissed, currentId = currentMusicId,
                        showPlayNext = showPlayNext, selecting = selecting, selected = selected,
                        onRefresh = { refreshLibrary(force = true) }, onSettings = { open("settings") },
                        onSelect = ::selectMedia, onSelectAll = { tracks ->
                            selected.clear()
                            selected.addAll(tracks.map { it.url })
                        },
                        onSelectionScope = { urls ->
                            musicSelection.bind(urls, selected)
                            if (selecting && selected.isEmpty()) selecting = false
                        },
                        onCancelSelection = { selected.clear(); selecting = false },
                        onRestoreMusic = ::restoreMusic, onAudio = ::playSongs,
                    )
                    else BrowsePage(location, library, prefs, prefs.showMediaNames, prefs.compactMediaNames,
                        resolveMotion, miniVisible, wide, albumWidth, paneWidth,
                        music, loading || (!libraryReady && folderError == null), folderError, selecting, selected,
                        hasMultipleTabs = tabs.size > 1, readableMedia = readableMedia, onAuthorize = ::requestMediaAccess,
                        canHandleAlbumBack = !locked && routes.size == 1 && gallery == null && !musicExpanded && !selecting,
                        albumBackRequest = albumBackRequest,
                        onBack = { selectedAlbum = null }, onFolder = { selectedAlbum = it.folder },
                        onRefresh = { refreshLibrary(force = true) }, onSettings = { open("settings") },
                        onSelection = { item -> selectMedia(item.url) },
                        onSelectMode = { selecting = !selecting; selected.clear() },
                        onRangeSelection = { media, start, end, fresh ->
                            if (fresh) rangeOriginal = selected.toSet()
                            val updated = rangeSelection(rangeOriginal, media, start, end)
                            selecting = true
                            selected.clear()
                            selected.addAll(updated)
                        },
                        onSelectAll = { filtered ->
                            selected.clear()
                            selected.addAll((filtered ?: entries).filter { it.image || it.video || it.audio }.map { it.url })
                        },
                        onAction = ::selectionAction,
                         galleryCurrentIndex = galleryCurrentIndex,
                        musicDismissed = musicDismissed, currentMusicId = currentMusicId,
                        showPlayNext = showPlayNext, onRestoreMusic = ::restoreMusic,
                        onGallery = { media, index, source, prepare ->
                             origins = source
                             galleryPrepareReturn = prepare
                             galleryCurrentIndex = index
                             gallery = media to index
                         },
                        onAudio = { tracks, start, card -> playSongs(tracks, start, albumOrder = false, card = card) })
                }
                "settings" -> SettingsHome(prefs, lock, ::back, ::open,
                    if (pureMusic && canPlayMusic) entries else emptyList())
                "library" -> LibrarySettingsPage(prefs, access, ::back,
                    requestEnabledAccess, ::openPermissionSettings, { open("mediaTypes") }) { kind -> open("folders:${kind.key}") }
                "mediaTypes" -> MediaTypesPage(prefs, ::back) { message = it }
                "about" -> AboutLucentPlayerPage(::back)
                "musicSettings" -> MusicSettingsPage(prefs, miniVisible, ::back) { open("musicLyrics") }
                "musicLyrics" -> LyricSettingsPage(prefs, miniVisible, ::back)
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
        }
        CompositionLocalProvider(
            dev.chengeeker.lucent.review.LocalBackdrop provides miniBackdrop,
        ) {
        GreenMusicPlayerTransition(
            music = music, prefs = prefs, expanded = musicExpanded, songOpen = songOpen,
            available = canPlayMusic && !locked && gallery == null,
            miniDismissed = miniDismissed,
            bottomBarVisible = primaryBarVisible,
            bottomBar = {
                if (primaryBarVisible && pureMusic && gallery == null) {
                    MusicModeBar(musicNavigation, selecting, ::selectionAction)
                } else if (primaryBarVisible && gallery == null && !selecting) {
                    val style = LocalLucentStyle.current
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                        Box(Modifier.fillMaxWidth(if (wide) albumWidth else 1f)) {
                            ReviewBottomBar(tabs.indexOf(tab), floating = true, glass = style.glass, translucent = style.translucent,
                                names = tabs.map { it.label },
                                inactive = tabs.map { libraryTabIcon(it, active = false) },
                                active = tabs.map { libraryTabIcon(it, active = true) },
                            ) { target ->
                                val nextTab = tabs.getOrNull(target) ?: return@ReviewBottomBar
                                if (nextTab == tab && selectedAlbum != null) albumBackRequest++
                                else {
                                    requestedTab = nextTab
                                    selectedAlbum = null
                                }
                            }
                        }
                    }
                }
            },
            revealFromBottom = miniRevealFromBottom,
            onExpand = {
                songOpen = null
                miniRevealFromBottom = false
                miniDismissed = false
                musicExpanded = true
            },
            onCollapse = {
                songOpen = null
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
    val runPhotoAction = rememberPhotoActions(library.albums, !locked, onChanged = { action ->
        if (action == PhotoAction.MOVE) closeGallery()
        refreshLibrary()
    }, onMessage = { message = it })
    gallery?.takeIf { !locked }?.let { (media, index) ->
                ReviewGallery(media, index, origins,
                    onClose = ::closeGallery,
                    resolveMotion = resolveMotion,
                    onPageSettled = { page -> galleryCurrentIndex = page },
                    prepareReturn = { page -> galleryPrepareReturn?.invoke(page) },
                    photoMenu = { photo ->
                        val item = entries.firstOrNull { it.url == photo.url && it.image }
                        PhotoAction.entries.map { action ->
                            GalleryPhotoMenuItem(action.label, enabled = item != null) {
                                item?.let { runPhotoAction(action, it) }
                            }
                        }
                    },
                    photoDetails = { photo, listState ->
                        val item = remember(photo.url, entries) { entries.firstOrNull { it.url == photo.url && it.image } }
                        if (item != null) MediaProperties(item, prefs, Modifier.fillMaxSize(), inPlayer = true, listState = listState)
                    },
                    photoActions = { photo ->
                        entries.firstOrNull { it.url == photo.url && it.image }?.let { item ->
                            val favorite = item.url in prefs.favoritePhotos
                            GalleryPhotoActions(favorite,
                                share = {
                                    runCatching {
                                        val uri = Uri.parse(item.url)
                                        check(isMediaItem(uri, "images"))
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = item.mimeType.takeIf { it.startsWith("image/") } ?: "image/*"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            clipData = ClipData.newUri(context.contentResolver, item.name, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        activity.startActivity(Intent.createChooser(send, null))
                                    }.onFailure { message = "无法分享这张照片。" }
                                },
                                toggleFavorite = { prefs.setFavoritePhoto(item.url, !favorite) },
                                delete = { requestDelete(listOf(item), fromGallery = true) },
                            )
                        }
                    },
                )
        }
        LaunchedEffect(propertiesPanel.isIdle, propertiesPanel.targetState) {
            if (propertiesPanel.isIdle && !propertiesPanel.targetState) properties = null
        }
        properties?.takeIf { !locked && gallery == null }?.let { items ->
            val dismiss = { propertiesPanel.targetState = false }
            BackHandler(onBack = dismiss)
            // Sample the browsing page from the same window, excluding the panel and scrim.
            CompositionLocalProvider(LocalBackdrop provides miniBackdrop) {
                GalleryPropertiesPanel(
                    propertiesPanel,
                    if (items.size == 1) "文件属性" else "已选 ${items.size} 个文件",
                    bottomInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                    onDismiss = dismiss,
                ) { SelectedFileProperties(items, prefs) }
            }
        }
    }
    message?.takeIf { !locked }?.let { LucentResult("Lucent Player", it) { message = null } }

    if (legacyDeletePreview.isNotEmpty() && !locked) {
        val cancel = { legacyDeletePreview = emptyList(); deletingGalleryPhoto = null }
        AlertDialog(onDismissRequest = cancel,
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
            dismissButton = { TextButton(onClick = hapticClick(cancel)) { Text("取消") } })
    }

}

@OptIn(ExperimentalAnimationApi::class, ExperimentalFoundationApi::class)
@Composable
private fun BrowsePage(location: LibraryLocation, library: MediaLibrary, prefs: AlbumPreferences,
    showMediaNames: Boolean, compactMediaNames: Boolean, resolveMotion: suspend (GalleryMedia) -> String?,
    miniVisible: Boolean, wide: Boolean, albumWidth: Float, paneWidth: androidx.compose.ui.unit.Dp,
    music: LucentPlayerMusicPlayback, loading: Boolean, folderError: String?, selecting: Boolean, selected: List<String>, canHandleAlbumBack: Boolean, albumBackRequest: Int, onBack: () -> Unit, onFolder: (MediaAlbum) -> Unit, onRefresh: () -> Unit, onSettings: () -> Unit,
    onSelection: (LocalMedia) -> Unit, onSelectMode: () -> Unit, onSelectAll: (List<LocalMedia>?) -> Unit, onAction: (Int) -> Unit,
    onRangeSelection: (List<LocalMedia>, Int, Int, Boolean) -> Unit,
    hasMultipleTabs: Boolean, readableMedia: Set<MediaKind>, onAuthorize: (Set<MediaKind>) -> Unit,
    galleryCurrentIndex: Int?,
    musicDismissed: Boolean, currentMusicId: String?, showPlayNext: Boolean,
    onRestoreMusic: () -> Unit,
    onGallery: (List<GalleryMedia>, Int, Map<Int, GalleryOrigin>, suspend (Int) -> Unit) -> Unit,
    onAudio: (List<MusicTrack>, Int, SongCardOrigin?) -> Unit) {
    val context = LocalContext.current
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val motion = LocalLucentStyle.current.motion
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var visibleFavorites by remember { mutableStateOf(prefs.favoritePhotos) }
    LaunchedEffect(galleryCurrentIndex == null, prefs.favoritePhotos) {
        if (galleryCurrentIndex == null) visibleFavorites = prefs.favoritePhotos
    }
    val saveableGrid = rememberSaveableStateHolder()
    val albumSort = prefs.librarySort(LibraryTab.ALBUMS)
    var sortedAlbums by remember(library.albums) { mutableStateOf(emptyList<MediaAlbum>()) }
    LaunchedEffect(library.albums, albumSort, location.tab) {
        if (location.tab == LibraryTab.ALBUMS)
            sortedAlbums = withContext(Dispatchers.Default) { orderedAlbums(library.albums, albumSort) }
    }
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
    val latestLocation by rememberUpdatedState(location)
    val renderPage: @Composable (LibraryLocation, Modifier, () -> Unit, (MediaAlbum, GalleryOrigin) -> Unit) -> Unit =
        { path, pageMotion, closeAlbum, openAlbum ->
        saveableGrid.SaveableStateProvider(path.page) {
            val albumIndex = path.tab == LibraryTab.ALBUMS && path.album == null
            val sidebar = wide && albumIndex && location.album != null
            val visualPage = !albumIndex && path.tab != LibraryTab.MUSIC
            val title = remember(library.albums, path) {
                path.album?.let { folder -> library.albums.firstOrNull { it.folder == folder }?.name } ?: path.title
            }
            val musicPage = path.tab == LibraryTab.MUSIC
            val canFilterFavorites = path.tab == LibraryTab.PHOTOS || path.tab == LibraryTab.MIXED
            val filterFavorites = canFilterFavorites && favoritesOnly
            val pageItems = library.pages[path.page].orEmpty()
            val list = remember(pageItems, filterFavorites, visibleFavorites) {
                if (filterFavorites) pageItems.filter { it.url in visibleFavorites } else pageItems
            }
            val sort = prefs.librarySort(path.sortTab)
            val columns = mediaColumns(prefs.columns,
                if (wide && path.album != null) paneWidth * .6f else paneWidth, folders = false)
            val folderColumns = mediaColumns(prefs.folderColumns,
                if (sidebar) paneWidth * .4f else paneWidth, folders = true)
            val folderItems = if (albumIndex) sortedAlbums else emptyList()
            var mediaItems by remember(list, visualPage) {
                val cached = path.album?.let { albumPageSortCache[it] }
                mutableStateOf(cached?.takeIf { it.matches(list, sort) }?.ordered.orEmpty())
            }
            LaunchedEffect(list, sort, visualPage) {
                if (visualPage) mediaItems = path.album?.let { sortedAlbumPage(it, sort) }
                    ?: withContext(Dispatchers.Default) { orderedMedia(list, sort.mode, sort.descending) }
            }
            val photos = remember(mediaItems) { GalleryItems(mediaItems) }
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
            LaunchedEffect(sidebar, location.album, folderItems) {
                if (sidebar) {
                    val position = folderItems.indexOfFirst { it.folder == location.album }
                    if (position >= 0 && gridState.layoutInfo.visibleItemsInfo.none { it.index == position }) {
                        gridState.scrollToItem(position)
                    }
                }
            }
            val gridIdle = remember(gridState) { MutableStateFlow(true) }
            LaunchedEffect(gridState) {
                snapshotFlow { gridState.isScrollInProgress }.collectLatest { scrolling ->
                    if (!scrolling && !gridIdle.value) delay(100)
                    gridIdle.value = !scrolling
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
            val menuState = remember { MutableTransitionState(false) }
            var menuPage by remember { mutableStateOf(BrowseMenu.More) }
            fun openMenu(page: BrowseMenu) {
                menuPage = page
                menuState.targetState = true
            }
            LaunchedEffect(location) { menuState.targetState = false }
            BackHandler(enabled = path == location && canHandleAlbumBack && (menuState.currentState || menuState.targetState)) {
                menuState.targetState = false
            }
            val pressTick = reviewHaptic(ReviewHapticKind.LONG_PRESS)
            val audioTapTick = reviewHaptic()
            val selectionTick = reviewHaptic(ReviewHapticKind.SELECTION)
            val titleTick = reviewHaptic()
            // The fullscreen gallery can hide the status bar in this same window.
            @OptIn(ExperimentalLayoutApi::class)
            val headerHeight = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding() + 56.dp
            Box(pageMotion.fillMaxSize()) {
            val musicBackdrop = musicCardBackdrop(musicPage)
            BackdropHost(overlay = {
                LucentHeader(if (selecting && !sidebar) "已选择 ${selected.size} 项" else if (filterFavorites) "收藏照片" else title, glass = true,
                    onBack = if (path.album != null) ({ if (path == location) closeAlbum() }) else null,
                    onTitleDoubleTap = { titleTick(); scope.launch { gridState.animateScrollToItem(0) } },
                    actions = {
                        if (sidebar) return@LucentHeader
                        if (selecting) {
                            LucentIcon(Icons.Outlined.SelectAll, "全选", onClick = { onSelectAll(list.takeIf { filterFavorites }) })
                            LucentIcon(Icons.Outlined.Close, "取消选择", onClick = onSelectMode)
                        } else {
                            if (musicPage && currentMusicId != null) {
                                LucentIcon(Icons.Outlined.MyLocation, locateSongLabel) {
                                    if (path == latestLocation) scope.launch {
                                        val target = musicGridIndex(audioRows, music.state.value.current)
                                        if (target == null) {
                                            Toast.makeText(context, "当前歌曲不在音乐列表中", Toast.LENGTH_SHORT).show()
                                        } else if (animateMusicLocate(motion, gridState.firstVisibleItemIndex,
                                                target, gridState.layoutInfo.visibleItemsInfo.size)) {
                                            gridState.animateScrollToItem(target)
                                        } else gridState.scrollToItem(target)
                                    }
                                }
                            }
                            if (musicDismissed) {
                                LucentIcon(Icons.Outlined.LibraryMusic, "重新打开音乐播放器", onClick = onRestoreMusic)
                            }
                            if (!musicPage) {
                                val columnLabel = if (albumIndex) "每行图集数量" else "每行图片与视频"
                                LucentIcon(Icons.Outlined.GridView, columnLabel, onClick = { openMenu(BrowseMenu.Columns) })
                            }
                            LucentIcon(Icons.Outlined.MoreVert, "更多", onClick = { openMenu(BrowseMenu.More) })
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
                if (path == location && (menuState.currentState || menuState.targetState)) {
                    val currentColumns = if (albumIndex) prefs.folderColumns else prefs.columns
                    val columnLabel = if (albumIndex) "每行图集数量" else "每行图片与视频"
                    val items = when (menuPage) {
                        BrowseMenu.More -> buildList {
                            if (!albumIndex) add(GalleryPhotoMenuItem("多选", action = onSelectMode))
                            if (canFilterFavorites) add(GalleryPhotoMenuItem(if (filterFavorites) "显示全部" else "仅显示收藏") {
                                favoritesOnly = !filterFavorites
                            })
                            add(GalleryPhotoMenuItem("刷新", action = onRefresh))
                            add(GalleryPhotoMenuItem("排序方式", trailingIcon = { Icon(Icons.Outlined.ChevronRight, null) }) {
                                openMenu(BrowseMenu.Sort)
                            })
                            add(GalleryPhotoMenuItem("设置", action = onSettings))
                        }
                        BrowseMenu.Columns -> (0..5).map { value ->
                            GalleryPhotoMenuItem(columnChoiceLabel(value), leadingIcon = {
                                Icon(if (currentColumns == value) Icons.Outlined.RadioButtonChecked
                                    else Icons.Outlined.RadioButtonUnchecked, if (currentColumns == value) "已选" else null)
                            }) {
                                if (albumIndex) prefs.updateFolderColumns(value) else prefs.updateColumns(value)
                            }
                        }
                        BrowseMenu.Sort -> listOf(
                            GalleryPhotoMenuItem("排序方式", leadingIcon = {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回更多")
                            }) { openMenu(BrowseMenu.More) }
                        ) + path.sortTab.sortModes.map { mode ->
                            GalleryPhotoMenuItem(mode.label, trailingIcon = if (sort.mode == mode) ({
                                Icon(if (sort.descending) Icons.Outlined.ArrowDownward else Icons.Outlined.ArrowUpward,
                                    if (sort.descending) "降序" else "升序")
                            }) else null) { prefs.updateLibrarySort(path.sortTab, mode) }
                        }
                    }
                    GalleryPhotoMenu(menuState, items,
                        WindowInsets.statusBars.union(WindowInsets.displayCutout),
                        WindowInsets.navigationBars,
                        onDismiss = { menuState.targetState = false },
                        onSelect = { action -> menuState.targetState = false; action() },
                        paneLabel = when (menuPage) {
                            BrowseMenu.More -> "更多"
                            BrowseMenu.Columns -> columnLabel
                            BrowseMenu.Sort -> "排序方式"
                        },
                        heading = columnLabel.takeIf { menuPage == BrowseMenu.Columns },
                        anchorEndOffset = if (menuPage == BrowseMenu.Columns) 48.dp else 0.dp,
                    )
                }
            }) {
                val mediaStart = folderItems.size + if (folderItems.isNotEmpty() && mediaItems.isNotEmpty()) 1 else 0
                dev.chengeeker.refresh.ReadingRefresh(
                    isRefreshing = loading && path == location,
                    onRefresh = { if (!loading && path == location) { titleTick(); onRefresh() } },
                    modifier = Modifier.fillMaxSize(),
                    topInset = headerHeight,
                    failed = folderError != null,
                    enabled = !selecting && path == location && menuState.isIdle && !menuState.targetState,
                    resetKey = path to (path == location),
                ) {
                LazyVerticalGrid(columns = GridCells.Fixed(if (albumIndex) folderColumns else columns), state = gridState,
                    horizontalArrangement = Arrangement.spacedBy(if (albumIndex) 9.dp else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(if (albumIndex) 18.dp else 0.dp),
                    modifier = Modifier.fillMaxSize().pointerInput(path, mediaItems) {
                        fun mediaAt(position: androidx.compose.ui.geometry.Offset): Int? {
                            val y = position.y - gridState.layoutInfo.beforeContentPadding
                            val cell = gridState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                                position.x >= info.offset.x && position.x < info.offset.x + info.size.width &&
                                    y >= info.offset.y && y < info.offset.y + info.size.height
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
                    contentPadding = PaddingValues(start = 13.dp, end = 13.dp, top = 13.dp + headerHeight,
                        bottom = (if (hasMultipleTabs || selecting) 96.dp else 16.dp) + selectionBarClearance(miniVisible) +
                            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
                    items(folderItems, key = { it.folder }) { album ->
                        val albumMedia = library.pages[album.folder].orEmpty()
                        val albumMediaSort = prefs.librarySort(LibraryTab.MIXED)
                        LaunchedEffect(album.folder, albumMedia, albumMediaSort) {
                            sortedAlbumPage(album.folder, albumMediaSort)
                        }
                        val origin = remember(album.folder) { GalleryOrigin(16.dp) }
                        FolderCard(album, folderColumns, origin,
                            enabled = !selecting && (path == location || (sidebar && canHandleAlbumBack)),
                            gridIdle = gridIdle, highlighted = sidebar && album.folder == location.album,
                        ) { if (album.folder != location.album) openAlbum(album, origin) }
                    }
                    if (folderItems.isNotEmpty() && photos.isNotEmpty()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(2.dp)) }
                    items(photos.size, key = { mediaItems[it].url }) { index ->
                        val item = mediaItems[index]
                        val albumOrigin = sourceMap.getOrPut(index) { GalleryOrigin(12.dp) }
                        val motionPhoto by produceState(false, photos[index].url, photos[index].sourceVersion, resolveMotion) {
                            if (item.gridPreviewUrl.isNotBlank() && photos[index].preview.isNotBlank()) gridIdle.first { it }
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
                                    previewUrl = item.gridPreviewUrl,
                                    gridIdle = gridIdle,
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
                            val track = rememberMusicRow(music, musicTrack)
                            val artworkBytes = track.artwork
                            var artwork by remember(artworkBytes) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
                            LaunchedEffect(artworkBytes) {
                                if (artworkBytes != null) artwork = withContext(Dispatchers.Default) { decodeMusicArtwork(artworkBytes) }
                            }
                            val anchor = rememberSongCardAnchor(LucentTokens.cardRadius, 14.dp)
                            MusicLibraryCard(musicBackdrop, Modifier.padding(3.dp)) {
                                Row(
                                    Modifier.fillMaxWidth().then(anchor.cardModifier)
                                        .combinedClickable(
                                            onClick = {
                                                if (path == location) {
                                                    audioTapTick()
                                                    if (selecting) onSelection(item) else {
                                                        cacheSongCardCover(track, artwork)
                                                        onAudio(audioQueue, index, anchor.snapshot())
                                                    }
                                                }
                                            },
                                            onLongClick = { if (path == location) { pressTick(); onSelection(item) } }
                                        )
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    GreenMusicCover(track, Modifier.size(48.dp).then(anchor.artworkModifier), 14.dp,
                                        decodedForList = artwork, listArtworkReady = true)
                                    Spacer(Modifier.width(12.dp))
                                    if (!selecting && musicTrack.scopeId == currentMusicId) {
                                        Icon(Icons.Rounded.GraphicEq, "当前歌曲", Modifier.size(19.dp),
                                            tint = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                                        Text(if (prefs.musicListFilename) track.filename.ifBlank { track.title } else track.title,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodyLarge)
                                        Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (selecting) {
                                        Icon(if (item.url in selected) Icons.Outlined.CheckCircle
                                            else Icons.Outlined.RadioButtonUnchecked, "播放或选择")
                                    } else if (showPlayNext && musicTrack.scopeId != currentMusicId) {
                                        IconButton(onClick = {
                                            if (path == location) {
                                                audioTapTick()
                                                Toast.makeText(context, music.playNext(track), Toast.LENGTH_SHORT).show()
                                            }
                                        }) {
                                            Icon(Icons.AutoMirrored.Outlined.PlaylistPlay,
                                                "下一首播放，${track.title}", Modifier.size(28.dp))
                                        }
                                    } else Icon(Icons.Rounded.PlayArrow, "播放", Modifier.size(28.dp))
                                }
                            }
                        }
                    }
                    if (loading && list.isEmpty() && (!albumIndex || library.albums.isEmpty()) && path == location) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        Text("正在读取媒体库", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!loading && folderError != null && path == location) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        LucentCard { Column(Modifier.padding(16.dp)) { Text("无法读取媒体库", style = MaterialTheme.typography.titleMedium); Text(folderError, color = MaterialTheme.colorScheme.error); LucentAction("重试", onClick = onRefresh) } }
                    }
                    if (!loading && folderError == null && list.isEmpty() && (!albumIndex || library.albums.isEmpty())) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        val emptyTitle = when {
                            filterFavorites -> "暂无收藏照片"
                            albumIndex -> "暂无图集"
                            musicPage -> "暂无音乐"
                            path.album == null && path.tab == LibraryTab.PHOTOS -> "暂无照片"
                            path.album == null && path.tab == LibraryTab.VIDEOS -> "暂无视频"
                            else -> "暂无照片和视频"
                        }
                        val kinds = path.tab.kinds.intersect(prefs.enabledMedia)
                        if (kinds.isNotEmpty() && kinds.none { it in readableMedia }) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                LucentEmpty("尚未授权", "授权后可查看${kinds.joinToString("和") { it.label }}。")
                                LucentAction("更改媒体授权", onClick = { if (path == location) onAuthorize(kinds) })
                            }
                        } else LucentEmpty(emptyTitle, "可以在设置中检查媒体权限和文件夹规则。")
                    }
                }
                }
            }
            }
        }
    }

    AnimatedContent(
        targetState = location.tab,
        modifier = Modifier.fillMaxSize().clipToBounds(),
        transitionSpec = {
            if (!motion) EnterTransition.None togetherWith ExitTransition.None
            else {
                val slideDirection = targetState.ordinal.compareTo(initialState.ordinal) * direction
                slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it * slideDirection } togetherWith
                    slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it * slideDirection }
            }
        },
        label = "library-tab",
    ) { pageTab ->
        val index = LibraryLocation(pageTab)
        if (pageTab != LibraryTab.ALBUMS) {
            renderPage(index, Modifier, onBack) { _, _ -> }
        } else {
            val scope = rememberCoroutineScope()
            val active = location.tab == pageTab
            var displayedAlbum by remember { mutableStateOf(location.album) }
            if (active) SideEffect { displayedAlbum = location.album }
            val album = if (active) location.album else displayedAlbum
            var flight by remember { mutableStateOf<AlbumPageFlight?>(null) }
            val currentFlight = flight?.takeIf { !wide && it.folder == album && motion }
            var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }

            LaunchedEffect(album, flight, wide) {
                if (wide || flight?.folder != album) flight = null
            }
            fun closeAlbum() {
                if (currentFlight == null) onBack()
                else if (!currentFlight.motion.returning) currentFlight.motion.returnToSource {
                    if (flight === currentFlight && latestLocation == index.copy(album = currentFlight.folder)) {
                        onBack()
                    }
                }
            }
            BackHandler(enabled = active && album != null && canHandleAlbumBack) { closeAlbum() }
            var handledBackRequest by remember { mutableIntStateOf(albumBackRequest) }
            LaunchedEffect(albumBackRequest) {
                if (handledBackRequest != albumBackRequest) {
                    handledBackRequest = albumBackRequest
                    if (active && album != null) closeAlbum()
                }
            }

            Box(Modifier.fillMaxSize().onGloballyPositioned { coordinates = it }.galleryOverlayInput(
                target = { point ->
                    val returning = flight?.takeIf {
                        it.motion.returning && latestLocation == index.copy(album = it.folder)
                    }
                    val size = coordinates?.size
                    if (returning != null && size != null) {
                        val canvas = Size(size.width.toFloat(), size.height.toFloat())
                        val frame = albumPageFlightRect(returning.bounds, canvas, returning.fraction)
                        frame.takeIf { it.contains(point) } ?: returning.bounds.takeIf { it.contains(point) }
                    } else null
                },
                canSwipe = { false },
                hold = { flight?.motion?.holdingGesture = it },
                reopen = { flight?.motion?.takeIf { it.returning }?.open() },
                swipe = {},
            )) {
                val indexMotion = if (wide) Modifier.fillMaxWidth(albumWidth).clipToBounds()
                else if (album == null) Modifier else Modifier.clearAndSetSemantics {}.graphicsLayer {
                    // Keep the tap target and scroll position ready under the detail page.
                    alpha = if (currentFlight != null && currentFlight.motion.position < 1f) 1f else 0f
                }
                renderPage(index, indexMotion, onBack) { item, origin ->
                    val container = coordinates?.takeIf { it.isAttached }
                    val source = origin.coordinates?.takeIf { it.isAttached && it.size.width > 0 && it.size.height > 0 }
                    if (!wide && motion && container != null && source != null) {
                        val position = container.localPositionOf(source, Offset.Zero)
                        if (position.isSpecified && position.x.isFinite() && position.y.isFinite()) {
                            val bounds = Rect(position, Size(source.size.width.toFloat(), source.size.height.toFloat()))
                            flight = AlbumPageFlight(item.folder, bounds, GalleryOpeningMotion(scope, 0f)).also { it.motion.open() }
                        }
                    }
                    onFolder(item)
                }
                if (album != null) {
                    val detail = index.copy(album = album)
                    val detailMotion = if (wide) Modifier.align(Alignment.CenterEnd)
                        .fillMaxWidth(.6f).clipToBounds().graphicsLayer {
                            translationX = size.width * ((albumWidth - .4f) / .6f) * direction
                        }
                    else if (currentFlight != null) Modifier.graphicsLayer {
                        val fraction = currentFlight.fraction
                        val frame = albumPageFlightRect(currentFlight.bounds, size, fraction)
                        if (size.width > 0f && size.height > 0f && fraction < 1f) {
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = frame.width / size.width
                            scaleY = frame.height / size.height
                            translationX = frame.left
                            translationY = frame.top
                            val radius = 16.dp.toPx() * (1f - fraction)
                            val corners = CornerRadius(radius / scaleX, radius / scaleY)
                            shape = GenericShape { bounds, _ -> addRoundRect(RoundRect(Rect(Offset.Zero, bounds), corners)) }
                            clip = true
                        } else {
                            scaleX = 1f
                            scaleY = 1f
                            translationX = 0f
                            translationY = 0f
                            clip = false
                        }
                    } else Modifier
                    renderPage(detail, detailMotion, ::closeAlbum) { _, _ -> }
                }
            }
        }
    }
}

private enum class BrowseMenu { More, Columns, Sort }

private fun libraryTabIcon(tab: LibraryTab, active: Boolean) = when (tab) {
    LibraryTab.MIXED -> if (active) Icons.Filled.Collections else Icons.Outlined.Collections
    LibraryTab.PHOTOS -> if (active) Icons.Filled.Photo else Icons.Outlined.Photo
    LibraryTab.VIDEOS -> if (active) Icons.Filled.VideoLibrary else Icons.Outlined.VideoLibrary
    LibraryTab.ALBUMS -> if (active) Icons.Filled.Folder else Icons.Outlined.FolderOpen
    LibraryTab.MUSIC -> if (active) Icons.Filled.LibraryMusic else Icons.Outlined.LibraryMusic
}

private data class AlbumPageFlight(val folder: String, val bounds: Rect, val motion: GalleryOpeningMotion) {
    val fraction: Float get() = FastOutSlowInEasing.transform(motion.position)
}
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

@Composable
private fun FolderCard(
    album: MediaAlbum, columns: Int, origin: GalleryOrigin, enabled: Boolean, gridIdle: StateFlow<Boolean>, highlighted: Boolean, onClick: () -> Unit,
) {
    val cover = album.cover
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).semantics { selected = highlighted }
            .then(if (highlighted) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .lucentClick(enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(if (columns == 1) 1.7f else 1f)
                .clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            GalleryThumbnail(
                GalleryItems(listOf(cover)).single(), origin, Modifier.fillMaxSize(),
                previewUrl = cover.gridPreviewUrl,
                gridIdle = gridIdle,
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
            LucentEmpty("允许访问本机媒体", "授权后会显示在媒体库中开启的内容。")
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
