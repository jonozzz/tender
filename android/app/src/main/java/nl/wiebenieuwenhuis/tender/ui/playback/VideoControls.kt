package nl.wiebenieuwenhuis.tender.ui.playback

import android.app.Activity
import android.content.pm.ActivityInfo
import android.provider.Settings
import android.view.OrientationEventListener
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.ui.components.MonoDigits
import nl.wiebenieuwenhuis.tender.ui.theme.Palette
import kotlin.math.max

// The controls of every video screen (Live, Playback, an event, an export, motion review), as
// docs/UX.md "Video controls" describes: one compact row of icons in a card under the video, and
// in full screen the same row on a shade at the bottom.

/** The height of a button in the bar, the same on every screen. */
internal val BarButtonSize = 44.dp

/**
 * A button's place in the bar. Phone (`spread`): the buttons share the width. Wide: fixed places,
 * close together.
 */
fun RowScope.barSlot(spread: Boolean): Modifier = if (spread) Modifier.weight(1f) else Modifier.width(56.dp)

/**
 * One look for every button in the bar: one size and colour, an icon only (the name is for
 * TalkBack). `tint`: a button that is on takes the colour of what it does. `busy`: a spinner
 * while it waits for the server, and no second tap.
 */
@Composable
fun RowScope.BarButton(
    icon: ImageVector,
    description: String,
    spread: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Box(barSlot(spread), contentAlignment = Alignment.Center) {
        IconButton(onClick = onClick, enabled = enabled && !busy, modifier = modifier.size(BarButtonSize).alpha(if (enabled) 1f else 0.35f)) {
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onSurface)
            else Icon(icon, description, Modifier.size(24.dp), tint = tint)
        }
    }
}

