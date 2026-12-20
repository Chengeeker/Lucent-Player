// Adapted from Review, Copyright 2026 Chengeeker, MIT.
package dev.chengeeker.lucent.review

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner

class ReviewRoute(val key:Long,val name:String) { var backProgress by mutableStateOf<Float?>(null) }
val LocalReviewRoute = staticCompositionLocalOf<ReviewRoute?> { null }

private class PageLifecycle : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this)
}

@Composable
fun PageStack(routes: List<ReviewRoute>, content: @Composable (ReviewRoute) -> Unit) {
    val motion = dev.chengeeker.lucent.LocalLucentStyle.current.motion
    val mounted = remember(routes.firstOrNull()?.key) { mutableStateListOf<ReviewRoute>().apply { addAll(routes) } }
    val liveKeys = routes.map { it.key }
    SideEffect {
        if (!motion) mounted.removeAll { it.key !in liveKeys }
        routes.forEach { if (it !in mounted) mounted.add(it) }
    }
    val host = LocalLifecycleOwner.current
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    // A pushed route must participate in hit testing on the first recomposition,
    // without waiting for a second layout pass. Keep outgoing routes for their exit.
    val pages = if (motion) mounted.toList() + routes.filterNot { it in mounted } else routes
    Box(Modifier.fillMaxSize().clipToBounds()) {
        pages.forEach { route -> key(route.key) {
            val live = route.key in liveKeys
            val active = live && route.key == liveKeys.lastOrNull()
            val offset = remember { Animatable(if (!motion || route.name == "root") 0f else 1f) }
            val underneathOffset = remember { Animatable(0f) }
            val moving by remember { derivedStateOf { offset.value != 0f || underneathOffset.value != 0f } }
            val owner = remember { PageLifecycle() }
            val currentActive by rememberUpdatedState(active)
            DisposableEffect(host, owner) {
                fun sync() { owner.lifecycle.currentState = if (currentActive) host.lifecycle.currentState else minOf(host.lifecycle.currentState, Lifecycle.State.CREATED) }
                val observer = LifecycleEventObserver { _, _ -> sync() }
                host.lifecycle.addObserver(observer); sync()
                onDispose { host.lifecycle.removeObserver(observer); owner.lifecycle.currentState = Lifecycle.State.DESTROYED }
            }
            SideEffect { owner.lifecycle.currentState = if (active) host.lifecycle.currentState else minOf(host.lifecycle.currentState, Lifecycle.State.CREATED) }
            LaunchedEffect(live, route.backProgress, motion) {
                if (live && route.backProgress != null) offset.snapTo(route.backProgress!!.coerceIn(0f, 1f))
                else if (!motion) offset.snapTo(0f)
                else if (live) offset.animateTo(0f, tween(320, easing = CubicBezierEasing(.215f, .61f, .355f, 1f)))
                else { offset.animateTo(1f, tween(220, easing = CubicBezierEasing(.55f, .055f, .675f, .19f))); mounted.remove(route) }
            }
            // The previous screen also moves subtly into view on Back instead of
            // appearing fixed/instantly beneath the departing page.
            LaunchedEffect(active, live, motion) {
                val target = if (live && !active) -.08f else 0f
                if (!motion) underneathOffset.snapTo(target)
                else underneathOffset.animateTo(target, tween(280, easing = CubicBezierEasing(.215f, .61f, .355f, 1f)))
            }
            Box(Modifier.fillMaxSize().graphicsLayer { translationX = (offset.value + underneathOffset.value) * size.width * direction }
                .then(if (active) Modifier else Modifier.clearAndSetSemantics {})) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalPageActive provides active, LocalReviewRoute provides route) { content(route) }
                // Hit testing happens on down. A sibling above the content keeps a new
                // press off both moving pages, without taking over an existing gesture
                // or hiding the active page from accessibility. On pop the departing
                // page stays mounted above the newly active page until it slides out.
                if (!active || route.backProgress != null || (motion && (pages.lastOrNull() !== route || moving))) {
                    Box(Modifier.matchParentSize().pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) awaitPointerEvent().changes.forEach { it.consume() }
                        }
                    })
                }
            }
        } }
    }
}
