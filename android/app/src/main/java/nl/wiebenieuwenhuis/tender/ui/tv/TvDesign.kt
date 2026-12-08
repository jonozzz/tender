package nl.wiebenieuwenhuis.tender.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.ui.SettingsTab
import nl.wiebenieuwenhuis.tender.ui.selectTab
import java.util.Date

/**
 * The TV's own look, made for a screen across the room and a remote: tabs at the top instead of
 * a rail, big pill buttons, cards that grow when they have focus, and a panel from the right
 * for every menu. The sizes follow a 1080p TV, where the screen is 960 × 540 dp.
 */
object TvColors {
    val background = Color(0xFF0D0F13)
    val card = Color(0xFF1A1D23)
    val pill = Color(0xFF1F232B)
    val pillOn = Color(0xFF2F3A52)
    val onPillOn = Color(0xFFDBE6FF)
    val text = Color(0xFFEEF0F5)
    val secondary = Color(0xFFA9AEBB)
    val dim = Color(0xFF9AA0AD)
    val accent = Color(0xFF9DB8FF)
    val focus = Color(0xFFEEF0F5)
    val onFocus = Color(0xFF111111)
    val panel = Color(0xFF16191F)
}

/** The space a TV may cut off at its edges. */
val TvSafeX: Dp = 48.dp
val TvSafeY: Dp = 22.dp

/** A panel from the right: a menu, a filter or a choice. Shown over everything, also the tabs. */
class TvPanel(val title: String, val overline: String? = null, val content: @Composable ColumnScope.(close: () -> Unit) -> Unit)

object TvChrome {
    /**
     * Live after a while without a key: the tabs and group pills step aside and the cameras fill
     * the screen. The next key only brings them back.
     */
    var idle by mutableStateOf(false)
    /** When a key was last pressed (uptime ms), to know when Live may go idle. */
    var lastKey by mutableLongStateOf(0L)
    /** The panel shown, if any. */
    var panel by mutableStateOf<TvPanel?>(null)
    /** Focused elements that show their focus themselves (a white pill), so the ring stays away. */
    var ringless by mutableIntStateOf(0)
    /** Asks the screen below to take the focus back after the panel closed. */
    var restoreFocus by mutableIntStateOf(0)
    /** Where the focus goes back to: what opened the panel. */
    var returnTo: FocusRequester? = null
    /** Whether a panel is on screen, also while it slides away after closing. */
    var panelOnScreen by mutableStateOf(false)

    fun open(title: String, overline: String? = null, returnTo: FocusRequester? = null, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
        this.returnTo = returnTo
        panel = TvPanel(title, overline, content)
    }

    fun close() {
        if (panel == null) return
        panel = null
        restoreFocus++
    }
}

/** For an element that shows its own focus: no ring around it while it has focus. */
@Composable
fun Modifier.tvRingless(): Modifier {
    val tracker = remember { RinglessTracker() }
    androidx.compose.runtime.DisposableEffect(tracker) { onDispose { tracker.release() } }
    return this.then(Modifier.onFocusChanged(tracker))
}

private class RinglessTracker : (androidx.compose.ui.focus.FocusState) -> Unit {
    private var counted = false
    override fun invoke(s: androidx.compose.ui.focus.FocusState) {
        if (s.isFocused && !counted) { TvChrome.ringless++; counted = true }
        else if (!s.isFocused) release()
    }
    fun release() { if (counted) { TvChrome.ringless--; counted = false } }
}

/** A focusable that knows whether it has focus. */
@Composable
private fun rememberFocused(): Pair<Boolean, Modifier> {
    var focused by remember { mutableStateOf(false) }
    return focused to Modifier.onFocusChanged { focused = it.isFocused }
}

// MARK: top bar

class TvTab(val route: Any, val title: Int, val badge: () -> Int = { 0 })

/** The tabs along the top, with the server's state, the time and Settings at the right. */
@Composable
fun TvTopBar(tabs: List<TvTab>, nav: NavHostController, section: Any, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(start = TvSafeX - 13.dp, end = TvSafeX - 8.dp, top = TvSafeY, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        for (t in tabs) {
            val selected = section == t.route
            TvTabButton(stringResource(t.title), selected, t.badge()) { selectTab(nav, t.route, selected) }
        }
        Spacer(Modifier.weight(1f))
        ServerState()
        TvClock(Modifier.padding(start = 9.dp, end = 4.dp))
        val settingsSelected = section == SettingsTab
        TvIconButton(Icons.Outlined.Settings, stringResource(R.string.settings), selected = settingsSelected) {
            selectTab(nav, SettingsTab, settingsSelected)
        }
    }
}

