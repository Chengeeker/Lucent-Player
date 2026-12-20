package com.lucent.player

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicPlayerTransitionTest {
    @Test fun tappedCoverIsTheExpansionOriginAndDefinesTheSharedPath() {
        val origin = SongCardOrigin(
            card = Rect(28f, 310f, 372f, 398f),
            artwork = Rect(42f, 326f, 98f, 382f),
            cardRadius = 24f,
            artworkRadius = 14f,
        )
        assertEquals(origin, songOpenOrigin(MusicPlayerEntry.EXPAND, true, false, origin))
        assertEquals(origin, songOpenOrigin(MusicPlayerEntry.FULL, false, true, origin))
        assertEquals(PlayerOpenOrigin.MINI, songOpenOrigin(MusicPlayerEntry.EXPAND, true, false))

        val pageArtwork = Rect(60f, 120f, 380f, 440f)
        for (step in 0..20) {
            val p = step / 20f
            val shell = playerCapsule(400f, 800f, 1f, 24f, 48f, p, origin)
            val cover = androidx.compose.ui.geometry.lerp(origin.artwork, pageArtwork, p)
            assertTrue(cover.left >= shell.left && cover.right <= shell.right)
            assertTrue(cover.top >= shell.top && cover.bottom <= shell.bottom)
            assertEquals(origin.card.top * (1f - p), shell.top, .001f)
        }
    }

    @Test fun aSongTapNeverShowsANewMiniBeforeOpeningThePlayer() {
        for (entry in MusicPlayerEntry.entries) {
            for (hasTrack in listOf(false, true)) for (dismissed in listOf(false, true)) {
                val origin = songOpenOrigin(entry, hasTrack, dismissed)
                val hadMini = entry.mini && hasTrack && !dismissed
                when (entry) {
                    MusicPlayerEntry.MINI -> assertNull(origin)
                    MusicPlayerEntry.EXPAND -> assertEquals(
                        if (hadMini) PlayerOpenOrigin.MINI else PlayerOpenOrigin.BROWSER, origin,
                    )
                    MusicPlayerEntry.FULL -> assertEquals(PlayerOpenOrigin.BROWSER, origin)
                }
                // The queue has just published its first track. The expansion request
                // will be consumed after composition, so this frame matters too.
                assertEquals(!entry.expand || hadMini,
                    shouldShowMiniPlayer(true, true, entry.mini, false, false, origin))
                assertFalse(shouldShowMiniPlayer(false, true, entry.mini, false, false, origin))
                assertFalse(shouldShowMiniPlayer(true, true, entry.mini, true, false))
                assertEquals(entry.mini, shouldShowMiniPlayer(true, true, entry.mini, false, false))
            }
        }
    }

    @Test fun browserAndMiniUseTheSameCurveAndBackReversesAnOpeningInPlace() = runBlocking {
        withTimeout(5_000) {
            val frames = Channel<Long>()
            val clock = object : MonotonicFrameClock {
                override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R = onFrame(frames.receive())
            }
            suspend fun frame(milliseconds: Long) {
                frames.send(milliseconds * 1_000_000)
                yield()
            }
            val targets = mutableListOf<Boolean>()
            val player = PlayerExpansion(false, true, 1f, this + clock) { targets.add(it) }
            player.request(true, PlayerOpenOrigin.BROWSER)
            assertTrue(player.moving && player.openingFromBrowser)
            assertEquals(0f, player.progress, 0f)
            frame(0)
            frame(90)
            val opening = player.progress
            assertTrue(opening > 0f && opening < 1f)
            player.request(false)
            assertTrue(player.openingFromBrowser)
            assertEquals(opening, player.progress, 0f)
            frame(100)
            frame(150)
            assertTrue(player.progress > 0f && player.progress < opening)
            frame(600)
            assertFalse(player.moving || player.openingFromBrowser)
            assertEquals(0f, player.progress, 0f)
            player.request(true)
            assertFalse(player.openingFromBrowser)
            frame(700)
            frame(790)
            assertEquals(opening, player.progress, .001f)
            frame(1200)
            assertEquals(1f, player.progress, 0f)
            assertFalse(player.moving)
            assertEquals(listOf(true, false, true), targets)
        }
    }

    @Test fun restorationAndDisabledMotionDoNotReplayASongTap() = runBlocking {
        val restored = PlayerExpansion(true, true, 1f, this) { error("Unexpected navigation") }
        assertEquals(1f, restored.progress, 0f)
        assertFalse(restored.moving || restored.openingFromBrowser)
        val targets = mutableListOf<Boolean>()
        val player = PlayerExpansion(false, false, 1f, this) { targets.add(it) }
        player.request(true, PlayerOpenOrigin.BROWSER)
        assertEquals(1f, player.progress, 0f)
        assertFalse(player.moving || player.openingFromBrowser)
        player.request(false)
        assertEquals(0f, player.progress, 0f)
        assertEquals(listOf(true, false), targets)
    }

    @Test fun aHiddenMiniUsesTheSameCoverAnchorAboveTheBottomBar() {
        val compact = playerCapsule(400f, 800f, 1f, 24f, 48f, 0f)
        assertEquals(Rect(22f, 658f, 60f, 696f), compact.compactArtwork(1f, rtl = false))
        assertEquals(Rect(340f, 658f, 378f, 696f), compact.compactArtwork(1f, rtl = true))
        val landscape = playerCapsule(1600f, 800f, 2f, 0f, 0f, 0f)
        assertEquals(Rect(44f, 660f, 120f, 736f), landscape.compactArtwork(2f, rtl = false))
    }

    @Test fun dragMovesTheTopOnePixelPerPixelAndReversesWithoutChangingPage() = runBlocking {
        val requests = mutableListOf<Boolean>()
        val player = PlayerExpansion(false, true, 2f, this) { requests.add(it) }
        player.travelPx = playerCapsule(800f, 1600f, 2f, 48f, 96f, 0f).top
        assertTrue(player.start())
        assertFalse(player.start())
        player.move(-320f)
        assertEquals(976f, player.top, .01f)
        player.move(-480f)
        assertEquals(496f, player.top, .01f)
        player.move(480f)
        assertEquals(976f, player.top, .01f)
        assertTrue(requests.isEmpty())
        player.move(500f)
        player.end(null)
        assertEquals(0f, player.progress, 0f)
        assertFalse(player.moving)
        assertTrue(requests.isEmpty())
    }

    @Test fun metadataTracksTheArtworkEdgesInBothDirections() = runBlocking {
        val player = PlayerExpansion(false, true, 1f, this) {}
        player.miniArtwork = Rect(22f, 658f, 60f, 696f)
        player.fullArtwork = Rect(103f, 160f, 297f, 354f)
        player.travelPx = 648f
        assertTrue(player.start())
        for (step in 1..100) {
            player.move(-6.48f)
            val frame = player.artworkFrame
            if (miniContentAlpha(player.progress) > 0f) {
                assertTrue(70f + player.miniTextOffset > frame.right)
            }
            if (fullContentAlpha(player.progress) > 0f) {
                assertTrue(145f + player.headerOffset < frame.top)
            }
        }
        player.end(0f)
        assertEquals(1f, player.progress, .001f)
    }

    @Test fun halfOpenCardHidesNavigationAndClippedToolbarIcons() = runBlocking {
        val player = PlayerExpansion(false, true, 1.75f, this) {}
        player.miniArtwork = Rect(39f, 1351f, 106f, 1418f)
        player.fullArtwork = Rect(80f, 357f, 640f, 917f)
        player.travelPx = 1334f
        assertTrue(player.start())
        player.move(-478f)
        assertEquals(0f, miniContentAlpha(player.progress), 0f)
        player.move(-344f)
        assertTrue(fullContentAlpha(player.progress) > 0f)
        assertEquals(0f, player.toolbarAlpha, 0f)
        player.move(-512f)
        player.end(0f)
        assertEquals(1f, player.toolbarAlpha, .001f)
    }

    @Test fun slowReleaseUsesDistanceFlickUsesDirectionAndCancellationKeepsOrigin() {
        assertFalse(playerReleaseTarget(.48f, -80f, false))
        assertTrue(playerReleaseTarget(.51f, 120f, true))
        assertTrue(playerReleaseTarget(.12f, -910f, false))
        assertFalse(playerReleaseTarget(.80f, 1000f, true))
        assertFalse(playerReleaseTarget(.87f, null, false))
        assertTrue(playerReleaseTarget(.13f, null, true))
    }

    @Test fun disabledMotionStillCommitsOnReleaseWithoutAnimating() = runBlocking {
        val requests = mutableListOf<Boolean>()
        val player = PlayerExpansion(false, false, 2f, this) { requests.add(it) }
        player.travelPx = 1200f
        assertTrue(player.start())
        player.move(-840f)
        assertEquals(0f, player.progress, 0f)
        player.end(0f)
        assertEquals(1f, player.progress, 0f)
        assertTrue(player.start())
        player.move(100f)
        player.end(1600f)
        assertEquals(listOf(true, false), requests)
        assertEquals(0f, player.progress, 0f)
        assertFalse(player.moving)
    }

    @Test fun singleCoverGrowsEarlyWhileMetadataAndControlsNeverOverlap() {
        val mini = Rect(22f, 658f, 60f, 696f)
        val full = Rect(40f, 160f, 360f, 480f)
        assertEquals(mini, playerArtworkFrame(mini, full, 0f))
        assertEquals(full, playerArtworkFrame(mini, full, 1f))
        assertEquals(249.5f, playerArtworkFrame(mini, full, .5f).width, .01f)
        var previousSide = mini.width
        for (i in 0..100) {
            val p = i / 100f
            val cover = playerArtworkFrame(mini, full, p)
            val card = playerCapsule(400f, 800f, 1f, 24f, 48f, p)
            assertTrue(cover.width >= previousSide)
            assertEquals(cover.width, cover.height, .001f)
            assertTrue(cover.left >= card.left && cover.right <= card.right)
            assertTrue(cover.top >= card.top && cover.bottom <= card.bottom)
            assertEquals(0f, miniContentAlpha(p) * fullContentAlpha(p), 0f)
            previousSide = cover.width
        }
    }

    @Test fun singleMovingOutlineReplacesMiniGlassUntilTheDragSettles() {
        val transition = listOf(
            java.io.File("src/main/java/com/lucent/player/GreenMusicPlayerTransition.kt"),
            java.io.File("app/src/main/java/com/lucent/player/GreenMusicPlayerTransition.kt"),
        ).first { it.isFile }.readText()
        val mini = listOf(
            java.io.File("src/main/java/com/lucent/player/GreenMusicPlayerUi.kt"),
            java.io.File("app/src/main/java/com/lucent/player/GreenMusicPlayerUi.kt"),
        ).first { it.isFile }.readText()
            .substringAfter("internal fun GreenMusicMiniPlayer(")
            .substringBefore("/** Glyph boxes")
        assertTrue(transition.contains("renderGlassBackground = !moving"))
        assertTrue(transition.contains("if (!moving) drawContent()"))
        assertTrue(transition.contains("player.miniArtwork = Rect("))
        assertTrue(mini.contains("val glassDecoration = if (renderGlassBackground)"))
        assertTrue(mini.contains("Modifier.miniPlayerGlassBackground(glassTokens)"))
        assertTrue(mini.contains("}.then(glassDecoration)"))
    }

    @Test fun cornerKeepsRoundShapeAfterTopHasAlreadyExpanded() {
        // Top geometry is allowed to fill the screen first. Slower horizontal
        // expansion and corner unfold keep the leading rounded edge visible.
        val frame = capsuleFillGeometry(
            width = 400f, height = 800f, density = 1f,
            navBottomPx = 24f, liftPx = 0f,
            head = 1f, foot = .5f, sides = .25f, corners = .25f,
        )
        assertEquals(0f, frame.top, .01f)
        assertEquals(9f, frame.left, .01f)
        assertEquals(18f, frame.radius, .01f)
        assertTrue(frame.bottom < 800f)
    }

    @Test fun referenceMotionExposesTheCoverBeforeTheFullControls() {
        assertEquals(1f, miniContentAlpha(0f), 0f)
        assertEquals(0f, playerTintAlpha(0f), 0f)
        assertTrue(miniContentAlpha(.09f) in .45f..0.55f)
        assertEquals(1f, playerTintAlpha(.25f), 0f)
        assertEquals(0f, miniContentAlpha(.25f), 0f)
        assertEquals(0f, fullContentAlpha(.5f), 0f)
        assertTrue(fullContentAlpha(.68f) in .4f..0.6f)
        assertEquals(1f, fullContentAlpha(.88f), 0f)
        assertEquals(24f, playerCapsule(400f, 800f, 1f, 24f, 0f, .75f).radius, .01f)
        assertEquals(0f, playerCapsule(400f, 800f, 1f, 24f, 0f, 1f).radius, .01f)
    }

    @Test fun fullscreenCapsuleUsesOnlyCheapDrawPhaseWorkNotResizedGpuLens() {
        val source = listOf(
            java.io.File("src/main/java/com/lucent/player/GreenMusicPlayerTransition.kt"),
            java.io.File("app/src/main/java/com/lucent/player/GreenMusicPlayerTransition.kt"),
        ).first { it.isFile }.readText()
        assertTrue(source.contains("val p = player.progress"))
        assertTrue(source.contains(".drawWithContent {"))
        assertTrue(source.contains("clipPath(outline)"))
        assertTrue(source.contains("lerp("))
        assertTrue(source.contains("renderGlassBackground = !moving"))
        assertFalse("Never rebuild a variable-size GPU lens on the UI thread",
            source.contains("reviewMorphingPlayerBackdrop("))
        assertFalse(source.contains("lensBounds"))
        assertFalse(source.contains(".size(lensWidth, lensHeight)"))
    }

    @Test fun aboutPageOnlyPresentsLucentUiInDesignAndTechnology() {
        val about = listOf(
            java.io.File("src/main/java/com/lucent/player/AboutLucentPlayerPage.kt"),
            java.io.File("app/src/main/java/com/lucent/player/AboutLucentPlayerPage.kt"),
        ).first { it.isFile }.readText()
        val section = about.substringAfter("LucentSection(\"界面与技术\")")
        assertTrue(section.contains("title = \"LucentUI\""))
        assertFalse(section.contains("GreenMusic 风格"))
        assertFalse(section.contains("LucentRow(\"音频播放\""))
    }

    @Test fun glassLensRemainsOnlyOnTheStableMiniPlayer() {
        val transition = listOf(
            java.io.File("src/main/java/com/lucent/player/GreenMusicPlayerTransition.kt"),
            java.io.File("app/src/main/java/com/lucent/player/GreenMusicPlayerTransition.kt"),
        ).first { it.isFile }.readText()
        val mini = listOf(
            java.io.File("src/main/java/com/lucent/player/ReviewMiniPlayerBackdrop.kt"),
            java.io.File("app/src/main/java/com/lucent/player/ReviewMiniPlayerBackdrop.kt"),
        ).first { it.isFile }.readText()
        assertFalse(transition.contains("val movingBoundaryShape = GenericShape"))
        assertFalse(transition.contains("val lensShape = RoundedCornerShape(lensRadius)"))
        assertTrue(mini.contains("shape = { RoundedCornerShape(24.dp) }"))
        assertTrue(mini.contains("lens(24.dp.toPx(), 24.dp.toPx())"))
    }

    @Test fun capsuleFillStartsAtExactMiniPlayerPosition() {
        // A 400x800dp window, 24dp navigation inset, and a 58dp mini bar.
        val bounds = capsuleFillGeometry(
            width = 400f, height = 800f, density = 1f,
            navBottomPx = 24f, liftPx = 0f,
            head = 0f, foot = 0f, sides = 0f,
        )
        assertEquals(12f, bounds.left, .01f)
        assertEquals(388f, bounds.right, .01f)
        assertEquals(696f, bounds.top, .01f)
        assertEquals(754f, bounds.bottom, .01f)
        assertEquals(24f, bounds.radius, .01f)
    }

    @Test fun capsuleFillReachesFullScreenWithoutShapeJump() {
        val full = capsuleFillGeometry(400f, 800f, 1f, 24f, 0f, 1f, 1f, 1f)
        assertEquals(0f, full.left, .01f)
        assertEquals(0f, full.top, .01f)
        assertEquals(400f, full.right, .01f)
        assertEquals(800f, full.bottom, .01f)
        assertEquals(0f, full.radius, .01f)
    }

    @Test fun capsuleHeadHasLongerDistanceThanTheFootAndHonorsSelectionLift() {
        val start = capsuleFillGeometry(400f, 800f, 1f, 24f, 48f, 0f, 0f, 0f)
        val partial = capsuleFillGeometry(400f, 800f, 1f, 24f, 48f, .5f, .5f, .5f)
        assertEquals(648f, start.top, .01f)
        assertEquals(706f, start.bottom, .01f)
        assertTrue(start.top - partial.top > partial.bottom - start.bottom)
        assertEquals(6f, partial.left, .01f)
        assertEquals(12f, partial.radius, .01f)
        assertTrue(partial.top > 0f)
        assertTrue(partial.bottom < 800f)
    }

    @Test fun capsuleMorphUsesClipInsteadOfIndependentFullscreenSlide() {
        val src = listOf(
            java.io.File("src/main/java/com/lucent/player/GreenMusicPlayerTransition.kt"),
            java.io.File("app/src/main/java/com/lucent/player/GreenMusicPlayerTransition.kt"),
        ).first { it.isFile }.readText()
        assertTrue(src.contains("clipPath(outline)"))
        assertTrue(src.contains("val frame = playerCapsule("))
        val full = src.substringAfter("if (fullTarget || moving)")
            .substringBefore("AnimatedVisibility(")
        assertFalse(full.contains("slideInVertically("))
        assertFalse(full.contains("slideOutVertically("))
    }

    @Test fun miniCanReopenImmediatelyWhileFullscreenStillExiting() {
        // The fullscreen hit-test layer is still mounted during its 300ms exit.
        // Our transparent topmost destination hit region must work immediately.
        assertTrue(canInterruptMusicCollapse(
            available = true, hasTrack = true, miniEnabled = true,
            expanded = false, fullscreenStillPresent = true,
        ))
    }

    @Test fun destinationInterceptorStopsWhenTransitionIsComplete() {
        // The mini-player's own clickable takes over after exit completes.
        assertFalse(canInterruptMusicCollapse(
            available = true, hasTrack = true, miniEnabled = true,
            expanded = false, fullscreenStillPresent = false,
        ))
    }

    @Test fun doNotStealTouchesFromFullscreenOrUnavailablePlayback() {
        assertFalse(canInterruptMusicCollapse(true, true, true, true, true))
        assertFalse(canInterruptMusicCollapse(false, true, true, false, true))
        assertFalse(canInterruptMusicCollapse(true, false, true, false, true))
        assertFalse(canInterruptMusicCollapse(true, true, false, false, true))
    }
}
