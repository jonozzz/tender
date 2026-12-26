package nl.wiebenieuwenhuis.tender.push

import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import nl.wiebenieuwenhuis.tender.api.FrigateJson
import nl.wiebenieuwenhuis.tender.app.Secrets

/** One server's push subscription on this device, as `PushShared.Subscription` in the iOS app. */
@Serializable
data class PushSubscription(
    /** The relay's id, also in every push (`s`). */
    val id: String,
    /** Proves to the relay that this device made the subscription. */
    val secret: String,
    val relay: String,
    val endpoint: String,
    val serverId: String,
    val serverName: String,
    /** The server's addresses, local first, for the review and thumbnail. */
    val urls: List<String>,
    /** The key pair and auth secret Frigate encrypts for (base64). */
    val privateKey: String,
    val publicKey: String,
    val auth: String,
    /** The FCM token the relay has. */
    val token: String,
    /** When Frigate was given this subscription (epoch seconds): it reads its list only at its next start. */
    val registeredAt: Long = 0,
    /** Camera names as the app shows them (Frigate's friendly name, or the name tidied up). */
    val cameraNames: Map<String, String> = emptyMap(),
    /** Zone names as the app shows them, per camera: Frigate's friendly name, or the name tidied up. */
    val zoneNames: Map<String, Map<String, String>> = emptyMap(),
    /** The app signs in as an admin: Frigate takes the pause command only from admins, so only then does a notification offer it. */
    val canPause: Boolean = false,
) {
    val keys: WebPush.Keys get() = WebPush.Keys(decode(privateKey), decode(publicKey), decode(auth))

    companion object {
        fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
        fun decode(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)
    }
}

/** The subscriptions, with their private keys, in the app's encrypted storage. */
object PushStore {
    private const val ACCOUNT = "push-subscriptions"
    private val serializer = ListSerializer(PushSubscription.serializer())

    fun load(): List<PushSubscription> = Secrets.read(ACCOUNT)?.let {
        runCatching { FrigateJson.decodeFromString(serializer, it) }.getOrNull()
    } ?: emptyList()

    fun save(subs: List<PushSubscription>) {
        if (subs.isEmpty()) Secrets.delete(ACCOUNT) else Secrets.write(ACCOUNT, FrigateJson.encodeToString(serializer, subs))
    }
}
