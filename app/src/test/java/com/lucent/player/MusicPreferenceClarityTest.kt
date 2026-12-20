package com.lucent.player

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.SaverScope
import dev.chengeeker.lucent.review.ReviewRoute
import org.junit.Assert.*
import org.junit.Test

class MusicPreferenceClarityTest {
    private val scope = object : SaverScope {
        override fun canBeSaved(value: Any) = value is Long || value is String
    }

    @Test fun displayScaleChangesRestoreSettingsAndStablePageKeysButNotTheBackGesture() {
        val original = mutableStateListOf(
            ReviewRoute(0, "root"), ReviewRoute(3, "settings"),
            ReviewRoute(7, "musicSettings"), ReviewRoute(9, "musicLyrics"),
        )
        original.last().backProgress = 0.4f
        val saved = with(settingsStackSaver) { scope.save(original) }
        val restored = checkNotNull(settingsStackSaver.restore(checkNotNull(saved)))
        assertEquals(original.map { it.key to it.name }, restored.map { it.key to it.name })
        assertNull(restored.last().backProgress)
        restored.removeAt(restored.lastIndex)
        assertEquals("musicSettings", restored.last().name)
        assertEquals(4, original.size)
    }

    @Test fun folderNamesSurviveSettingsRestorationAndRootRemainsNavigable() {
        val original = mutableStateListOf(ReviewRoute(0, "root"), ReviewRoute(2, "settings"),
            ReviewRoute(3, "library"), ReviewRoute(5, "folders:audio"))
        val saved = with(settingsStackSaver) { scope.save(original) }
        val restored = checkNotNull(settingsStackSaver.restore(checkNotNull(saved)))
        assertEquals("folders:audio", restored.last().name)
        while (restored.size > 1) restored.removeAt(restored.lastIndex)
        assertEquals("root", restored.single().name)
        assertEquals(0L, restored.single().key)
    }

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
