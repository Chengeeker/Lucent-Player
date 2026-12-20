package com.lucent.player

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = AlbumApplication::class)
class LyricSourcesTest {
    private val app get() = RuntimeEnvironment.getApplication() as AlbumApplication
    private val song = MusicTrack("content://media/external_primary/audio/media/27", "1", "Song.flac")
    private val embedded = "[00:01]春天"

    private fun sidecar(id: Int, extension: String, text: String): LyricFile {
        val uri = Uri.parse("content://media/external_primary/file/$id")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { text.byteInputStream() }
        return LyricFile(uri.toString(), "Song.$extension", "1")
    }

    @Test fun changingTheSourceOrderReevaluatesTheSameTrackAndPersists() = runBlocking {
        val track = song.copy(lyricFiles = listOf(
            sidecar(28, "sPl", "[00:01]夏[00:01.5]天[00:02]"),
            sidecar(29, "TTML", """<tt><body><p begin="1s" end="2s">秋天</p></body></tt>"""),
            sidecar(30, "LRC", "[00:01]Spring"),
        ))
        val options = app.preferences.lyricOptions
        assertEquals(LyricOrder.LOCAL, options.order)
        val local = resolveSongLyrics(app, track, embedded)
        assertEquals("Spring", local.lines.single().text)
        assertEquals("春天", local.lines.single().translation)
        options.choose(LyricOrder.TTML)
        assertEquals("秋天", resolveSongLyrics(app, track, embedded).lines.single().text)
        options.choose(LyricOrder.SPL)
        assertEquals("夏天", resolveSongLyrics(app, track, embedded).lines.single().text)
        options.choose(LyricOrder.EMBEDDED)
        assertEquals("春天", resolveSongLyrics(app, track, embedded).lines.single().text)
        assertEquals(LyricOrder.EMBEDDED, LyricOptions(app).order)
        assertEquals("Spring", resolveSongLyrics(app, track, "").lines.single().text)
    }

    @Test fun invalidCandidatesFallBackAndLegacyLrcUrlsStillResolve() = runBlocking {
        val bad = sidecar(28, "lrc", "x\u0000y")
        val wrongUri = LyricFile("content://media/external_primary/audio/media/28", "Song.lrc", "")
        val valid = sidecar(29, "spl", "[00:01]云")
        val broken = song.copy(lyricFiles = listOf(bad, wrongUri))
        assertEquals("春天", resolveSongLyrics(app, broken, embedded).lines.single().text)
        assertFalse(resolveSongLyrics(app, broken, "").hasText)
        val recovered = broken.copy(lyricFiles = broken.lyricFiles + valid)
        assertEquals("云", resolveSongLyrics(app, recovered, embedded).lines.single().text)
        val legacy = song.copy(lyricsUrl = sidecar(30, "lrc", "[00:01]雨").url)
        assertEquals("雨", resolveSongLyrics(app, legacy, embedded).lines.single().text)
    }

    @Test fun manualEditsWinUntilClearedAndAnInvalidEditKeepsTheLastGoodCopy() = runBlocking {
        val files = SongLyricFiles(app, song.url)
        app.preferences.lyricOptions.choose(LyricOrder.EMBEDDED)
        files.edit("[00:01]手动")
        assertTrue(runCatching { files.edit("[ti:没有正文]") }.exceptionOrNull() is IllegalArgumentException)
        assertEquals("手动", resolveSongLyrics(app, song, embedded).lines.single().text)
        val other = song.copy(url = "content://media/external_primary/audio/media/38")
        assertEquals("春天", resolveSongLyrics(app, other, embedded).lines.single().text)
        files.clear(LyricSlot.MAIN)
        assertEquals("春天", resolveSongLyrics(app, song, embedded).lines.single().text)
    }
}
