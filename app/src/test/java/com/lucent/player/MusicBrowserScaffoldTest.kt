package com.lucent.player

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.chengeeker.lucent.LocalLucentStyle
import dev.chengeeker.lucent.LucentStyle
import dev.chengeeker.lucent.review.LocalContentTop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MusicBrowserScaffoldTest {
    private val ui = createAndroidComposeRule<ComponentActivity>()
    private val register = TestRule { base, _ -> object : Statement() {
        override fun evaluate() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            shadowOf(context.packageManager).addActivityIfNotPresent(ComponentName(context, ComponentActivity::class.java))
            base.evaluate()
        }
    } }
    @get:Rule val rules: TestRule = RuleChain.outerRule(register).around(ui)

    @Test fun searchWaitsForWindowFocusAndDoesNotReopenAfterSelectionOrAnOverlay() {
        val navigation = MusicNavigation(MusicDestination.LIBRARY)
        var focusedWindow by mutableStateOf(false)
        var selecting by mutableStateOf(false)
        var active by mutableStateOf(true)
        ui.setContent {
            // Control only window readiness. Compose still owns text input and focus traversal.
            val host = LocalWindowInfo.current
            val window = remember(host) {
                object : WindowInfo by host {
                    override val isWindowFocused: Boolean get() = focusedWindow
                }
            }
            CompositionLocalProvider(LocalWindowInfo provides window) {
                MaterialTheme {
                    if (navigation.searching && !selecting) MusicSearchField(
                        navigation.query, update = { navigation.query = it },
                        active = active, requestFocus = navigation.searchFocusRequested,
                        onFocusRequested = navigation::consumeSearchFocus, close = navigation::closeSearch,
                    )
                }
            }
        }
        val field = ui.onNode(hasSetTextAction())
        ui.runOnIdle { navigation.startSearch() }
        field.assertIsNotFocused()
        ui.runOnIdle {
            assertTrue(navigation.searchFocusRequested)
            focusedWindow = true
        }
        field.assertIsFocused().performTextInput("晚风")
        field.performImeAction()
        field.assertIsNotFocused()
        ui.runOnIdle {
            assertEquals("晚风", navigation.query)
            assertTrue(!navigation.searchFocusRequested)
            selecting = true
        }
        field.assertDoesNotExist()
        ui.runOnIdle { selecting = false }
        field.assertIsNotFocused()
        ui.runOnIdle { navigation.startSearch() }
        field.assertIsFocused()
        ui.runOnIdle { active = false }
        ui.onNodeWithContentDescription("搜索本机音乐").assertExists()
        field.assertDoesNotExist()
        ui.runOnIdle { active = true }
        field.assertIsNotFocused()
        ui.runOnIdle { assertEquals("晚风", navigation.query) }
    }

    @Test fun retappingTheLibraryBarClosesTheOpenSortMenu() {
        val prefs = AlbumPreferences(ui.activity)
        val navigation = MusicNavigation(MusicDestination.LIBRARY)
        ui.setContent {
            CompositionLocalProvider(LocalLucentStyle provides LucentStyle(glass = false, motion = false, haptics = false)) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        MusicBrowserScaffold(prefs, 96.dp, true, topRequest = navigation.topRequest,
                            header = { Spacer(Modifier.height(64.dp)) }) { top, _, open ->
                            Box(Modifier.fillMaxWidth().padding(top = top), contentAlignment = Alignment.TopEnd) {
                                MusicSortButton(open)
                            }
                        }
                        Box(Modifier.align(Alignment.BottomCenter)) { MusicModeBar(navigation, false) {} }
                    }
                }
            }
        }
        val button = ui.onNodeWithContentDescription("排序方式")
        val menu = ui.onNodeWithText("按名称")
        button.performClick()
        menu.assertExists()
        ui.onNodeWithText("曲库").performClick()
        menu.assertDoesNotExist()
        button.assertExists()
        ui.runOnIdle { assertEquals(MusicDestination.LIBRARY, navigation.destination) }
    }

    @Test fun musicBarPickerKeepsACancellableDraftAndReflectsEnabledTabsInSelectionOrder() {
        val prefs = AlbumPreferences(ui.activity)
        prefs.setMediaEnabled(MediaKind.VIDEO, false)
        prefs.setMediaEnabled(MediaKind.IMAGE, false)
        prefs.updatePureMusic(true)
        val nav = MusicNavigation(MusicDestination.HOME)
        ui.setContent {
            CompositionLocalProvider(LocalLucentStyle provides LucentStyle(glass = false, motion = false, haptics = false)) {
                MaterialTheme {
                    LaunchedEffect(prefs.musicShortcuts) { nav.updateShortcuts(prefs.musicShortcuts) }
                    Box(Modifier.fillMaxSize()) {
                        MusicBarSettings(prefs) { error(it) }
                        Box(Modifier.align(Alignment.BottomCenter)) { MusicModeBar(nav, false) {} }
                    }
                }
            }
        }
        fun item(label: String) = ui.onNode(hasText(label) and isToggleable())
        val open = ui.onNodeWithText("悬浮底栏显示内容")
        open.performClick()
        item("歌手").assertIsOn()
        item("文件夹").performClick()
        item("专辑").performClick()
        item("收藏").assertIsNotEnabled()
        item("歌手").performClick()
        item("收藏").assertIsEnabled().performClick()
        ui.onNodeWithText("取消").performClick()
        ui.runOnIdle { assertEquals(listOf(MusicDestination.ARTISTS), prefs.musicShortcuts) }
        open.performClick()
        item("文件夹").performClick()
        item("专辑").performClick()
        ui.onNodeWithText("确定").performClick()
        ui.onNodeWithText("首页 · 曲库 · 歌手 · 文件夹 · 专辑").assertExists()
        ui.onNodeWithText("文件夹").performClick()
        ui.runOnIdle { assertEquals(MusicDestination.FOLDERS, nav.destination) }
        open.performClick()
        item("专辑").performClick()
        item("歌手").performClick()
        item("文件夹").performClick()
        ui.onNodeWithText("确定").performClick()
        ui.onNodeWithText("首页 · 曲库").assertExists()
        ui.onNodeWithText("文件夹").assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(fixedMusicTabs, nav.destinations)
            assertEquals(MusicDestination.LIBRARY, nav.destination)
        }
    }

    @Test fun fiveTabsKeepReadableLabelsWithLargeSystemTextAndDoNotRescaleThePage() {
        val nav = MusicNavigation(MusicDestination.FOLDERS,
            listOf(MusicDestination.ALBUMS, MusicDestination.RECENT, MusicDestination.FOLDERS))
        var pageScale = 0f
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f),
                LocalLucentStyle provides LucentStyle(glass = false, motion = false)) {
                MaterialTheme {
                    Column(Modifier.width(320.dp)) {
                        MusicModeBar(nav, false) {}
                        pageScale = LocalDensity.current.fontScale
                    }
                }
            }
        }
        for (tab in nav.destinations) {
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNodeWithText(tab.barLabel, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val label = layouts.single()
            assertEquals(tab.label, 1, label.lineCount)
            assertEquals(tab.label, tab.barLabel.length, label.getLineEnd(0, visibleEnd = true))
            assertTrue(tab.label, !label.isLineEllipsized(0))
            // GetTextLayoutResult reconstructs the paragraph at the full tab width even
            // for a wrap-content label. Compare the actual line extent with its text box.
            val lineWidth = label.getLineRight(0) - label.getLineLeft(0)
            assertTrue("${tab.label} ${label.size}, line width $lineWidth, height ${label.multiParagraph.height}",
                lineWidth <= label.size.width + .01f && !label.didOverflowHeight)
        }
        ui.runOnIdle { assertEquals(2f, pageScale, .001f) }
    }

    @Test fun gridScrollsBehindTheMeasuredHeaderWithoutTappingThroughIt() {
        val prefs = AlbumPreferences(ui.activity)
        var glass by mutableStateOf(false)
        var titleHeight by mutableStateOf(64.dp)
        var taps = 0
        ui.setContent {
            CompositionLocalProvider(LocalLucentStyle provides LucentStyle(glass = glass, motion = false)) {
                MaterialTheme {
                    MusicBrowserScaffold(prefs, 96.dp, true, header = {
                        Text("曲库", Modifier.fillMaxWidth().height(titleHeight))
                    }) { _, _, _ ->
                        val top = musicGridTop(LocalContentTop.current)
                        LazyVerticalGrid(GridCells.Fixed(1), modifier = Modifier.fillMaxSize().testTag("grid"),
                            contentPadding = PaddingValues(top = top)) {
                            items(30) { i ->
                                Text("歌曲 $i", Modifier.fillMaxWidth().height(80.dp).clickable { taps++ })
                            }
                        }
                    }
                }
            }
        }
        fun bottom() = ui.onNodeWithText("曲库").getUnclippedBoundsInRoot().bottom
        fun rowTop(i: Int) = ui.onNodeWithText("歌曲 $i").getUnclippedBoundsInRoot().top
        val initial = bottom()
        assertEquals(12f, (rowTop(0) - initial).value, 1f)
        ui.runOnIdle { titleHeight = 88.dp; glass = true }
        val pinned = bottom()
        assertEquals(24f, (pinned - initial).value, 1f)
        assertEquals(12f, (rowTop(0) - pinned).value, 1f)
        val grid = ui.onNodeWithTag("grid")
        grid.performScrollToIndex(2)
        assertEquals(pinned, bottom())
        assertTrue(rowTop(1) < pinned)
        ui.onNodeWithText("专辑").assertDoesNotExist()
        ui.onNodeWithText("歌曲").assertDoesNotExist()
        val touchY = pinned - 6.dp - grid.getUnclippedBoundsInRoot().top
        grid.performTouchInput { click(Offset(center.x, touchY.toPx())) }
        ui.runOnIdle { assertEquals(0, taps) }
        grid.performTouchInput { click(center) }
        ui.runOnIdle { assertEquals(1, taps) }
    }

    @Test fun sortMenuFollowsItsButtonAndClosesOnBackOrLossOfInteractivity() {
        val activity = ui.activity
        val prefs = AlbumPreferences(activity)
        prefs.setMediaEnabled(MediaKind.VIDEO, false)
        prefs.setMediaEnabled(MediaKind.IMAGE, false)
        prefs.updatePureMusic(true)
        val ordinary = prefs.librarySort(LibraryTab.MUSIC)
        var active by mutableStateOf(true)
        ui.setContent {
            CompositionLocalProvider(LocalLucentStyle provides LucentStyle(glass = true, motion = false, haptics = false)) {
                MaterialTheme {
                    MusicBrowserScaffold(prefs, 96.dp, active, header = { Spacer(Modifier.height(108.dp)) }) { top, _, open ->
                        Box(Modifier.fillMaxWidth().padding(top = top + 19.dp, end = 16.dp),
                            contentAlignment = Alignment.TopEnd) { MusicSortButton(open) }
                    }
                }
            }
        }
        val button = ui.onNodeWithContentDescription("排序方式")
        val anchor = button.getUnclippedBoundsInRoot().bottom
        val sortByName = ui.onNodeWithText("按名称")
        button.performClick()
        val firstRow = ui.onNodeWithText("按修改时间").getUnclippedBoundsInRoot().top
        button.assertDoesNotExist()
        assertTrue((firstRow - anchor).value in 4f..36f)
        ui.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        sortByName.assertDoesNotExist()
        button.performClick()
        sortByName.performClick()
        ui.runOnIdle {
            assertEquals(LibrarySort(AlbumSort.NAME, true), prefs.musicBrowserSort)
            assertEquals(ordinary, prefs.librarySort(LibraryTab.MUSIC))
        }
        sortByName.assertDoesNotExist()
        button.performClick()
        sortByName.performClick()
        ui.runOnIdle {
            assertEquals(LibrarySort(AlbumSort.NAME, false), prefs.musicBrowserSort)
            assertEquals(ordinary, prefs.librarySort(LibraryTab.MUSIC))
        }
        sortByName.assertDoesNotExist()
        button.performClick()
        sortByName.assertExists()
        ui.runOnIdle { active = false }
        sortByName.assertDoesNotExist()
    }
}
