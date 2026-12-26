package nl.wiebenieuwenhuis.tender.ui.live

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateIntSizeAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.CameraConfig
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import nl.wiebenieuwenhuis.tender.ui.components.RefreshingImage
import kotlin.math.roundToInt

/** A tile being moved: from the finger to its middle, and where its middle is now. */
private data class Moving(val camera: String, val grip: Offset, val center: Offset)

/** A tile whose corner is held: its top left, and from the finger to its bottom right. */
private data class Sizing(val camera: String, val origin: Offset, val grip: Offset)

/**
 * Live's arrange mode for the cameras of one server: drag a tile to move it, drag its corner to change its
 * size, as in the edit mode of Frigate's dashboard. The tiles keep to the grid and close up (no free places),
 * so an arrangement holds with any number of columns. Kept per camera group on this device; Frigate's own
 * order stays as it is.
 *
 * `scroll` and `viewport`: the page around the grid, scrolled when a tile is held near its top or bottom.
 */
@Composable
fun ArrangeGrid(conn: ServerConnection, cams: List<CameraConfig>, group: String?, columns: Int, spacing: Dp, rowSpacing: Dp,
                scroll: ScrollState, viewport: () -> LayoutCoordinates?) {
    // The order while a tile is being dragged; saved when it is let go.
    var draft by remember { mutableStateOf<List<String>?>(null) }
    var moving by remember { mutableStateOf<Moving?>(null) }
    var sizing by remember { mutableStateOf<Sizing?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val canSize = columns > 1

    val list = draft?.let { arranged(cams, it) { c -> c.name } } ?: cams
    fun span(cam: CameraConfig) = if (canSize) AppModel.tileSpan(cam, conn.id, group) else TileSpan()

    // A finger holds a tile for a moment to pick it up, so a swipe still scrolls the page; shorter than a
    // usual long press, because nothing else happens on a tap here.
    val base = LocalViewConfiguration.current
    val quick = remember(base) { object : ViewConfiguration by base { override val longPressTimeoutMillis = 200L } }

    // The caption's height, as CameraTile draws it: one line of titleSmall under a 6 dp gap.
    val measurer = rememberTextMeasurer()
    val captionStyle = MaterialTheme.typography.titleSmall
    val caption = remember(captionStyle, density) { measurer.measure("Ag", captionStyle).size.height + with(density) { 6.dp.roundToPx() } }

    CompositionLocalProvider(LocalViewConfiguration provides quick) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = with(density) { spacing.roundToPx() }
            val rowGap = with(density) { rowSpacing.roundToPx() }
            val cell = (constraints.maxWidth - gap * (columns - 1)).coerceAtLeast(0) / columns
            val row = cell * 9 / 16 + caption
            fun frame(c: TileCell): Rect {
                val x = (c.column * (cell + gap)).toFloat()
                val y = (c.row * (row + rowGap)).toFloat()
                return Rect(x, y, x + c.span.columns * cell + (c.span.columns - 1) * gap, y + c.span.rows * row + (c.span.rows - 1) * rowGap)
            }
            val frames = placeTiles(list.map(::span), columns).map(::frame)
            val height = frames.maxOfOrNull { it.bottom } ?: 0f

            fun drag(at: Offset) {
                val m = moving?.let { it.copy(center = at + it.grip) } ?: return
                moving = m
                finger = at
                val from = list.indexOfFirst { it.name == m.camera }
                if (from < 0) return
                val to = nearestTileIndex(from, m.center.x, m.center.y, list.map(::span), columns) { frame(it).center.let { c -> c.x to c.y } }
                if (to != from) {
                    draft = list.map { it.name }.toMutableList().apply { add(to, removeAt(from)) }
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
            }
            fun resize(at: Offset) {
                val s = sizing ?: return
                val cam = list.firstOrNull { it.name == s.camera } ?: return
                // The size whose corner is nearest to the finger.
                val corner = at + s.grip - s.origin
                val wanted = TileSpan(if (corner.x > cell * 1.5f + gap) 2 else 1, if (corner.y > row * 1.5f + rowGap) 2 else 1)
                if (wanted != span(cam)) {
                    AppModel.setTileSize(TileSize.of(wanted), conn.id, group, cam.name)
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
            }
            fun drop() {
                draft?.let { if (it != cams.map { c -> c.name }) AppModel.setTileOrder(it, conn.id, group) }
                draft = null
                moving = null
            }
            fun move(index: Int, by: Int) = AppModel.setTileOrder(
                list.map { it.name }.toMutableList().apply { add(index + by, removeAt(index)) }, conn.id, group)

            // The gestures below outlive a recomposition: they read the grid as it is now.
            val current by rememberUpdatedState(Triple(list, frames, ::drag to ::resize))
            val drop by rememberUpdatedState(::drop)

            // Held near the top or bottom of the page, a tile scrolls it.
            LaunchedEffect(moving?.camera) {
                if (moving == null) return@LaunchedEffect
                val edge = with(density) { 72.dp.toPx() }
                val speed = with(density) { 900.dp.toPx() }
                var last = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    val seconds = (now - last) / 1e9f
                    last = now
                    val page = viewport()?.takeIf { it.isAttached } ?: continue
                    val grid = coordinates?.takeIf { it.isAttached } ?: continue
                    val y = page.localPositionOf(grid, finger).y
                    // Faster the closer to the edge.
                    val pull = when {
                        y < edge -> -((edge - y) / edge).coerceAtMost(1f)
                        y > page.size.height - edge -> ((y - page.size.height + edge) / edge).coerceAtMost(1f)
                        else -> 0f
                    }
                    if (pull == 0f) continue
                    val moved = scroll.scrollBy(pull * speed * seconds)
                    // The finger stays where it is on the screen, so it moves over the grid.
                    if (moved != 0f) current.third.first(finger + Offset(0f, moved))
                }
            }

            Box(
                Modifier.fillMaxWidth().height(with(density) { height.toDp() }).onGloballyPositioned { coordinates = it }
                    .pointerInput(canSize, caption) {
                        val corner = 48.dp.toPx()
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val (tiles, places, _) = current
                            // The corner sits on the picture, not on the line under it.
                            val held = if (!canSize) -1 else places.indexOfFirst {
                                Rect(it.right - corner, it.bottom - caption - corner, it.right, it.bottom - caption).contains(down.position)
                            }
                            if (held >= 0) {
                                down.consume()
                                val place = places[held]
                                sizing = Sizing(tiles[held].name, place.topLeft, place.bottomRight - down.position)
                                haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                try {
                                    drag(down.id) { it.consume(); current.third.second(it.position) }
                                } finally { sizing = null }
                                return@awaitEachGesture
                            }
                            val index = places.indexOfFirst { it.contains(down.position) }
                            if (index < 0) return@awaitEachGesture
                            // A mouse picks a tile up at once.
                            val start = if (down.type == PointerType.Mouse) down.also { it.consume() }
                                else awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            finger = start.position
                            draft = tiles.map { it.name }
                            moving = Moving(tiles[index].name, places[index].center - start.position, places[index].center)
                            try {
                                drag(start.id) { it.consume(); current.third.first(it.position) }
                            } finally { drop() }
                        }
                    },
            ) {
                val accent = MaterialTheme.colorScheme.primary
                // Where the dragged tile lands.
                moving?.let { m ->
                    val i = list.indexOfFirst { it.name == m.camera }
                    if (i >= 0) with(density) {
                        Box(Modifier.offset { IntOffset(frames[i].left.roundToInt(), frames[i].top.roundToInt()) }
                            .size(frames[i].width.toDp(), (frames[i].height - caption).toDp())
                            .background(accent.copy(alpha = 0.13f), RoundedCornerShape(12.dp))
                            .drawBehind {
                                drawRoundRect(accent, cornerRadius = CornerRadius(12.dp.toPx()),
                                    style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
                            })
                    }
                }
                val earlier = stringResource(R.string.move_earlier)
                val later = stringResource(R.string.move_later)
                val sizes = TileSize.entries.map { it to stringResource(it.title) }
                list.forEachIndexed { i, cam ->
                    key(cam.name) {
                        val place = frames[i]
                        val held = moving?.takeIf { it.camera == cam.name }
                        val size = if (canSize) TileSize.of(span(cam)) else null
                        val title = size?.let { s -> sizes.first { it.first == s }.second }
                        val target = IntOffset(place.left.roundToInt(), place.top.roundToInt())
                        val at = held?.let { IntOffset((it.center.x - place.width / 2).roundToInt(), (it.center.y - place.height / 2).roundToInt()) }
                        // Under the finger at once; the other tiles slide, and it does too when it is let go.
                        val slide = remember { Animatable(target, IntOffset.VectorConverter) }
                        LaunchedEffect(at, target) { if (at != null) slide.snapTo(at) else slide.animateTo(target, tween(200)) }
                        val extent by animateIntSizeAsState(IntSize(place.width.roundToInt(), place.height.roundToInt()), tween(200), label = "tile")
                        ArrangeTile(conn, cam, title, held != null, sizing?.camera == cam.name, with(density) { caption.toDp() },
                            Modifier.zIndex(if (held != null) 1f else 0f)
                                .offset { at ?: slide.value }
                                .layout { measurable, _ ->
                                    val p = measurable.measure(Constraints.fixed(extent.width, extent.height))
                                    layout(p.width, p.height) { p.place(0, 0) }
                                }
                                .graphicsLayer { val s = if (held != null) 1.04f else 1f; scaleX = s; scaleY = s }
                                // TalkBack cannot drag: the same changes as actions on the tile.
                                .clearAndSetSemantics {
                                    contentDescription = cam.displayName
                                    if (title != null) stateDescription = title
                                    customActions = buildList {
                                        if (i > 0) add(CustomAccessibilityAction(earlier) { move(i, -1); true })
                                        if (i < list.lastIndex) add(CustomAccessibilityAction(later) { move(i, 1); true })
                                        if (canSize) for ((s, name) in sizes) if (s != size)
                                            add(CustomAccessibilityAction(name) { AppModel.setTileSize(s, conn.id, group, cam.name); true })
                                    }
                                })
                    }
                }
            }
        }
    }
}

