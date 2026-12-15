package nl.wiebenieuwenhuis.tender.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.app.Prefs

/**
 * The sound Frigate's notifications play on this device, as `PushShared.Sound` in the iOS app.
 * The files are in res/raw, from scripts/notification-sounds.py.
 *
 * Android fixes a channel's sound when the channel is made, so each sound has a channel of its
 * own and the app keeps only the chosen one. A channel deleted and made again comes back with
 * what the user set for it in Android's settings.
 */
enum class PushSound(val raw: String, val file: Int?, val title: Int) {
    Default("default", null, R.string.sound_default),
    Soft("soft", R.raw.notification_soft, R.string.sound_soft),
    Chime("chime", R.raw.notification_chime, R.string.sound_chime),
    Doorbell("doorbell", R.raw.notification_doorbell, R.string.sound_doorbell),
    Ping("ping", R.raw.notification_ping, R.string.sound_ping),
    Pulse("pulse", R.raw.notification_pulse, R.string.sound_pulse),
    Siren("siren", R.raw.notification_siren, R.string.sound_siren),
    None("none", null, R.string.sound_none);

    /** The channel of this sound; the default one keeps the channel from before there was a choice. */
    val channel: String get() = if (this == Default) "frigate" else "frigate-$raw"

    fun uri(context: Context): Uri? = when (this) {
        Default -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        None -> null
        // By name: a channel keeps this address, and resource numbers change between builds.
        else -> Uri.parse("android.resource://${context.packageName}/raw/notification_$raw")
    }

    companion object {
        private const val KEY = "push_sound"
        private val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        var current by mutableStateOf(entries.firstOrNull { it.raw == Prefs.string(KEY) } ?: Default)
            private set

        /** Chooses the sound for the next notifications, and plays it. */
        fun select(context: Context, sound: PushSound) {
            current = sound
            Prefs.setString(KEY, sound.raw)
            createChannel(context)
            val uri = sound.uri(context) ?: return
            RingtoneManager.getRingtone(context, uri)?.apply { audioAttributes = attributes }?.play()
        }

        /** The chosen sound's channel, and none of the others. */
        fun createChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val sound = current
            for (other in manager.notificationChannels) {
                if (other.id != sound.channel && (other.id == Default.channel || other.id.startsWith("frigate-"))) {
                    manager.deleteNotificationChannel(other.id)
                }
            }
            val channel = NotificationChannel(sound.channel, context.getString(R.string.push_channel), NotificationManager.IMPORTANCE_HIGH)
            if (sound != Default) channel.setSound(sound.uri(context), attributes)
            manager.createNotificationChannel(channel)
        }
    }
}
