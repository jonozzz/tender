package nl.wiebenieuwenhuis.tender.push

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.FrigateClient
import nl.wiebenieuwenhuis.tender.api.FrigateException
import nl.wiebenieuwenhuis.tender.api.FrigateJson
import nl.wiebenieuwenhuis.tender.api.Http
import nl.wiebenieuwenhuis.tender.api.L
import nl.wiebenieuwenhuis.tender.api.dbl
import nl.wiebenieuwenhuis.tender.api.get
import nl.wiebenieuwenhuis.tender.api.jsonOf
import nl.wiebenieuwenhuis.tender.api.str
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.app.ServerConfig
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException

/**
 * The actions on a review's notification, done in the background without opening the app, as in
 * Frigate's own notifications and camera menu:
 * - "Mark reviewed": Frigate's `reviews/viewed` for the review, open to every user. The
 *   notification then goes away.
 * - "Pause for …": Frigate's pause for the camera, the command its camera menu sends
 *   (`<camera>/notifications/suspend`) over the websocket. Frigate takes it only from admins, so
 *   only their notifications offer it ([PushSubscription.canPause]).
 * The app signs in to the server as when connecting. A pause, and anything that fails, is told in
 * a quiet notification. As the iOS app's `NotificationActions`.
 */
class NotificationActions : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val serverId = intent.getStringExtra(EXTRA_SERVER) ?: return
        val camera = intent.getStringExtra(EXTRA_CAMERA)
        val reviewId = intent.getStringExtra(EXTRA_REVIEW)
        val minutes = intent.getIntExtra(EXTRA_MINUTES, 0)
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when {
                    minutes > 0 && camera != null -> pause(app, serverId, camera, minutes)
                    reviewId != null -> markReviewed(app, serverId, camera, reviewId)
                }
            } finally {
                pending.finish()
            }
        }
    }

    private class Failure(message: String) : IOException(message)

    companion object {
        /**
         * How long the pause actions pause. Android shows at most three actions, so next to "Mark
         * reviewed" two of the iOS app's three (30 minutes, 1 hour, 8 hours).
         */
        val MINUTES = listOf(30, 60)
        private const val EXTRA_SERVER = "server"
        private const val EXTRA_CAMERA = "camera"
        private const val EXTRA_REVIEW = "review"
        private const val EXTRA_MINUTES = "minutes"

        /** The tag of a review's notification ([PushService]). */
        fun reviewTag(serverId: String, reviewId: String) = "review:$serverId/$reviewId"

        /** The actions for a review's notification. */
        fun actions(context: Context, sub: PushSubscription, camera: String?, reviewId: String): List<NotificationCompat.Action> {
            val serverId = sub.serverId
            fun intent() = Intent(context, NotificationActions::class.java).putExtra(EXTRA_SERVER, serverId).putExtra(EXTRA_CAMERA, camera)
            fun pending(key: String, intent: Intent) =
                PendingIntent.getBroadcast(context, key.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

            val reviewed = NotificationCompat.Action.Builder(
                R.drawable.ic_notification, context.getString(R.string.review_mark_reviewed),
                pending("reviewed:$serverId/$reviewId", intent().putExtra(EXTRA_REVIEW, reviewId)),
            ).build()
            if (camera == null || !sub.canPause) return listOf(reviewed)
            return listOf(reviewed) + MINUTES.map { minutes ->
                val title = if (minutes == 30) R.string.push_pause_30_minutes else R.string.push_pause_1_hour
                NotificationCompat.Action.Builder(
                    R.drawable.ic_notification, context.getString(title),
                    pending("pause:$serverId/$camera/$minutes", intent().putExtra(EXTRA_MINUTES, minutes)),
                ).build()
            }
        }

        private suspend fun markReviewed(context: Context, serverId: String, camera: String?, reviewId: String) {
            try {
                withTimeout(9_000) { withServer(serverId) { client, _ -> client.markViewed(listOf(reviewId)) } }
                NotificationManagerCompat.from(context).cancel(reviewTag(serverId, reviewId), 1)
            } catch (e: Exception) {
                notice(context, serverId, camera, L(R.string.push_reviewed_failed, e.message ?: e.javaClass.simpleName))
            }
        }

        private suspend fun pause(context: Context, serverId: String, camera: String, minutes: Int) {
            val text = try {
                // Within the ten seconds a receiver may take.
                val until = withTimeout(9_000) { withServer(serverId) { client, _ -> pause(client, camera, minutes) } }
                L(R.string.push_paused_until, Format.time(until))
            } catch (e: Exception) {
                L(R.string.push_pause_failed, e.message ?: e.javaClass.simpleName)
            }
            notice(context, serverId, camera, text)
        }

        /** A quiet notification in the camera's group; one per camera, so the next replaces it. */
        private fun notice(context: Context, serverId: String, camera: String?, text: String) {
            val subs = PushStore.load()
            val sub = subs.firstOrNull { it.serverId == serverId }
            val group = serverId + (camera?.let { "/$it" } ?: "")
            val title = if (camera != null) sub?.cameraNames?.get(camera) ?: Format.prettyName(camera) else sub?.serverName ?: "Tender"
            val notification = NotificationCompat.Builder(context, PushService.CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setSubText(sub?.serverName?.takeIf { camera != null && subs.size > 1 })
                .setGroup(group)
                .setSilent(true)
                .setAutoCancel(true)
                .build()
            PushService.createChannel(context)
            try {
                NotificationManagerCompat.from(context).notify("notice:$group", 1, notification)
            } catch (e: SecurityException) {
                // Notifications not allowed.
            }
        }

        /** Signed in through the first of the server's addresses where [body] works. */
        private suspend fun <T> withServer(serverId: String, body: suspend (FrigateClient, ServerConfig) -> T): T {
            val server = AppModel.servers.firstOrNull { it.id == serverId } ?: throw Failure(L(R.string.push_pause_no_server))
            val urls = listOfNotNull(
                ServerConfig.normalizedUrl(server.url),
                server.remoteUrl?.takeIf { it.isNotBlank() }?.let { ServerConfig.normalizedUrl(it) },
            )
            var last: Exception = FrigateException.InvalidUrl()
            for (url in urls) {
                try {
                    val client = FrigateClient.of(url) ?: throw FrigateException.InvalidUrl()
                    ServerConnection.authenticate(client, server, server.password)
                    return body(client, server)
                } catch (e: Exception) {
                    last = e
                }
            }
            throw last
        }

        /** Sends the pause and returns until when Frigate pauses (seconds since 1970). */
        private suspend fun pause(client: FrigateClient, camera: String, minutes: Int): Double {
            val sent = System.currentTimeMillis() / 1000.0
            val answer = CompletableDeferred<Double>()
            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(jsonOf(mapOf("topic" to "$camera/notifications/suspend", "payload" to minutes.toString(), "retain" to false)).toString())
                }

                // Frigate answers with the camera's new pause time. Without that answer (a viewer, or
                // the camera's notifications are off in Frigate) nothing was paused.
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val message = runCatching { FrigateJson.parseToJsonElement(text) }.getOrNull() ?: return
                    if (message["topic"].str() != "$camera/notifications/suspended") return
                    val until = message["payload"].str()?.toDoubleOrNull() ?: message["payload"].dbl() ?: return
                    if (until > sent) answer.complete(until)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    answer.completeExceptionally(t)
                }
            }
            val socket = Http.client.newWebSocket(Request.Builder().url(client.socketUrl("ws")).build(), listener)
            try {
                return withTimeoutOrNull(6_000) { answer.await() } ?: throw Failure(L(R.string.push_pause_no_answer))
            } finally {
                socket.close(1000, null)
            }
        }
    }
}