/** A camera in arrange mode: a still picture, so nothing plays while tiles move, with the corner that changes
 *  its size. `size`: the size's name, null with one column, where tiles have no sizes. */
@Composable
private fun ArrangeTile(conn: ServerConnection, camera: CameraConfig, size: String?, held: Boolean, sizing: Boolean, caption: Dp,
                        modifier: Modifier) {
    val shape = RoundedCornerShape(12.dp)
    val marked = held || sizing
    val accent = MaterialTheme.colorScheme.primary
    Column(modifier) {
        Box(Modifier.fillMaxWidth().weight(1f).shadow(if (held) 12.dp else 0.dp, shape).clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(if (marked) 2.5.dp else 1.5.dp, if (marked) accent else MaterialTheme.colorScheme.outline, shape)) {
            val client = conn.client
            if (!conn.isCameraEnabled(camera)) Icon(Icons.Filled.VideocamOff, null, Modifier.align(Alignment.Center), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            else if (client != null) RefreshingImage(client.latestImageUrl(camera.name, 540), 0L, Modifier.fillMaxSize().padding(if (marked) 2.5.dp else 1.5.dp).clip(shape),
                contentScale = if (AppModel.tileWholePicture) ContentScale.Fit else ContentScale.Crop)
            if (sizing && size != null) Text(size, Modifier.align(Alignment.Center)
                .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 7.dp),
                color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            if (size != null && !held) Box(Modifier.align(Alignment.BottomEnd).size(32.dp)
                .background(if (sizing) accent else Color.Black.copy(alpha = 0.65f), RoundedCornerShape(topStart = 12.dp)),
                contentAlignment = Alignment.Center) {
                // The arrows point to the corner that is dragged.
                Icon(Icons.Filled.OpenInFull, null, Modifier.size(16.dp).rotate(90f), tint = if (sizing) MaterialTheme.colorScheme.onPrimary else Color.White)
            }
        }
        Row(Modifier.fillMaxWidth().height(caption).padding(horizontal = 2.dp).graphicsLayer { alpha = if (held) 0f else 1f },
            verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(camera.displayName, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (size != null) Text(size, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
