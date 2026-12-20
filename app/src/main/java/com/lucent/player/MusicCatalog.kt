package com.lucent.player

import java.time.LocalDate
import java.util.Locale
import kotlin.random.Random

internal enum class MusicDestination(val label: String) {
    HOME("首页"), SEARCH("搜索"), LIBRARY("曲库"),
}

internal enum class MusicSection(val label: String) {
    SONGS("歌曲"), ALBUMS("专辑"), ARTISTS("歌手"), FAVORITES("收藏"), RECENT("最近播放"), FOLDERS("文件夹"),
}

internal class MusicGroup(
    val key: String,
    val title: String,
    val subtitle: String,
    val tracks: List<MusicTrack>,
)

private fun String.groupName() = trim().lowercase(Locale.ROOT)

private fun MusicTrack.albumKey(): String {
    val name = album.groupName()
    if (name.isEmpty()) return "unknown"
    return albumArtUri ?: "${artist.groupName()}\u0000$name"
}

/** Only the already authorized, folder-filtered music page may contribute tracks.
 * The index supplies folder labels and album positions, never additional playable items. */
internal class MusicCatalog(
    media: List<LocalMedia>,
    index: List<IndexedMedia>,
    sort: LibrarySort,
) {
    val tracks = folderAudioQueue(media, sort.mode, sort.descending)
    private val byUrl = tracks.associateBy { it.url }

    val albums: List<MusicGroup>
    val artists: List<MusicGroup>
    val folders: List<MusicGroup>

    init {
        val metadata = index.asSequence().filter { it.item.url in byUrl }.associateBy { it.item.url }
        fun List<MusicGroup>.ordered(): List<MusicGroup> {
            if (sort.mode != AlbumSort.NAME) return this
            val byTitle = compareBy<MusicGroup> { it.title.groupName() }.thenBy { it.key }
            return sortedWith(if (sort.descending) byTitle.reversed() else byTitle)
        }
        albums = tracks.groupBy { it.albumKey() }.map { (id, songs) ->
            val first = songs.first()
            val artist = if (songs.all { it.artist.equals(first.artist, ignoreCase = true) }) first.artist else "多位歌手"
            // MediaStore encodes disc and track together. Keep the library order for untagged songs.
            val ordered = if (first.album.isBlank()) songs
                else songs.sortedBy { metadata[it.url]?.trackNumber ?: Int.MAX_VALUE }
            MusicGroup("album:$id", first.album.ifBlank { "未知专辑" }, artist, ordered)
        }.ordered()
        artists = tracks.groupBy { it.artist.groupName() }.map { (id, songs) ->
            MusicGroup("artist:$id", songs.first().artist, "${songs.size} 首", songs)
        }.ordered()
        folders = tracks.filter { it.url in metadata }.groupBy { metadata.getValue(it.url).folder }.map { (folder, songs) ->
            MusicGroup("folder:$folder", mediaFolderTitle(folder), folder.trimEnd('/'), songs)
        }.ordered()
    }

    fun resolve(urls: Iterable<String>) = urls.mapNotNull(byUrl::get)

    fun group(key: String): MusicGroup? = when {
        key.startsWith("artist:") -> artists
        key.startsWith("folder:") -> folders
        else -> albums
    }.firstOrNull { it.key == key }
}

// Use a stable input order so changing the user's list sort never reshuffles today's picks.
// Give different artists a turn before filling the remaining places from the same shuffled pool.
internal fun dailyMix(tracks: List<MusicTrack>, day: LocalDate): List<MusicTrack> {
    if (tracks.size < 2) return tracks
    val pool = tracks.sortedBy { it.url }.shuffled(Random(day.toEpochDay()))
    val artists = hashSetOf<String>()
    val picks = linkedSetOf<MusicTrack>()
    for (song in pool) {
        if (artists.add(song.artist.groupName())) picks.add(song)
        if (picks.size == 30) break
    }
    for (song in pool) {
        if (picks.size == 30) break
        picks.add(song)
    }
    return picks.toList()
}

internal fun mixCoverSongs(mix: List<MusicTrack>): List<MusicTrack> =
    mix.distinctBy { if (it.album.isBlank()) it.url else it.albumKey() }.take(5)

internal fun searchMusic(tracks: List<MusicTrack>, query: String): List<MusicTrack> {
    val words = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
    if (words.isEmpty()) return emptyList()
    return tracks.filter { song ->
        words.all { term ->
            song.title.contains(term, true) || song.artist.contains(term, true) ||
                song.album.contains(term, true) || song.filename.contains(term, true)
        }
    }
}
