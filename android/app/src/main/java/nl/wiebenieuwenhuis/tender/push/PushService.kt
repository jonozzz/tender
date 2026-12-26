package nl.wiebenieuwenhuis.tender.push

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import nl.wiebenieuwenhuis.tender.MainActivity
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.FrigateClient
import nl.wiebenieuwenhuis.tender.api.FrigateJson
import nl.wiebenieuwenhuis.tender.api.get
import nl.wiebenieuwenhuis.tender.api.str
import nl.wiebenieuwenhuis.tender.api.strings
import nl.wiebenieuwenhuis.tender.app.AppModel
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.random.Random

/**
 * Receives Frigate's notifications from the relay, decrypts them, writes their text in the
 * user's language from the review, groups them per camera, replaces an earlier notification of
 * the same review, and adds the thumbnail. As the iOS app's notification service extension.
 */
class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        PushManager.onNewToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val id = message.data["s"] ?: return
        val subs = PushStore.load()
        val sub = subs.firstOrNull { it.id == id }
        val content = runCatching {
            val body = Base64.decode(message.data["p"] ?: "", Base64.DEFAULT)
            FrigateJson.parseToJsonElement(WebPush.decrypt(body, sub!!.keys).decodeToString())
        }.getOrNull()
        if (sub == null || content == null) {
            // Not for a subscription on this device any more, or not readable.
            show(this, null, getString(R.string.push_fallback), subText = null, picture = null, link = "frigate://review", tag = Random.nextInt().toString())
            return
        }
        // Frigate's own text when the review or thumbnail takes too long; still in the review's
        // place, so a later update of it replaces this one instead of landing next to it.
        val reviewId = content["id"].str()?.takeIf { it.isNotEmpty() && content["type"].str() != "test" }
        runBlocking { withTimeoutOrNull(15_000) { present(sub, content, subs.size > 1) } }
            ?: show(this, content["title"].str(), content["message"].str(), subText = sub.serverName.takeIf { subs.size > 1 },
                picture = null, link = "frigate://review",
                tag = reviewId?.let { NotificationActions.reviewTag(sub.serverId, it) } ?: Random.nextInt().toString())
    }

    private suspend fun present(sub: PushSubscription, message: JsonElement, manyServers: Boolean) {
        var title = message["title"].str() ?: ""
        var text = message["message"].str()
        val reviewId = message["id"].str()?.takeIf { it.isNotEmpty() }
        val isReview = reviewId != null && message["type"].str() != "test"
        val image = message["image"].str()?.takeIf { it.isNotEmpty() }
        val camera = image?.let { camera(it, reviewId) }
        val client = client(sub)

        if (isReview && client != null) {
            val review = runCatching { client.json("api/review/$reviewId", timeoutSeconds = 5) }.getOrNull()
            describe(review, sub)?.let { (t, b) -> title = t; text = b }
        }
        val picture = if (image != null && client != null) runCatching {
            client.data(image, timeoutSeconds = 6).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        }.getOrNull() else null

        val server = Uri.encode(sub.serverName)
        val link = if (isReview) "frigate://event/$reviewId?server=$server" else "frigate://review?server=$server"
        // The same review again (more objects, a zone, a GenAI summary) takes the old one's place.
        val tag = if (isReview) NotificationActions.reviewTag(sub.serverId, reviewId!!) else Random.nextInt().toString()
        // "Mark reviewed" as on Frigate's own notifications, and for admins its camera menu's pause.
        val actions = if (isReview) NotificationActions.actions(this, sub, camera, reviewId!!) else emptyList()
        // The widgets show the latest alert and the counts to review.
        if (isReview) nl.wiebenieuwenhuis.tender.widgets.WidgetData.reviewsChanged(this)
        show(this, title, text, sub.serverName.takeIf { manyServers }, picture, link, tag = tag,
            group = sub.serverId + (camera?.let { "/$it" } ?: ""), actions = actions)
    }

    /** The server's own client when the app is connected, else the first address that answers. */
    private suspend fun client(sub: PushSubscription): FrigateClient? {
        AppModel.connection(sub.serverId)?.client?.let { return it }
        for (url in sub.urls) {
            val base = url.toHttpUrlOrNull() ?: continue
            val client = FrigateClient(base)
            if (runCatching { client.version(3) }.isSuccess) return client
        }
        return null
    }

    /** Camera and what it saw, like Review: "Voordeur" / "Persoon (Alice) · Oprit". A GenAI title keeps Frigate's own text. */
    private fun describe(review: JsonElement?, sub: PushSubscription): Pair<String, String>? {
        val data = review["data"]
        if (!data["metadata"]["title"].str().isNullOrEmpty()) return null
        val camera = review["camera"].str() ?: return null
        val labels = ((data["objects"].strings() ?: emptyList()).map { it.replace("-verified", "") } + (data["audio"].strings() ?: emptyList()))
            .filter { it.isNotEmpty() }.distinct()
        var text = labels.joinToString(", ") { Format.labelName(it) }
        if (text.isEmpty()) text = getString(if (review["severity"].str() == "detection") R.string.review_detection else R.string.review_alert)
        val subLabels = (data["sub_labels"].strings() ?: emptyList()).filter { it.isNotEmpty() }.distinct()
        if (subLabels.isNotEmpty()) text += " (${subLabels.joinToString(", ")})"
        val zones = (data["zones"].strings() ?: emptyList()).filter { it.isNotEmpty() }.distinct().map { sub.zoneNames[camera]?.get(it) ?: Format.prettyName(it) }
        if (zones.isNotEmpty()) text += " · " + zones.joinToString(", ")
        return (sub.cameraNames[camera] ?: Format.prettyName(camera)) to text
    }

    /** The camera from Frigate's thumbnail path: ".../review/thumb-<camera>-<review id>.webp". */
    private fun camera(path: String, reviewId: String?): String? {
        val file = path.substringAfterLast('/')
        if (!file.startsWith("thumb-")) return null
        var name = file.removePrefix("thumb-").substringBeforeLast('.')
        if (reviewId != null && name.endsWith("-$reviewId")) name = name.dropLast(reviewId.length + 1)
        return name.ifEmpty { null }
    }

    companion object {
        /** The channel of the sound chosen in the push settings ([PushSound]). */
        val channel: String get() = PushSound.current.channel

        fun createChannel(context: Context) = PushSound.createChannel(context)

        fun show(
            context: Context, title: String?, text: String?, subText: String?, picture: Bitmap?,
            link: String, tag: String, group: String? = null, actions: List<NotificationCompat.Action> = emptyList(),
        ) {
            createChannel(context)
            // Only a review's first notification makes a sound or pops up: its updates and its end
            // stay quiet, also when the first one was already opened or swiped away.
            val quiet = alertedBefore(context, tag)
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link), context, MainActivity::class.java)
            val open = PendingIntent.getActivity(context, tag.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val builder = NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setSubText(subText)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setSilent(quiet)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_EVENT)
            actions.forEach { builder.addAction(it) }
            if (picture != null) {
                builder.setLargeIcon(picture)
                    .setStyle(NotificationCompat.BigPictureStyle().bigPicture(picture).bigLargeIcon(null as Bitmap?).setSummaryText(text))
            }
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return
            try {
                if (group != null) {
                    builder.setGroup(group)
                    manager.notify(tag, 1, builder.build())
                    // The group's summary, so a camera's notifications stack together.
                    manager.notify("group:$group", 1, NotificationCompat.Builder(context, channel)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setContentTitle(title)
                        .setSubText(subText)
                        .setGroup(group)
                        .setGroupSummary(true)
                        .setAutoCancel(true)
                        .setOnlyAlertOnce(true)
                        .setSilent(quiet)
                        .build())
                } else {
                    manager.notify(tag, 1, builder.build())
                }
            } catch (e: SecurityException) {
                // Notifications not allowed.
            }
        }

        /** Whether a notification with this tag already alerted in the last hour; remembers it if not. */
        private fun alertedBefore(context: Context, tag: String): Boolean {
            val prefs = context.getSharedPreferences("push_alerted", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val editor = prefs.edit()
            prefs.all.forEach { (key, at) -> if (now - ((at as? Long) ?: 0L) > 3_600_000L) editor.remove(key) }
            val before = prefs.getLong(tag, 0L).let { it != 0L && now - it <= 3_600_000L }
            if (!before) editor.putLong(tag, now)
            editor.apply()
            return before
        }
    }
}
