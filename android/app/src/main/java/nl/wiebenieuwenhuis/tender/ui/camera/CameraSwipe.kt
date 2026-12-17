package nl.wiebenieuwenhuis.tender.ui.camera

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Swiping sideways on a camera's live picture goes to the previous or next camera, like paging
 * (as on iOS): the picture follows the finger and the next camera's latest frame slides in beside
 * it. Swiping left brings in the next camera, swiping right the previous one, in Live's order
 * (the group shown there), around the end to the other end, as the arrow keys do.
 * Not while the picture is zoomed in (a drag pans it then), PTZ is open or on a TV. The system's
 * back gesture at the screen edges keeps working: Android takes those touches first.
 */
data class CameraSwipe(val previous: String, val next: String, val onSwitch: (Int) -> Unit)

/**
 * One finger moving sideways: `onMove` with its horizontal travel, then `onEnd` with that travel
 * and its speed (px/s) once it lifts. A drag that starts mostly up or down, a second finger (a
 * pinch) or a drag that a zoomed picture pans is left alone; one cut short ends with speed 0 and
 * `released` false.
 */
suspend fun PointerInputScope.detectSideways(onMove: (Float) -> Unit, onEnd: (dx: Float, velocity: Float, released: Boolean) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
        var sideways: Boolean? = null
        var dx = 0f
        var dy = 0f
        var released = false
        try {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (event.changes.count { it.pressed } > 1) break
                // Lifting after a pause is no fling: the tracker needs the lift to see the pause.
                if (!change.pressed) { tracker.addPosition(change.uptimeMillis, change.position); released = true; break }
                // The zoomed picture's pan took it.
                if (sideways != true && change.isConsumed) break
                val d = change.positionChangeIgnoreConsumed()
                dx += d.x; dy += d.y
                tracker.addPosition(change.uptimeMillis, change.position)
                if (sideways == null && hypot(dx, dy) > viewConfiguration.touchSlop) {
                    sideways = abs(dx) > abs(dy) * 1.2f
                    if (sideways == false) break
                }
                if (sideways == true) {
                    change.consume()
                    onMove(dx)
                }
            }
        } finally {
            if (sideways == true) onEnd(dx, if (released) tracker.calculateVelocity().x else 0f, released)
        }
    }
}
