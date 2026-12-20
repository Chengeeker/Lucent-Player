package com.lucent.player

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver

internal enum class MusicDestination {
    HOME, LIBRARY, SHORTCUT;

    fun label(shortcut: MusicSection) = when (this) {
        HOME -> "首页"
        LIBRARY -> "曲库"
        SHORTCUT -> shortcut.label
    }

    fun barLabel(shortcut: MusicSection) =
        if (this == SHORTCUT && shortcut == MusicSection.RECENT) "最近" else label(shortcut)

    companion object {
        // Search used to have its own tab. Do not open the keyboard on an old startup preference.
        fun from(name: String?) = if (name == "SEARCH") LIBRARY else entries.find { it.name == name } ?: HOME
    }
}

internal val musicShortcutOptions = listOf(
    MusicSection.ARTISTS, MusicSection.ALBUMS, MusicSection.FOLDERS, MusicSection.FAVORITES,
    MusicSection.RECENT, MusicSection.GENRES, MusicSection.YEARS,
)

internal fun musicShortcutFrom(name: String?) =
    musicShortcutOptions.find { it.name == name } ?: MusicSection.ARTISTS

internal fun librarySections(shortcut: MusicSection) =
    listOf(MusicSection.SONGS, MusicSection.ALBUMS, MusicSection.ARTISTS, MusicSection.FOLDERS) - shortcut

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
internal class MusicNavigation(start: MusicDestination, shortcut: MusicSection = MusicSection.ARTISTS) {
    var destination by mutableStateOf(start)
        private set
    var shortcut by mutableStateOf(shortcut)
        private set
    private var librarySection by mutableStateOf(MusicSection.SONGS)
    private var homeSection by mutableStateOf<MusicSection?>(null)
    val section get() = when (destination) {
        MusicDestination.HOME -> homeSection
        MusicDestination.LIBRARY -> librarySection
        MusicDestination.SHORTCUT -> shortcut
    }
    var detail by mutableStateOf<String?>(null)
    var searching by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
    var topRequest by mutableIntStateOf(0)
        private set

    fun pin(next: MusicSection) {
        if (shortcut == next || next !in musicShortcutOptions) return
        shortcut = next
        if (destination == MusicDestination.SHORTCUT) detail = null
        if (librarySection == next) {
            librarySection = MusicSection.SONGS
            if (destination == MusicDestination.LIBRARY) destination = MusicDestination.SHORTCUT
        }
        if (homeSection == next) {
            homeSection = null
            destination = MusicDestination.SHORTCUT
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
        if (destination == next && detail == null && homeSection == null && !searching) topRequest++
        closeSearch()
        detail = null
        homeSection = null
        destination = next
    }

    // A home shortcut opens its existing tab when possible. Other collections
    // are children of Home, so Back goes straight to the shelf the listener used.
    fun library(next: MusicSection) {
        if (next == shortcut) return select(MusicDestination.SHORTCUT)
        if (next == section && detail == null && !searching) topRequest++
        closeSearch()
        detail = null
        if (next in librarySections(shortcut)) {
            homeSection = null
            librarySection = next
            destination = MusicDestination.LIBRARY
        } else {
            homeSection = next
            destination = MusicDestination.HOME
        }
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
            save = { listOf(it.destination.name, it.librarySection.name, it.detail.orEmpty(), it.query,
                it.shortcut.name, it.homeSection?.name.orEmpty(), it.searching.toString()) },
            restore = { data ->
                val pin = musicShortcutFrom(data.getOrNull(4))
                MusicNavigation(MusicDestination.from(data.getOrNull(0)), pin).apply {
                    val previous = MusicSection.entries.find { it.name == data.getOrNull(1) }
                    if (previous != null && previous in librarySections(pin)) librarySection = previous
                    if (destination == MusicDestination.HOME) {
                        homeSection = MusicSection.entries.find { it.name == data.getOrNull(5) }
                    }
                    detail = data.getOrNull(2)?.ifEmpty { null }
                    searching = data.getOrNull(6) == "true" && detail == null
                    if (searching) query = data.getOrNull(3).orEmpty().take(200)
                }
            },
        )
    }
}
