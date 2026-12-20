package com.lucent.player

import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test

class BilingualDisplayTest {
    @Test fun unsyncedLyricsKeepTheirOrderAndOnlyStyleTheTranslations() {
        val originals = listOf("Beneath the morning sky", "The blue waves carry us", "Listen to the river")
        val translated = listOf("在晨光下", "碧浪载着我们", "听河水流淌")
        val all = originals.zip(translated).flatMap { listOf(it.first, it.second) }
        for (text in listOf(
            "Beneath the morning sky 在晨光下\nThe blue waves carry us 碧浪载着我们\nListen to the river听河水流淌",
            all.joinToString("\n"),
        )) {
            val lyric = parseLyricText(text, "txt")
            assertFalse(lyric.isTimed)
            assertTrue(lyric.displayFeatures().hasTranslation)
            assertEquals(all, lyric.plain.lines())
            assertEquals(setOf(1, 3, 5), lyric.plainTranslationRows)
            val styled = plainLyricText(lyric, 24, Color.Gray)
            assertEquals(translated, styled.spanStyles.map { styled.text.substring(it.start, it.end) })
            val hidden = lyric.forDisplay(false)
            assertEquals(originals, hidden.plain.lines())
            assertTrue(plainLyricText(hidden, 24, Color.Gray).spanStyles.isEmpty())
            assertNull(hidden.previewTranslation(0L))
            assertEquals(translated.first(), lyric.forDisplay(true).previewTranslation(0L))
        }
    }

    @Test fun translatedWordTagsDoNotCutShortTheLineOrExtendTheEnglishWord() {
        val lyric = parseMusicLyrics(
            "[00:01.00]<00:01.00>Follow <00:01.50>the river / <00:02.50>沿着河流<00:03.00>",
        )
        val row = lyric.lines.single()
        assertEquals("Follow the river", row.text)
        assertEquals("沿着河流", row.translation)
        assertEquals(2500L, row.words.last().endMs)
        assertEquals(3000L, row.endMs)
        assertEquals(row, currentMusicLyricLine(lyric, 2700L))
        assertNull(currentMusicLyricLine(lyric, 3000L))
        val words = musicKaraokeWords(lyric.lines, 0, 5000L, MusicKaraokeMode.ALL)
        assertEquals(row.text, words.joinToString("") { it.text })
    }

    @Test fun aColonBeforeTheTranslationDoesNotLoseTheSingerChordsOrOriginal() {
        val rows = parseMusicLyrics(
            "[00:01.00]女：[Am]Follow the river（沿着河流）\n[00:05.00]Follow the river：沿着河流",
        ).lines
        assertEquals("女", rows[0].marks.singer)
        assertEquals("Am", rows[0].marks.chords)
        assertEquals("", rows[1].marks.singer)
        assertTrue(rows.all { it.text == "Follow the river" && it.translation == "沿着河流" })
    }

    @Test fun automaticCompanionFillsGapsAndExplicitCompanionTakesPriority() {
        val main = parseMusicLyrics("[00:01.00]Follow the river / 沿着河流\n[00:06.00]Stay with me")
        val other = parseMusicLyrics("[00:01.00]顺流而下\n[00:06.00]陪在我身边")
        val auto = main.withCompanion(other, fillMissingOnly = true)
        assertEquals(listOf("沿着河流", "陪在我身边"), auto.lines.map { it.translation })
        assertEquals("顺流而下", auto.withCompanion(other).lines.first().translation)
        val duplicate = parseMusicLyrics("[00:01.00]Follow the river\n[00:01.00]Follow the river 沿着河流")
        assertEquals("沿着河流", duplicate.lines.single().translation)
    }

    @Test fun ttmlWithAndWithoutTimingHonorsTranslationsMarkedByTheAuthor() {
        val plain = parseLyricText(
            """<tt><body><p>Stay<span role="x-translation">留下</span></p></body></tt>""", "ttml",
        )
        assertEquals("Stay\n留下", plain.plain)
        assertEquals("Stay", plain.forDisplay(false).plain)
        val timed = parseLyricText(
            """<tt><body><p begin="1s" end="4s"><span begin="0s" end="1s">Follow </span>""" +
                """<span begin="1s" end="2s">the river</span> 沿着河流</p><p begin="5s">Stay with me 陪在我身边</p></body></tt>""", "ttml",
        )
        val row = timed.lines.first()
        assertEquals("Follow the river", row.words.joinToString("") { it.text })
        assertEquals("沿着河流", timed.previewTranslation(1500L))
    }

    @Test fun matchingBilingualTextCanSupplyMissingTranslationsWithoutDuplicatingLines() {
        val text = parseLyricText("Follow the river沿着河流\n沿着河流\nStay with me陪在我身边\n陪在我身边")
        assertEquals("Follow the river\n沿着河流\nStay with me\n陪在我身边", text.plain)
        assertEquals("Follow the river\nStay with me", text.forDisplay(false).plain)
        val timed = parseMusicLyrics("[00:01]Follow the river\n[00:04]Stay with me")
        assertEquals(listOf("沿着河流", "陪在我身边"), timed.withCompanion(text).lines.map { it.translation })
        val other = parseMusicLyrics("[00:01]Different song\n[00:04]Stay with me")
        assertEquals(other, other.withCompanion(text))
    }
}
