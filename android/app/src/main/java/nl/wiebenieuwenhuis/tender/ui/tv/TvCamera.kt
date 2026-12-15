package nl.wiebenieuwenhuis.tender.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.CameraConfig
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import nl.wiebenieuwenhuis.tender.ui.components.LabelIcon
import nl.wiebenieuwenhuis.tender.ui.components.RefreshingImage

/**
 * The controls over a camera on a TV: its name at the top, the other cameras in a strip at the
 * bottom (left and right zap while nothing has focus, as the channel keys do) and big buttons
 * with words under it.
 */
@Composable
fun BoxScope.TvCameraOverlay(
    conn: ServerConnection,
    camera: CameraConfig,
    subtitle: String,
    objects: List<String>,
    order: List<String>,
    onSwitchTo: (String) -> Unit,
    status: @Composable RowScope.() -> Unit,
    buttons: @Composable RowScope.() -> Unit,
) {
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(120.dp)
        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent))))
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(210.dp)
        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f), Color.Black.copy(alpha = 0.92f)))))
    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = TvSafeX, vertical = TvSafeY),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(camera.displayName, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(subtitle, color = Color(0xFFC9CDD6), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        objects.forEach { LabelIcon(it, size = 22.dp) }
        status()
    }
    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(bottom = TvSafeY)) {
        if (order.size > 1) {
            val client = conn.client
            val strip = rememberLazyListState()
            LaunchedEffect(camera.name) { order.indexOf(camera.name).takeIf { it > 0 }?.let { strip.scrollToItem((it - 2).coerceAtLeast(0)) } }
            LazyRow(state = strip, contentPadding = PaddingValues(horizontal = TvSafeX, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(order, key = { it }) { name ->
                    val current = name == camera.name
                    TvCard(Modifier.size(104.dp, 58.dp).then(if (current) Modifier.border(2.dp, TvColors.accent, RoundedCornerShape(9.dp)) else Modifier),
                        onClick = { if (!current) onSwitchTo(name) }) {
                        // Fetched fresh each time the strip appears, not on a timer (an interval of 0 loads once).
                        if (client != null) RefreshingImage(client.latestImageUrl(name, 180), 0L, Modifier.fillMaxSize())
                        Text(conn.camera(name)?.displayName ?: Format.prettyName(name),
                            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            color = Color.White, fontSize = 11.sp, fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Row(Modifier.padding(horizontal = TvSafeX), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            buttons()
        }
    }
}

/** Frigate's switches for a camera, as rows in a panel: detection, recordings, notifications, the camera itself. */
@Composable
fun ColumnScope.TvCameraSwitchRows(conn: ServerConnection, camera: CameraConfig, close: () -> Unit) {
    val on = conn.isCameraEnabled(camera)
    // A viewer of a camera without notifications has nothing here: no empty "Frigate" heading.
    if (!(on && (conn.isAdmin || conn.hasNotifications(camera))) && !(conn.isAdmin && camera.canSwitchOff)) return
    TvPanelHeader("Frigate")
    // Switching is for admins, as in Frigate's camera menu; anyone may pause notifications.
    if (on && conn.isAdmin) {
        TvSwitchRow(stringResource(R.string.detection), conn.isDetectEnabled(camera), busy = conn.isSwitchPending(camera, "detect")) {
            conn.setDetectEnabled(camera, it)
        }
        if (conn.canSwitchRecording(camera)) TvSwitchRow(stringResource(R.string.recordings), conn.isRecordEnabled(camera),
            busy = conn.isSwitchPending(camera, "recordings")) { conn.setRecordEnabled(camera, it) }
    }
    if (on && conn.hasNotifications(camera)) {
        val until = conn.notificationsPaused(camera)
        if (until != null) {
            TvPanelRow(stringResource(R.string.resume_notifications, Format.time(until)), icon = Icons.Outlined.Notifications) {
                conn.pauseNotifications(camera, 0); close()
            }
        } else {
            TvPanelHeader(stringResource(R.string.pause_notifications))
            listOf(30 to R.string.minutes_30, 60 to R.string.hour_1, 480 to R.string.hours_8, 1440 to R.string.hours_24).forEach { (m, t) ->
                TvPanelRow(stringResource(t), icon = Icons.Outlined.NotificationsOff) { conn.pauseNotifications(camera, m); close() }
            }
        }
    }
    if (conn.isAdmin && camera.canSwitchOff) TvPanelRow(stringResource(if (on) R.string.switch_camera_off else R.string.switch_camera_on),
        icon = Icons.Outlined.PowerSettingsNew, busy = conn.isSwitchPending(camera, "enabled")) { conn.setCameraEnabled(camera, !on); close() }
}
