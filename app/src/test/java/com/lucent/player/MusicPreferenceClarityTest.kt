package com.lucent.player

import org.junit.Assert.*
import org.junit.Test

class MusicPreferenceClarityTest {
    @Test fun playbackEntryDescribesTheDestinationAndWhatRemainsAfterReturning() {
        val entries = MusicPlayerEntry.entries
        assertEquals(3, entries.map { it.summary }.distinct().size)
        for (entry in entries) {
            assertEquals(!entry.expand, entry.summary.startsWith("留在当前页"))
            assertEquals(!entry.mini, entry.summary.contains("不显示迷你播放器"))
            assertEquals(entry.expand, entry.summary.contains("返回后"))
        }
    }

    @Test fun onlyAvailableExtrasAreOfferedEvenForASecondSongWithDifferentMetadata() {
        val plain = MusicLyrics(plain = "普通文本")
        val translated = MusicLyrics(lines = listOf(MusicLyricLine(0, "晴天", "Sunny")))
        val rich = translated.copy(lines = listOf(
            translated.lines.single().copy(timeMs = 5000, marks = LyricMarks(
                singer = "A", pronunciation = "qing", harmony = "啦",
            )),
        ))
        assertTrue(plain.displayFeatures().extras().isEmpty())
        // Translation lives directly on the lyric toolbar, never in this menu.
        assertTrue(translated.displayFeatures().hasTranslation)
        assertTrue(translated.displayFeatures().extras().isEmpty())
        assertEquals(LyricExtra.entries.toList(), rich.displayFeatures().extras())
        assertEquals(listOf(LyricExtra.HARMONY), translated.copy(
            lines = listOf(MusicLyricLine(0, "晴天", marks = LyricMarks(harmony = "啦"))),
        ).displayFeatures().extras())
        assertTrue(plain.displayFeatures().extras().isEmpty())
    }

    @Test fun commonFontPresetsAndNonPresetLegacyValuesRemainSelectable() {
        assertEquals(5, lyricWeights(600).size)
        assertEquals("半粗", lyricWeights(600).single { it.value == 600 }.label)
        for (current in listOf(100, 300, 400, 500, 600, 650, 700, 900)) {
            val choices = lyricWeights(current)
            assertEquals(1, choices.count { it.value == current })
            assertTrue(choices.all { it.label.isNotBlank() })
            assertTrue(choices.zipWithNext().all { (a, b) -> a.value < b.value })
        }
        for (size in 16..40) {
            val choices = lyricFontSizes(size)
            assertEquals("$size sp", choices.single { it.value == size }.label)
        }
    }

    @Test fun lyricTimingPreservesMillisecondsWhenViewingOrResettingOldValues() {
        assertEquals("同步", lyricOffsetLabel(0))
        assertEquals("提前 0.05 秒", lyricOffsetLabel(50))
        assertEquals("延后 0.35 秒", lyricOffsetLabel(-350))
        assertEquals("提前 0.125 秒", lyricOffsetLabel(125))
    }
}
