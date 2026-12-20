package com.lucent.player

import java.time.LocalDate
import java.util.Locale
import kotlin.random.Random

internal enum class MusicSection(val label: String) {
    SONGS("歌曲"), ALBUMS("专辑"), ARTISTS("歌手"), FAVORITES("收藏"), RECENT("最近播放"), FOLDERS("文件夹"),
    GENRES("流派"), YEARS("年份"),
}

internal class MusicGroup(
    val key: String,
    val title: String,
    val subtitle: String,
    val tracks: List<MusicTrack>,
)

// Keep AC/DC, R&B and Simon & Garfunkel intact. Only a spaced & between Han names is a separator.
private val artistToken = Regex(
    """(?i)[\u0000;；、,，"“”()（）\[\]【】]|\s(?:/|／|feat\.?|ft\.?|featuring)\s|(?<=[\u3400-\u9fff])\s+[&＆]\s+(?=[\u3400-\u9fff])"""
)
private val nameSuffix = Regex("""(?i)\s*(?:jr\.?|sr\.?|ii|iii|iv)\s*(?=$|[\u0000;；、,，])""")
private val genreSeparator = Regex("""[\u0000;；、]|\s[/／]\s""")
private val searchSeparator = Regex("""[\s,，、;；]+""")
private fun String.tagText() = trim().replace("\u200B", "").replace("\uFEFF", "").replace("\u2060", "").trim()
private fun String.groupName() = tagText().lowercase(Locale.ROOT)

// Index individual performers without changing the song's display credit or duplicating the song.
private fun String.artistNames(): List<String> {
    val credit = tagText()
    val names = mutableListOf<String>()
    var start = 0
    var depth = 0
    var quoted = false
    fun addName(end: Int) {
        val name = credit.substring(start, end).trim().removeSurrounding("\"").removeSurrounding("“", "”").trim()
        if (name.isNotEmpty()) names.add(name)
    }
    for (token in artistToken.findAll(credit)) {
        val next = token.range.last + 1
        when (token.value) {
            "\u0000" -> { depth = 0; quoted = false } // Explicit tag boundary.
            "\"" -> { quoted = !quoted; continue }
            "(", "（", "[", "【", "“" -> { depth++; continue }
            ")", "）", "]", "】", "”" -> { depth = (depth - 1).coerceAtLeast(0); continue }
            ",", "，" -> if (nameSuffix.matchesAt(credit, next)) continue
        }
        if (quoted || depth > 0) continue
        addName(token.range.first)
        if (names.size == 64) return names
        start = next
    }
    addName(credit.length)
    return names.ifEmpty { listOf("") }
}

// With no MediaStore album ID, punctuation, duplicate credits and billing order are not album identities.
private fun String.artistKey(): String {
    val names = artistNames()
    if (names.size == 1) return names.first().lowercase(Locale.ROOT)
    return names.map { it.lowercase(Locale.ROOT) }.toSortedSet().joinToString("\u0001")
}

private fun MusicTrack.albumKey(albumArtist: String = ""): String {
    val name = album.groupName()
    if (name.isEmpty()) return "unknown"
    return albumArtUri ?: "${albumArtist.tagText().ifBlank { artist }.artistKey()}\u0000$name"
}

// The title already names the leaf. Keep the storage and its parent path visible
// so same-named folders remain distinguishable without changing the actual key.
internal fun musicFolderLocation(folder: String): String {
    val parent = folder.substringAfter(':').trimEnd('/').substringBeforeLast('/', "")
    if (folder.startsWith("external:storage/")) return "/$parent"
    val storage = mediaStorageTitle(folder)
    return if (parent.isEmpty()) storage else "$storage / $parent"
}

/** Only the already authorized, folder-filtered music page may contribute tracks.
 * The index supplies metadata only, never additional playable items. */
