package com.lucent.player

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Guards layout conventions that are easy to accidentally regress while editing Composables. */
class MiniSettingsLayoutContractTest {
    private fun source(file: String): String {
        val path = "src/main/java/com/lucent/player/$file"
        val candidates = listOf(File(path), File("app/$path"), File("../app/$path"))
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("Cannot locate Android source: $file")
    }

    private fun segment(body: String, start: String, end: String): String =
        body.substringAfter(start).substringBefore(end)

    @Test fun playbackSectionPutsAllSwitchesBeforeAllChoices() {
        val s = segment(source("MusicSettings.kt"),
            "LucentSection(\"播放与交互\")", "LucentSection(\"列表与外观\")")
        val kinds = Regex("LucentToggle\\(|LucentChoiceRow\\(")
            .findAll(s).map { if (it.value.startsWith("LucentToggle")) "switch" else "choice" }.toList()
        assertEquals(List(6) { "switch" } + "choice", kinds)
        val appearance = segment(source("MusicSettings.kt"),
            "LucentSection(\"列表与外观\")", "MusicLyricSettings(prefs)")
        assertEquals(2, Regex("LucentToggle\\(").findAll(appearance).count())
        assertTrue(appearance.indexOf("LucentChoiceRow(") > appearance.lastIndexOf("LucentToggle("))
        assertEquals(2, Regex("LucentChoiceRow\\(").findAll(appearance).count())
    }

    @Test fun lyricSectionPutsAllSwitchesBeforeAllChoices() {
        val s = segment(source("MusicSettings.kt"),
            "LucentSection(\"歌词界面\")", "LyricOffsetSetting(prefs)")
        val kinds = Regex("LucentToggle\\(|LucentChoiceRow\\(")
            .findAll(s).map { if (it.value.startsWith("LucentToggle")) "switch" else "choice" }.toList()
        assertEquals(List(5) { "switch" } + List(3) { "choice" }, kinds)
    }

    @Test fun playerSettingsReserveMiniSpaceAndTheCoverRemainsAnEntryToLyrics() {
        assertTrue(source("MusicSettings.kt").contains("28.dp + selectionBarClearance(miniVisible)"))
        val album = segment(source("GreenMusicPlayerUi.kt"), "album = {", "lyrics = {")
        assertTrue(album.contains("if (prefs.musicCoverLyrics) Box("))
        assertTrue(album.substringBefore("if (prefs.musicCoverLyrics) Box(").contains("showLyrics = true"))
        val removal = segment(source("LucentPlayerMusicService.kt"), "override fun onTaskRemoved", "override fun onDestroy")
        assertTrue(removal.contains("getBoolean(\"musicStopOnTaskRemoved\", false)"))
        assertTrue(removal.contains("music.cancelSleepTimer()"))
        assertTrue(removal.contains("pauseAllPlayersAndStopSelf()"))
    }

    @Test fun miniPlayerDoesNotComposeAnyProgressRail() {
        val s = segment(source("GreenMusicPlayerUi.kt"),
            "internal fun GreenMusicMiniPlayer(", "private fun GreenMusicLyricPanel(")
        assertFalse(s.contains("LinearProgressIndicator("))
        assertFalse(s.contains("MusicWavyProgressTrack("))
        assertFalse(s.contains("playbackProgress"))
        assertTrue(s.contains(".height(miniPlayerCompactRowHeight)"))
    }

    @Test fun selectionActionBarFadesOnlyAndNeverSlides() {
        val s = segment(source("MainActivity.kt"),
            "Bottom action bar is stationary", "ReviewBottomBar(-1, floating = true")
        assertTrue(s.contains("fadeIn("))
        assertTrue(s.contains("fadeOut("))
        assertFalse(s.contains("slideInVertically("))
        assertFalse(s.contains("slideOutVertically("))
    }

    @Test fun miniRisesFirstAndLowersOnlyAfterActionBarDisappears() {
        assertTrue(MiniSelectionMotionTiming.MINI_RISE_MS >
            MiniSelectionMotionTiming.BAR_FADE_IN_DELAY_MS)
        assertTrue(MiniSelectionMotionTiming.BAR_FADE_IN_MS <= 120)
        assertTrue(MiniSelectionMotionTiming.BAR_FADE_OUT_MS <= 100)
        assertTrue(MiniSelectionMotionTiming.MINI_LOWER_DELAY_MS >=
            MiniSelectionMotionTiming.BAR_FADE_OUT_MS)
        assertEquals(0, MiniSelectionMotionTiming.BAR_FADE_IN_DELAY_MS -
            MiniSelectionMotionTiming.BAR_FADE_IN_DELAY_MS)
    }
}