/** The play/pause button of the bar: the one filled accent circle. */
@Composable
fun RowScope.BarPlayButton(playing: Boolean, spread: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val label = stringResource(if (playing) R.string.playback_pause else R.string.playback_play)
    Box(barSlot(spread), contentAlignment = Alignment.Center) {
        Box(
            modifier.size(BarButtonSize).alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(MaterialTheme.colorScheme.primary)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

/**
 * A button in the bar that opens a menu: the speed's title, or an icon ([content]). [onOpen] and
 * [onClose] bracket the open menu, so the controls around it can stay while it is open.
 */
@Composable
fun RowScope.BarMenuButton(
    description: String,
    spread: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onOpen: () -> Unit = {},
    onClose: () -> Unit = {},
    label: @Composable () -> Unit,
    menu: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val closeNow by rememberUpdatedState(onClose)
    fun close() { if (open) { open = false; closeNow() } }
    // Gone while open (the controls faded out after all): the menu counts as closed.
    DisposableEffect(Unit) { onDispose { if (open) { open = false; closeNow() } } }
    Box(barSlot(spread), contentAlignment = Alignment.Center) {
        Box(
            modifier.size(BarButtonSize).clip(CircleShape).alpha(if (enabled) 1f else 0.35f)
                .clickable(enabled = enabled, role = Role.Button) { if (!open) { open = true; onOpen() } }
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) { label() }
        DropdownMenu(open, onDismissRequest = ::close) { menu(::close) }
    }
}

/** An icon as [BarMenuButton]'s label, the same size and colour as the other buttons. */
@Composable
fun BarIcon(icon: ImageVector, busy: Boolean = false) {
    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onSurface)
    else Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurface)
}

/** A choice in a menu, with a check in front of the chosen one. */
@Composable
fun CheckMenuItem(text: String, checked: Boolean, detail: String? = null, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Column {
                Text(text)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        leadingIcon = { if (checked) Icon(Icons.Filled.Check, null) else Spacer(Modifier.width(24.dp)) },
        onClick = onClick,
    )
}

/**
 * The buttons under a recording: sound, back 10 s, play/pause, forward 10 s and the speed, then
 * what the screen adds ([trailing]: saving, full screen, ⋯). Shared by every recording screen
 * (playback, an event, an export, motion review), under the video and in full screen.
 *
 * `spread`: phone, the buttons share the width; otherwise compact, with room ([gap]) before
 * [trailing]. `sound`: motion review's previews have none. `playModifier`: TV focus on play.
 */
@Composable
fun PlaybackBarButtons(
    playing: Boolean,
    rate: Float,
    onSkip: (Double) -> Unit,
    onTogglePlay: () -> Unit,
    onRate: (Float) -> Unit,
    modifier: Modifier = Modifier,
    spread: Boolean = true,
    gap: Boolean = true,
    sound: Boolean = true,
    enabled: Boolean = true,
    rates: List<Float> = RecordingPlayer.rates,
    rateTitle: (Float) -> String = RecordingPlayer::rateTitle,
    playModifier: Modifier = Modifier,
    onUse: () -> Unit = {},
    onMenuOpen: () -> Unit = {},
    onMenuClose: () -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(modifier.height(BarButtonSize + 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (sound) {
            val muted = PlaybackSound.muted
            BarButton(if (muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                stringResource(if (muted) R.string.playback_unmute else R.string.playback_mute), spread, enabled = enabled) {
                PlaybackSound.toggle(); onUse()
            }
        }
        BarButton(Icons.Outlined.Replay10, stringResource(R.string.playback_back_10), spread, enabled = enabled) { onSkip(-10.0); onUse() }
        BarPlayButton(playing, spread, playModifier, enabled) { onTogglePlay(); onUse() }
        BarButton(Icons.Outlined.Forward10, stringResource(R.string.playback_forward_10), spread, enabled = enabled) { onSkip(10.0); onUse() }
        BarMenuButton(stringResource(R.string.playback_speed), spread, enabled = enabled,
            onOpen = { onMenuOpen(); onUse() }, onClose = { onMenuClose(); onUse() },
            label = { Text(rateTitle(rate), color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) },
        ) { close ->
            for (r in rates) CheckMenuItem(rateTitle(r), r == rate) { close(); onRate(r); onUse() }
        }
        if (!spread && gap) Spacer(Modifier.weight(1f).widthIn(min = 24.dp))
        trailing()
    }
}

/** [PlaybackBarButtons] for a [RecordingPlayer]. `togglePlay`: the playback screen also jumps over gaps. */
@Composable
fun PlaybackBarButtons(
    player: RecordingPlayer,
    modifier: Modifier = Modifier,
    spread: Boolean = true,
    gap: Boolean = true,
    enabled: Boolean = true,
    togglePlay: (() -> Unit)? = null,
    playModifier: Modifier = Modifier,
    onUse: () -> Unit = {},
    onMenuOpen: () -> Unit = {},
    onMenuClose: () -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
) = PlaybackBarButtons(
    playing = player.wantsToPlay, rate = player.rate, onSkip = { player.skip(it) }, onTogglePlay = togglePlay ?: player::toggle,
    onRate = { player.changeRate(it) }, modifier = modifier, spread = spread, gap = gap, enabled = enabled,
    playModifier = playModifier, onUse = onUse, onMenuOpen = onMenuOpen, onMenuClose = onMenuClose, trailing = trailing,
)

/**
 * The card under a video that holds its controls (a seek row, the buttons), the same on every
 * video screen.
 */
@Composable
fun ControlCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainer, shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape).padding(horizontal = 4.dp, vertical = 2.dp),
        content = content,
    )
}

/**
 * A clip's seek row: the bar with a knob across the full width, for an event with its activity
 * marked ([band], in the clip's seconds), and under it the position and the length, for an event
 * with the time of day of the picture ([clock]). In the control card and in full screen on the event and export screens;
 * playback has the thin [EventSeekLine] instead. A tap or drag seeks; `done` is true when the
 * finger lifts.
 */
