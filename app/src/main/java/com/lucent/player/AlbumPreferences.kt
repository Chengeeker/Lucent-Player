package com.lucent.player

import android.content.Context
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.chengeeker.lucent.LucentStyle
import org.json.JSONObject

/** Persisted Storage Access Framework folders per media category. */
enum class MediaSaveKind(val label: String) {
    IMAGE("图片"), VIDEO("视频"), MUSIC("音乐"),
}

/** Do not treat an audio file as an image/video just because it is browsed together. */
internal fun mediaSaveKind(item: LocalMedia): MediaSaveKind? = when {
    item.directory -> null
    item.audio -> MediaSaveKind.MUSIC
    item.video -> MediaSaveKind.VIDEO
    item.image -> MediaSaveKind.IMAGE
    else -> null
}

class AlbumPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    var style by mutableStateOf(LucentStyle(
        mode = prefs.getString("mode", "system")?.takeIf { it in listOf("system", "light", "dark") } ?: "system",
        dynamic = prefs.getBoolean("dynamic", false), seed = prefs.getInt("seed", 0).coerceIn(0, 7),
        black = prefs.getBoolean("black", false), font = prefs.getFloat("font", 1f).coerceIn(.85f, 1.5f),
        weight = prefs.getInt("weight", 0).coerceIn(-3, 3), customWeight = prefs.getBoolean("weightCustom", false),
        glass = prefs.getBoolean("glass", false), translucent = prefs.getBoolean("translucent", true), motion = prefs.getBoolean("motion", true),
        haptics = prefs.getBoolean("haptics", true),
    ))
        private set
    var columns by mutableIntStateOf(prefs.getInt("columns", 3).coerceIn(1, 5))
        private set
    var folderColumns by mutableIntStateOf(prefs.getInt("folderColumns", 2).coerceIn(1, 5))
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
    var musicProgressWavy by mutableStateOf(prefs.getBoolean("musicProgressWavy", false))
        private set
    var musicLyricsFontSize by mutableIntStateOf(prefs.getInt("musicLyricsFontSize", 24).coerceIn(16, 40))
        private set
    var musicLyricsWeight by mutableIntStateOf(prefs.getInt("musicLyricsWeight", 600).coerceIn(100, 900))
        private set
    var musicLyricsCenter by mutableStateOf(prefs.getBoolean("musicLyricsCenter", true))
        private set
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
        if (tab == LibraryTab.PHOTOS) LibrarySort(sortMode, sortDescending) else otherSorts.getValue(tab)

    internal fun updateLibrarySort(tab: LibraryTab, mode: AlbumSort) {
        require(mode in tab.sortModes)
        if (tab == LibraryTab.PHOTOS) {
            updateSort(mode)
        } else {
            val next = librarySort(tab).change(mode)
            check(prefs.edit().putString("${tab.page}SortMode", next.mode.key)
                .putBoolean("${tab.page}SortDescending", next.descending).commit())
            otherSorts = otherSorts + (tab to next)
        }
    }

    // Legacy v1.5.0 shared image/video folder. Never silently reuse it for music.
    var downloadTree by mutableStateOf(prefs.getString("downloadTree", "").orEmpty())
        private set
    var imageDownloadTree by mutableStateOf(prefs.getString("imageDownloadTree", downloadTree).orEmpty())
        private set
    var videoDownloadTree by mutableStateOf(prefs.getString("videoDownloadTree", downloadTree).orEmpty())
        private set
    var musicDownloadTree by mutableStateOf(prefs.getString("musicDownloadTree", "").orEmpty())
        private set
    var predictive by mutableStateOf(prefs.getBoolean("predictive", false))
        private set
    var privacy by mutableStateOf(prefs.getBoolean("privacy", false))
        private set
    var refresh by mutableIntStateOf(prefs.getInt("refresh", 0))
        private set
    var icon by mutableIntStateOf(prefs.getInt("icon", 0).coerceIn(0, 2))
        private set
    var blockedFolders by mutableStateOf(prefs.getStringSet("blockedMediaFolders", emptySet()).orEmpty().toSet())
        private set

    val mediaPermissionRequested: Boolean get() = prefs.getBoolean("mediaPermissionRequested", false)

    fun markMediaPermissionRequested() {
        prefs.edit().putBoolean("mediaPermissionRequested", true).apply()
    }

    fun setMediaFolderBlocked(folder: String, blocked: Boolean) {
        val next = if (blocked) blockedFolders + folder else blockedFolders - folder
        check(prefs.edit().putStringSet("blockedMediaFolders", next).commit())
        blockedFolders = next
    }

    fun releasePreviousSourceFolder(context: Context) {
        val source = prefs.getString("sourceTree", null) ?: return
        if (!isTreeStillUsed(source)) {
            runCatching { context.contentResolver.releasePersistableUriPermission(android.net.Uri.parse(source), treePermissions) }
        }
        prefs.edit().remove("sourceTree").apply()
    }

    fun updateStyle(value: LucentStyle) {
        check(prefs.edit().putString("mode", value.mode).putBoolean("dynamic", value.dynamic).putInt("seed", value.seed)
            .putBoolean("black", value.black).putFloat("font", value.font).putInt("weight", value.weight)
            .putBoolean("weightCustom", value.customWeight).putBoolean("glass", value.glass).putBoolean("translucent", value.translucent)
            .putBoolean("motion", value.motion).putBoolean("haptics", value.haptics).commit())
        style = value
    }
    fun updateColumns(value: Int) { val v = value.coerceIn(1, 5); check(prefs.edit().putInt("columns", v).commit()); columns = v }
    fun updateFolderColumns(value: Int) { val v = value.coerceIn(1, 5); check(prefs.edit().putInt("folderColumns", v).commit()); folderColumns = v }
    fun updateShowMediaNames(value: Boolean) { check(prefs.edit().putBoolean("showMediaNames", value).commit()); showMediaNames = value }
    fun updateCompactMediaNames(value: Boolean) { check(prefs.edit().putBoolean("compactMediaNames", value).commit()); compactMediaNames = value }
    fun updateMusicMiniPlayer(value: Boolean) { check(prefs.edit().putBoolean("musicMiniPlayer", value).commit()); musicMiniPlayer = value }
    fun updateMusicMiniRecovery(value: MiniPlayerRecovery) {
        check(prefs.edit().putString("musicMiniRecovery", value.key).commit())
        musicMiniRecovery = value
    }
    fun updateMusicKeepBackground(value: Boolean) { check(prefs.edit().putBoolean("musicKeepBackground", value).commit()); musicKeepBackground = value }
    fun updateMusicProgressWavy(value: Boolean) { check(prefs.edit().putBoolean("musicProgressWavy", value).commit()); musicProgressWavy = value }
    fun updateMusicLyricsFontSize(value: Int) { val n = value.coerceIn(16, 40); check(prefs.edit().putInt("musicLyricsFontSize", n).commit()); musicLyricsFontSize = n }
    fun updateMusicLyricsWeight(value: Int) { val n = value.coerceIn(100, 900); check(prefs.edit().putInt("musicLyricsWeight", n).commit()); musicLyricsWeight = n }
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
    /** Backward-compatible old shared setting: applies only to pictures and videos. */
    fun updateDownloadTree(value: String) {
        check(prefs.edit().putString("downloadTree", value)
            .remove("imageDownloadTree").remove("videoDownloadTree").commit())
        downloadTree = value
        imageDownloadTree = value
        videoDownloadTree = value
    }
    fun treeFor(kind: MediaSaveKind): String = when (kind) {
        MediaSaveKind.IMAGE -> imageDownloadTree
        MediaSaveKind.VIDEO -> videoDownloadTree
        MediaSaveKind.MUSIC -> musicDownloadTree
    }
    fun treeFor(item: LocalMedia): String = mediaSaveKind(item)?.let(::treeFor).orEmpty()
    fun isTreeStillUsed(uri: String): Boolean = uri.isNotBlank() &&
        MediaSaveKind.entries.any { treeFor(it) == uri }
    /** A cleared individual folder overrides an old shared folder, it must not fall back. */
    fun updateMediaDownloadTree(kind: MediaSaveKind, value: String) {
        val key = when (kind) {
            MediaSaveKind.IMAGE -> "imageDownloadTree"
            MediaSaveKind.VIDEO -> "videoDownloadTree"
            MediaSaveKind.MUSIC -> "musicDownloadTree"
        }
        check(prefs.edit().putString(key, value).commit())
        when (kind) {
            MediaSaveKind.IMAGE -> imageDownloadTree = value
            MediaSaveKind.VIDEO -> videoDownloadTree = value
            MediaSaveKind.MUSIC -> musicDownloadTree = value
        }
    }
    fun updatePredictive(value: Boolean) { check(prefs.edit().putBoolean("predictive", value).commit()); predictive = value }
    fun updatePrivacy(value: Boolean) { check(prefs.edit().putBoolean("privacy", value).commit()); privacy = value }
    fun updateRefresh(value: Int) { check(prefs.edit().putInt("refresh", value).commit()); refresh = value }
    fun exportSettings(): String = JSONObject().put("format", 1).put("mode", style.mode).put("dynamic", style.dynamic)
        .put("seed", style.seed).put("black", style.black).put("font", style.font.toDouble()).put("weight", style.weight)
        .put("weightCustom", style.customWeight).put("glass", style.glass).put("translucent", style.translucent).put("motion", style.motion).put("haptics", style.haptics)
        .put("columns", columns).put("folderColumns", folderColumns).put("showMediaNames", showMediaNames).put("compactMediaNames", compactMediaNames).put("sortMode", sortMode.key).put("sortDescending", sortDescending).put("predictive", predictive).put("privacy", privacy).put("refresh", refresh)
        .put("librarySorts", JSONObject().apply {
            for ((tab, sort) in otherSorts) put(tab.page, JSONObject()
                .put("mode", sort.mode.key).put("descending", sort.descending))
        })
        .put("musicMiniPlayer", musicMiniPlayer).put("musicMiniRecovery", musicMiniRecovery.key)
        .put("musicKeepBackground", musicKeepBackground)
        .put("musicProgressWavy", musicProgressWavy)
        .put("musicLyricsFontSize", musicLyricsFontSize).put("musicLyricsWeight", musicLyricsWeight)
        .put("musicLyricsCenter", musicLyricsCenter).put("musicLyricsBlur", musicLyricsBlur)
        .put("musicLyricsStagger", musicLyricsStagger)
        .put("musicLyricKaraoke", musicLyricKaraoke.key).toString(2)

    fun importSettings(text: String) {
        val json = JSONObject(text)
        require(json.getInt("format") == 1)
        val value = style.copy(mode = json.getString("mode"), dynamic = json.getBoolean("dynamic"), seed = json.getInt("seed"),
            black = json.getBoolean("black"), font = json.getDouble("font").toFloat(), weight = json.getInt("weight"),
            customWeight = json.getBoolean("weightCustom"), glass = json.getBoolean("glass"), translucent = if (json.has("translucent")) json.getBoolean("translucent") else true,
            motion = json.getBoolean("motion"), haptics = json.getBoolean("haptics"))
        val newColumns = json.getInt("columns"); val newFolderColumns = if (json.has("folderColumns")) json.getInt("folderColumns") else 2; val newPredictive = json.getBoolean("predictive")
        val newPrivacy = json.getBoolean("privacy"); val newRefresh = json.getInt("refresh")
        val newSort = AlbumSort.from(json.optString("sortMode", "modified"))
        val newDescending = json.optBoolean("sortDescending", true)
        val importedSorts = json.optJSONObject("librarySorts")
        val newOtherSorts = otherSorts.keys.associateWith { tab ->
            val saved = importedSorts?.optJSONObject(tab.page)
            val mode = AlbumSort.from(saved?.optString("mode", newSort.key) ?: newSort.key)
            LibrarySort(mode.takeIf { it in tab.sortModes } ?: AlbumSort.MODIFIED,
                saved?.optBoolean("descending", newDescending) ?: newDescending)
        }
        val newShowNames = json.optBoolean("showMediaNames", false)
        val newCompactNames = json.optBoolean("compactMediaNames", false)
        val newMusicMini = json.optBoolean("musicMiniPlayer", true)
        val newMusicMiniRecovery = MiniPlayerRecovery.from(json.optString("musicMiniRecovery", "manual"))
        val newMusicBackground = json.optBoolean("musicKeepBackground", true)
        val newMusicProgressWavy = json.optBoolean("musicProgressWavy", false)
        val newLyricSize = json.optInt("musicLyricsFontSize", 24).coerceIn(16, 40)
        val newLyricWeight = json.optInt("musicLyricsWeight", 600).coerceIn(100, 900)
        val newLyricCenter = json.optBoolean("musicLyricsCenter", true)
        val newLyricBlur = json.optBoolean("musicLyricsBlur", true)
        val newLyricStagger = json.optBoolean("musicLyricsStagger", true)
        val newLyricKaraoke = MusicKaraokeMode.from(json.optString("musicLyricKaraoke", MusicKaraokeMode.ALL.key))
        require(value.mode in listOf("system", "light", "dark") && value.seed in 0..7 && value.font.isFinite() && value.font in .85f..1.5f &&
            value.weight in -3..3 && newColumns in 1..5 && newFolderColumns in 1..5 && newRefresh in 0..240)
        check(prefs.edit().putString("mode", value.mode).putBoolean("dynamic", value.dynamic).putInt("seed", value.seed)
            .putBoolean("black", value.black).putFloat("font", value.font).putInt("weight", value.weight).putBoolean("weightCustom", value.customWeight)
            .putBoolean("glass", value.glass).putBoolean("translucent", value.translucent).putBoolean("motion", value.motion).putBoolean("haptics", value.haptics)
            .putInt("columns", newColumns).putInt("folderColumns", newFolderColumns)
            .putBoolean("showMediaNames", newShowNames).putBoolean("compactMediaNames", newCompactNames)
            .putBoolean("musicMiniPlayer", newMusicMini)
            .putString("musicMiniRecovery", newMusicMiniRecovery.key)
            .putBoolean("musicKeepBackground", newMusicBackground)
            .putBoolean("musicProgressWavy", newMusicProgressWavy)
            .putInt("musicLyricsFontSize", newLyricSize).putInt("musicLyricsWeight", newLyricWeight)
            .putBoolean("musicLyricsCenter", newLyricCenter).putBoolean("musicLyricsBlur", newLyricBlur)
            .putBoolean("musicLyricsStagger", newLyricStagger)
            .putString("musicLyricKaraoke", newLyricKaraoke.key)
            .putString("sortMode", newSort.key).putBoolean("sortDescending", newDescending)
            .apply {
                for ((tab, sort) in newOtherSorts) {
                    putString("${tab.page}SortMode", sort.mode.key)
                    putBoolean("${tab.page}SortDescending", sort.descending)
                }
            }
            .putBoolean("predictive", newPredictive).putBoolean("privacy", newPrivacy)
            .putInt("refresh", newRefresh).remove("cacheThreshold").commit())
        style = value; columns = newColumns; folderColumns = newFolderColumns
        showMediaNames = newShowNames; compactMediaNames = newCompactNames
        musicMiniPlayer = newMusicMini; musicMiniRecovery = newMusicMiniRecovery
        musicKeepBackground = newMusicBackground
        musicProgressWavy = newMusicProgressWavy
        musicLyricsFontSize = newLyricSize; musicLyricsWeight = newLyricWeight
        musicLyricsCenter = newLyricCenter; musicLyricsBlur = newLyricBlur
        musicLyricsStagger = newLyricStagger
        musicLyricKaraoke = newLyricKaraoke
        sortMode = newSort; sortDescending = newDescending; otherSorts = newOtherSorts; predictive = newPredictive; privacy = newPrivacy; refresh = newRefresh
    }
    fun setIcon(context: Context, value: Int) {
        require(value in 0..2)
        val names = listOf("LauncherDefault", "LauncherLight", "LauncherDark")
        val pm = context.packageManager
        val previous = icon
        fun component(index: Int) = ComponentName(context, context.packageName + "." + names[index])
        try {
            pm.setComponentEnabledSetting(component(value), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            names.indices.filter { it != value }.forEach { pm.setComponentEnabledSetting(component(it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP) }
            check(prefs.edit().putInt("icon", value).commit())
            icon = value
        } catch (error: Exception) {
            runCatching { pm.setComponentEnabledSetting(component(previous), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP) }
            throw error
        }
    }

}
