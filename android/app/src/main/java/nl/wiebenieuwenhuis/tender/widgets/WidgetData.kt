package nl.wiebenieuwenhuis.tender.widgets

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.edit
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nl.wiebenieuwenhuis.tender.MainActivity
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.app.ConnectionStatus
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import nl.wiebenieuwenhuis.tender.api.FrigateClient
import nl.wiebenieuwenhuis.tender.api.ReviewItem
import nl.wiebenieuwenhuis.tender.api.Severity
import java.util.Calendar
import java.util.Date

/**
 * What the widgets load, as the iOS app's widget extension. The widgets run in the app's own
 * process, so they use its server connections; a widget that updates while the app is closed
 * connects first.
 */
object WidgetData {
    /** The server, else the first one, connected. */
    suspend fun connection(serverId: String?): ServerConnection? {
        val conn = serverId?.let { AppModel.connection(it) } ?: AppModel.orderedConnections.firstOrNull() ?: return null
        if (conn.client == null) withTimeoutOrNull(15_000) { conn.connect() }
        return conn
    }

    /** Why there is nothing to show: the connection's own message ("Wrong username or password"). */
    fun problem(context: Context, conn: ServerConnection?): String = when {
        conn == null -> context.getString(R.string.widget_add_server)
        else -> (conn.status as? ConnectionStatus.Offline)?.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.not_reachable)
    }

    /** A camera's latest frame, small enough for a widget. */
    suspend fun snapshot(client: FrigateClient, camera: String, height: Int): Bitmap? = runCatching {
        val bytes = client.data("api/$camera/latest.jpg", mapOf("h" to height.toString()), timeoutSeconds = 8)
        decode(bytes, height * 16 / 9)
    }.getOrNull()

    suspend fun thumbnail(client: FrigateClient, review: ReviewItem): Bitmap? = runCatching {
        val path = review.thumbnailPath ?: return null
        decode(client.data(path, timeoutSeconds = 8), 480)
    }.getOrNull()

    suspend fun latestReview(client: FrigateClient, camera: String? = null, alertsOnly: Boolean = false): ReviewItem? = runCatching {
        client.reviews(cameras = camera?.let { listOf(it) }, severity = if (alertsOnly) Severity.Alert else null, limit = 1, timeoutSeconds = 8)
            .firstOrNull()
    }.getOrNull()

    /** Decoded and shrunk: a widget's pictures travel to the launcher, which takes only so much. */
    private fun decode(bytes: ByteArray, maxPixels: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPixels) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxPixels) return bitmap
        val f = maxPixels.toFloat() / longest
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * f).toInt(), (bitmap.height * f).toInt(), true)
    }

    /** "14:32" today, "Mon 14:32" before. */
    fun time(context: Context, seconds: Double): String {
        val date = Date((seconds * 1000).toLong())
        val clock = android.text.format.DateFormat.getTimeFormat(context).format(date)
        val today = Calendar.getInstance()
        val then = Calendar.getInstance().apply { time = date }
        if (today.get(Calendar.YEAR) == then.get(Calendar.YEAR) && today.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)) return clock
        return android.text.format.DateFormat.format("EEE", date).toString() + " " + clock
    }

    // MARK: Links into the app (`DeepLinks`), naming the server by its id.

    fun cameraIntent(context: Context, conn: ServerConnection, camera: String) = link(context, "frigate://camera/${Uri.encode(camera)}?server=${conn.id}")
    fun reviewIntent(context: Context, conn: ServerConnection, review: ReviewItem) = link(context, "frigate://event/${review.id}?server=${conn.id}")
    fun reviewTabIntent(context: Context, conn: ServerConnection?) = link(context, "frigate://review" + (conn?.let { "?server=${it.id}" } ?: ""))

    private fun link(context: Context, uri: String) =
        Intent(Intent.ACTION_VIEW, Uri.parse(uri), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    // MARK: Updates

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** After a review notification or marking items reviewed: the counts and the latest alert. */
    fun reviewsChanged(context: Context) {
        val app = context.applicationContext
        scope.launch {
            runCatching { ReviewWidget().updateAll(app) }
            runCatching { LatestAlertWidget().updateAll(app) }
        }
    }

    /** Whether any widget is on the home screen, so the app need not update them otherwise. */
    suspend fun anyPlaced(context: Context): Boolean = runCatching {
        val manager = GlanceAppWidgetManager(context)
        listOf(CameraWidget::class.java, CamerasWidget::class.java, ReviewWidget::class.java, LatestAlertWidget::class.java)
            .any { manager.getGlanceIds(it).isNotEmpty() }
    }.getOrDefault(false)
}

/** Each widget's choice, by its app widget id: a server, a camera ("<server id>/<camera>") or several. */
object WidgetChoices {
    private fun prefs(context: Context) = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    fun server(context: Context, widget: Int): String? = prefs(context).getString("server_$widget", null)
    fun cameras(context: Context, widget: Int): List<Pair<String, String>> =
        prefs(context).getString("cameras_$widget", null)?.split("\n")?.mapNotNull { split(it) } ?: emptyList()

    fun setServer(context: Context, widget: Int, server: String) = prefs(context).edit { putString("server_$widget", server) }
    fun setCameras(context: Context, widget: Int, cameras: List<Pair<String, String>>) =
        prefs(context).edit { putString("cameras_$widget", cameras.joinToString("\n") { "${it.first}/${it.second}" }) }

    fun forget(context: Context, widget: Int) = prefs(context).edit { remove("server_$widget"); remove("cameras_$widget") }

    private fun split(s: String): Pair<String, String>? {
        val i = s.indexOf('/')
        return if (i > 0) s.substring(0, i) to s.substring(i + 1) else null
    }
}
