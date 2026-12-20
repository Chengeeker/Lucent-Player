package com.lucent.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.LocalLucentStyle
import dev.chengeeker.lucent.review.hapticClick

internal fun shouldShowMiniPlayer(
    available: Boolean, hasTrack: Boolean, miniEnabled: Boolean,
    expanded: Boolean, dismissed: Boolean, songOpen: PlayerOpenOrigin? = null,
): Boolean = available && hasTrack && miniEnabled && !expanded && !dismissed &&
    (songOpen == null || songOpen == PlayerOpenOrigin.MINI)

/** One coordinated timeline: only the MINI moves; action bar only fades. */
internal object MiniSelectionMotionTiming {
    const val MINI_RISE_MS = 160
    const val BAR_FADE_IN_DELAY_MS = 120
    const val BAR_FADE_IN_MS = 105
    const val BAR_FADE_OUT_MS = 90
    const val MINI_LOWER_DELAY_MS = 100
    const val MINI_LOWER_MS = 160
}

/**
 * This is an ABSOLUTE mini destination, shared by mini, fullscreen return
 * and the interruption hit target. Do not derive it from AnimatedVisibility:
 * while fullscreen is open, the mini is hidden but its destination must still
 * be at the selected/raised position.
 */
internal val miniPlayerBottomClearance = 16.dp

/** Additional displacement while the selection bottom bar is present. */
internal fun miniSelectionLift(
    selecting: Boolean, miniAvailable: Boolean, navigationInset: Boolean,
): androidx.compose.ui.unit.Dp =
    if (!selecting || !miniAvailable) 0.dp
    else if (navigationInset) 48.dp else 56.dp

/** Bottom position in dp relative to the system navigation safe area. */
internal fun miniPlayerAnchorBottom(
    selecting: Boolean, miniAvailable: Boolean, navigationInset: Boolean,
): androidx.compose.ui.unit.Dp =
    miniPlayerBottomClearance + miniSelectionLift(selecting, miniAvailable, navigationInset)

internal fun canInterruptMusicCollapse(
    available: Boolean,
    hasTrack: Boolean,
    miniEnabled: Boolean,
    expanded: Boolean,
    fullscreenStillPresent: Boolean,
): Boolean = available && hasTrack && miniEnabled && !expanded && fullscreenStillPresent

/**
 * Pixel-perfect bounds of the morphing playback background. The starting
 * rectangle is the ACTUAL 24dp-radius mini Surface (not its padded wrapper):
 *
 * bottom = screenBottom - navBar - 16dp clearance - selectionLift - 6dp
 * top    = bottom - 58dp
 *
 * The top edge travels almost a full screen, while the bottom has only a
 * short distance to grow. Separate coordinated easing keeps them natural.
 */
internal data class CapsuleFillGeometry(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val radius: Float,
)

internal fun capsuleFillGeometry(
    width: Float, height: Float, density: Float,
    navBottomPx: Float, liftPx: Float,
    head: Float, foot: Float, sides: Float, corners: Float = head,
): CapsuleFillGeometry {
    val safeWidth = width.coerceAtLeast(1f)
    val safeHeight = height.coerceAtLeast(1f)
    val miniBottom = (safeHeight - navBottomPx - liftPx - 22f * density)
        .coerceIn(0f, safeHeight)
    val miniTop = (miniBottom - miniPlayerCompactRowHeight.value * density)
        .coerceAtLeast(0f)
    val h = head.coerceIn(0f, 1f)
    val f = foot.coerceIn(0f, 1f)
    val t = sides.coerceIn(0f, 1f)
    val margin = (12f * density).coerceAtMost(safeWidth * .45f)
    return CapsuleFillGeometry(
        left = margin * (1f - t),
        top = miniTop * (1f - h),
        right = safeWidth - margin * (1f - t),
        bottom = miniBottom + (safeHeight - miniBottom) * f,
        radius = 24f * density * (1f - corners.coerceIn(0f, 1f)),
    )
}

/** Keep the rounded leading edge until the card reaches the top inset. */
internal fun playerCapsule(
    width: Float, height: Float, density: Float, navPx: Float, liftPx: Float, progress: Float,
    songCard: SongCardOrigin? = null,
): CapsuleFillGeometry {
    val p = progress.coerceIn(0f, 1f)
    val corners = ((p - .88f) / .12f).coerceIn(0f, 1f)
    if (songCard != null) {
        val bounds = androidx.compose.ui.geometry.lerp(songCard.card, Rect(0f, 0f, width, height), p)
        val radius = minOf(songCard.cardRadius * (1f - corners), bounds.width / 2f, bounds.height / 2f)
        return CapsuleFillGeometry(bounds.left, bounds.top, bounds.right, bounds.bottom, radius)
    }
    return capsuleFillGeometry(
        width, height, density, navPx, liftPx,
        head = p, foot = p, sides = p, corners = corners,
    )
}

