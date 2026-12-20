package dev.chengeeker.lucent.review

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import dev.chengeeker.lucent.LocalLucentStyle
import dev.chengeeker.lucent.LucentStyle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
class PageStackTouchTest {
    private val ui = createAndroidComposeRule<ComponentActivity>()
    private val register = TestRule { base, _ -> object : Statement() {
        override fun evaluate() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            shadowOf(context.packageManager).addActivityIfNotPresent(ComponentName(context, ComponentActivity::class.java))
            base.evaluate()
        }
    } }
    @get:Rule val rules: TestRule = RuleChain.outerRule(register).around(ui)

    private val home = ReviewRoute(1, "root")
    private val music = ReviewRoute(2, "music")
    private val routes = mutableStateListOf(home)
    private var opens = 0
    private var toggles = 0
    private val host get() = ui.onNodeWithTag("host")

    private fun show(motion: Boolean = true) {
        ui.setContent {
            CompositionLocalProvider(LocalLucentStyle provides LucentStyle(motion = motion)) {
                Box(Modifier.fillMaxSize().testTag("host")) {
                    PageStack(routes.toList()) { route ->
                        Box(Modifier.fillMaxSize().testTag(route.name).clickable {
                            if (route === home) {
                                opens++
                                if (music !in routes) routes.add(music)
                            } else toggles++
                        })
                    }
                }
            }
        }
        ui.mainClock.autoAdvance = false
        ui.waitForIdle()
    }

    private fun tap(x: Float = .5f) {
        host.performTouchInput {
            down(Offset(width * x, center.y))
            advanceEventTime(24)
            up()
        }
        ui.waitForIdle()
    }

    // These test-driven changes happen outside an input event. With the clock paused,
    // send snapshot notifications before advancing the animation, just as tap() does.
    private fun navigate(change: () -> Unit) {
        ui.runOnIdle {
            change()
            Snapshot.sendApplyNotifications()
        }
        ui.waitForIdle()
    }

    @Test fun secondTapOnSameRowCannotToggleNewSettingOrReopenExposedPage() {
        show()
        tap()
        ui.mainClock.advanceTimeBy(100)
        tap()
        tap(.02f)
        tap(.95f)
        ui.onNodeWithTag("music").assert(hasClickAction())
        // A press that starts during entry must stay isolated even if released later.
        host.performTouchInput { down(center) }
        ui.mainClock.advanceTimeBy(500)
        host.performTouchInput { up() }
        assertEquals(1, opens)
        assertEquals(0, toggles)
        tap()
        tap()
        assertEquals(2, toggles)
    }

    @Test fun popBlocksBothDepartingAndNewlyExposedPageUntilSettled() {
        show()
        tap()
        ui.mainClock.advanceTimeBy(500)
        navigate { routes.remove(music) }
        ui.mainClock.advanceTimeBy(112)
        ui.onNodeWithTag("root").assert(hasClickAction())
        tap(.02f)
        assertEquals("left edge during pop", 0, toggles)
        tap(.95f)
        ui.mainClock.advanceTimeBy(400)
        assertEquals(1, opens)
        assertEquals(0, toggles)
        tap()
        assertEquals(2, opens)
    }

    @Test fun predictiveBackAndItsCancellationKeepBothPagesIsolated() {
        show()
        tap()
        ui.mainClock.advanceTimeBy(500)
        navigate { music.backProgress = .5f }
        ui.mainClock.advanceTimeBy(64)
        tap(.2f)
        assertEquals("exposed page during predictive back", 1, opens)
        assertEquals("left edge during predictive back", 0, toggles)
        tap(.8f)
        assertEquals("moving page during predictive back", 0, toggles)
        navigate { music.backProgress = null }
        ui.mainClock.advanceTimeBy(96)
        tap(.8f)
        ui.mainClock.advanceTimeBy(400)
        assertEquals(1, opens)
        assertEquals(0, toggles)
        tap()
        assertEquals(1, toggles)
    }

    @Test fun disabledMotionHasNoExtraTouchDelay() {
        show(motion = false)
        tap()
        ui.mainClock.advanceTimeBy(48)
        tap()
        assertEquals(1, toggles)
        navigate { routes.remove(music) }
        ui.mainClock.advanceTimeBy(48)
        ui.onNodeWithTag("root").assert(hasClickAction())
        tap()
        assertEquals(2, opens)
    }
}
