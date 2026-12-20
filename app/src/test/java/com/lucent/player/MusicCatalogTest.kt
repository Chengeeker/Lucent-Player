package com.lucent.player

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class MusicCatalogTest {
    private val day = LocalDate.of(2026, 12, 20)
    private fun entry(
        id: Int, title: String = "歌$id", artist: String = "海岸", album: String = "晨光",
        folder: String = "external_primary:Music/Live/", albumId: Long? = null,
    ) = IndexedMedia(
        LocalMedia("content://media/external_primary/audio/media/$id", "Local-$id.mp3", false,
            "1|$id|321", "audio/mpeg", musicTitle = title, musicArtist = artist, musicAlbum = album,
            musicAlbumArtUri = albumId?.let { mediaStoreAlbumArtworkUri("external_primary", it) }),
        folder,
    )
    private fun catalog(items: List<IndexedMedia>, rules: MediaFolderRules = MediaFolderRules()): MusicCatalog {
        val visible = buildMediaLibrary(items, mapOf(MediaKind.AUDIO to rules), LibraryTab.MUSIC.kinds)
        return MusicCatalog(visible.pages.getValue("music"), items, LibrarySort(AlbumSort.NAME, false))
    }

    @Test fun artistArtworkSearchHasADistinctAndBoundedSetOfReleases() {
        val songs = (1..24).map { MusicTrack("$it", "v1", "$it.mp3", album = "专辑${it / 3}") }
        assertEquals(listOf("1", "3", "6"), artistArtworkCandidates(songs).map { it.url })
        assertEquals(1, artistArtworkCandidates(songs.map { it.copy(albumArtUri = "album:one") }).size)
        assertEquals(3, artistArtworkCandidates(songs.map { it.copy(album = "") }).size)
        assertTrue(artistArtworkCandidates(emptyList()).isEmpty())
    }

    @Test fun mixIsStableAcrossResortsHasDistinctArtistsFirstAndRotatesOnTheLocalDay() {
        val tracks = catalog((1..90).map { entry(it, artist = "歌手${it % 8}") }).tracks
        val today = dailyMix(tracks, day)
        assertEquals(30, today.size)
        assertEquals(30, today.map { it.url }.distinct().size)
        assertEquals(8, today.take(8).map { it.artist }.distinct().size)
        assertEquals(today, dailyMix(tracks.reversed(), day))
        assertNotEquals(today, dailyMix(tracks, day.plusDays(1)))
    }

    @Test fun oneSongSmallLibraryAndMissingAlbumNeverInventArtworkOrDuplicateTracks() {
        val songs = catalog(listOf(entry(1), entry(2), entry(3, album = ""), entry(4, album = ""))).tracks
        assertTrue(dailyMix(emptyList(), day).isEmpty())
        assertEquals(songs.take(1), dailyMix(songs.take(1), day))
        assertEquals(songs.toSet(), dailyMix(songs, day).toSet())
        assertEquals(3, mixCoverSongs(songs).size)
        assertEquals(5, mixCoverSongs((1..10).map { MusicTrack("$it", "a", "$it.mp3") }).size)
    }

    @Test fun queryCanCombineChineseAndLatinMetadataAndTheOriginalFilename() {
        val songs = catalog(listOf(entry(1, "起风", "Slow Lines", "上海"), entry(2, "春风", "北山", "深圳"))).tracks
        assertEquals("起风", searchMusic(songs, "  上 海   风  sLOW ").single().title)
        assertEquals("春风", searchMusic(songs, "LOCAL-2.mp3").single().title)
        assertEquals(2, searchMusic(songs, "风").size)
        assertTrue(searchMusic(songs, "北山 上海").isEmpty())
        assertTrue(searchMusic(songs, "   ").isEmpty())
    }

    @Test fun distinctAlbumIdsStaySeparateButCompilationArtistsShareTheirAlbum() {
        val library = catalog(listOf(entry(1, artist = "A", albumId = 17), entry(2, artist = "B", albumId = 17),
            entry(3, artist = "A", albumId = 18), entry(4, artist = "A"), entry(5, artist = "B")))
        assertEquals(4, library.albums.size)
        val compilation = library.albums.single { it.tracks.size == 2 }
        assertEquals("多位歌手", compilation.subtitle)
        assertSame(compilation, library.group(compilation.key))
        assertEquals(2, library.artists.size)
        assertNull(library.group("album:missing"))
    }

    @Test fun albumPlayOrderUsesDiscAndTrackWithoutChangingTheSongListOrUntaggedTies() {
        val rows = listOf(
            entry(1, "Encore").copy(trackNumber = 2001),
            entry(2, "Prelude").copy(trackNumber = 1001),
            entry(3, "Interlude").copy(trackNumber = 1002),
            entry(4, "Demo B"), entry(5, "Demo A"),
        )
        val library = catalog(rows)
        assertEquals(listOf("Demo A", "Demo B", "Encore", "Interlude", "Prelude"), library.tracks.map { it.title })
        assertEquals(listOf("Prelude", "Interlude", "Encore", "Demo A", "Demo B"),
            library.albums.single().tracks.map { it.title })
        assertEquals(library.tracks, library.artists.single().tracks)
        assertEquals(library.tracks, library.folders.single().tracks)
    }

    @Test fun nameSortUsesTheVisibleGroupNameInBothDirections() {
        val rows = listOf(entry(1, "A", "Y", "Z", "disk:B/"), entry(2, "B", "X", "W", "disk:A/"))
        for (descending in listOf(true, false)) {
            val library = MusicCatalog(rows.map { it.item }, rows, LibrarySort(AlbumSort.NAME, descending))
            assertEquals(if (descending) "Z" else "W", library.albums.first().title)
            assertEquals(if (descending) "Y" else "X", library.artists.first().title)
            assertEquals(if (descending) "B" else "A", library.folders.first().title)
        }
    }

    @Test fun musicFolderSubtitlesIdentifyParentsWithoutExposingInternalKeys() {
        assertEquals("内部共享存储", musicFolderLocation("external_primary:"))
        assertEquals("内部共享存储", musicFolderLocation("external_primary:Music/"))
        assertEquals("内部共享存储 / Music/100% Live", musicFolderLocation("external_primary:Music/100% Live/Concerts/"))
        assertEquals("存储卷 05AF-003C / Music", musicFolderLocation("05AF-003C:Music/Concerts/"))
        assertEquals("/storage/ABCD/Music", musicFolderLocation("external:storage/ABCD/Music/Concerts/"))
    }

    @Test fun onlyAllowedMusicCanPopulateGroupsMixHistorySearchAndQueue() {
        val public = entry(1)
        val hidden = entry(2, "隐藏", "另一位", "隐藏专辑", "external_primary:Music/Private/Child/")
        val otherVolume = entry(3, folder = "disk:Music/Live/")
        val current = catalog(listOf(public, hidden, otherVolume),
            MediaFolderRules(blacklist = setOf("external_primary:Music/Private/")))
        assertEquals(2, current.folders.size)
        assertEquals(setOf("Live"), current.folders.map { it.title }.toSet())
        assertEquals(setOf("内部共享存储 / Music", "存储卷 disk / Music"), current.folders.map { it.subtitle }.toSet())
        assertEquals(setOf("folder:external_primary:Music/Live/", "folder:disk:Music/Live/"),
            current.folders.map { it.key }.toSet())
        assertEquals(1, current.artists.size)
        assertEquals(1, current.albums.size)
        assertTrue(searchMusic(current.tracks, "隐藏").isEmpty())
        assertTrue(dailyMix(current.tracks, day).none { it.url == hidden.item.url })
        val recent = current.resolve(listOf(hidden.item.url, otherVolume.item.url, "deleted", public.item.url))
        assertEquals(listOf(otherVolume.item.url, public.item.url), recent.map { it.url })
        assertEquals(1, current.group(current.folders.first().key)!!.tracks.size)
    }

    @Test fun blankTagsUseFilenameLabelsAndQueueRetainsSidecar() {
        val music = entry(8, "", "", "").let { it.copy(item = it.item.copy(name = "潮汐 - 月光.mp3")) }
        val lyric = IndexedMedia(LocalMedia("content://media/external_primary/file/99", "潮汐 - 月光.lrc",
            false, "1|1|1", "text/plain"), music.folder)
        val library = catalog(listOf(music, lyric))
        assertEquals("潮汐", library.artists.single().title)
        assertEquals("未知专辑", library.albums.single().title)
        assertEquals(lyric.item.url, searchMusic(library.tracks, "月光").single().lyricsUrl)
        assertEquals(library.tracks, library.folders.single().tracks)
    }

    @Test fun backClosesDetailsBeforeLeavingTheCurrentDestination() {
        val navigation = MusicNavigation(MusicDestination.HOME, listOf(MusicDestination.ALBUMS))
        navigation.library(MusicSection.ALBUMS)
        navigation.detail = "album:27"
        navigation.back()
        assertNull(navigation.detail)
        assertEquals(MusicDestination.ALBUMS, navigation.destination)
        assertEquals(MusicSection.ALBUMS, navigation.section)
        navigation.library(MusicSection.ALBUMS)
        assertEquals(1, navigation.topRequest)
        navigation.startSearch()
        navigation.query = "海岸"
        navigation.back()
        assertEquals("", navigation.query)
        assertFalse(navigation.searching)
        assertEquals(MusicDestination.ALBUMS, navigation.destination)
        assertEquals(MusicSection.ALBUMS, navigation.section)
        navigation.back()
        assertEquals(MusicDestination.HOME, navigation.destination)
        navigation.select(MusicDestination.HOME)
        assertEquals(2, navigation.topRequest)
    }
}
