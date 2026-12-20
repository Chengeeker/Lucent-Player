package com.lucent.player

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class MusicMetadataGroupingTest {
    private val path = "external_primary:Music/5% Live/"

    private fun file(url: String, name: String, folder: String = path, mime: String = "text/plain") =
        IndexedMedia(LocalMedia(url, name, false, "1|2|3", mime), folder)

    private fun song(id: String, artist: String, genre: String = "", year: Int? = null) =
        IndexedMedia(LocalMedia(id, "$id.mp3", false, "1|2|3", "audio/mpeg",
            musicTitle = id, musicArtist = artist, musicAlbum = "现场"),
            path, genre = genre, year = year)

    private fun library(rows: List<IndexedMedia>, rules: MediaFolderRules = MediaFolderRules()): MusicCatalog {
        val visible = buildMediaLibrary(rows, mapOf(MediaKind.AUDIO to rules), LibraryTab.MUSIC.kinds)
        return MusicCatalog(visible.pages.getValue("music"), rows, LibrarySort(AlbumSort.NAME, false))
    }

    @Test fun trackAndDiscNumeratorsWorkWithBothRawAndPackedTags() {
        assertEquals(3, albumTrackPosition("03 / 12"))
        assertEquals(2003, albumTrackPosition("3/12", "2/3"))
        assertEquals(2003, albumTrackPosition("2003", "2/3", "3/12"))
        assertEquals(2003, albumTrackPosition(null, "02/02", "3/12"))
        assertEquals(2003, albumTrackPosition("2000", null, "3/12"))
        assertEquals(3, albumTrackPosition("bad", "-2", "3/12"))
        assertNull(albumTrackPosition("0/9", "1/2"))
        assertNull(albumTrackPosition("2147483647", "999999999999999"))
        assertNull(albumTrackPosition(null, "2", "bad"))
    }

    @Test fun removedOrReplacedVolumesInvalidateAnInFlightScan() {
        val initial = setOf("primary", "card-a")
        verifyScanVolumes(initial, setOf("card-a", "primary"))
        assertThrows(IOException::class.java) { verifyScanVolumes(initial, setOf("primary")) }
        assertThrows(IOException::class.java) { verifyScanVolumes(initial, setOf("primary", "card-b")) }
        assertThrows(IOException::class.java) { verifyScanVolumes(initial, null) }
    }

    @Test fun collaboratorsAreIndexedIndividuallyWithoutBreakingBandNamesOrOriginalCredits() {
        val credit = "青\u200B屿；北山 / AC/DC; 青屿"
        val library = library(listOf(
            song("a", credit),
            song("b", "北山 feat. 青屿"),
            song("c", "Simon & Garfunkel"),
            song("d", "AC/DC\u0000ac/dc"),
        ))
        assertEquals(setOf("青屿", "北山", "AC/DC", "Simon & Garfunkel"), library.artists.map { it.title }.toSet())
        assertEquals(listOf("a", "b"), library.group("artist:青屿")!!.tracks.map { it.title })
        assertEquals(listOf("a", "d"), library.group("artist:ac/dc")!!.tracks.map { it.title })
        assertEquals(credit, library.tracks.first().artist)
        assertEquals(listOf("a", "b"), searchMusic(library.tracks, "青屿").map { it.title })
        assertEquals(4, library.tracks.size)
    }

    @Test fun albumArtistKeepsCompilationTogetherWhenTheMediaStoreAlbumIdIsUnavailable() {
        val first = song("b", "甲").copy(albumArtist = "合辑", trackNumber = 1001)
        val second = song("a", "乙").copy(albumArtist = "合\u2060辑", trackNumber = 1002)
        val third = song("c", "乙").copy(albumArtist = "另一张")
        val groups = library(listOf(second, third, first)).albums
        assertEquals(2, groups.size)
        assertEquals(listOf("b", "a"), groups.single { it.subtitle == "合辑" }.tracks.map { it.title })
    }

    @Test fun genresAndYearsRespectVisibilityAndKeepMissingTagsAccessible() {
        val rows = listOf(
            song("a", "甲", "R&B; Jazz；jazz", 2021),
            song("b", "乙", "Jazz", 2019),
            song("c", "丙"),
            song("d", "丁", "Folk", 2018).copy(folder = "external_primary:Music/Private/"),
        )
        val view = library(rows, MediaFolderRules(FolderListMode.WHITELIST, whitelist = setOf(path)))
        assertEquals(listOf("2019", "2021", "未知年份"), view.years.map { it.title })
        assertEquals(listOf("Jazz", "R&B", "未知流派"), view.genres.map { it.title })
        assertEquals(listOf("a", "b"), view.group("genre:jazz")!!.tracks.map { it.title })
        assertEquals("b", view.group("year:2019")!!.tracks.single().title)
        assertEquals("c", view.group("genre:")!!.tracks.single().title)
        assertNull(view.group("year:2018"))
        assertNull(view.group("genre:folk"))
    }

    @Test fun lyricCandidatesPreferTheExactStemAndAreRestrictedToOneFolderAndVolume() {
        val rows = listOf(
            song("Live.01", "A"),
            file("approx", "LIVE.01.lrc"),
            file("exact", "Live.01.LRC"),
            file("tt", "live.01.TTML"),
            file("tt", "live.01.TTML"),
            file("spl", "Live.01.spl", mime = "audio/x-other"),
            file("text", "Live.01.txt"),
            file("prefix", "Live.010.srt"),
            file("external", "Live.01.ssa", "card:Music/5% Live/"),
            file("neighbor", "Live.01.ass", "external_primary:Music/50 Live/"),
        )
        val track = library(rows).tracks.single()
        assertEquals("exact", track.lyricsUrl)
        assertEquals(listOf("exact", "spl", "tt"), track.lyricFiles.map { it.url })
        assertEquals("live.01.TTML", track.lyricFiles.last().name)
        assertEquals("1|2|3", track.lyricFiles.last().version)
    }

    @Test fun ambiguousSidecarsAreSkippedForOnlyThatFormat() {
        val rows = listOf(song("Music", "A"), file("a", "music.lrc"), file("b", "MUSIC.LRC"),
            file("c", "Music.vtt"), file("d", "Music.VTT"), file("e", "Music.yrc"))
        val track = library(rows).tracks.single()
        assertEquals("e", track.lyricsUrl)
        assertEquals("e", track.lyricFiles.single().url)
        assertNull(library(rows.dropLast(1)).tracks.single().lyricsUrl)
    }
}
