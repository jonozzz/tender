package nl.wiebenieuwenhuis.tender.ui.explore

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import nl.wiebenieuwenhuis.tender.app.Prefs
import kotlin.math.pow

/**
 * One step of a pinch, as in a photo viewer: zooms by `zoom` around the fingers' `centroid` (in the
 * box's pixels) and moves along with them by `pan`, so what was between the fingers stays there.
 * Keeps the content covering the box. For content drawn with `graphicsLayer` scale and translation
 * around its centre.
 *
 * `aspect`: the picture's shape when it is shown fitted in the box with black bars (a video). Panning
 * then stops at the picture's edges instead of the bars, and a picture zoomed past the bars fills the box.
 */
fun pinchStep(scale: Float, offset: Offset, centroid: Offset, pan: Offset, zoom: Float, size: IntSize, maxScale: Float,
              aspect: Float? = null, elastic: Boolean = false, hardLimit: Boolean = false): Pair<Float, Offset> {
    val limit = if (hardLimit) maxScale else zoomLimit(size, aspect, maxScale)
    // Elastic: a pinch may go smaller than the whole picture while the fingers are down; [SpringBack] returns it.
    val next = (scale * zoom).coerceIn(if (elastic) ELASTIC_MIN else 1f, limit)
    if (next <= 1f && !elastic) return 1f to Offset.Zero
    val c = centroid - Offset(size.width / 2f, size.height / 2f)
    val o = c - (c - pan - offset) * (next / scale)
    return next to clampOffset(o, next, size, aspect)
}

private const val ELASTIC_MIN = 0.7f
private const val ELASTIC_MAX = 1.5f
/** The largest zoom, as a multiple of the picture fitted to the box's height (600%). */
private const val ZOOM_OF_FILL = 6f

/** The largest zoom of a picture in a box: 600% of its filled size, at least `maxScale`. */
fun zoomLimit(size: IntSize, aspect: Float?, maxScale: Float): Float = maxOf(maxScale, fillScale(size, aspect) * ZOOM_OF_FILL)

/** The zooms a double tap goes through: the whole picture, filled (when that differs), then three more steps up to the largest. */
fun zoomSteps(size: IntSize, aspect: Float?, maxScale: Float): List<Float> {
    val fill = fillScale(size, aspect)
    val top = zoomLimit(size, aspect, maxScale)
    val base = if (fill > 1.05f) fill else 1f
    val steps = mutableListOf(1f)
    if (base > 1f) steps += base
    for (k in 1..3) steps += base * Math.pow((top / base).toDouble(), k / 3.0).toFloat()
    return steps
}

/**
 * A double tap at `at`: the next zoom step, around the tapped spot (the filled size stays centred),
 * and back to the whole picture after the largest.
 */
fun doubleTapZoom(scale: Float, offset: Offset, at: Offset, size: IntSize, aspect: Float?, maxScale: Float): Pair<Float, Offset> {
    val target = zoomSteps(size, aspect, maxScale).firstOrNull { it > scale * 1.05f } ?: return 1f to Offset.Zero
    val fill = fillScale(size, aspect)
    if (fill > 1.05f && kotlin.math.abs(target - fill) < 0.01f) return target to Offset.Zero
    return pinchStep(scale, offset, at, Offset.Zero, target / scale, size, zoomLimit(size, aspect, maxScale), aspect, hardLimit = true)
}

/**
 * A pinch that may go past its limits while the fingers are down (smaller than the whole
 * picture, or beyond the largest zoom) and springs back to them once they lift; any size
 * between the limits stays. It moves back around the point the fingers were on, so the picture
 * does not shift sideways.
 */
class SpringBack(private val scope: CoroutineScope, private val maxScale: Float) {
    private var job: Job? = null
    private var centroid = Offset.Zero

    private fun limit(size: IntSize, aspect: Float?) = zoomLimit(size, aspect, maxScale)

    fun cancel() { job?.cancel(); job = null }