@Composable
fun ClipSeekBar(
    position: Double,
    duration: Double,
    onScrub: (Double, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    clock: String? = null,
    band: Pair<Double, Double>? = null,
    enabled: Boolean = true,
) {
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    val accent = MaterialTheme.colorScheme.primary
    val warning = Palette.status.warning
    val total = max(duration, 0.1)
    val scrub by rememberUpdatedState(onScrub)
    var lastX by remember { mutableFloatStateOf(0f) }
    val textStyle = MaterialTheme.typography.bodySmall.merge(MonoDigits).copy(fontSize = 12.sp, fontWeight = FontWeight.Medium)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    // The times sit close under the bar, whose height is mostly room for a finger.
    Column(modifier.alpha(if (enabled) 1f else 0.4f), verticalArrangement = Arrangement.spacedBy((-2).dp)) {
        Canvas(
            Modifier.fillMaxWidth().height(32.dp)
                .then(if (!enabled) Modifier else Modifier
                    .pointerInput(total) {
                        detectTapGestures { o -> scrub((o.x / size.width).coerceIn(0f, 1f) * total, true) }
                    }
                    .pointerInput(total) {
                        detectHorizontalDragGestures(
                            onDragStart = { o -> lastX = o.x; scrub((o.x / size.width).coerceIn(0f, 1f) * total, false) },
                            onDragEnd = { scrub((lastX / size.width).coerceIn(0f, 1f) * total, true) },
                            onDragCancel = { scrub((lastX / size.width).coerceIn(0f, 1f) * total, true) },
                        ) { change, _ ->
                            change.consume()
                            lastX = change.position.x
                            scrub((lastX / size.width).coerceIn(0f, 1f) * total, false)
                        }
                    }),
        ) {
            val w = size.width
            val cy = size.height / 2
            val barH = 4.dp.toPx()
            drawRoundRect(track, Offset(0f, cy - barH / 2), Size(w, barH), CornerRadius(barH / 2))
            band?.let { (from, to) ->
                val a = (from / total).coerceIn(0.0, 1.0).toFloat()
                // At least a sliver: in a long video a short event is under a pixel.
                val b = max(a + 4f / max(w, 1f), (to / total).toFloat()).coerceAtMost(1f)
                val h = 14.dp.toPx()
                drawRoundRect(warning.copy(alpha = 0.28f), Offset(a * w, cy - h / 2), Size(max(0f, (b - a) * w), h), CornerRadius(3.dp.toPx()))
            }
            val progress = (position / total).coerceIn(0.0, 1.0).toFloat()
            drawRoundRect(accent, Offset(0f, cy - barH / 2), Size(progress * w, barH), CornerRadius(barH / 2))
            // The knob stays whole at the ends.
            val r = 8.dp.toPx()
            val x = (progress * w).coerceIn(r, max(r, w - r))
            drawCircle(Color.Black.copy(alpha = 0.25f), r + 1.dp.toPx(), Offset(x, cy + 1.dp.toPx()))
            drawCircle(Color.White, r, Offset(x, cy))
        }
        Row(Modifier.fillMaxWidth()) {
            if (clock != null) Text(clock, style = textStyle, color = color, maxLines = 1, softWrap = false)
            Spacer(Modifier.weight(1f))
            Text("${Format.duration(position)} / ${Format.duration(duration)}", style = textStyle, color = color, maxLines = 1, softWrap = false)
        }
    }
}

/** Behind the controls at the bottom of every full screen: from clear to dark, no band with a hard edge. */
val FullscreenShade = Brush.verticalGradient(
    0f to Color.Transparent,
    0.35f to Color.Black.copy(alpha = 0.55f),
    1f to Color.Black.copy(alpha = 0.75f),
)

/**
 * Full screen, the same on every video screen: the way out at the top left (once only), the title
 * and the video's own choices along the top ([top]) on a dark band, and at the bottom ([bottom])
 * the compact row of buttons with the seek row or timeline under it, on a shade that fades in from
 * the picture. [middle] lies between them (a note on the picture, PTZ). The screen decides when it
 * is [visible] (hidden after 4 seconds of playback; a tap toggles it). [second] is a line under the
 * title: on a phone held upright (an upright camera, #72) not everything fits on the first.
 *
 * `onExit`: leaves full screen ([exitsFullscreen]) or goes back; null on a TV, whose remote has Back.
 */
@Composable
fun FullscreenControls(
    visible: Boolean,
    exitsFullscreen: Boolean,
    onExit: (() -> Unit)?,
    modifier: Modifier = Modifier,
    top: @Composable RowScope.() -> Unit,
    middle: @Composable BoxScope.() -> Unit = {},
    second: (@Composable () -> Unit)? = null,
    bottom: @Composable ColumnScope.() -> Unit,
) {
    AnimatedVisibility(visible, modifier.fillMaxSize(), enter = fadeIn(tween(200)), exit = fadeOut(tween(250))) {
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f))
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onExit != null) IconButton(onClick = onExit) {
                        Icon(if (exitsFullscreen) Icons.Filled.FullscreenExit else Icons.AutoMirrored.Filled.ArrowBack,
                            stringResource(if (exitsFullscreen) R.string.playback_exit_fullscreen else R.string.back), tint = Color.White)
                    }
                    top()
                }
                if (second != null) Box(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 2.dp, bottom = 6.dp)) { second() }
            }
            Box(Modifier.weight(1f).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)), content = middle)
            Column(
                Modifier.fillMaxWidth().background(FullscreenShade)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(start = 12.dp, end = 12.dp, top = 28.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                content = bottom,
            )
        }
    }
}