@Composable
private fun TvTabButton(title: String, selected: Boolean, badge: Int, onClick: () -> Unit) {
    val (focused, track) = rememberFocused()
    Box(
        Modifier.height(28.dp).clip(RoundedCornerShape(14.dp))
            .background(if (focused) TvColors.focus else Color.Transparent)
            .then(track).tvRingless()
            .combinedClickable(interactionSource = null, indication = null, onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 14.5.sp, maxLines = 1,
                fontWeight = if (selected || focused) FontWeight.Bold else FontWeight.Medium,
                color = when { focused -> TvColors.onFocus; selected -> Color.White; else -> TvColors.secondary })
            if (badge > 0) {
                Spacer(Modifier.width(6.dp))
                // At least as wide as it is tall: a circle for one digit, a pill for more.
                Box(Modifier.heightIn(min = 17.dp).widthIn(min = 17.dp).background(Color(0xFFE5484D), CircleShape).padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center) {
                    Text(if (badge > 99) "99+" else badge.toString(), color = Color.White, fontSize = 10.sp, lineHeight = 12.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        if (selected && !focused) Box(Modifier.matchParentSize().padding(bottom = 1.dp), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(TvColors.accent, RoundedCornerShape(1.dp)))
        }
    }
}

/** A round button with only an icon, white when it has focus. */
@Composable
fun TvIconButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit) {
    val (focused, track) = rememberFocused()
    Box(
        modifier.size(28.dp).clip(CircleShape)
            .background(when { focused -> TvColors.focus; selected -> TvColors.pillOn; else -> Color.Transparent })
            .then(track).tvRingless()
            .combinedClickable(interactionSource = null, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(17.dp), tint = if (focused) TvColors.onFocus else TvColors.secondary)
    }
}

@Composable
private fun ServerState() {
    val conns = AppModel.scopedConnections
    if (conns.isEmpty()) return
    val online = conns.count { it.isOnline }
    val color = when (online) { conns.size -> Color(0xFF3DDC84); 0 -> Color(0xFFE5484D); else -> Color(0xFFF5C518) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(if (conns.size == 1) conns[0].server.name else stringResource(R.string.tv_servers_online, online, conns.size),
            fontSize = 13.sp, color = Color(0xFFC9CDD6), maxLines = 1)
    }
}

/** The time, as TV home screens show it. */
@Composable
fun TvClock(modifier: Modifier = Modifier) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (isActive) { delay(5_000); now = System.currentTimeMillis() } }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Text(android.text.format.DateFormat.getTimeFormat(ctx).format(Date(now)), modifier,
        fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White, maxLines = 1)
}

// MARK: pills and buttons

/** A pill: a choice (selected: lit) or a button. White with dark text when it has focus. */
@Composable
fun TvPill(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    leading: (@Composable (tint: Color) -> Unit)? = null,
    selected: Boolean = false,
    busy: Boolean = false,
    large: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val (focused, track) = rememberFocused()
    val fg = when { focused -> TvColors.onFocus; selected -> TvColors.onPillOn; else -> Color(0xFFDFE2EA) }
    Row(
        modifier.height(if (large) 32.dp else 26.dp).clip(CircleShape)
            .background(when { focused -> TvColors.focus; selected -> TvColors.pillOn; else -> TvColors.pill })
            .then(track).tvRingless()
            .combinedClickable(interactionSource = null, indication = null, onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = if (large) 16.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(14.dp), color = fg, strokeWidth = 2.dp)
        else if (leading != null) leading(fg)
        else if (icon != null) Icon(icon, null, Modifier.size(if (large) 17.dp else 15.dp), tint = fg)
        Text(text, fontSize = if (large) 14.sp else 12.5.sp, fontWeight = FontWeight.Medium, color = fg, maxLines = 1)
    }
}

// MARK: cards

/**
 * A picture card in a row: grows a little and gets a white edge when it has focus. OK opens it,
 * holding OK offers more (in a panel).
 */
@Composable
fun TvCard(
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onFocus: (() -> Unit)? = null,
    onClick: () -> Unit,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, label = "card")
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier.scale(scale).clip(shape).background(TvColors.card)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocus?.invoke() }.tvRingless()
            .combinedClickable(interactionSource = null, indication = null, onLongClick = onLongClick, onClick = onClick),
    ) {
        content(focused)
        if (focused) Box(Modifier.matchParentSize().border(2.5.dp, Color.White, shape))
    }
}

