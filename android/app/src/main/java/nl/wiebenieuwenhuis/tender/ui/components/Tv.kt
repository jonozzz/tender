package nl.wiebenieuwenhuis.tender.ui.components

import android.app.UiModeManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import nl.wiebenieuwenhuis.tender.TenderApplication

/**
 * Android TV (and Google TV): the app is used from the sofa with a remote. It gets the tablet
 * layout with names in the rail, a white ring around what has focus, full-screen video with
 * controls that the arrows reach, and leaves out what needs touch or a keyboard (drawing zones,
 * editing the config, sharing to other apps).
 */
object Tv {
    val isTv: Boolean by lazy {
        val ctx = TenderApplication.context
        ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            ctx.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    /** Talking to a camera needs a microphone, which most TVs do not have. */
    val hasMicrophone: Boolean by lazy {
        TenderApplication.context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
    }

    /**
     * What has focus uses the arrows itself: a video screen's root (switching cameras, seeking)
     * or a timeline (scrubbing), so [tvKeys] leaves them alone.
     */
    var arrowsTaken by mutableStateOf(false)
}

/**
 * The window's key handling on a TV. Up and down always move the focus, also out of a text
 * field, which otherwise keeps them to move its cursor (the remote has no Tab key). Left and
 * right stay with the field. A video screen whose root has focus keeps the arrows.
 */
@Composable
fun Modifier.tvKeys(): Modifier {
    if (!Tv.isTv) return this
    val focus = LocalFocusManager.current
    return onPreviewKeyEvent { e -> handleTvKey(e.type, e.key, focus) }
}

private fun handleTvKey(type: KeyEventType, key: Key, focus: FocusManager): Boolean {
    if (type == KeyEventType.KeyDown) {
        nl.wiebenieuwenhuis.tender.ui.tv.TvChrome.lastKey = android.os.SystemClock.uptimeMillis()
        // Live's full-screen wall: the first key only brings the tabs back.
        if (nl.wiebenieuwenhuis.tender.ui.tv.TvChrome.idle) { nl.wiebenieuwenhuis.tender.ui.tv.TvChrome.idle = false; return true }
    }
    if (type != KeyEventType.KeyDown || Tv.arrowsTaken) return false
    val direction = when (key) {
        Key.DirectionUp -> FocusDirection.Up
        Key.DirectionDown -> FocusDirection.Down
        else -> return false
    }
    return focus.moveFocus(direction)
}

private data class RingTarget(val rect: Rect, val glide: Boolean)

/** Which element the focus ring last went to, and when it began to glide there. */
private class FocusedElement {
    private var element: LayoutCoordinates? = null
    private var glideStarted = 0L

    /** Whether the ring glides to [c]: it is another element, or the glide to it just began. */
    fun glide(c: LayoutCoordinates): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if (c !== element) { element = c; glideStarted = now; return true }
        return now - glideStarted < 300
    }
}

/**
 * A white ring around whatever has focus inside, drawn over the content, so it shows on every
 * button, row, chip and camera tile alike (Material's own focus shade is too faint across a
 * room). Only on a TV. A focused element that covers nearly the whole area (a video screen's
 * root, which takes the keys) gets no ring.
 */
@Composable
fun Modifier.tvFocusRing(): Modifier {
    if (!Tv.isTv) return this
    var own by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var target by remember { mutableStateOf<RingTarget?>(null) }
    val ring = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    var shown by remember { mutableStateOf(false) }
    val focusedNow = remember { FocusedElement() }
    LaunchedEffect(target) {
        val t = target
        if (t == null) { shown = false; return@LaunchedEffect }
        // From nothing: appear in place; from another element: glide over. The same element moving
        // with the layout (the tabs coming back, a row growing) takes the ring along at once, so it
        // does not trail behind; unless it moves right after a glide began (a row scrolling to the
        // element the focus just went to), then the glide follows it.
        if (!shown || !t.glide) { ring.snapTo(t.rect); shown = true } else ring.animateTo(t.rect, tween(110))
    }
    return onPlaced { own = it }
        .onFocusedBoundsChanged { c ->
            val root = own
            target = if (c == null || root == null || !c.isAttached || !root.isAttached) null else {
                val r = root.localBoundingBoxOf(c, clipBounds = true)
                val whole = r.width >= root.size.width * 0.85f && r.height >= root.size.height * 0.85f
                if (whole || r.isEmpty) null else RingTarget(r, focusedNow.glide(c))
            }
        }
        .drawWithContent {
            drawContent()
            if (!shown || target == null || nl.wiebenieuwenhuis.tender.ui.tv.TvChrome.ringless > 0 || nl.wiebenieuwenhuis.tender.ui.tv.TvChrome.idle) return@drawWithContent
            val gap = 3.dp.toPx()
            val width = 3.dp.toPx()
            // Kept inside the area, so a ring along the screen's edge (the rail) shows whole.
            val inset = width / 2 + 1.dp.toPx()
            val r = ring.value.inflate(gap + width / 2).let {
                Rect(maxOf(it.left, inset), maxOf(it.top, inset), minOf(it.right, size.width - inset), minOf(it.bottom, size.height - inset))
            }
            val radius = minOf(14.dp.toPx(), r.height / 2, r.width / 2)
            drawRoundRect(Color.Black.copy(alpha = 0.45f), Offset(r.left, r.top), Size(r.width, r.height),
                CornerRadius(radius), style = Stroke(width + 2.dp.toPx()))
            drawRoundRect(Color.White, Offset(r.left, r.top), Size(r.width, r.height), CornerRadius(radius), style = Stroke(width))
        }
}

/**
 * Runs [action] when the focus moves to another element inside (on a TV only), for controls
 * that hide after a while: moving between them with the remote keeps them up. Not when the
 * focused element is merely laid out again (a ticking clock beside it).
 */
@Composable
fun Modifier.onTvFocusMoved(action: () -> Unit): Modifier {
    if (!Tv.isTv) return this
    var last by remember { mutableStateOf<Rect?>(null) }
    return onFocusedBoundsChanged { c ->
        val r = c?.takeIf { it.isAttached }?.boundsInRoot()
        if (r != null && r != last) action()
        last = r
    }
}

/**
 * Pull to refresh, except on a TV: there nobody pulls, and moving the focus to the top of a list
 * set the spinner off. The screens refresh by themselves.
 */
@Composable
fun RefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    if (Tv.isTv) androidx.compose.foundation.layout.Box(modifier, content = content)
    else androidx.compose.material3.pulltorefresh.PullToRefreshBox(isRefreshing, onRefresh, modifier, content = content)
}
