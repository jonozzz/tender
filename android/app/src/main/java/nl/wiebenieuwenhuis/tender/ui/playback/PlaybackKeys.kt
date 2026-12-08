package nl.wiebenieuwenhuis.tender.ui.playback

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import nl.wiebenieuwenhuis.tender.ui.components.Tv

/**
 * Playback with a keyboard, as in Frigate's player: left and right go back and forward 10 seconds,
 * down and up 1 second, Space plays and pauses, and M turns the sound off and on ([PlaybackSound]). Goes on the screen's root, which takes focus
 * when the screen opens ([rememberKeyFocus]). The keys reach it after the focused element, so a
 * text field keeps its own. Esc is Back (MainActivity), which leaves full screen or closes the
 * screen. The media keys (play/pause, fast forward, rewind) work everywhere.
 *
 * On a TV the arrows also have to reach the controls, so they act here only while the root
 * itself has focus (the controls are hidden or not entered): left and right seek 10 seconds,
 * OK plays and pauses, and up and down call [onShowControls], which shows the controls and moves
 * the focus into them. With a control focused the arrows move between the controls.
 */
@Composable
fun Modifier.playbackKeys(
    focus: FocusRequester,
    onSeek: (Double) -> Unit,
    onTogglePlay: () -> Unit,
    /** On a TV: up (true) or down (false) while the root has focus. */
    onShowControls: (up: Boolean) -> Unit = {},
): Modifier {
    var rootFocused by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { Tv.arrowsTaken = false } }
    return onFocusChanged { rootFocused = it.isFocused; if (Tv.isTv) Tv.arrowsTaken = it.isFocused }
        .onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown || e.isCtrlPressed || e.isMetaPressed || e.isAltPressed) return@onKeyEvent false
            val first = e.nativeKeyEvent.repeatCount == 0
            when (e.key) {
                Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> { if (first) onTogglePlay(); return@onKeyEvent true }
                Key.MediaFastForward -> { onSeek(10.0); return@onKeyEvent true }
                Key.MediaRewind -> { onSeek(-10.0); return@onKeyEvent true }
            }
            if (Tv.isTv) {
                if (!rootFocused) return@onKeyEvent false
                return@onKeyEvent when (e.key) {
                    // Held down, the steps grow: 10 s, then 30 s, then a minute.
                    Key.DirectionLeft -> { onSeek(-10.0 * holdFactor(e.nativeKeyEvent.repeatCount)); true }
                    Key.DirectionRight -> { onSeek(10.0 * holdFactor(e.nativeKeyEvent.repeatCount)); true }
                    Key.DirectionUp -> { if (first) onShowControls(true); true }
                    Key.DirectionDown -> { if (first) onShowControls(false); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar -> { if (first) onTogglePlay(); true }
                    else -> false
                }
            }
            when (e.key) {
                Key.DirectionLeft -> { onSeek(-10.0); true }
                Key.DirectionRight -> { onSeek(10.0); true }
                Key.DirectionDown -> { onSeek(-1.0); true }
                Key.DirectionUp -> { onSeek(1.0); true }
                // Held down: once, not on and off.
                Key.Spacebar -> { if (first) onTogglePlay(); true }
                Key.M -> { if (first) PlaybackSound.toggle(); true }
                else -> false
            }
        }.focusRequester(focus).focusable()
}

private fun holdFactor(repeat: Int): Double = when { repeat > 24 -> 6.0; repeat > 8 -> 3.0; else -> 1.0 }

/** Focus for [playbackKeys], taken when the screen opens. */
@Composable
fun rememberKeyFocus(): FocusRequester {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    return focus
}