/** A row's title, with a quieter count or date beside it. */
@Composable
fun TvRowTitle(title: String, sub: String? = null, modifier: Modifier = Modifier) {
    Row(modifier.padding(bottom = 9.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
        if (sub != null) {
            Spacer(Modifier.width(8.dp))
            Text(sub, fontSize = 12.sp, color = TvColors.dim, maxLines = 1)
        }
    }
}

// MARK: panel

/** Shows [TvChrome.panel] over the whole screen, with the screen below dimmed. Back closes it. */
@Composable
fun TvPanelHost() {
    val panel = TvChrome.panel
    BackHandler(panel != null) { TvChrome.close() }
    AnimatedVisibility(panel != null, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
    }
    // The last panel stays while it slides away.
    var shown by remember { mutableStateOf<TvPanel?>(null) }
    if (panel != null) shown = panel
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
        // It slides back out the way it came, quickly; the focus goes back to the screen below once
        // it is gone ([panelOnScreen]).
        AnimatedVisibility(panel != null, enter = slideInHorizontally { it }, exit = slideOutHorizontally(tween(180)) { it }) {
            androidx.compose.runtime.DisposableEffect(Unit) { TvChrome.panelOnScreen = true; onDispose { TvChrome.panelOnScreen = false } }
            val p = shown ?: return@AnimatedVisibility
            val first = remember(p) { FocusRequester() }
            LaunchedEffect(p) { withFrameNanos { }; runCatching { first.requestFocus() } }
            Column(
                Modifier.width(350.dp).fillMaxHeight().background(TvColors.panel)
                    .focusRequester(first)
                    .focusProperties { onExit = { cancelFocusChange() } }
                    .focusGroup()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 28.dp, end = TvSafeX - 8.dp, top = TvSafeY + 12.dp, bottom = TvSafeY),
            ) {
                p.overline?.let { Text(it.uppercase(), fontSize = 11.sp, letterSpacing = 1.sp, color = TvColors.dim, maxLines = 1) }
                Text(p.title, Modifier.padding(top = 2.dp, bottom = 14.dp), fontSize = 21.sp, fontWeight = FontWeight.SemiBold,
                    color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                p.content(this) { TvChrome.close() }
            }
        }
    }
}

/** A row in a panel: white with dark text when it has focus. */
@Composable
fun TvPanelRow(
    title: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    icon: ImageVector? = null,
    leading: (@Composable (tint: Color) -> Unit)? = null,
    chevron: Boolean = false,
    checked: Boolean? = null,
    destructive: Boolean = false,
    busy: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val (focused, track) = rememberFocused()
    val fg = when { focused -> TvColors.onFocus; destructive -> Color(0xFFFF6B6B); !enabled -> TvColors.dim; else -> TvColors.text }
    Row(
        modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(10.dp))
            .background(if (focused) TvColors.focus else Color.Transparent)
            .then(track).tvRingless()
            .combinedClickable(enabled = enabled, interactionSource = null, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) { leading(fg); Spacer(Modifier.width(10.dp)) }
        else if (icon != null) { Icon(icon, null, Modifier.size(18.dp), tint = fg); Spacer(Modifier.width(10.dp)) }
        Text(title, Modifier.weight(1f), fontSize = 14.sp, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (busy) CircularProgressIndicator(Modifier.size(16.dp), color = fg, strokeWidth = 2.dp)
        value?.let { Text(it, Modifier.padding(start = 8.dp), fontSize = 13.sp, color = if (focused) Color(0xFF444444) else TvColors.dim, maxLines = 1) }
        if (checked != null) TvSwitch(checked, focused)
        else if (chevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = if (focused) TvColors.onFocus else TvColors.dim)
    }
}

/** A switch row; the whole row flips it. */
@Composable
fun TvSwitchRow(title: String, checked: Boolean, modifier: Modifier = Modifier, busy: Boolean = false, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    TvPanelRow(title, modifier, checked = if (busy) null else checked, busy = busy, enabled = enabled && !busy) { onChange(!checked) }
}

@Composable
private fun TvSwitch(checked: Boolean, focused: Boolean) {
    Switch(checked, onCheckedChange = null, Modifier.scale(0.8f).focusProperties { canFocus = false },
        colors = SwitchDefaults.colors(
            checkedTrackColor = Color(0xFF5B9BFF), checkedThumbColor = Color.White,
            uncheckedTrackColor = if (focused) Color(0xFFCCCCCC) else Color(0xFF2A2E35), uncheckedThumbColor = if (focused) Color(0xFF666666) else Color(0xFF9AA0AD),
            uncheckedBorderColor = Color.Transparent,
        ))
}

/** A tick in front of the chosen row of a choice, or the same space empty. */
@Composable
fun TvCheck(checked: Boolean, tint: Color) {
    Box(Modifier.size(18.dp)) { if (checked) Icon(androidx.compose.material.icons.Icons.Filled.Check, null, Modifier.size(18.dp), tint = tint) }
}

/** A quiet header between groups of rows in a panel. */
@Composable
fun TvPanelHeader(title: String) {
    Text(title.uppercase(), Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp), fontSize = 11.sp, letterSpacing = 1.sp,
        color = TvColors.dim, maxLines = 1)
}

/** Waits a frame (so the target is laid out), then moves the focus there. */
suspend fun FocusRequester.focusSoon() {
    withFrameNanos { }
    runCatching { requestFocus() }
}
