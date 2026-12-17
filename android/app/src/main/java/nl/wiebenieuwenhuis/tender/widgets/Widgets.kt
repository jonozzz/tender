package nl.wiebenieuwenhuis.tender.widgets

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.ReviewItem
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.ui.theme.Palette

private object W {
    val card = Color(0xFF15171B)
    val placeholder = Color(0xFF1A1E24)
    val text = Color(0xFFF2F4F7)
    val secondary = Color(0xFF9AA3AF)
    val tertiary = Color(0xFFC9CFD6)
    val alert = Color(0xFFFF6B60)
    val detection = Color(0xFFE5B33E)
    val onLabel = Color(0xFF1A1206)
    val shade = Color(0x99000000)
}

private fun style(color: Color, size: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(color = ColorProvider(color), fontSize = size.sp, fontWeight = weight)

private suspend fun widgetId(context: Context, id: GlanceId) = GlanceAppWidgetManager(context).getAppWidgetId(id)

// MARK: - Camera

class CameraWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val choice = WidgetChoices.cameras(context, widgetId(context, id)).firstOrNull()
        val conn = WidgetData.connection(choice?.first)
        val client = conn?.client
        val camera = conn?.cameras?.let { cams -> cams.firstOrNull { it.name == choice?.second } ?: cams.firstOrNull() }
        val image = if (client != null && camera != null) WidgetData.snapshot(client, camera.name, 400) else null
        val review = if (client != null && camera != null) WidgetData.latestReview(client, camera.name) else null
        val recent = review?.takeIf { it.startTime > System.currentTimeMillis() / 1000.0 - 24 * 3600 }
        val problem = if (image == null) WidgetData.problem(context, conn) else null
        val title = camera?.displayName ?: context.getString(R.string.widget_camera)
        val intent = if (conn != null && camera != null) WidgetData.cameraIntent(context, conn, camera.name) else WidgetData.reviewTabIntent(context, null)
        provideContent {
            Picture(image, GlanceModifier.fillMaxSize().clickable(actionStartActivity(intent))) {
                if (problem != null) {
                    Box(GlanceModifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                        Text(problem, style = style(W.secondary, 13), maxLines = 3)
                    }
                }
                recent?.labels?.firstOrNull()?.let { label ->
                    Box(GlanceModifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.TopStart) { LabelChip(label) }
                }
                Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
                    Column(GlanceModifier.fillMaxWidth().background(W.shade).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(title, style = style(W.text, 15, FontWeight.Medium), maxLines = 1)
                        recent?.let { Text(WidgetData.time(context, it.startTime), style = style(W.tertiary, 12), maxLines = 1) }
                    }
                }
            }
        }
    }
}

class CameraWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = CameraWidget()
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { WidgetChoices.forget(context, it) }
    }
}

// MARK: - Cameras

class CamerasWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(DpSize(250.dp, 110.dp), DpSize(250.dp, 250.dp)))

    private class Tile(val title: String, val image: Bitmap?, val intent: Intent)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val chosen = WidgetChoices.cameras(context, widgetId(context, id))
        // The chosen cameras, else the first server's first four.
        val picked = chosen.ifEmpty {
            val conn = AppModel.orderedConnections.firstOrNull()
            val first = conn?.let { WidgetData.connection(it.id) }
            first?.cameras?.take(4)?.map { first.id to it.name } ?: emptyList()
        }.take(4)
        val tiles = picked.mapNotNull { (serverId, name) ->
            val conn = WidgetData.connection(serverId) ?: return@mapNotNull null
            val camera = conn.cameras.firstOrNull { it.name == name } ?: return@mapNotNull null
            Tile(camera.displayName, conn.client?.let { WidgetData.snapshot(it, name, 300) }, WidgetData.cameraIntent(context, conn, name))
        }
        val servers = picked.map { it.first }.distinct()
        val heading = servers.singleOrNull()?.let { AppModel.connection(it)?.server?.name }
        val problem = if (tiles.none { it.image != null }) WidgetData.problem(context, picked.firstOrNull()?.let { AppModel.connection(it.first) } ?: AppModel.orderedConnections.firstOrNull()) else null
        provideContent {
            val tall = LocalSize.current.height >= 200.dp
            val shown = if (tall) tiles else tiles.take(2)
            Column(GlanceModifier.fillMaxSize().background(W.card).cornerRadius(24.dp).padding(12.dp)) {
                if (tall && heading != null) {
                    Text(heading, style = style(W.text, 14, FontWeight.Medium), maxLines = 1)
                    Spacer(GlanceModifier.height(8.dp))
                }
                if (problem != null) {
                    Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(problem, style = style(W.secondary, 13), maxLines = 3) }
                } else {
                    shown.chunked(2).forEachIndexed { row, pair ->
                        if (row > 0) Spacer(GlanceModifier.height(8.dp))
                        Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                            pair.forEachIndexed { i, tile ->
                                if (i > 0) Spacer(GlanceModifier.width(8.dp))
                                Box(GlanceModifier.defaultWeight().fillMaxHeight().cornerRadius(14.dp)) {
                                    Picture(tile.image, GlanceModifier.fillMaxSize().clickable(actionStartActivity(tile.intent))) {
                                        Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
                                            Text(tile.title, style = style(W.text, 12, FontWeight.Medium), maxLines = 1,
                                                modifier = GlanceModifier.fillMaxWidth().background(W.shade).padding(horizontal = 8.dp, vertical = 4.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

class CamerasWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = CamerasWidget()
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { WidgetChoices.forget(context, it) }
    }
}

// MARK: - Review

class ReviewWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val conn = WidgetData.connection(WidgetChoices.server(context, widgetId(context, id)))
        val counts = conn?.client?.let { client -> runCatching { client.reviewSummary() }.getOrNull() }
        val problem = if (counts == null) WidgetData.problem(context, conn) else null
        val intent = WidgetData.reviewTabIntent(context, conn)
        provideContent {
            Column(GlanceModifier.fillMaxSize().background(W.card).cornerRadius(24.dp).padding(16.dp).clickable(actionStartActivity(intent))) {
                Text(conn?.server?.name ?: context.getString(R.string.app_name), style = style(W.secondary, 13, FontWeight.Medium), maxLines = 1)
                Spacer(GlanceModifier.defaultWeight())
                if (counts != null) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${counts.unreviewedAlerts}", style = style(W.alert, 36, FontWeight.Bold))
                        Spacer(GlanceModifier.width(8.dp))
                        Text(context.getString(R.string.widget_alerts), style = style(W.text, 15, FontWeight.Medium), maxLines = 1,
                            modifier = GlanceModifier.padding(bottom = 6.dp))
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${counts.unreviewedDetections}", style = style(W.detection, 22, FontWeight.Bold))
                        Spacer(GlanceModifier.width(8.dp))
                        Text(context.getString(R.string.widget_detections), style = style(W.tertiary, 13), maxLines = 1,
                            modifier = GlanceModifier.padding(bottom = 3.dp))
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    Text(context.getString(R.string.widget_unreviewed), style = style(W.secondary, 12), maxLines = 1)
                } else {
                    Text(problem ?: "", style = style(W.secondary, 13), maxLines = 3)
                    Spacer(GlanceModifier.defaultWeight())
                }
            }
        }
    }
}

class ReviewWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = ReviewWidget()
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { WidgetChoices.forget(context, it) }
    }
}

// MARK: - Latest alert

class LatestAlertWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val conn = WidgetData.connection(WidgetChoices.server(context, widgetId(context, id)))
        val client = conn?.client
        val review: ReviewItem? = client?.let { WidgetData.latestReview(it, alertsOnly = true) }
        val image = if (client != null && review != null) WidgetData.thumbnail(client, review) else null
        val camera = review?.let { r -> conn.cameras.firstOrNull { it.name == r.camera }?.displayName ?: Format.prettyName(r.camera) }
        val problem = if (client == null) WidgetData.problem(context, conn) else null
        val intent = if (conn != null && review != null) WidgetData.reviewIntent(context, conn, review) else WidgetData.reviewTabIntent(context, conn)
        val server = conn?.server?.name ?: context.getString(R.string.app_name)
        provideContent {
            Row(GlanceModifier.fillMaxSize().background(W.card).cornerRadius(24.dp).padding(12.dp).clickable(actionStartActivity(intent)),
                verticalAlignment = Alignment.CenterVertically) {
                if (review != null) {
                    val side = (LocalSize.current.height - 24.dp).coerceAtLeast(48.dp)
                    Box(GlanceModifier.size(side).cornerRadius(16.dp)) { Picture(image, GlanceModifier.fillMaxSize()) {} }
                    Spacer(GlanceModifier.width(14.dp))
                    Column(GlanceModifier.defaultWeight().fillMaxHeight()) {
                        Text(context.getString(R.string.widget_alert).uppercase(), style = style(W.alert, 12, FontWeight.Bold), maxLines = 1)
                        Spacer(GlanceModifier.height(4.dp))
                        Text(camera ?: "", style = style(W.text, 17, FontWeight.Medium), maxLines = 1)
                        Spacer(GlanceModifier.height(6.dp))
                        Row { review.labels.take(2).forEachIndexed { i, label -> if (i > 0) Spacer(GlanceModifier.width(6.dp)); LabelChip(label) } }
                        Spacer(GlanceModifier.height(6.dp))
                        Text(WidgetData.time(context, review.startTime), style = style(W.tertiary, 13), maxLines = 1)
                        Spacer(GlanceModifier.defaultWeight())
                        Text(server, style = style(W.secondary, 12), maxLines = 1)
                    }
                } else {
                    Column(GlanceModifier.fillMaxSize()) {
                        Text(context.getString(R.string.widget_latest_alert), style = style(W.text, 16, FontWeight.Medium), maxLines = 1)
                        Spacer(GlanceModifier.defaultWeight())
                        Text(problem ?: context.getString(R.string.widget_no_alerts), style = style(W.secondary, 13), maxLines = 3)
                        Spacer(GlanceModifier.defaultWeight())
                        Text(server, style = style(W.secondary, 12), maxLines = 1)
                    }
                }
            }
        }
    }
}

class LatestAlertWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = LatestAlertWidget()
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { WidgetChoices.forget(context, it) }
    }
}

// MARK: - Parts

/** A camera picture filling its space, or a dark field while there is none, with content over it. */
@Composable
private fun Picture(image: Bitmap?, modifier: GlanceModifier, content: @Composable () -> Unit) {
    Box(modifier.background(W.placeholder)) {
        if (image != null) {
            Image(ImageProvider(image), contentDescription = null, contentScale = ContentScale.Crop, modifier = GlanceModifier.fillMaxSize())
        }
        content()
    }
}

@Composable
private fun LabelChip(label: String) {
    Text(Format.labelName(label), style = style(W.onLabel, 12, FontWeight.Medium), maxLines = 1,
        modifier = GlanceModifier.background(Palette.labelColor(label)).cornerRadius(10.dp).padding(horizontal = 8.dp, vertical = 2.dp))
}