internal class MusicCatalog(
    media: List<LocalMedia>,
    index: List<IndexedMedia>,
    sort: LibrarySort,
) {
    val tracks = folderAudioQueue(media, sort.mode, sort.descending)
    private val byUrl = tracks.associateBy { it.url }

    val recentlyAdded: List<MusicTrack>
    val albums: List<MusicGroup>
    val artists: List<MusicGroup>
    val folders: List<MusicGroup>
    val genres: List<MusicGroup>
    val years: List<MusicGroup>

    init {
        val metadata = index.asSequence().filter { it.item.url in byUrl }.associateBy { it.item.url }
        // Keep ties and unknown dates stable across library sorts, including equal IDs on other volumes.
        recentlyAdded = tracks.sortedWith(compareByDescending<MusicTrack> { metadata[it.url]?.addedAtSeconds }
            .thenBy { it.url })
        fun List<MusicGroup>.ordered(): List<MusicGroup> {
            if (sort.mode != AlbumSort.NAME) return this
            val byTitle = compareBy<MusicGroup> { it.title.groupName() }.thenBy { it.key }
            return sortedWith(if (sort.descending) byTitle.reversed() else byTitle)
        }
        fun tagGroups(
            prefix: String, unknown: String, names: (MusicTrack) -> List<String>,
        ): List<MusicGroup> {
            val titles = mutableMapOf<String, String>()
            val buckets = linkedMapOf<String, MutableList<MusicTrack>>()
            for (song in tracks) {
                for (title in names(song)) {
                    val key = title.lowercase(Locale.ROOT)
                    val songs = buckets.getOrPut(key) {
                        titles[key] = title.ifBlank { unknown }
                        mutableListOf()
                    }
                    if (songs.lastOrNull() !== song) songs.add(song)
                }
            }
            fun group(id: String, songs: List<MusicTrack>) =
                MusicGroup("$prefix:$id", titles.getValue(id), "${songs.size} 首", songs)
            val untagged = buckets.remove("")
            val result = buckets.map { (id, songs) -> group(id, songs) }.ordered()
            return if (untagged == null) result else result + group("", untagged)
        }
        albums = tracks.groupBy { it.albumKey(metadata[it.url]?.albumArtist.orEmpty()) }.map { (id, songs) ->
            val first = songs.first()
            val albumArtist = songs.firstNotNullOfOrNull { metadata[it.url]?.albumArtist?.tagText()?.ifBlank { null } }
            val artist = albumArtist ?: first.artist.tagText().let { credit ->
                val identity = credit.artistKey()
                if (songs.all { it === first || it.artist.artistKey() == identity }) credit else "多位歌手"
            }
            // MediaStore encodes disc and track together. Keep the library order for untagged songs.
            val ordered = if (first.album.isBlank()) songs
                else songs.sortedBy { metadata[it.url]?.trackNumber ?: Int.MAX_VALUE }
            MusicGroup("album:$id", first.album.tagText().ifBlank { "未知专辑" }, artist, ordered)
        }.ordered()
        artists = tagGroups("artist", "未知歌手") { it.artist.artistNames() }
        genres = tagGroups("genre", "未知流派") {
            genreSeparator.split(metadata[it.url]?.genre.orEmpty().tagText(), limit = 32)
                .map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf("") }
        }
        years = tagGroups("year", "未知年份") { listOf(metadata[it.url]?.year?.toString().orEmpty()) }
        folders = tracks.filter { it.url in metadata }.groupBy { metadata.getValue(it.url).folder }.map { (folder, songs) ->
            MusicGroup("folder:$folder", mediaFolderTitle(folder), musicFolderLocation(folder), songs)
        }.ordered()
    }

    fun resolve(urls: Iterable<String>) = urls.mapNotNull(byUrl::get)

    fun group(key: String): MusicGroup? = when {
        key.startsWith("artist:") -> artists
        key.startsWith("folder:") -> folders
        key.startsWith("genre:") -> genres
        key.startsWith("year:") -> years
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
        if (artists.add(song.artist.artistKey())) picks.add(song)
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

/** A small, stable window of recent additions. Refresh advances the window without rescanning. */
internal fun songSuggestions(newest: List<MusicTrack>, day: LocalDate, round: Int): List<MusicTrack> {
    val pool = newest.take(40).distinctBy { it.url }
    if (pool.size < 2) return pool
    val seed = Math.floorMod(day.toEpochDay(), pool.size.toLong()).toInt()
    val albums = (pool.drop(seed) + pool.take(seed))
        .groupBy { if (it.album.isBlank()) it.url else it.albumKey() }.values
    // Interleave albums once, then page through tracks. Picking distinct albums
    // independently on every refresh could immediately bring back the same songs.
    val ordered = buildList<MusicTrack> {
        var depth = 0
        while (size < pool.size) {
            for (album in albums) album.getOrNull(depth)?.let { add(it) }
            depth++
        }
    }
    val count = minOf(8, ordered.size)
    val start = Math.floorMod(round.toLong() * count, ordered.size.toLong()).toInt()
    // Rotate full batches so albums do not get stuck in the same visual slot.
    val overlaps = ordered.size > count && ordered.size < count * 2
    val turn = if (overlaps) 0 else Math.floorMod(round, count)
    return List(count) { ordered[(start + (it + turn) % count) % ordered.size] }
}

internal fun searchMusic(tracks: List<MusicTrack>, query: String): List<MusicTrack> {
    val words = query.tagText().split(searchSeparator).filter(String::isNotEmpty)
    if (words.isEmpty()) return emptyList()
    return tracks.filter { song ->
        val artist = song.artist.tagText()
        words.all { term ->
            song.title.contains(term, true) || artist.contains(term, true) ||
                song.album.contains(term, true) || song.filename.contains(term, true)
        }
    }
}
