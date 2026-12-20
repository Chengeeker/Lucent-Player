package com.lucent.player

import org.junit.Assert.*
import org.junit.Test

class MusicRecentlyAddedTest {
    private fun song(
        id: Int, added: Long?, modified: Long = id.toLong(), volume: String = "external_primary",
        folder: String = "Music/",
    ) = IndexedMedia(
        LocalMedia("content://media/$volume/audio/media/$id", "$id.mp3", false, "1|$modified|15",
            "audio/mpeg", musicTitle = "Song $id", musicAlbum = "Album"),
        "$volume:$folder", trackNumber = id, addedAtSeconds = added,
    )

    @Test fun newestFirstIgnoresFileChangesAndLibrarySortWithoutChangingAlbumOrder() {
        val rows = listOf(song(3, 100, 700), song(2, null, 900), song(1, 100, 800),
            song(4, 200, 500), song(5, 3_000_000_000L, 1))
        val media = rows.map { it.item }
        for (mode in AlbumSort.entries) for (descending in listOf(true, false)) {
            val library = MusicCatalog(media, rows, LibrarySort(mode, descending))
            assertEquals(listOf("5.mp3", "4.mp3", "1.mp3", "3.mp3", "2.mp3"),
                library.recentlyAdded.map { it.filename })
            assertEquals(folderAudioQueue(media, mode, descending), library.tracks)
            assertEquals(listOf("1.mp3", "2.mp3", "3.mp3", "4.mp3", "5.mp3"),
                library.albums.single().tracks.map { it.filename })
        }
    }

    @Test fun onlyVisibleAudioIsIncludedWithItsOriginalVolumeAndLyricCandidates() {
        val primary = song(8, 100)
        val card = song(8, 200, volume = "card")
        val blocked = song(10, 400, folder = "Music/Private/")
        val lyric = IndexedMedia(LocalMedia("content://media/card/file/88", "8.lrc", false, "1", "text/plain"),
            card.folder)
        val rows = listOf(primary, card, blocked, lyric)
        val rules = MediaFolderRules(blacklist = setOf("external_primary:Music/Private/"))
        val visible = buildMediaLibrary(rows, mapOf(MediaKind.AUDIO to rules), LibraryTab.MUSIC.kinds)
        val library = MusicCatalog(visible.pages.getValue("music"), rows, LibrarySort())
        assertEquals(listOf(card.item.url, primary.item.url), library.recentlyAdded.map { it.url })
        assertEquals(lyric.item.url, library.recentlyAdded.first().lyricsUrl)
        assertNull(library.recentlyAdded.last().lyricsUrl)
        assertTrue(MusicCatalog(emptyList(), rows, LibrarySort()).recentlyAdded.isEmpty())
        assertEquals(listOf(primary.item.url),
            MusicCatalog(listOf(primary.item), rows, LibrarySort()).recentlyAdded.map { it.url })
    }

    @Test fun missingRowsSortLastAndTheCatalogDoesNotTruncateTheList() {
        val rows = (1..55).map { song(it, it.toLong()) }
        val media = rows.map { it.item } + song(56, null, modified = Long.MAX_VALUE).item
        val library = MusicCatalog(media, rows, LibrarySort())
        assertEquals(56, library.recentlyAdded.size)
        assertEquals("55.mp3", library.recentlyAdded.first().filename)
        assertEquals("56.mp3", library.recentlyAdded.last().filename)
        assertEquals("56.mp3", library.tracks.first().filename)
    }
}