/** The title and a line under it at the top of a full screen. */
@Composable
fun FullscreenTitle(title: String, subtitle: String?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        if (!subtitle.isNullOrEmpty()) Text(subtitle, color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** A loading spinner that stands out on any picture: on a dark disc; large where the video is large. */
@Composable
fun VideoSpinner(large: Boolean = false) {
    val d = if (large) 64.dp else 36.dp
    Box(Modifier.size(d).background(Color.Black.copy(alpha = 0.55f), CircleShape), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(d * 0.55f), color = Color.White, strokeWidth = if (large) 3.dp else 2.dp)
    }
}

/**
 * How tall a clip's video is on its page, [width] wide on a page of [page]: the picture's own shape,
 * but an upright one never so tall that the controls under it drop off the screen (#72).
 */
fun uprightVideoHeight(width: Dp, page: Dp, aspect: Float): Dp =
    if (aspect < 1f) minOf(width / aspect, page * 0.62f) else width / aspect

// MARK: - Full screen on a phone

/** Hides or shows the status and navigation bars (full-screen video). */
fun setSystemBarsHidden(activity: Activity, hidden: Boolean) {
    val c = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
    if (hidden) {
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    } else {
        c.show(WindowInsetsCompat.Type.systemBars())
    }
}

/**
 * Phone: full screen is the landscape view; turns the screen for it, and upright again on leaving.
 * An [upright] picture (a doorbell) fills an upright screen better, so that one is not turned (#72);
 * leaving still turns a phone back that was turned by hand.
 */
fun turnForFullscreen(activity: Activity?, on: Boolean, upright: Boolean = false) {
    if (activity == null) return
    if (upright && (on || activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT)) return
    activity.requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
}

/**
 * The full-screen button locks the orientation (sideways, or upright again on leaving). Once the
 * phone is actually held that way the lock is lifted, so turning it moves between the views.
 */
@Composable
fun OrientationUnlock(activity: Activity?) {
    val ctx = LocalContext.current
    DisposableEffect(activity) {
        val listener = object : OrientationEventListener(ctx) {
            override fun onOrientationChanged(deg: Int) {
                val a = activity ?: return
                if (deg == ORIENTATION_UNKNOWN) return
                // With auto-rotate off, lifting the lock would turn the screen back upright at once.
                val autoRotate = Settings.System.getInt(ctx.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
                if (!autoRotate && a.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) return
                val upright = deg < 20 || deg > 340
                val sideways = deg in 70..110 || deg in 250..290
                when (a.requestedOrientation) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> if (sideways) a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT -> if (upright) a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
    }
}
