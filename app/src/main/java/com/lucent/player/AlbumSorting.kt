package com.lucent.player

import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class AlbumSort(val key: String, val label: String) {
    CAPTURE("capture", "拍摄时间"),
    MODIFIED("modified", "修改时间"),
    NAME("name", "名称");

    companion object {
        fun from(key: String?): AlbumSort = entries.firstOrNull { it.key == key } ?: MODIFIED
    }
}

internal data class LibrarySort(val mode: AlbumSort = AlbumSort.MODIFIED, val descending: Boolean = true) {
    fun change(next: AlbumSort): LibrarySort = LibrarySort(next, if (mode == next) !descending else true)
}

internal fun orderedAlbums(albums: List<MediaAlbum>, sort: LibrarySort): List<MediaAlbum> {
    val nameOrder = compareBy<MediaAlbum> { it.name.lowercase(Locale.ROOT) }.thenBy { it.folder }
    if (sort.mode == AlbumSort.NAME) return albums.sortedWith(if (sort.descending) nameOrder.reversed() else nameOrder)
    return albums.sortedWith { a, b ->
        val aTime = if (sort.mode == AlbumSort.CAPTURE) a.newestCapture else a.newestModified
        val bTime = if (sort.mode == AlbumSort.CAPTURE) b.newestCapture else b.newestModified
        compareMediaDates(aTime, bTime, sort.descending).takeUnless { it == 0 } ?: nameOrder.compare(a, b)
    }
}

private fun compareMediaDates(a: Long?, b: Long?, descending: Boolean): Int = when {
    a == null && b == null -> 0
    a == null -> 1
    b == null -> -1
    descending -> b.compareTo(a)
    else -> a.compareTo(b)
}

internal fun modifiedTimestamp(item: LocalMedia): Long? {
    val raw = item.version.split('|').getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
    return raw.toLongOrNull() ?: runCatching { ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }
        .recoverCatching { Instant.parse(raw).toEpochMilli() }
        .getOrNull()
}

/**
 * Missing capture metadata falls back to the file modified date. Missing all date
 * metadata sorts last in either direction. Ties use the name and URL for stable order.
 */
internal fun orderedMedia(
    media: List<LocalMedia>,
    mode: AlbumSort,
    descending: Boolean,
    captureTimes: Map<String, Long> = emptyMap(),
    nameOf: (LocalMedia) -> String = LocalMedia::name,
): List<LocalMedia> {
    val nameOrder = compareBy<LocalMedia> { nameOf(it).lowercase(Locale.ROOT) }.thenBy { it.url }
    if (mode == AlbumSort.NAME) return media.sortedWith(if (descending) nameOrder.reversed() else nameOrder)
    val dates = media.associate { item ->
        item.url to if (mode == AlbumSort.CAPTURE) captureTimes[item.url] ?: item.takenAt ?: modifiedTimestamp(item) else modifiedTimestamp(item)
    }
    return media.sortedWith { a, b ->
        compareMediaDates(dates[a.url], dates[b.url], descending).takeUnless { it == 0 } ?: nameOrder.compare(a, b)
    }
}

/** Every drag update is a snapshot, so reversing the gesture removes exited cells. */
internal fun rangeSelection(baseline: Set<String>, media: List<LocalMedia>, start: Int, end: Int): Set<String> {
    if (start !in media.indices || end !in media.indices) return baseline
    return baseline + (minOf(start, end)..maxOf(start, end)).map { media[it].url }
}
