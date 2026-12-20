package com.lucent.player

import android.content.Intent
import android.content.Context
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.chengeeker.lucent.LucentStyle

class AlbumPreferences(private val context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    internal var favoritePhotos by mutableStateOf(prefs.getStringSet("favoritePhotos", emptySet()).orEmpty().toSet())
        private set

    internal fun setFavoritePhoto(url: String, favorite: Boolean) {
        val updated = if (favorite) favoritePhotos + url else favoritePhotos - url
        if (updated == favoritePhotos) return
        prefs.edit().putStringSet("favoritePhotos", updated).apply()
        favoritePhotos = updated
    }
    internal var defaultTab by mutableStateOf(LibraryTab.entries.firstOrNull {
        it.page == prefs.getString("defaultTab", "photos")
    } ?: LibraryTab.PHOTOS)
        private set
    var style by mutableStateOf(LucentStyle(
        mode = prefs.getString("mode", "system")?.takeIf { it in listOf("system", "light", "dark") } ?: "system",
        dynamic = prefs.getBoolean("dynamic", false), seed = prefs.getInt("seed", 0).coerceIn(0, 7),
        black = prefs.getBoolean("black", false), font = prefs.getFloat("font", 1f).coerceIn(.85f, 1.5f),
        weight = prefs.getInt("weight", 0).coerceIn(-3, 3), customWeight = prefs.getBoolean("weightCustom", false),
        glass = prefs.getBoolean("glass", false), translucent = prefs.getBoolean("translucent", true), motion = prefs.getBoolean("motion", true),
        haptics = prefs.getBoolean("haptics", true),
    ))
        private set
    var columns by mutableIntStateOf(prefs.getInt("columns", 0).coerceIn(0, 5))
        private set
    var folderColumns by mutableIntStateOf(prefs.getInt("folderColumns", 0).coerceIn(0, 5))
        private set
    var showMediaNames by mutableStateOf(prefs.getBoolean("showMediaNames", false))
        private set
    var compactMediaNames by mutableStateOf(prefs.getBoolean("compactMediaNames", false))
        private set
    var musicMiniPlayer by mutableStateOf(prefs.getBoolean("musicMiniPlayer", true))
        private set
    var musicMiniRecovery by mutableStateOf(MiniPlayerRecovery.from(prefs.getString("musicMiniRecovery", "manual")))
        private set
    var musicKeepBackground by mutableStateOf(prefs.getBoolean("musicKeepBackground", true))
        private set
    var musicStopOnTaskRemoved by mutableStateOf(prefs.getBoolean("musicStopOnTaskRemoved", false))
        private set
    var musicOpenPlayer by mutableStateOf(prefs.getBoolean("musicOpenPlayer", false))
        private set
    var musicSkipSilence by mutableStateOf(prefs.getBoolean("musicSkipSilence", false))
        private set
    var musicKeepScreenOn by mutableStateOf(prefs.getBoolean("musicKeepScreenOn", false))
        private set
    var musicListFilename by mutableStateOf(prefs.getBoolean("musicListFilename", false))
        private set
    var musicShowPlayNext by mutableStateOf(prefs.getBoolean("musicShowPlayNext", true))
        private set
    var musicRoundCover by mutableStateOf(prefs.getBoolean("musicRoundCover", false))
        private set
    var musicCoverLyrics by mutableStateOf(prefs.getBoolean("musicCoverLyrics", true))
        private set
    var musicShowTranslation by mutableStateOf(prefs.getBoolean("musicShowTranslation", true))
        private set
    var musicLyricOffsetMs by mutableIntStateOf(prefs.getInt("musicLyricOffsetMs", 0).coerceIn(-5000, 5000))
        private set
    var musicProgressWavy by mutableStateOf(prefs.getBoolean("musicProgressWavy", false))
        private set
    var musicLyricsFontSize by mutableIntStateOf(prefs.getInt("musicLyricsFontSize", 24).coerceIn(16, 40))
        private set
    var musicLyricsWeight by mutableIntStateOf(prefs.getInt("musicLyricsWeight", 600).coerceIn(100, 900))
        private set
    // If the installed version used a value outside today's presets, keep a way
    // back to that value after trying a preset. Reading settings never migrates them.
    internal val savedLyricSize get() = prefs.getInt("savedLyricSize", 0).takeIf { it in 16..40 }
    internal val savedLyricWeight get() = prefs.getInt("savedLyricWeight", 0).takeIf { it in 100..900 }
    var musicLyricsCenter by mutableStateOf(prefs.getBoolean("musicLyricsCenter", true))
        private set
    internal val lyricOptions = LyricOptions(context) { musicLyricsCenter }
    var musicLyricsBlur by mutableStateOf(prefs.getBoolean("musicLyricsBlur", true))
        private set
    var musicLyricsStagger by mutableStateOf(prefs.getBoolean("musicLyricsStagger", true))
        private set
    var musicLyricKaraoke by mutableStateOf(
        MusicKaraokeMode.from(prefs.getString("musicLyricKaraoke", MusicKaraokeMode.ALL.key))
    )
        private set
    var sortMode by mutableStateOf(AlbumSort.from(prefs.getString("sortMode", "modified")))
        private set
    var sortDescending by mutableStateOf(prefs.getBoolean("sortDescending", true))
        private set
    private var otherSorts by mutableStateOf(LibraryTab.entries.drop(1).associateWith { tab ->
        val mode = AlbumSort.from(prefs.getString("${tab.page}SortMode", sortMode.key))
        LibrarySort(mode.takeIf { it in tab.sortModes } ?: AlbumSort.MODIFIED,
            prefs.getBoolean("${tab.page}SortDescending", sortDescending))
    })

    internal fun librarySort(tab: LibraryTab): LibrarySort =
        if (tab == LibraryTab.MIXED) LibrarySort(sortMode, sortDescending) else otherSorts.getValue(tab)

    // The dedicated browser can sort artist and album pages without changing the ordinary music list.
    private var savedMusicBrowserSort by mutableStateOf(
        prefs.getString("musicBrowserSortMode", null)?.let { key ->
            LibraryTab.MUSIC.sortModes.firstOrNull { it.key == key }?.let { mode ->
                LibrarySort(mode, prefs.getBoolean("musicBrowserSortDescending", true))
            }
        },
    )
    internal val musicBrowserSort get() = savedMusicBrowserSort ?: librarySort(LibraryTab.MUSIC)

    internal fun updateMusicBrowserSort(mode: AlbumSort) {
        if (!pureMusic) return
        require(mode in LibraryTab.MUSIC.sortModes)
        val next = musicBrowserSort.change(mode)
        check(prefs.edit().putString("musicBrowserSortMode", next.mode.key)
            .putBoolean("musicBrowserSortDescending", next.descending).commit())
        savedMusicBrowserSort = next
    }

    internal fun updateLibrarySort(tab: LibraryTab, mode: AlbumSort) {
        require(mode in tab.sortModes)
        if (tab == LibraryTab.MIXED) {
            updateSort(mode)
        } else {
            val next = librarySort(tab).change(mode)
            check(prefs.edit().putString("${tab.page}SortMode", next.mode.key)
                .putBoolean("${tab.page}SortDescending", next.descending).commit())
            otherSorts = otherSorts + (tab to next)
        }
    }

    var predictive by mutableStateOf(prefs.getBoolean("predictive", false))
        private set
    var privacy by mutableStateOf(prefs.getBoolean("privacy", false))
        private set
    var refresh by mutableIntStateOf(prefs.getInt("refresh", 0))
        private set
    internal var enabledMedia by mutableStateOf(
        MediaKind.all.filterTo(mutableSetOf<MediaKind>()) {
            it.key in prefs.getStringSet("enabledMedia", null).orEmpty()
        }.ifEmpty { MediaKind.all },
    )
        private set
    internal var tabLayout by mutableStateOf(
        LibraryTabLayout.entries.firstOrNull { it.key == prefs.getString("tabLayout", null) }
            ?: if (prefs.getBoolean("showMixedTab", false)) LibraryTabLayout.ALL else LibraryTabLayout.SEPARATE,
    )
        private set

    internal val visibleTabs: List<LibraryTab> get() = libraryTabs(enabledMedia, tabLayout)
    internal val effectiveDefaultTab: LibraryTab get() =
        visibleTabs.let { tabs -> defaultTab.takeIf { it in tabs } ?: tabs.first() }

    internal val musicOnly get() = enabledMedia == LibraryTab.MUSIC.kinds
    private var musicModeEnabled by mutableStateOf(prefs.getBoolean("pureMusic", false))
    internal val pureMusic get() = musicOnly && musicModeEnabled
    private val legacyShortcut = prefs.getString("musicShortcut", null)
    internal var musicShortcuts by mutableStateOf(musicShortcutsFrom(prefs.getString("musicShortcuts", null), legacyShortcut))
        private set
    internal val musicDestinations get() = fixedMusicTabs + musicShortcuts
    // Keep the preferred start even while its tab is hidden. The ordinary library owns a separate defaultTab.
    private var preferredMusicStart by mutableStateOf(
        MusicDestination.from(prefs.getString("musicStart", null), musicShortcutsFrom(null, legacyShortcut).single()),
    )
    internal val musicStart get() = preferredMusicStart.takeIf { it in musicDestinations } ?: MusicDestination.LIBRARY
    internal var favoriteSongs by mutableStateOf(prefs.getStringSet("favoriteSongs", null).orEmpty().toSet())
        private set
    internal var recentSongs by mutableStateOf(
        prefs.getString("recentSongs", null).orEmpty().lineSequence().filter(String::isNotBlank).take(100).toList(),
    )
        private set
    private val counts by lazy { MusicPlayCounts(context) }
    internal val playCounts get() = counts.values
    internal val mostPlayedSongs by derivedStateOf { rankedSongUrls(playCounts, recentSongs) }
    // Invalidates a partially heard song even if the mode is turned back on before the next player event.
    internal var playCountEpoch = 0L
        private set

    internal fun recordListen(url: String) {
        if (pureMusic) counts.increment(url)
    }

    internal fun clearPlayCounts() {
        playCountEpoch++
        counts.clear()
    }

    internal fun updatePureMusic(enabled: Boolean) {
        if (!musicOnly) return
        check(prefs.edit().putBoolean("pureMusic", enabled).commit())
        if (pureMusic && !enabled) playCountEpoch++
        musicModeEnabled = enabled
    }

    internal fun updateMusicShortcuts(selected: List<MusicDestination>) {
        if (!pureMusic) return
        val next = selected.musicShortcutsOnly()
        if (next == musicShortcuts) return
        check(prefs.edit().putString("musicShortcuts", next.encodeMusicShortcuts()).commit())
        musicShortcuts = next
    }

    internal fun updateMusicStart(destination: MusicDestination) {
        if (!pureMusic || destination !in musicDestinations) return
        prefs.edit().putString("musicStart", destination.name).apply()
        preferredMusicStart = destination
    }

    internal fun toggleFavoriteSong(url: String) {
        favoriteSongs = if (url in favoriteSongs) favoriteSongs - url else favoriteSongs + url
        prefs.edit().putStringSet("favoriteSongs", favoriteSongs).apply()
    }

    // Keep only local MediaStore identifiers. Resolve them against the visible library on every scan.
    internal fun songPlayed(url: String) {
        if (!pureMusic || recentSongs.firstOrNull() == url) return
        recentSongs = (listOf(url) + (recentSongs - url)).take(100)
        prefs.edit().putString("recentSongs", recentSongs.joinToString("\n")).apply()
    }

    internal fun clearRecentSongs() {
        recentSongs = emptyList()
        prefs.edit().remove("recentSongs").apply()
    }

    internal fun setMediaEnabled(kind: MediaKind, enabled: Boolean) {
        val next = if (enabled) enabledMedia + kind else enabledMedia - kind
        if (next.isEmpty() || next == enabledMedia) return
        check(prefs.edit().putStringSet("enabledMedia", next.mapTo(mutableSetOf()) { it.key }).commit())
        if (pureMusic) playCountEpoch++
        enabledMedia = next
    }

    internal fun updateTabLayout(layout: LibraryTabLayout) {
        if (tabLayout == layout) return
        check(prefs.edit().putString("tabLayout", layout.key).commit())
        tabLayout = layout
    }

    internal var mediaFolderRules by mutableStateOf(MediaKind.entries.associateWith { kind ->
        val modeKey = prefs.getString("${kind.key}FolderListMode", null)
        MediaFolderRules(
            mode = FolderListMode.entries.firstOrNull { it.key == modeKey } ?: FolderListMode.BLACKLIST,
            blacklist = prefs.getStringSet("${kind.key}FolderBlacklist",
                prefs.getStringSet("blockedMediaFolders", emptySet())).orEmpty().toSet(),
            whitelist = prefs.getStringSet("${kind.key}FolderWhitelist", emptySet()).orEmpty().toSet(),
        )
    })
        private set

    val mediaPermissionRequested: Boolean get() = prefs.getBoolean("mediaPermissionRequested", false)

    fun markMediaPermissionRequested() {
        prefs.edit().putBoolean("mediaPermissionRequested", true).apply()
    }

    internal var photoLocationPermissionRequested: Boolean
        get() = prefs.getBoolean("photoLocationPermissionRequested", false)
        set(value) { prefs.edit().putBoolean("photoLocationPermissionRequested", value).apply() }

    internal fun changeFolderListMode(kind: MediaKind, mode: FolderListMode) {
        val current = mediaFolderRules.getValue(kind)
        if (current.mode == mode) return
        check(prefs.edit().putString("${kind.key}FolderListMode", mode.key).commit())
        mediaFolderRules = mediaFolderRules + (kind to current.copy(mode = mode))
    }

    internal fun setListedFolder(kind: MediaKind, mode: FolderListMode, folder: String, included: Boolean) {
        val current = mediaFolderRules.getValue(kind)
        val folders = if (mode == FolderListMode.WHITELIST) current.whitelist else current.blacklist
        val next = if (included) folders + folder else folders - folder
        if (next == folders) return
        val key = if (mode == FolderListMode.WHITELIST) "FolderWhitelist" else "FolderBlacklist"
        check(prefs.edit().putStringSet(kind.key + key, next).commit())
        mediaFolderRules = mediaFolderRules + (kind to current.withFolders(mode, next))
    }

    internal fun releaseLegacyStorageAccess() {
        val keys = listOf("sourceTree", "downloadTree", "imageDownloadTree", "videoDownloadTree", "musicDownloadTree")
        val oldTrees = keys.mapNotNull { prefs.getString(it, null)?.takeIf(String::isNotBlank) }.toSet()
        if (oldTrees.isNotEmpty()) {
            val resolver = context.contentResolver
            val grants = resolver.persistedUriPermissions.filter { it.uri.toString() in oldTrees }
            for (grant in grants) {
                var flags = 0
                if (grant.isReadPermission) flags = flags or Intent.FLAG_GRANT_READ_URI_PERMISSION
                if (grant.isWritePermission) flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                if (flags != 0) runCatching { resolver.releasePersistableUriPermission(grant.uri, flags) }
            }
        }
        if (keys.any(prefs::contains) || prefs.contains("cacheThreshold")) {
            prefs.edit().apply { keys.forEach { remove(it) }; remove("cacheThreshold") }.apply()
        }
    }

    fun updateStyle(value: LucentStyle) {
        check(prefs.edit().putString("mode", value.mode).putBoolean("dynamic", value.dynamic).putInt("seed", value.seed)
            .putBoolean("black", value.black).putFloat("font", value.font).putInt("weight", value.weight)
            .putBoolean("weightCustom", value.customWeight).putBoolean("glass", value.glass).putBoolean("translucent", value.translucent)
            .putBoolean("motion", value.motion).putBoolean("haptics", value.haptics).commit())
        style = value
    }
    fun updateColumns(value: Int) { val v = value.coerceIn(0, 5); check(prefs.edit().putInt("columns", v).commit()); columns = v }
    fun updateFolderColumns(value: Int) { val v = value.coerceIn(0, 5); check(prefs.edit().putInt("folderColumns", v).commit()); folderColumns = v }
    internal fun updateDefaultTab(value: LibraryTab) {
        check(prefs.edit().putString("defaultTab", value.page).commit())
        defaultTab = value
    }
    fun updateShowMediaNames(value: Boolean) { check(prefs.edit().putBoolean("showMediaNames", value).commit()); showMediaNames = value }
    fun updateCompactMediaNames(value: Boolean) { check(prefs.edit().putBoolean("compactMediaNames", value).commit()); compactMediaNames = value }
    fun updateMusicMiniPlayer(value: Boolean) { check(prefs.edit().putBoolean("musicMiniPlayer", value).commit()); musicMiniPlayer = value }
    fun updateMusicPlayerEntry(mini: Boolean, expand: Boolean) {
        check(prefs.edit().putBoolean("musicMiniPlayer", mini).putBoolean("musicOpenPlayer", expand).commit())
        musicMiniPlayer = mini
        musicOpenPlayer = expand
    }
    fun updateMusicMiniRecovery(value: MiniPlayerRecovery) {
        check(prefs.edit().putString("musicMiniRecovery", value.key).commit())
        musicMiniRecovery = value
    }
    fun updateMusicKeepBackground(value: Boolean) { check(prefs.edit().putBoolean("musicKeepBackground", value).commit()); musicKeepBackground = value }
    fun updateMusicStopOnTaskRemoved(value: Boolean) { prefs.edit().putBoolean("musicStopOnTaskRemoved", value).apply(); musicStopOnTaskRemoved = value }
    fun updateMusicOpenPlayer(value: Boolean) { prefs.edit().putBoolean("musicOpenPlayer", value).apply(); musicOpenPlayer = value }
    fun updateMusicSkipSilence(value: Boolean) { prefs.edit().putBoolean("musicSkipSilence", value).apply(); musicSkipSilence = value }
    fun updateMusicKeepScreenOn(value: Boolean) { prefs.edit().putBoolean("musicKeepScreenOn", value).apply(); musicKeepScreenOn = value }
    fun updateMusicListFilename(value: Boolean) { prefs.edit().putBoolean("musicListFilename", value).apply(); musicListFilename = value }
    fun updateMusicShowPlayNext(value: Boolean) { prefs.edit().putBoolean("musicShowPlayNext", value).apply(); musicShowPlayNext = value }
    fun updateMusicRoundCover(value: Boolean) { prefs.edit().putBoolean("musicRoundCover", value).apply(); musicRoundCover = value }
    fun updateMusicCoverLyrics(value: Boolean) { prefs.edit().putBoolean("musicCoverLyrics", value).apply(); musicCoverLyrics = value }
    fun updateMusicShowTranslation(value: Boolean) { prefs.edit().putBoolean("musicShowTranslation", value).apply(); musicShowTranslation = value }
    fun updateMusicLyricOffsetMs(value: Int) {
        musicLyricOffsetMs = value.coerceIn(-5000, 5000)
        prefs.edit().putInt("musicLyricOffsetMs", musicLyricOffsetMs).apply()
    }
    fun updateMusicProgressWavy(value: Boolean) { check(prefs.edit().putBoolean("musicProgressWavy", value).commit()); musicProgressWavy = value }
    fun updateMusicLyricsFontSize(value: Int) {
        val next = value.coerceIn(16, 40)
        val editor = prefs.edit().putInt("musicLyricsFontSize", next)
        if (musicLyricsFontSize !in lyricSizePresets) editor.putInt("savedLyricSize", musicLyricsFontSize)
        check(editor.commit())
        musicLyricsFontSize = next
    }
    fun updateMusicLyricsWeight(value: Int) {
        val next = value.coerceIn(100, 900)
        val editor = prefs.edit().putInt("musicLyricsWeight", next)
        if (musicLyricsWeight !in lyricWeightPresets) editor.putInt("savedLyricWeight", musicLyricsWeight)
        check(editor.commit())
        musicLyricsWeight = next
    }
    fun updateMusicLyricsCenter(value: Boolean) { check(prefs.edit().putBoolean("musicLyricsCenter", value).commit()); musicLyricsCenter = value }
    fun updateMusicLyricsBlur(value: Boolean) { check(prefs.edit().putBoolean("musicLyricsBlur", value).commit()); musicLyricsBlur = value }
    fun updateMusicLyricsStagger(value: Boolean) { check(prefs.edit().putBoolean("musicLyricsStagger", value).commit()); musicLyricsStagger = value }
    fun updateMusicLyricKaraoke(value: MusicKaraokeMode) {
        check(prefs.edit().putString("musicLyricKaraoke", value.key).commit())
        musicLyricKaraoke = value
    }
    fun updateSort(mode: AlbumSort) {
        val reverse = if (sortMode == mode) !sortDescending else true
        check(prefs.edit().putString("sortMode", mode.key).putBoolean("sortDescending", reverse).commit())
        sortMode = mode; sortDescending = reverse
    }
    fun updatePredictive(value: Boolean) { check(prefs.edit().putBoolean("predictive", value).commit()); predictive = value }
    fun updatePrivacy(value: Boolean) { check(prefs.edit().putBoolean("privacy", value).commit()); privacy = value }
    fun updateRefresh(value: Int) { check(prefs.edit().putInt("refresh", value).commit()); refresh = value }
}
