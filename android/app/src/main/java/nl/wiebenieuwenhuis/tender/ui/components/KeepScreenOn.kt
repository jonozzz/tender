package nl.wiebenieuwenhuis.tender.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView

/**
 * Keeps the screen from dimming and locking while this is composed and [on]: Live and a camera's live view with
 * "Keep screen on", and always on the TV's camera wall. Screens are counted, so the one coming in and the one leaving
 * do not undo each other. The flag only holds while the window is visible: in the background the phone times out as
 * it is set to.
 */
@Composable
fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on, view) {
        if (on) {
            ScreenAwake.screens++
            view.keepScreenOn = true
        }
        onDispose {
            if (on) {
                ScreenAwake.screens--
                if (ScreenAwake.screens <= 0) { ScreenAwake.screens = 0; view.keepScreenOn = false }
            }
        }
    }
}

private object ScreenAwake { var screens = 0 }
