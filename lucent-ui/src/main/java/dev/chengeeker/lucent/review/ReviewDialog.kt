// Adapted from Review, Copyright 2026 Chengeeker, MIT.
@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package dev.chengeeker.lucent.review

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

@Composable
fun ReviewDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) =
    ReviewDialogWindow(onDismissRequest, fitKeyboard = false, content = content)

@Composable
private fun ReviewDialogWindow(
    onDismissRequest: () -> Unit, fitKeyboard: Boolean, content: @Composable () -> Unit,
) {
    val configuration = LocalConfiguration.current
    Dialog(onDismissRequest, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = !fitKeyboard,
    )) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.apply {
                setWindowAnimations(dev.chengeeker.lucent.R.style.ReviewDialogAnimation)
                setDimAmount(.5f)
            }
        }
        val width = (configuration.screenWidthDp - 80).coerceIn(if (fitKeyboard) 288 else 1, 560).dp
        val height = (configuration.screenHeightDp - 48).coerceAtLeast(1).dp
        if (!fitKeyboard) {
            Box(Modifier.width(width).heightIn(max = height)) { content() }
        } else {
            // Let the editor body scroll within the visible area. Panning the entire dialog
            // to the cursor can otherwise put both confirmation buttons behind the IME.
            val dismiss by rememberUpdatedState(onDismissRequest)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
                Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 16.dp, vertical = 6.dp).width(width).heightIn(max = height)) {
                    content()
                }
            }
        }
    }
}

@Composable
fun ReviewAlertDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null, title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null, shape: Shape = RoundedCornerShape(28.dp),
    contentPadding: PaddingValues = PaddingValues(start = 24.dp, top = 16.dp, end = 24.dp, bottom = 24.dp),
    fitKeyboard: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    ReviewDialogWindow(onDismissRequest, fitKeyboard) {
        BoxWithConstraints {
            val short = fitKeyboard && maxHeight < 560.dp
            val compact = short && maxHeight < 212.dp
            val padding = if (short) PaddingValues(horizontal = 20.dp, vertical = 6.dp) else contentPadding
            // A horizontal phone with the IME open can have less than 120 dp above
            // the keyboard. Leave that height to the editor, without reparenting it.
            val inlineActions = compact && maxWidth >= 440.dp
            val actionWidth = maxWidth * .45f
            val buttons: @Composable () -> Unit = {
                dismissButton?.invoke()
                confirmButton()
            }
            val body: @Composable () -> Unit = {
                Column {
                    if (title != null && !compact) Box(Modifier.padding(
                        start = 24.dp, top = if (short) 10.dp else 24.dp, end = 24.dp,
                        bottom = if (text == null) 20.dp else 0.dp,
                    )) {
                        ProvideTextStyle(MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp, fontWeight = reviewWeight(FontWeight.Bold), color = colors.onSurface), title)
                    }
                    if (text != null) Box(Modifier.weight(1f, fill = false).padding(padding)) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, color = colors.onSurfaceVariant), text)
                    }
                    if (!inlineActions) {
                        val side = if (short) 16.dp else 24.dp
                        FlowRow(
                            Modifier.fillMaxWidth().padding(start = side, end = side, bottom = if (short) 4.dp else 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) { buttons() }
                    }
                }
            }
            Surface(shape = shape, color = colors.surfaceContainerHigh) {
                if (!fitKeyboard) body() else Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) { body() }
                    if (inlineActions) {
                        FlowRow(
                            Modifier.widthIn(max = actionWidth).padding(end = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) { buttons() }
                    }
                }
            }
        }
    }
}