    /** [pinchStep] for one move of the fingers. */
    fun pinch(scale: Float, offset: Offset, centroid: Offset, pan: Offset, zoom: Float, size: IntSize, aspect: Float? = null): Pair<Float, Offset> {
        job?.cancel()
        job = null
        this.centroid = centroid
        return pinchStep(scale, offset, centroid, pan, zoom, size, limit(size, aspect) * ELASTIC_MAX, aspect, elastic = true, hardLimit = true)
    }

    /** The fingers lifted; `apply` gets each frame of the way back. */
    fun end(scale: Float, offset: Offset, size: IntSize, aspect: Float?, apply: (Float, Offset) -> Unit) {
        val to = scale.coerceIn(1f, limit(size, aspect))
        if (to == scale) return
        val c = centroid - Offset(size.width / 2f, size.height / 2f)
        fun frame(s: Float) = apply(s, if (s <= 1f) Offset.Zero else clampOffset(c - (c - offset) * (s / scale), s, size, aspect))
        job = scope.launch {
            animate(scale, to, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { s, _ -> frame(s) }
            frame(to)
        }
    }
}

/** The picture's size at scale 1: fitted in the box, or the box itself. */
fun pictureSize(size: IntSize, aspect: Float?): Size {
    val w = size.width.toFloat(); val h = size.height.toFloat()
    if (aspect == null || aspect <= 0f || w <= 0f || h <= 0f) return Size(w, h)
    return if (w / h > aspect) Size(h * aspect, h) else Size(w, w / aspect)
}

/** The scale at which the picture covers the box. */
fun fillScale(size: IntSize, aspect: Float?): Float {
    val p = pictureSize(size, aspect)
    if (p.width <= 0f || p.height <= 0f) return 1f
    return maxOf(size.width / p.width, size.height / p.height)
}

/** Covering the box where the picture is larger than it, centred where it is not. */
fun clampOffset(o: Offset, scale: Float, size: IntSize, aspect: Float?): Offset {
    val p = pictureSize(size, aspect)
    val maxX = maxOf(0f, (p.width * scale - size.width) / 2)
    val maxY = maxOf(0f, (p.height * scale - size.height) / 2)
    return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
}

/** The part of the picture on screen: left edge and width, 0...1 of its width. */
fun visibleSpan(scale: Float, offset: Offset, size: IntSize, aspect: Float?): Pair<Float, Float> {
    val w = pictureSize(size, aspect).width * scale
    if (w <= 0f) return 0f to 1f
    val span = minOf(1f, size.width / w)
    val left = ((w / 2 - offset.x - size.width / 2f) / w).coerceIn(0f, 1f - span)
    return left to span
}

/**
 * Cameras much wider than 16:9 (a 180-degree panoramic camera is about 3.3:1). On a phone held
 * upright they get a 16:9 box, filled and panned sideways, instead of a strip a third as tall.
 * Whether a camera starts filled is remembered per camera; filled is the default.
 */
object Panorama {
    fun isPanoramic(aspect: Float) = aspect > 2.2f
    const val BOX_ASPECT = 16f / 9f
    // Per server and camera: two servers can each have a camera of the same name. The camera-only
    // key of the first builds is still read.
    private fun key(server: String, camera: String) = "panoramaFill.$server.$camera"
    fun fills(server: String, camera: String) = Prefs.bool(key(server, camera), Prefs.bool("panoramaFill.$camera", true))
    fun setFills(server: String, camera: String, on: Boolean) { if (fills(server, camera) != on) Prefs.setBool(key(server, camera), on) }
}

/** Where the filled view is in the panorama: a thin track with the visible part lit. */
@Composable
fun PanoramaPosition(left: Float, span: Float, modifier: Modifier = Modifier) {
    Box(modifier.width(64.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.25f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(span.coerceAtLeast(0.12f)).offset(x = 64.dp * left)
            .clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.9f)))
    }
}

