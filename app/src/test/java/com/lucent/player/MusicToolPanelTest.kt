package com.lucent.player

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.chengeeker.lucent.*
import kotlin.math.abs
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
class MusicToolPanelTest {
    private val ui = createAndroidComposeRule<ComponentActivity>()
    private val register = TestRule { base, _ -> object : Statement() {
        override fun evaluate() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            shadowOf(context.packageManager).addActivityIfNotPresent(ComponentName(context, ComponentActivity::class.java))
            base.evaluate()
        }
    } }
    @get:Rule val rules: TestRule = RuleChain.outerRule(register).around(ui)

    @Test fun addingAndExpandingLyricsKeepsTheSheetAndScrolledHeaderInPlace() {
        var loaded by mutableStateOf(false)
        var motion by mutableStateOf(true)
        val heights = mutableSetOf<Int>()
        ui.setContent {
            CompositionLocalProvider(LocalLucentStyle provides LucentStyle(motion = motion)) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        Column(Modifier.heightIn(max = 560.dp).onSizeChanged { heights += it.height }) {
                            Spacer(Modifier.height(48.dp))
                            MusicToolPanel(MusicTool.LYRICS, {}) {
                                Spacer(Modifier.height(if (motion) 32.dp else 560.dp))
                                LucentCard {
                                    if (loaded) MusicDisclosure("歌词附加内容", "注音与和声") {
                                        repeat(9) { LucentToggle("歌词项 $it", false, {}) }
                                    }
                                    LucentRow("歌词时间与来源")
                                }
                            }
                        }
                    }
                }
            }
        }
        val title = ui.onNodeWithText("歌词设置")
        val header = ui.onNodeWithText("歌词附加内容")
        val top = title.fetchSemanticsNode().boundsInRoot.top
        ui.runOnIdle { loaded = true }
        header.performClick()
        ui.onNodeWithText("歌词项 0").assertIsDisplayed()
        assertEquals(top, title.fetchSemanticsNode().boundsInRoot.top, .5f)
        header.performClick()
        ui.onNodeWithText("歌词项 0").assertDoesNotExist()
        ui.runOnIdle { motion = false }
        header.performScrollTo().assertIsDisplayed()
        val before = header.fetchSemanticsNode().boundsInRoot.top
        header.performClick()
        assertEquals(before, header.fetchSemanticsNode().boundsInRoot.top, .5f)
        ui.onNodeWithText("歌词项 8").performScrollTo().assertIsDisplayed()
        ui.runOnIdle { assertEquals(1, heights.size) }
    }

    @Test fun collapsingExtrasClosesTheGapAboveTheNextSettingWithoutAnEmptyAnimation() {
        // Watch every measured height rather than sampling a paused test clock.
        // A disappearing child inside animateContentSize would leave intermediate
        // empty heights before the following setting returned to its original top.
        val heights = mutableListOf<Int>()
        ui.setContent {
            CompositionLocalProvider(LocalLucentStyle provides LucentStyle(motion = true)) {
                MaterialTheme {
                    Column(Modifier.wrapContentHeight(Alignment.Top).onSizeChanged { heights += it.height }) {
                        MusicDisclosure("歌词附加内容", "注音与和声") {
                            repeat(3) { LucentRow("歌词项 $it") }
                        }
                        LucentRow("歌词时间与来源")
                    }
                }
            }
        }
        fun nextTop() = ui.onNodeWithText("歌词时间与来源").fetchSemanticsNode().boundsInRoot.top
        val before = nextTop()
        val closed = ui.runOnIdle { heights.last() }
        ui.onNodeWithText("歌词附加内容").performClick()
        ui.onNodeWithText("歌词项 2").assertIsDisplayed()
        ui.runOnIdle {
            assertTrue(heights.last() > closed)
            heights.clear()
        }
        ui.onNode(hasStateDescription("已展开")).performSemanticsAction(SemanticsActions.Collapse)
        ui.onNode(hasStateDescription("已收起")).assertExists()
        ui.onNodeWithText("歌词项 2").assertDoesNotExist()
        assertEquals(before, nextTop(), .5f)
        ui.runOnIdle { assertEquals(listOf(closed), heights) }
    }

    @Test fun restoredExtrasKeepTheirHeightAndTheExistingScrollPosition() {
        val restoration = StateRestorationTester(ui)
        restoration.setContent {
            CompositionLocalProvider(LocalLucentStyle provides LucentStyle(motion = true)) {
                MaterialTheme {
                    Column(Modifier.height(280.dp).verticalScroll(rememberScrollState())) {
                        MusicDisclosure("歌词附加内容", "注音与和声") {
                            repeat(8) { LucentRow("歌词项 $it") }
                        }
                        LucentRow("歌词时间与来源")
                    }
                }
            }
        }
        ui.onNodeWithText("歌词附加内容").performClick()
        val last = ui.onNodeWithText("歌词时间与来源")
        last.performScrollTo().assertIsDisplayed()
        val top = last.fetchSemanticsNode().boundsInRoot.top
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("歌词项 7").assertIsDisplayed()
        assertEquals(top, last.fetchSemanticsNode().boundsInRoot.top, .5f)
    }

    @Test fun lyricsConsumeEdgeGesturesBeforeTheyReachTheSheet() {
        var leakedDistance = 0f
        var leakedVelocity = 0f
        val sheet = object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                leakedDistance += abs(available.y)
                return Offset.Zero
            }
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                leakedVelocity += abs(available.y)
                return Velocity.Zero
            }
        }
        ui.setContent {
            MaterialTheme {
                Column(Modifier.heightIn(max = 480.dp).nestedScroll(sheet)) {
                    MusicToolPanel(MusicTool.LYRICS, {}) {
                        repeat(15) { LucentRow("歌词项 $it") }
                    }
                }
            }
        }
        val list = ui.onNode(hasScrollAction())
        list.performTouchInput { swipeDown() }
        ui.onNodeWithText("歌词项 14").performScrollTo().assertIsDisplayed()
        list.performTouchInput { swipeUp() }
        ui.runOnIdle {
            assertEquals(0f, leakedDistance, .01f)
            assertEquals(0f, leakedVelocity, .01f)
        }
    }
}
