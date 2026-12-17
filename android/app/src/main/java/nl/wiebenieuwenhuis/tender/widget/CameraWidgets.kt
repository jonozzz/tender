package nl.wiebenieuwenhuis.tender.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.app.usage.UsageStatsManager
import android.os.PowerManager
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import nl.wiebenieuwenhuis.tender.MainActivity
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.CameraConfig
import nl.wiebenieuwenhuis.tender.api.FrigateClient
import nl.wiebenieuwenhuis.tender.api.FrigateException
import nl.wiebenieuwenhuis.tender.api.FrigateJson
import nl.wiebenieuwenhuis.tender.app.AppLock
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.app.Prefs
import nl.wiebenieuwenhuis.tender.app.ServerConfig
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The camera a home screen widget shows; `name` is the camera's name as shown, kept for when the server is out of reach. */
@Serializable
data class CameraWidgetConfig(val server: String, val camera: String, val name: String)

/** Home screen widgets: a camera tile with the camera's latest picture. Tapping it opens the camera. */
object CameraWidgets {
    private const val DEFAULT_WIDTH_DP = 180
    private const val DEFAULT_HEIGHT_DP = 110
    private const val CORNER_DP = 16f
    /** The picture goes to the launcher in a binder message, which has a size limit. */
    private const val MAX_PIXELS = 960f
    private const val FETCH_TIMEOUT_MS = 25_000L

    /** The address that worked last for a server, tried first next time. */
    private val lastGood = ConcurrentHashMap<String, String>()

    private class Size(val width: Int, val height: Int, val radius: Float)

    fun debug(message: String, error: Throwable? = null) {
        if (error != null) Log.w("Tender", "DEBUG_WIDGET $message", error) else Log.d("Tender", "DEBUG_WIDGET $message")
    }

    /** Doze or no validated network: Android keeps the update off the network, which says nothing about the server. */
    private fun networkBlocked(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        return context.getSystemService(PowerManager::class.java)?.isDeviceIdleMode == true || !validated
    }

    /** What may keep a background update off the network: no validated network, Doze, or an app standby bucket. */
    private fun environment(context: Context): String {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val network = if (caps == null) "none" else "wifi=${caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)} " +
            "cellular=${caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)} " +
            "validated=${caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)} " +
            "metered=${!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)}"
        val idle = context.getSystemService(PowerManager::class.java)?.isDeviceIdleMode
        val bucket = context.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket
        val saver = context.getSystemService(PowerManager::class.java)?.isPowerSaveMode
        return "network[$network] dozing=$idle batterySaver=$saver standbyBucket=$bucket"
    }

    private fun key(id: Int) = "cameraWidget.$id"
    private fun cacheFile(context: Context, id: Int) = File(context.cacheDir, "widget-$id.jpg")

    fun load(id: Int): CameraWidgetConfig? = Prefs.string(key(id))?.let {
        runCatching { FrigateJson.decodeFromString(CameraWidgetConfig.serializer(), it) }.getOrNull()
    }

    fun save(context: Context, id: Int, config: CameraWidgetConfig) {
        Prefs.setString(key(id), FrigateJson.encodeToString(CameraWidgetConfig.serializer(), config))
        cacheFile(context, id).delete()
    }

    fun forget(context: Context, id: Int) {
        Prefs.setString(key(id), null)
        cacheFile(context, id).delete()
    }