/** Match the compact row's 38 dp cover with its 10 dp inset, without mounting a
 * second player just to measure a source that was never on screen. */
internal fun CapsuleFillGeometry.compactArtwork(density: Float, rtl: Boolean): Rect {
    val side = minOf(38f * density, bottom - top, right - left)
    val inset = minOf(10f * density, (right - left - side) / 2f)
    val x = if (rtl) right - inset - side else left + inset
    val y = (top + bottom - side) / 2f
    return Rect(x, y, x + side, y + side)
}

@Composable
internal fun GreenMusicPlayerTransition(
    music: LucentPlayerMusicPlayback,
    prefs: AlbumPreferences,
    expanded: Boolean,
    songOpen: PlayerOpenOrigin?,
    available: Boolean,
    miniDismissed: Boolean,
    bottomBarVisible: Boolean,
    bottomBar: @Composable () -> Unit,
    revealFromBottom: Boolean,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    onDismissMini: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by music.state.collectAsState()
    val hasTrack = state.current != null
    val scheme = rememberPlayerScheme(state.current)
    val motion = LocalLucentStyle.current.motion
    val miniTarget = shouldShowMiniPlayer(
        available, hasTrack, prefs.musicMiniPlayer, expanded, miniDismissed, songOpen,
    )
    val enabled = available && hasTrack
    val fullTarget = enabled && expanded
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val expand by rememberUpdatedState(onExpand)
    val collapse by rememberUpdatedState(onCollapse)
    // The activity handles rotation itself. Settle at the target instead of
    // carrying a tapped row's portrait coordinates into the landscape layout.
    val orientation = LocalConfiguration.current.orientation
    val player = remember(enabled, motion, density.density, orientation) {
        PlayerExpansion(fullTarget, motion && enabled, density.density, scope) { open ->
            if (open) expand() else collapse()
        }
    }
    DisposableEffect(player) { onDispose { player.dispose() } }
    // The first track creates a collapsed controller. Request expansion only after
    // that controller exists, just as when the user taps an existing compact card.
    LaunchedEffect(player, songOpen) {
        if (enabled && songOpen != null && !fullTarget) player.request(true, songOpen)
    }
    // The same instance owns the pointer stream even as the other endpoint mounts.
    val moving = enabled && player.moving
    val cardFlight = songOpen is SongCardOrigin || player.songCard != null
    val withoutMini = player.openingFromBrowser || !prefs.musicMiniPlayer || miniDismissed
    val ease = remember { CubicBezierEasing(.215f, .61f, .355f, 1f) }
    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() > 0.dp
    // Keep this position stable throughout expansion and return. Previously it
    // became zero while fullscreen was visible, so shared elements flew to the
    // selection action bar instead of the raised mini-player.
    // Track the destination even before the first song. Otherwise a quick
    // reversal lands on a compact row that is still rising from under the bar.
    val liftTarget = miniSelectionLift(bottomBarVisible, prefs.musicMiniPlayer, inset)
    val lift by animateDpAsState(
        targetValue = liftTarget,
        animationSpec = if (!motion) tween(0) else if (bottomBarVisible)
            tween(MiniSelectionMotionTiming.MINI_RISE_MS, easing = ease)
        else tween(
            MiniSelectionMotionTiming.MINI_LOWER_MS,
            delayMillis = MiniSelectionMotionTiming.MINI_LOWER_DELAY_MS,
            easing = ease,
        ),
        label = "mini-lifts-for-bottom-bar",
    )
    val enterMini = if (!motion || moving) EnterTransition.None
        else if (revealFromBottom) slideInVertically(tween(300, easing = ease)) { height ->
            height + with(density) { liftTarget.roundToPx() }
        } + fadeIn(tween(200, easing = ease))
        else fadeIn(tween(260, easing = ease))
    val exitMini = if (motion && !fullTarget && !cardFlight) fadeOut(tween(160)) +
        slideOutVertically(tween(220, easing = ease)) { if (miniDismissed) it else 0 }
        else ExitTransition.None
    val reopen by rememberUpdatedState(hapticClick { player.request(true) })
    val fillBackground = scheme.surface
    val miniTokens = rememberMiniPlayerGlassTokens()
    val navPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    // A player without a visible mini still opens above the bottom bar.
    val sourceLift = if (withoutMini) miniSelectionLift(bottomBarVisible, true, inset) else lift
    val liftPx = with(density) { sourceLift.toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val pixelDensity = density.density
    val outline = remember { Path() }

    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val compact = playerCapsule(width, height, pixelDensity, navPx, liftPx, 0f)
        SideEffect {
            player.travelPx = compact.top
            if (moving && withoutMini && !cardFlight) player.miniArtwork = compact.compactArtwork(pixelDensity, rtl)
        }
        // Fade before the moving lower edge can bisect the navigation icons.
        // Mount on the reverse drag too, even before the page change commits.
        if (!fullTarget || moving) {
            Box(Modifier.align(Alignment.BottomCenter)
                .then(if (moving) Modifier.clearAndSetSemantics { } else Modifier)
                .graphicsLayer { alpha = miniContentAlpha(player.progress) }
            ) { bottomBar() }
        }
        // Draw one outline over a fixed full-size layout. Only drawing and layer
        // transforms read per-frame progress, never the artwork decoder or GPU lens.
        if (fullTarget || moving) {
            // A gap between player controls must not activate a row in the library below.
            // Keep this sibling behind the player so its own gestures still win hit testing.
            if (fullTarget) Box(Modifier.matchParentSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            })
            GreenMusicPlayerScreen(
                music, prefs, state, scheme, onBack = { player.request(false) }, expanded = fullTarget,
                player = player,
                modifier = Modifier.fillMaxSize()
                    .then(if (moving) Modifier.clearAndSetSemantics { } else Modifier)
                    .then(if (moving && withoutMini) Modifier.graphicsLayer { alpha = playerTintAlpha(player.progress) } else Modifier)
                    .drawWithContent {
                        val p = player.progress
                        if (p == 1f) {
                            drawContent()
                        } else {
                            val frame = playerCapsule(size.width, size.height, pixelDensity, navPx, liftPx, p, player.songCard)
                            outline.reset()
                            outline.addRoundRect(RoundRect(
                                Rect(frame.left, frame.top, frame.right, frame.bottom),
                                CornerRadius(frame.radius, frame.radius),
                            ))
                            clipPath(outline) {
                                drawRect(androidx.compose.ui.graphics.lerp(
                                    miniTokens.fill, fillBackground, playerTintAlpha(p),
                                ))
                                this@drawWithContent.drawContent()
                            }
                        }
                    },
            )
        }
        AnimatedVisibility(
            visible = !cardFlight && (miniTarget || (moving && !withoutMini)),
            modifier = Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = miniPlayerBottomClearance)
                .offset(y = -lift),
            enter = enterMini,
            exit = exitMini,
        ) {
            GreenMusicMiniPlayer(
                music, { player.request(true) }, onDismissMini, prefs,
                modifier = Modifier.fillMaxWidth()
                    .then(if (moving) Modifier.clearAndSetSemantics { } else Modifier)
                    .drawWithContent {
                        // The observer and both measured anchors stay in window coordinates.
                        if (cardFlight) return@drawWithContent
                        translate(top = -player.travelPx * player.progress) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    .graphicsLayer { alpha = miniContentAlpha(player.progress) },
                artworkModifier = Modifier.onGloballyPositioned {
                    if (!cardFlight) player.miniArtwork = Rect(it.positionInRoot(), it.size.toSize())
                }.drawWithContent { if (!moving) drawContent() },
                metadataModifier = Modifier.graphicsLayer { translationX = player.miniTextOffset },
                renderGlassBackground = !moving,
                drag = player,
            )
        }

        if (moving) {
            // New pointers cannot hit invisible controls or the library underneath.
            // The pointer that began this gesture retains its original hit path.
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    if (player.isDragging) player.end(null)
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            })
            BackHandler { player.request(false) }
        }
        if (canInterruptMusicCollapse(
                available, hasTrack, prefs.musicMiniPlayer && !miniDismissed, expanded,
                moving && !player.isDragging && !cardFlight,
            )
        ) {
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = miniPlayerBottomClearance)
                    .offset(y = -lift)
                    .fillMaxWidth()
                    .height(miniPlayerCompactRowHeight + 10.dp)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(false, PointerEventPass.Initial).consume()
                            reopen()
                        }
                    }
                    .semantics {
                        role = Role.Button
                        contentDescription = "立即重新展开音乐播放器"
                        onClick { reopen(); true }
                    },
            )
        }
    }
}
