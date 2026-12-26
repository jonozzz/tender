package nl.wiebenieuwenhuis.tender.ui.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PtzSteeringTest {
    private val sent = mutableListOf<String>()
    private val steering = PtzSteering { sent += it }

    @Test fun stopsBeforeAnotherDirection() {
        steering.start(PtzCommand.Left)
        steering.start(PtzCommand.Left)
        steering.start(PtzCommand.Up)
        steering.stop()
        steering.stop()
        assertEquals(listOf("MOVE_LEFT", "STOP", "MOVE_UP", "STOP"), sent)
    }

    @Test fun onlyWhatTheCameraCan() {
        steering.start(PtzCommand.FocusIn)
        steering.features = listOf("zoom")
        steering.start(PtzCommand.Left)
        assertEquals(emptyList<String>(), sent)
        steering.start(PtzCommand.ZoomIn)
        steering.goTo("front door")
        assertEquals(listOf("ZOOM_IN", "STOP", "preset_front door"), sent)
    }

    @Test fun nearestDirection() {
        fun at(x: Float, y: Float, current: PtzCommand? = null) = PtzCommand.direction(x, y, 10f, current)
        assertNull(at(5f, -5f, PtzCommand.Up))
        assertEquals(PtzCommand.Right, at(50f, 20f))
        assertEquals(PtzCommand.Left, at(-50f, 20f))
        assertEquals(PtzCommand.Up, at(20f, -50f))
        assertEquals(PtzCommand.Down, at(20f, 50f))
        // Near the diagonal the direction that runs goes on.
        assertEquals(PtzCommand.Right, at(50f, 55f, PtzCommand.Right))
        assertEquals(PtzCommand.Down, at(55f, 50f, PtzCommand.Down))
        assertEquals(PtzCommand.Down, at(50f, 80f, PtzCommand.Right))
    }
}
