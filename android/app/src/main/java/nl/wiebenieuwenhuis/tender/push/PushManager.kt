package nl.wiebenieuwenhuis.tender.push

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.wiebenieuwenhuis.tender.BuildConfig
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.CameraConfig
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.FrigateException
import nl.wiebenieuwenhuis.tender.api.FrigateJson
import nl.wiebenieuwenhuis.tender.api.Http
import nl.wiebenieuwenhuis.tender.api.L
import nl.wiebenieuwenhuis.tender.api.await
import nl.wiebenieuwenhuis.tender.api.bool
import nl.wiebenieuwenhuis.tender.api.get
import nl.wiebenieuwenhuis.tender.api.jsonOf
import nl.wiebenieuwenhuis.tender.api.obj
import nl.wiebenieuwenhuis.tender.api.str
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.app.ServerConfig
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import nl.wiebenieuwenhuis.tender.ui.settings.ConfigTopics
import nl.wiebenieuwenhuis.tender.ui.settings.restartAndWait
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.coroutines.resume

/**
 * Native push notifications through the Tender relay (Settings, Push notifications), as
 * `PushManager` in the iOS app.
 *
 * For each server the app makes a key pair, registers a subscription at the relay and gives
 * Frigate the relay's address as a Web Push subscription. Frigate encrypts its notifications for
 * the key, the relay passes them to Firebase Cloud Messaging, and [PushService] decrypts and shows
 * them. Which cameras notify, the cooldown and pausing stay Frigate's own settings.
 */
object PushManager {
    /** Filled in when Frigate has no notification email yet. Frigate only puts it in its push signature
     *  (the VAPID contact) and never mails it; example.com is reserved, so the address belongs to no one. */
    const val DEFAULT_EMAIL = "tender@example.com"

    /** The Tender relay (relay/ in this repo), hosted for every user of the app. */
    const val RELAY_URL = "https://tender.wiebenieuwenhuis.nl"

    val subscriptions = mutableStateListOf<PushSubscription>()
    /** Servers waiting for the relay or Frigate. */
    val busy = mutableStateMapOf<String, Boolean>()
    val errors = mutableStateMapOf<String, String>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** Subscriptions the relay no longer knows (it answered a token update with 404). */
    private val lost = mutableSetOf<String>()

    /** This build knows its Firebase project (google-services.json was there when it was built). */
    val available: Boolean get() = BuildConfig.FIREBASE_APP_ID.isNotEmpty()

    fun subscription(serverId: String): PushSubscription? = subscriptions.firstOrNull { it.serverId == serverId }

    /**
     * Frigate reads its push subscriptions when it starts, so a subscription works only after
     * Frigate has started since this device registered it ([PushSubscription.registeredAt]).
     * Derived from Frigate's uptime: it survives an app restart, and clears itself once Frigate
     * has restarted, whether from the app or not.
     */
    fun needsRestart(serverId: String): Boolean {
        val sub = subscription(serverId) ?: return false
        if (sub.registeredAt <= 0) return false
        val conn = AppModel.connection(serverId) ?: return true
        val uptime = conn.stats?.uptime ?: return true
        // Measured when the stats came in, not now: Frigate started before the registration.
        return uptime >= conn.statsAt - sub.registeredAt
    }

