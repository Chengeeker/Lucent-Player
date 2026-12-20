package com.lucent.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MixedLanguageLyricsTest {
    private val bilingual = "[00:01.00]We meet again我们又见面了\n[00:03.00]The stars are bright 星光璀璨"

    @Test fun isolatedSwitchAndRepeatedChorusAreBothSungLyrics() {
        val chorus = "Come on 一起跳舞"
        for (rows in listOf(
            listOf("灯光亮起", chorus, "别停下来"),
            List(3) { chorus },
            listOf(chorus, "Come on! 一起跳舞", "COME ON 一起跳舞"),
        )) {
            val lyrics = parseMusicLyrics(rows.mapIndexed { i, row -> "[00:0$i.00]$row" }.joinToString("\n"))
            assertFalse(lyrics.displayFeatures().hasTranslation)
            assertEquals(rows, lyrics.forDisplay(false).lines.map { it.text })
        }
    }

    @Test fun chineseCompletionOfAnEnglishPhraseSurvivesAlongsideGenuineTranslations() {
        val lyrics = parseMusicLyrics("$bilingual\n[00:05.00]You are my 唯一")
        assertEquals(listOf("我们又见面了", "星光璀璨", ""), lyrics.lines.map { it.translation })
        assertEquals(
            listOf("We meet again", "The stars are bright", "You are my 唯一"),
            lyrics.forDisplay(false).lines.map { it.text },
        )
    }

    @Test fun separateChineseBeatsArePreservedEvenInABilingualSong() {
        val lyrics = parseMusicLyrics("$bilingual\n[00:05.00]Come on <00:05.50>一起<00:06.00>跳舞<00:07.00>")
        val hidden = lyrics.forDisplay(false)
        assertEquals("Come on 一起跳舞", hidden.lines.last().text)
        val words = listOf(
            MusicLyricWord("Come on ", 5000L, 5500L),
            MusicLyricWord("一起", 5500L, 6000L),
            MusicLyricWord("跳舞", 6000L, 7000L),
        )
        assertEquals(words, lyrics.lines.last().words)
        assertEquals(words, musicKaraokeWords(hidden.lines, 2, 8000L, MusicKaraokeMode.TIMED))
    }

    @Test fun sameTimestampTranslationDoesNotReplacePartOfTheSungLine() {
        val lyrics = parseMusicLyrics("$bilingual\n[00:05.00]Take my hand 跟我走\n[00:05.00]牵住我的手，跟我走")
        assertEquals("牵住我的手，跟我走", lyrics.lines.last().translation)
        assertEquals("Take my hand 跟我走", lyrics.forDisplay(false).lines.last().text)
    }

    @Test fun adjacentLanguagesInPlainLyricsNeedMoreThanOneCoincidence() {
        val raw = "灯光亮起\nCome on\n一起跳舞\n别停下来"
        val lyrics = parseLyricText(raw, "txt")
        assertFalse(lyrics.displayFeatures().hasTranslation)
        assertEquals(raw, lyrics.forDisplay(false).plain)

        val paired = parseLyricText("We meet again\n我们又见面了\nThe stars are bright\n星光璀璨", "txt")
        assertEquals("We meet again\nThe stars are bright", paired.forDisplay(false).plain)
    }

    @Test fun authoredChorusOnlyConfirmsAnExactPairAndNeverOverridesSungBeats() {
        val lyrics = parseMusicLyrics(
            "[00:01]Come on 一起跳舞\n[00:05]Come on\n[00:05]一起来吧\n" +
                "[00:09]Come on一起来吧\n[00:12]Come on <00:13>一起<00:14>来吧<00:15>",
        )
        assertEquals(listOf("", "一起来吧", "一起来吧", ""), lyrics.lines.map { it.translation })
        assertEquals(listOf("Come on 一起跳舞", "Come on", "Come on", "Come on 一起来吧"),
            lyrics.forDisplay(false).lines.map { it.text })
        assertEquals(3, lyrics.lines.last().words.size)
    }
}
