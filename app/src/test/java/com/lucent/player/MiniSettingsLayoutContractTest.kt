package com.lucent.player

import androidx.compose.ui.unit.dp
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

    @Test fun playbackAndAppearanceGroupsAreDirectlyVisible() {
        val page = source("MusicSettings.kt")
        val main = segment(page, "internal fun MusicSettingsPage(", "internal fun LyricSettingsPage(")
        val playback = segment(main, "MusicGroup(\"播放\"", "MusicGroup(\"播放页\"")
        val controls = segment(main, "MusicGroup(\"播放页\"", "MusicGroup(\"外观与歌曲列表\"")
        val details = main.substringAfter("MusicGroup(\"外观与歌曲列表\"", "")
        assertFalse(main.contains("MusicDisclosure("))
        val actions = listOf("KeepBackground", "StopOnTaskRemoved", "SkipSilence")
            .map { playback.indexOf("prefs::updateMusic$it") }
        assertTrue(actions.first() >= 0 && actions.zipWithNext().all { (a, b) -> a < b })
        assertFalse(source("MusicTools.kt").contains("musicSkipSilence"))
        assertTrue(controls.contains("prefs::updateMusicKeepScreenOn"))
        assertTrue(controls.contains("MusicPlayerEntry.from(prefs.musicMiniPlayer, prefs.musicOpenPlayer)"))
        assertTrue(controls.contains("summary = entry.summary"))
        assertTrue(controls.contains("prefs.updateMusicPlayerEntry(it.mini, it.expand)"))
        assertFalse(main.contains("prefs::updateMusicMiniPlayer"))
        assertFalse(main.contains("prefs::updateMusicOpenPlayer"))
        assertTrue(controls.contains("LucentRow(\"歌词设置\", onClick = onLyrics)"))
        for (preference in listOf("RoundCover", "ProgressWavy", "ListFilename", "ShowPlayNext")) {
            assertTrue(preference, details.contains("prefs::updateMusic$preference"))
        }
        assertTrue(details.lastIndexOf("LucentToggle(") < details.indexOf("MusicChoice("))
        assertTrue(details.substringAfter("if (prefs.musicMiniPlayer) {", "").contains("prefs::updateMusicMiniRecovery"))
        assertFalse(main.contains("LyricOffsetSetting("))
    }

    @Test fun lyricsShareOnePageAndOnlyTextLayoutsAreOffered() {
        val page = source("MusicSettings.kt")
        val lyrics = segment(page, "internal fun MusicLyricSettings(", "internal fun MusicDisclosure(")
        val common = lyrics.substringBefore("MusicDisclosure(")
        for (preference in listOf("CoverLyrics", "LyricsFontSize", "LyricKaraoke")) {
            assertTrue(preference, common.contains("prefs::updateMusic$preference"))
        }
        assertFalse(common.contains("prefs::updateMusicShowTranslation"))
        val toolbar = source("LyricPresentation.kt").substringAfter("internal fun LyricToolbar(")
        assertTrue(toolbar.substringAfter("if (translated)", "").contains("prefs.updateMusicShowTranslation"))
        assertTrue(source("GreenMusicPlayerUi.kt").contains("LyricToolbar(rawLyric"))
        assertTrue(common.lastIndexOf("LucentToggle(") < common.indexOf("MusicChoice("))
        assertTrue(common.contains("LyricSourceSettings(prefs)"))
        assertFalse(toolbar.contains("setMode("))
        assertFalse(source("LyricSourceSettings.kt").contains("image/*"))
        assertEquals(listOf("AUTO", "CLASSIC", "IMMERSIVE"), LyricStyle.entries.map { it.name })
        val scrolling = segment(lyrics, "MusicDisclosure(\"歌词排版\"", "if (extras.isNotEmpty())")
        assertTrue(scrolling.contains("options::useCenter"))
        assertFalse(lyrics.contains("prefs::updateMusicLyricsStagger"))
        for (preference in listOf("LyricsCenter", "LyricsBlur")) {
            assertTrue(preference, scrolling.contains("prefs::updateMusic$preference"))
        }
        assertTrue(lyrics.contains("prefs::updateMusicLyricsWeight"))
        assertTrue(lyrics.contains("raw.displayFeatures().extras()"))
        val contextual = lyrics.substringAfter("if (extras.isNotEmpty())", "")
        for (option in listOf("Color", "Interlude", "Pronunciation", "Harmony", "Annotations")) {
            assertTrue(option, contextual.contains("options::use$option"))
        }
        val sourcePage = source("LyricSourceSettings.kt")
        val primary = segment(sourcePage, "internal fun LyricSourceSettings(", "internal fun LyricExtraSettings(")
        assertTrue(primary.contains("MusicChoice(\"歌词样式\""))
        assertTrue(primary.contains("LocalOpenLyrics.current"))
        assertTrue(lyrics.contains("LyricExtraSettings(prefs)"))
        val advanced = sourcePage.substringAfter("MusicDisclosure(\"歌词时间与来源\"", "")
        assertTrue(advanced.contains("LyricOffsetSetting(prefs)"))
        assertTrue(advanced.contains("options.choose(it)"))
        assertTrue(advanced.contains("onClick = LocalOpenLyricDirectory.current"))
        assertFalse(sourcePage.contains("LocalFolderPicker()"))
        val host = segment(source("LyricPresentation.kt"), "internal fun SongLyricHost(", "internal fun karaokeClock(")
        assertTrue(host.substringBefore("CompositionLocalProvider(")
            .contains("rememberLauncherForActivityResult(remember { LocalFolderPicker() })"))
        assertTrue(host.contains("LocalOpenLyricDirectory provides chooseFolder"))
        assertTrue(host.contains("picker.launch(null)"))
        val result = segment(host, "LaunchedEffect(locked, pendingFolder)", "CompositionLocalProvider(")
        assertTrue(result.substringAfter("if (locked) return@LaunchedEffect", "")
            .contains("prefs.lyricOptions.useDirectory(app, folder)"))
        assertTrue(result.contains("app.music.reloadLyrics()"))
        assertTrue(page.contains("MusicPreferences(\"歌词设置\", miniVisible, onBack, overscroll = false)"))
        assertTrue(page.contains("{ MusicLyricSettings(prefs) }"))
        assertTrue(source("MusicSettings.kt").contains("verticalScroll(scroll, overscrollEffect = null)"))
        assertTrue(source("MusicTools.kt").contains("MusicTool.LYRICS -> MusicLyricSettings(prefs)"))
        assertTrue(source("MainActivity.kt").contains("\"musicLyrics\" -> LyricSettingsPage("))
    }

    @Test fun collapsedChildrenAreRemovedAndInactiveMediaDoesNotClutterSettings() {
        val disclosure = segment(source("MusicSettings.kt"), "internal fun MusicDisclosure(", "internal fun MusicGroup(")
        assertTrue(disclosure.contains("rememberSaveable"))
        assertTrue(disclosure.contains("stateDescription"))
        assertTrue(disclosure.contains("Role.Button"))
        assertTrue(disclosure.contains("if (expanded) content()"))
        val settings = source("SettingsScreens.kt")
        val home = segment(settings, "internal fun SettingsHome(", "internal fun DefaultTabSettingsPage(")
        assertTrue(home.contains("if (prefs.canChooseStartPage)"))
        assertTrue(home.contains("if (prefs.canManageMusic)"))
        assertTrue(home.contains("StopUsingLyricDirectory(prefs)"))
        assertTrue(home.contains("UnavailableMusicHistory(prefs, visibleMusic)"))
        assertTrue(settings.contains("musicSettingsBottomPadding(LocalSettingsMiniVisible.current)"))
        assertTrue(source("MainActivity.kt").contains("LocalSettingsMiniVisible provides miniVisible"))
        assertTrue(home.contains("LucentSection(\"隐私与安全\")"))
        assertTrue(settings.contains("if (!prefs.musicOnly) LucentSection(\"图库布局\")"))
        assertTrue(settings.contains("if (prefs.canChooseTabLayout && !LocalLyricsLocked.current)"))
        assertTrue(settings.contains("mediaPermissionSummary(prefs.enabledMedia, access)"))
        assertTrue(segment(settings, "LucentSection(\"文件夹规则\")", "LucentSection(\"系统权限\")")
            .contains("enabledKinds.forEach"))
    }

    @Test fun presetsUseBalancedRowsAndMakeSpaceForLargerLabels() {
        assertEquals(3, musicPresetColumns(6, 379f, 1f))
        assertEquals(4, musicPresetColumns(4, 379f, 1f))
        assertEquals(2, musicPresetColumns(6, 288f, 1.3f))
        assertEquals(2, musicPresetColumns(4, 288f, 1.3f))
        assertEquals(6, musicPresetColumns(6, 600f, 1f))
        for (count in listOf(4, 6)) for (width in 200..650 step 8) {
            val columns = musicPresetColumns(count, width.toFloat(), 1.6f)
            assertTrue(columns in 1..count)
            assertEquals(0, count % columns)
        }
    }

    @Test fun loadingLyricsReserveSpaceOnFirstOpenAndHoldTheLastLayoutOnTrackChanges() {
        assertTrue(reserveCoverLyrics(true, loading = true, resolved = false, previous = null))
        assertFalse(reserveCoverLyrics(false, loading = true, resolved = false, previous = null))
        for (previous in listOf(false, true)) {
            assertEquals(previous, reserveCoverLyrics(true, loading = true, resolved = !previous, previous = previous))
            assertEquals(!previous, reserveCoverLyrics(true, loading = false, resolved = !previous, previous = previous))
            assertFalse(reserveCoverLyrics(false, loading = true, resolved = false, previous = previous))
        }
    }

    @Test fun coverLimitMovesWithLyricSpaceWithoutUpscalingSmallCovers() {
        assertEquals(320.dp, playerCoverSize(400.dp, 1f))
        assertEquals(360.dp, playerCoverSize(400.dp, .5f))
        assertEquals(400.dp, playerCoverSize(400.dp, 0f))
        for (fraction in listOf(0f, .5f, 1f)) {
            assertEquals(260.dp, playerCoverSize(260.dp, fraction))
        }
    }

    @Test fun onlyTheOptInMusicPlayerReclaimsUnusedLyricSpace() {
        val empty = MusicLyrics(plain = "  ")
        val plain = MusicLyrics(plain = "风从海上来")
        val timed = MusicLyrics(lines = listOf(MusicLyricLine(2000L, "风从海上来", "Wind from the sea")))
        assertTrue(showCoverLyrics(true, false, empty))
        assertFalse(showCoverLyrics(true, true, empty))
        for (pure in listOf(false, true)) {
            assertTrue(showCoverLyrics(true, pure, timed))
            assertTrue(showCoverLyrics(true, pure, plain))
            assertFalse(showCoverLyrics(false, pure, timed))
            assertFalse(showCoverLyrics(false, pure, plain))
            assertFalse(showCoverLyrics(false, pure, empty))
        }
    }

    @Test fun playerSettingsReserveMiniSpaceAndTheCoverRemainsAnEntryToLyrics() {
        assertTrue(source("MusicSettings.kt").contains("28.dp + selectionBarClearance(miniVisible)"))
        val album = segment(source("GreenMusicPlayerUi.kt"), "album = {", "lyrics = {")
        assertTrue(album.contains("showCoverLyrics(prefs.musicCoverLyrics, prefs.pureMusic, lyric)"))
        assertTrue(album.contains("if (preview) Box("))
        assertTrue(album.substringBefore("if (preview) Box(").contains("showLyrics = true"))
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