    fun ids(context: Context): IntArray =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, CameraWidgetProvider::class.java))

    // MARK: Server

    /** An authenticated client for the server, through its home address or its remote one. */
    private suspend fun openClient(server: ServerConfig): FrigateClient {
        val urls = listOfNotNull(server.url, server.remoteUrl?.takeIf { it.isNotBlank() })
            .mapNotNull { ServerConfig.normalizedUrl(it) }.distinct()
            .sortedByDescending { it == lastGood[server.id] }
        val password = server.password
        var failure: Exception? = null
        debug("openClient: server=${server.name} candidates=${urls.map { Uri.parse(it).host + ":" + Uri.parse(it).port }} lastGood=${lastGood[server.id]?.let { Uri.parse(it).host }} passwordSet=${!password.isNullOrEmpty()}")
        for (url in urls) {
            val client = FrigateClient.of(url) ?: continue
            val started = System.currentTimeMillis()
            try {
                ServerConnection.authenticate(client, server, password)
                lastGood[server.id] = url
                debug("openClient: ${Uri.parse(url).host} ok in ${System.currentTimeMillis() - started} ms")
                return client
            } catch (e: CancellationException) {
                debug("openClient: ${Uri.parse(url).host} cancelled after ${System.currentTimeMillis() - started} ms")
                throw e
            } catch (e: Exception) {
                debug("openClient: ${Uri.parse(url).host} failed after ${System.currentTimeMillis() - started} ms: ${e.javaClass.simpleName}", e)
                failure = e
            }
        }
        throw failure ?: FrigateException.InvalidUrl()
    }

    /** The server's cameras that the signed-in user may see, for the widget's camera choice. */
    suspend fun cameras(server: ServerConfig): List<CameraConfig> {
        AppModel.connection(server.id)?.takeIf { it.isOnline && it.cameras.isNotEmpty() }?.let { return it.cameras }
        val client = openClient(server)
        val all = client.config().orderedCameras
        val profile = client.profile()
        val allowed = profile?.allowedCameras
        // As ServerConnection.cameras: admins and viewers see every camera, any other role only its own list.
        val role = profile?.role
        return if (allowed == null || role == null || role == "admin" || role == "viewer") all else all.filter { it.name in allowed }
    }

    /** The app's own client may be stale after a while (another network, an expired login): then a new one is opened. */
    private suspend fun snapshot(server: ServerConfig, camera: String, size: Size): ByteArray {
        val conn = AppModel.connection(server.id)
        val shared = conn?.takeIf { it.isOnline }?.client
        debug("snapshot: connectionStatus=${conn?.status} sharedClient=${shared?.baseUrl?.host}")
        if (shared != null) {
            try {
                return fetch(shared, server, camera, size).also { debug("snapshot: shared client ok, ${it.size} bytes") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                debug("snapshot: shared client failed: ${e.javaClass.simpleName}", e)
            }
        }
        return fetch(openClient(server), server, camera, size).also { debug("snapshot: new client ok, ${it.size} bytes") }
    }

    private suspend fun fetch(client: FrigateClient, server: ServerConfig, camera: String, size: Size): ByteArray {
        val height = max(size.height, size.width * 9 / 16).coerceIn(240, 1080)
        val path = "api/$camera/latest.jpg"
        val query = mapOf("height" to height.toString())
        return try {
            client.data(path, query, timeoutSeconds = 10)
        } catch (e: FrigateException.Unauthorized) {
            // Frigate's login cookie expires; the version probe in authenticate does not notice, so sign in again here.
            val user = server.username
            debug("fetch: unauthorized on ${client.baseUrl.host}, signsInAtFrigate=${server.signsInAtFrigate} user=${!user.isNullOrEmpty()}")
            if (!server.signsInAtFrigate || user.isNullOrEmpty()) throw e
            client.login(user, server.password ?: "")
            debug("fetch: signed in again, retrying")
            client.data(path, query, timeoutSeconds = 10)
        }
    }

    // MARK: Updating

    /** Fetches the camera's latest picture and shows it; without an answer the last picture stays, marked offline. */
    suspend fun refresh(context: Context, id: Int) {
        val config = load(id) ?: return
        val server = AppModel.servers.firstOrNull { it.id == config.server }
        // Locked, or the server gone: nothing to fetch, and render shows why.
        if (server == null || AppLock.enabled) {
            debug("refresh $id: skipped, serverFound=${server != null} appLock=${AppLock.enabled}")
            render(context, id)
            return
        }
        val size = sizeOf(context, id)
        val started = System.currentTimeMillis()
        debug("refresh $id: start camera=${config.camera} ${environment(context)}")
        var timedOut = false
        val picture = try {
            withTimeoutOrNull(FETCH_TIMEOUT_MS) { snapshot(server, config.camera, size) }.also { timedOut = it == null }
        } catch (e: CancellationException) {
            debug("refresh $id: cancelled after ${System.currentTimeMillis() - started} ms")
            throw e
        } catch (e: Exception) {
            debug("refresh $id: failed after ${System.currentTimeMillis() - started} ms: ${e.javaClass.simpleName}: ${e.message}", e)
            null
        }
        if (timedOut) debug("refresh $id: timed out after ${FETCH_TIMEOUT_MS} ms")
        else if (picture != null) debug("refresh $id: ok in ${System.currentTimeMillis() - started} ms")
        // Without network access the last picture stays as it is, and a job tries again when the network is back.
        val deferred = picture == null && networkBlocked(context)
        if (deferred) {
            debug("refresh $id: network blocked, retrying when it is back")
            CameraWidgetRefreshJob.schedule(context)
        }
        render(context, id, fresh = picture, offline = picture == null && !deferred)
    }

    /** Draws the widget from `fresh`, or else from the last picture kept. No network. */
    fun render(context: Context, id: Int, fresh: ByteArray? = null, offline: Boolean = false) {
        val config = load(id) ?: return
        val server = AppModel.servers.firstOrNull { it.id == config.server }
        debug("render $id: fresh=${fresh?.size} offline=$offline cached=${cacheFile(context, id).exists()}")
        // With the app lock on a widget shows no picture, and none is kept.
        val locked = AppLock.enabled
        val cache = cacheFile(context, id)
        var source: Bitmap? = null
        if (server != null && !locked) {
            if (fresh != null) {
                source = decode(fresh)
                if (source != null) runCatching { cache.writeBytes(fresh) }
            }
            if (source == null && cache.exists()) source = runCatching { decode(cache.readBytes()) }.getOrNull()
        } else {
            cache.delete()
        }
        val name = AppModel.connection(config.server)?.camera(config.camera)?.displayName ?: config.name
        val size = sizeOf(context, id)
        val message = when {
            server == null -> R.string.widget_server_removed
            locked -> R.string.unlock_tender
            else -> null
        }

        val views = RemoteViews(context.packageName, R.layout.widget_camera)
        views.setImageViewBitmap(R.id.widget_picture, picture(source, size, dim = offline))
        views.setContentDescription(R.id.widget_picture, name)
        views.setViewVisibility(R.id.widget_status, if (offline && message == null) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_message, if (message != null) View.VISIBLE else View.GONE)
        if (message != null) views.setTextViewText(R.id.widget_message, context.getString(message))
        views.setOnClickPendingIntent(R.id.widget_root, openCamera(context, id, server, config.camera))
        AppWidgetManager.getInstance(context).updateAppWidget(id, views)
    }

    private fun decode(bytes: ByteArray): Bitmap? = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

    private fun openCamera(context: Context, id: Int, server: ServerConfig?, camera: String): PendingIntent {
        val intent = if (server == null) {
            Intent(context, MainActivity::class.java)
        } else {
            val uri = Uri.Builder().scheme("frigate").authority("camera").appendPath(camera).appendQueryParameter("server", server.id).build()
            Intent(Intent.ACTION_VIEW, uri, context, MainActivity::class.java)
        }
        return PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    // MARK: Drawing

    /** The widget's size in pixels, at the shape the launcher gives it now (it differs by orientation). */
    private fun sizeOf(context: Context, id: Int): Size {
        val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(id)
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val widthDp = options.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            .takeIf { it > 0 } ?: DEFAULT_WIDTH_DP
        val heightDp = options.getInt(if (landscape) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            .takeIf { it > 0 } ?: DEFAULT_HEIGHT_DP
        val density = context.resources.displayMetrics.density
        val scale = min(1f, MAX_PIXELS / (max(widthDp, heightDp) * density))
        return Size(
            max(1, (widthDp * density * scale).roundToInt()),
            max(1, (heightDp * density * scale).roundToInt()),
            CORNER_DP * density * scale,
        )
    }

    /** The picture cropped to the widget's shape with rounded corners; a dark tile without one. */
    private fun picture(source: Bitmap?, size: Size, dim: Boolean): Bitmap {
        val out = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, size.width.toFloat(), size.height.toFloat())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF15171B.toInt() }
        canvas.drawRoundRect(rect, size.radius, size.radius, paint)
        if (source != null) {
            val scale = max(size.width / source.width.toFloat(), size.height / source.height.toFloat())
            val matrix = Matrix().apply {
                setScale(scale, scale)
                postTranslate((size.width - source.width * scale) / 2f, (size.height - source.height * scale) / 2f)
            }
            paint.shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
            // As an offline tile in the app.
            paint.alpha = if (dim) 102 else 255
            canvas.drawRoundRect(rect, size.radius, size.radius, paint)
        }
        return out
    }
}