    /** At launch: Firebase, the saved subscriptions, and a fresh token for the relay. */
    fun init(context: Context) {
        if (available && FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context, FirebaseOptions.Builder()
                .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                .setApiKey(BuildConfig.FIREBASE_API_KEY)
                .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                .setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID)
                .build())
        }
        subscriptions.addAll(PushStore.load())
        if (available && subscriptions.isNotEmpty()) scope.launch { runCatching { updateTokens(token()) } }
    }

    private fun save() = PushStore.save(subscriptions.toList())

    // MARK: Token

    private suspend fun token(): String {
        if (!available) throw PushError(L(R.string.push_unavailable))
        val token = withTimeoutOrNull(20_000) {
            suspendCancellableCoroutine { cont ->
                FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                    cont.resume(if (task.isSuccessful) task.result else null)
                }
            }
        }
        return token ?: throw PushError(L(R.string.push_no_token))
    }

    /** Firebase gave this device a new token: every subscription at the relay gets it. */
    fun onNewToken(token: String) = scope.launch { updateTokens(token) }

    private suspend fun updateTokens(token: String) {
        // One at another relay is made again at the app's own, with this token ([renew]).
        for (sub in subscriptions.toList().filter { it.token != token && it.relay == RELAY_URL }) {
            try {
                relay("PUT", "v1/subscriptions/${sub.id}", secret = sub.secret, json = mapOf("token" to token))
                val i = subscriptions.indexOfFirst { it.id == sub.id }
                if (i >= 0) subscriptions[i] = subscriptions[i].copy(token = token)
            } catch (e: PushError) {
                if (e.code == 404) lost += sub.id else errors[sub.serverId] = e.message ?: e.toString()
            } catch (e: Exception) {
                errors[sub.serverId] = e.message ?: e.toString()
            }
        }
        save()
    }

    // MARK: Turning it on and off

    /** What Frigate's own settings still lack before it sends notifications. */
    data class FrigateSetup(val email: Boolean, val enable: Boolean)

    /**
     * Turns notifications on for a server. When Frigate's settings are not ready and the user may
     * change them (an admin), it stops and returns what is missing, for [setUpFrigate].
     */
    suspend fun enable(conn: ServerConnection): FrigateSetup? {
        val serverId = conn.id
        busy[serverId] = true
        errors.remove(serverId)
        try {
            val client = conn.client ?: throw PushError(L(R.string.push_server_offline))
            // Without an email address Frigate sends no notifications at all; without notifications
            // on somewhere it refuses its key.
            val config = client.json("api/config")
            val notifications = config["notifications"]
            val email = notifications["email"].str()
            val cameraOn = config["cameras"].obj()?.values?.any { camera ->
                (camera["enabled"].bool() ?: true) && (camera["notifications"]["enabled"].bool() ?: false)
            } ?: false
            val setup = FrigateSetup(email.isNullOrEmpty(), !(notifications["enabled"].bool() ?: false) && !cameraOn)
            if ((setup.email || setup.enable) && conn.isAdmin) return setup
            if (email.isNullOrEmpty()) throw PushError(L(R.string.push_no_email))
            val token = token()

            // Frigate answers 400 when its notifications are off.
            val vapid = try {
                FrigateJson.parseToJsonElement(client.data("api/notifications/pubkey").decodeToString()).str()
                    ?: throw PushError(L(R.string.push_frigate_off))
            } catch (e: FrigateException.Http) {
                if (e.code == 400) throw PushError(L(R.string.push_frigate_off)) else throw e
            }

            val created = FrigateJson.parseToJsonElement(
                relay("POST", "v1/subscriptions", json = mapOf("platform" to "fcm", "token" to token, "vapid" to vapid)))
            val keys = WebPush.newKeys()
            var sub = PushSubscription(
                id = created["id"].str() ?: throw PushError(L(R.string.push_relay_error, 201, "")),
                secret = created["secret"].str() ?: "",
                relay = RELAY_URL,
                endpoint = created["endpoint"].str() ?: "",
                serverId = serverId,
                serverName = conn.server.name,
                urls = urls(conn.server),
                privateKey = PushSubscription.encode(keys.privateKey),
                publicKey = PushSubscription.encode(keys.publicKey),
                auth = PushSubscription.encode(keys.auth),
                token = token,
                cameraNames = conn.cameras.associate { it.name to it.displayName },
                zoneNames = zoneNames(conn.cameras),
                canPause = conn.isAdmin,
            )
            try {
                client.post("api/notifications/register", mapOf("sub" to mapOf(
                    "endpoint" to sub.endpoint,
                    "keys" to mapOf("p256dh" to base64Url(keys.publicKey), "auth" to base64Url(keys.auth)),
                )))
            } catch (e: Exception) {
                delete(sub)
                throw e
            }
            // Frigate loads its subscriptions at its next start; note when it was given this one.
            sub = sub.copy(registeredAt = System.currentTimeMillis() / 1000)
            // One subscription per server: an older one stops at the relay, and Frigate drops it.
            subscription(serverId)?.let { delete(it) }
            subscriptions.removeAll { it.serverId == serverId }
            subscriptions.add(sub)
            save()
        } catch (e: Exception) {
            errors[serverId] = e.message ?: e.toString()
        } finally {
            busy.remove(serverId)
        }
        return null
    }

    /** True for an address that can take Frigate's notification email. */
    fun validEmail(email: String): Boolean {
        val parts = email.split("@")
        return parts.size == 2 && parts[0].isNotEmpty() && parts[1].contains('.') && !email.contains(' ')
    }

    /**
     * Fills in what [enable] found missing in Frigate's settings, as Frigate's own notification
     * settings save it, then turns notifications on for the server.
     */
    suspend fun setUpFrigate(conn: ServerConnection, setup: FrigateSetup, email: String) {
        val serverId = conn.id
        errors.remove(serverId)
        val node = mutableMapOf<String, Any?>()
        if (setup.email) {
            val address = email.trim()
            if (!validEmail(address)) {
                errors[serverId] = L(R.string.push_invalid_email)
                return
            }
            node["email"] = address
        }
        if (setup.enable) node["enabled"] = true
        busy[serverId] = true
        try {
            val client = conn.client ?: throw PushError(L(R.string.push_server_offline))
            client.setConfig(mapOf("notifications" to node), requiresRestart = false,
                updateTopic = ConfigTopics.topic("notifications", null))
        } catch (e: Exception) {
            busy.remove(serverId)
            errors[serverId] = e.message ?: e.toString()
            return
        }
        busy.remove(serverId)
        enable(conn)
    }

    suspend fun restartFrigate(conn: ServerConnection) {
        busy[conn.id] = true
        try {
            restartAndWait(conn)
        } catch (e: Exception) {
            errors[conn.id] = e.message ?: e.toString()
        } finally {
            busy.remove(conn.id)
        }
    }

    /** The relay forgets the subscription, so Frigate's next notification gets "gone" and Frigate removes it too. */
    suspend fun disable(serverId: String) {
        val sub = subscription(serverId) ?: return
        busy[serverId] = true
        delete(sub)
        subscriptions.removeAll { it.id == sub.id }
        save()
        errors.remove(serverId)
        busy.remove(serverId)
    }

    private suspend fun delete(sub: PushSubscription) {
        runCatching { relay("DELETE", "v1/subscriptions/${sub.id}", base = sub.relay, secret = sub.secret) }
    }

    /** Keeps what the notifications need current (names, addresses, camera names), and drops removed servers. */
    fun sync() {
        val servers = AppModel.servers
        var changed = false
        for ((i, sub) in subscriptions.withIndex().toList()) {
            val server = servers.firstOrNull { it.id == sub.serverId } ?: continue
            val conn = AppModel.connection(server.id)
            val cameras = conn?.cameras.orEmpty()
            val updated = sub.copy(
                serverName = server.name,
                urls = urls(server),
                cameraNames = if (cameras.isEmpty()) sub.cameraNames else cameras.associate { it.name to it.displayName },
                zoneNames = if (cameras.isEmpty()) sub.zoneNames else zoneNames(cameras),
                // The role is known once connected.
                canPause = if (conn?.isOnline == true) conn.isAdmin else sub.canPause,
            )
            if (updated != sub) { subscriptions[i] = updated; changed = true }
        }
        val gone = subscriptions.filter { sub -> servers.none { it.id == sub.serverId } }
        if (gone.isNotEmpty()) {
            subscriptions.removeAll(gone)
            changed = true
            scope.launch { gone.forEach { delete(it) } }
        }
        if (changed) save()
        scope.launch { renew() }
    }

    /**
     * A subscription at another relay than the app's or one the relay lost is made again at the
     * app's relay once its server is connected.
     */
    private suspend fun renew() {
        for (sub in subscriptions.filter { it.relay != RELAY_URL || it.id in lost }) {
            val conn = AppModel.connection(sub.serverId) ?: continue
            if (conn.client == null || busy[sub.serverId] == true) continue
            lost -= sub.id
            enable(conn)
        }
    }

    /** Zone names as the app shows them, per camera: Frigate's friendly name, or the name tidied up. */
    private fun zoneNames(cameras: List<CameraConfig>): Map<String, Map<String, String>> =
        cameras.associate { cam ->
            cam.name to buildMap {
                for (name in cam.raw["zones"].obj().orEmpty().keys) {
                    put(name, Format.zoneName(cam, name))
                }
            }
        }

    private fun urls(server: ServerConfig): List<String> = listOfNotNull(server.url, server.remoteUrl).filter { it.isNotEmpty() }

    private fun base64Url(bytes: ByteArray): String =
        android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)

    // MARK: Relay requests

    private suspend fun relay(method: String, path: String, base: String = RELAY_URL, secret: String? = null, json: Map<String, Any?>? = null): String {
        val body = json?.let { jsonOf(it).toString().toRequestBody("application/json".toMediaType()) }
            ?: if (method == "POST" || method == "PUT") ByteArray(0).toRequestBody(null) else null
        val request = Request.Builder().url("${base.trimEnd('/')}/$path").method(method, body)
            .apply { if (secret != null) header("Authorization", "Bearer $secret") }
            .build()
        val response = try {
            Http.withTimeout(15).newCall(request).await()
        } catch (e: IOException) {
            throw PushError(e.message ?: e.toString())
        }
        response.use { res ->
            val text = withContext(Dispatchers.IO) { res.body.string() }
            if (!res.isSuccessful) {
                val detail = runCatching { FrigateJson.parseToJsonElement(text)["error"].str() }.getOrNull()
                throw PushError(L(R.string.push_relay_error, res.code, detail?.let { ": $it" } ?: ""), res.code)
            }
            return text
        }
    }
}

/** [code] is the relay's HTTP status, when it answered. */
class PushError(message: String, val code: Int = 0) : Exception(message)
