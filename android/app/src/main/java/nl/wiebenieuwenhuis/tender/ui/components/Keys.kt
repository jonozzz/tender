package nl.wiebenieuwenhuis.tender.ui.components

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type

/**
 * Esc closes a bottom sheet, as Back does. A sheet is a window of its own, so the Esc that
 * MainActivity turns into Back never reaches it, and the sheet does not take Esc for Back itself.
 * Goes on the sheet's content, which takes focus when the sheet opens; a text field in it that
 * has focus passes Esc on to here. `onClose` is what the sheet's onDismissRequest does.
 */
@Composable
fun Modifier.closeOnEscape(onClose: () -> Unit): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    return onKeyEvent { e ->
        if (e.key != Key.Escape) return@onKeyEvent false
        if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) onClose()
        true
    }.focusRequester(focus).focusable()
}