/**
 * Pinch and pan, calling `onStep` with the fingers' centroid, pan and zoom for each move. Two
 * fingers always; one finger only while `zoomed()`. An event in which a finger goes down or lifts
 * is skipped: the centroid leaps there (to the finger that stays), and following it would throw
 * the picture aside when one finger is lifted while zooming and panning at once.
 * A mouse wheel zooms too, on the spot under the pointer, as in Frigate's web UI.
 * `onEnd`: once the fingers have lifted after a pinch or pan, and after each wheel step.
 */
suspend fun PointerInputScope.detectPinch(zoomed: () -> Boolean, onEnd: () -> Unit = {},
                                          onStep: (centroid: Offset, pan: Offset, zoom: Float) -> Unit) = coroutineScope {
    launch { detectWheelZoom(zoomed, onEnd, onStep) }
    detectFingers(zoomed, onEnd, onStep)
}

/**
 * A mouse wheel: rolling it away zooms in on the spot under the pointer, towards you zooms out.
 * Scrolling out on a picture that is not zoomed is left to the screen around it, so a page with
 * a video in it still scrolls.
 */
private suspend fun PointerInputScope.detectWheelZoom(zoomed: () -> Boolean, onEnd: () -> Unit,
                                                      onStep: (centroid: Offset, pan: Offset, zoom: Float) -> Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type != PointerEventType.Scroll) continue
            val change = event.changes.firstOrNull() ?: continue
            val dy = change.scrollDelta.y
            if (dy == 0f || (dy > 0f && !zoomed())) continue
            onStep(change.position, Offset.Zero, 1.15f.pow(-dy))
            change.consume()
            onEnd()
        }
    }
}

private suspend fun PointerInputScope.detectFingers(zoomed: () -> Boolean, onEnd: () -> Unit,
                                                    onStep: (centroid: Offset, pan: Offset, zoom: Float) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // One finger on a zoomed picture pans only once it has moved past the touch slop: until
        // then it may be a tap or double-tap (back out), which a consumed touch would cancel.
        // After two fingers it pans at once.
        var panning = false
        do {
            val event = awaitPointerEvent()
            val fingers = event.changes.count { it.pressed }
            val settled = event.changes.none { it.pressed != it.previousPressed }
            if (fingers >= 2) panning = true
            else if (fingers == 1 && zoomed() && !panning) {
                val finger = event.changes.first { it.pressed }
                panning = (finger.position - down.position).getDistance() > viewConfiguration.touchSlop
            }
            if (fingers >= 2 || (fingers == 1 && zoomed() && panning)) {
                if (settled) onStep(event.calculateCentroid(), event.calculatePan(), event.calculateZoom())
                // Also while a finger lands or lifts: the screen around it must not start scrolling
                // (or see a tap) in the middle of a pinch or pan.
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        } while (event.changes.any { it.pressed })
        if (panning) onEnd()
    }
}

/**
 * Pinch (or a mouse wheel) to zoom a picture, drag to move it while zoomed, double-tap to zoom in or back out.
 * A single finger on an unzoomed picture is left alone, so the screen around it still scrolls.
 * `onTap`: a single tap (a video's controls).
 */
fun Modifier.zoomable(maxScale: Float = 5f, onTap: (() -> Unit)? = null): Modifier = composed {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    val spring = remember { SpringBack(scope, maxScale) }
    this
        .clipToBounds()
        .pointerInput(Unit) {
            detectPinch({ scale > 1f }, onEnd = { spring.end(scale, offset, size, null) { s, o -> scale = s; offset = o } }) { centroid, pan, zoom ->
                spring.pinch(scale, offset, centroid, pan, zoom, size).let { (s, o) -> scale = s; offset = o }
            }
        }
        .pointerInput(Unit) {
            detectTapGestures(onTap = onTap?.let { f -> { _ -> f() } }, onDoubleTap = { at ->
                spring.cancel()
                // The next step in on the tapped spot, or back out after the largest.
                doubleTapZoom(scale, offset, at, size, null, maxScale).let { (s, o) -> scale = s; offset = o }
            })
        }
        .graphicsLayer {
            scaleX = scale; scaleY = scale
            translationX = offset.x; translationY = offset.y
        }
}
