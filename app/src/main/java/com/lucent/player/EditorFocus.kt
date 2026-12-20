package com.lucent.player

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import dev.chengeeker.lucent.review.ReviewAlertDialog
import dev.chengeeker.lucent.review.hapticClick
import kotlinx.coroutines.flow.first

/** Call inside the editor's own window. Dialogs may be composed before they can accept input. */
@Composable
internal fun rememberEditorFocus(
    request: Boolean = true, onRequested: () -> Unit = {},
): FocusRequester {
    val requester = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(requester, request) {
        if (!request) return@LaunchedEffect
        snapshotFlow { window.isWindowFocused }.first { it }
        requester.requestFocus()
        keyboard?.show()
        onRequested()
    }
    return requester
}

/** Only intercept an implicit dismissal. The editor's own Cancel button is explicit. */
@Composable
internal fun DiscardEditorDialog(keepEditing: () -> Unit, discard: () -> Unit) {
    ReviewAlertDialog(
        onDismissRequest = keepEditing,
        title = { Text("放弃未保存的修改？") },
        dismissButton = { TextButton(onClick = hapticClick(discard)) { Text("放弃修改") } },
        confirmButton = { TextButton(onClick = hapticClick(keepEditing)) { Text("继续编辑") } },
    )
}
