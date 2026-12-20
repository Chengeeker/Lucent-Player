package com.lucent.player

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver

internal enum class MusicDestination(val section: MusicSection? = null) {
    HOME, LIBRARY(MusicSection.SONGS),
    ARTISTS(MusicSection.ARTISTS), ALBUMS(MusicSection.ALBUMS), FOLDERS(MusicSection.FOLDERS),
    FAVORITES(MusicSection.FAVORITES), RECENT(MusicSection.RECENT), GENRES(MusicSection.GENRES),
    YEARS(MusicSection.YEARS);

    val label get() = when (this) {
        HOME -> "首页"
        LIBRARY -> "曲库"
        else -> requireNotNull(section).label
    }

    val barLabel get() = if (this == RECENT) "最近" else label

    companion object {
        // Older builds saved the role of the tab, not the collection it opened.
        fun from(name: String?, legacy: MusicDestination) = when (name) {
            "SEARCH" -> LIBRARY
            "SHORTCUT" -> legacy
            else -> entries.find { it.name == name } ?: HOME
        }
    }
}

internal const val maxMusicShortcuts = 3
internal val fixedMusicTabs = listOf(MusicDestination.HOME, MusicDestination.LIBRARY)
internal val musicShortcutOptions = MusicDestination.entries - fixedMusicTabs

internal fun List<MusicDestination>.musicShortcutsOnly() =
    filter { it in musicShortcutOptions }.distinct().take(maxMusicShortcuts)

// An explicitly empty list means two tabs. Missing data retains the previous single shortcut.
internal fun musicShortcutsFrom(value: String?, legacy: String? = null): List<MusicDestination> {
    if (value == "") return emptyList()
    val selected = value?.split(',')?.mapNotNull { key -> musicShortcutOptions.find { it.name == key } }
        .orEmpty().musicShortcutsOnly()
    return selected.ifEmpty { listOf(musicShortcutOptions.find { it.name == legacy } ?: MusicDestination.ARTISTS) }
}

internal fun List<MusicDestination>.encodeMusicShortcuts() = musicShortcutsOnly().joinToString(",") { it.name }

/** A pending search or refresh has no actionable list. Keep the checks while loading,
 * then discard selections that vanished from this particular collection. */
internal class MusicSelectionScope {
    private var visible: Set<String>? = null

    fun bind(urls: Set<String>?, selected: MutableList<String>) {
        if (visible === urls) return
        visible = urls
        if (urls != null) selected.retainAll(urls)
    }

    fun accepts(selected: Set<String>) = selected.isNotEmpty() && visible?.containsAll(selected) == true
}

@Stable
internal class MusicNavigation(
    start: MusicDestination, shortcuts: List<MusicDestination> = listOf(MusicDestination.ARTISTS),
) {
    var destinations by mutableStateOf(fixedMusicTabs + shortcuts.musicShortcutsOnly())
        private set
    var destination by mutableStateOf(start.takeIf { it in destinations } ?: MusicDestination.LIBRARY)
        private set
    private var homeSection by mutableStateOf<MusicSection?>(null)
    val section get() = destination.section ?: homeSection
    var detail by mutableStateOf<String?>(null)
    var searching by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
    var topRequest by mutableIntStateOf(0)
        private set

    fun updateShortcuts(next: List<MusicDestination>) {
        val tabs = fixedMusicTabs + next.musicShortcutsOnly()
        if (destinations == tabs) return
        destinations = tabs
        if (destination !in tabs) {
            select(MusicDestination.LIBRARY)
        } else if (homeSection != null) {
            tabs.firstOrNull { it.section == homeSection }?.let {
                homeSection = null
                destination = it
            }
        }
    }

    // Keep the query across recreation, but never replay a keyboard request on restore or
    // when dismissing a sheet, the player, the lock screen or the selection toolbar.
    var searchFocusRequested by mutableStateOf(false)
        private set
    fun startSearch() {
        searching = true
        searchFocusRequested = true
    }
    fun consumeSearchFocus() { searchFocusRequested = false }
    fun closeSearch() {
        consumeSearchFocus()
        searching = false
        query = ""
    }

    fun select(next: MusicDestination) {
        if (next !in destinations) return
        if (destination == next && detail == null && homeSection == null && !searching) topRequest++
        closeSearch()
        detail = null
        homeSection = null
        destination = next
    }

    // A home shortcut opens its existing tab when possible. Other collections
    // are children of Home, so Back goes straight to the shelf the listener used.
    fun library(next: MusicSection) {
        destinations.firstOrNull { it.section == next }?.let { return select(it) }
        if (next == section && detail == null && !searching) topRequest++
        closeSearch()
        detail = null
        homeSection = next
        destination = MusicDestination.HOME
    }

    fun back() {
        when {
            searching -> closeSearch()
            detail != null -> detail = null
            homeSection != null -> homeSection = null
            else -> select(MusicDestination.HOME)
        }
    }

    companion object {
        val Saver = listSaver<MusicNavigation, String>(
            save = { listOf(it.destination.name, it.section?.name.orEmpty(), it.detail.orEmpty(), it.query,
                it.destinations.encodeMusicShortcuts(), it.homeSection?.name.orEmpty(), it.searching.toString()) },
            restore = { data ->
                val pins = musicShortcutsFrom(data.getOrNull(4))
                val start = MusicDestination.from(data.getOrNull(0), pins.firstOrNull() ?: MusicDestination.LIBRARY)
                MusicNavigation(start, pins).apply {
                    if (destination == MusicDestination.HOME) {
                        homeSection = MusicSection.entries.find { it.name == data.getOrNull(5) }
                    } else if (destination == MusicDestination.LIBRARY && start == destination) {
                        // Restore a pre-upgrade filter as a collection, never as a hidden filter over Songs.
                        MusicSection.entries.find { it.name == data.getOrNull(1) && it != MusicSection.SONGS }
                            ?.let { library(it) }
                    }
                    detail = data.getOrNull(2)?.ifEmpty { null }?.takeIf { start in destinations }
                    searching = data.getOrNull(6) == "true" && detail == null
                    if (searching) query = data.getOrNull(3).orEmpty().take(200)
                }
            },
        )
    }
}
