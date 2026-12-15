package nl.wiebenieuwenhuis.tender.app

import android.os.Build
import android.os.SystemClock
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.TenderApplication

/**
 * App lock: fingerprint, face or the screen lock before Tender shows anything, as on iOS.
 * Locked at start; coming back from the background asks again once the app was away for
 * `delay`. While on, Android 13 and later show no picture of the app in Recents.
 */
object AppLock {
    enum class Delay(val seconds: Int) { Immediately(0), OneMinute(60), FifteenMinutes(900) }

    /** Biometrics or, without them, the device's own PIN, pattern or password. */
    private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    var enabled by mutableStateOf(Prefs.bool("appLock", false)); private set
    var delay by mutableStateOf(Delay.entries.firstOrNull { it.seconds.toLong() == (Prefs.long("appLockDelay") ?: 60L) } ?: Delay.OneMinute); private set
    var locked by mutableStateOf(enabled); private set
    var authenticating by mutableStateOf(false); private set
    private var backgroundAt: Long? = null
    /**
     * Asks by itself only at start and when coming back from the background. The system's prompt
     * pauses the activity too; asking again after that would turn Cancel into a loop.
     */
    private var askOnResume = enabled

    /** The lock needs at least a screen lock; without one it could never be opened. */
    fun available(): Boolean =
        BiometricManager.from(TenderApplication.context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    fun updateDelay(value: Delay) {
        delay = value
        Prefs.setLong("appLockDelay", value.seconds.toLong())
    }

    /** Turning the lock on or off asks first, so nobody locks themselves out or switches it off on someone else's phone. */
    fun setEnabled(activity: FragmentActivity, on: Boolean) {
        if (on == enabled || authenticating) return
        // Switching off without a screen lock on the device: there is nothing to ask.
        val ask: ((Boolean) -> Unit) -> Unit = if (!on && !available()) { done -> done(true) } else { done -> authenticate(activity, done) }
        ask { ok ->
            if (!ok) return@ask
            enabled = on
            Prefs.setBool("appLock", on)
            backgroundAt = null
            applyRecentsPreview(activity)
        }
    }

    fun background() {
        if (!enabled) return
        backgroundAt = SystemClock.elapsedRealtime()
        askOnResume = true
        if (delay == Delay.Immediately) locked = true
    }

    fun foreground() {
        if (!enabled) return
        backgroundAt?.let { if (SystemClock.elapsedRealtime() - it >= delay.seconds * 1000L) locked = true }
        backgroundAt = null
    }

    fun resumed(activity: FragmentActivity) {
        val ask = askOnResume
        askOnResume = false
        if (enabled && locked && ask) unlock(activity)
    }

    fun unlock(activity: FragmentActivity) {
        if (!locked) return
        // Without a screen lock on the device nothing can prove who it is, and the lock would keep
        // Tender shut for good. Open it then; the screen lock is what guards the device.
        if (!available()) { locked = false; return }
        authenticate(activity) { ok -> if (ok) locked = false }
    }

    /** Recents shows the last picture of an app; with the lock on, Android 13 and later show none. */
    fun applyRecentsPreview(activity: FragmentActivity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(!enabled)
    }

    private fun authenticate(activity: FragmentActivity, done: (Boolean) -> Unit) {
        if (authenticating) return
        authenticating = true
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                authenticating = false
                done(true)
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                authenticating = false
                done(false)
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(activity.getString(R.string.unlock_tender))
            .setAllowedAuthenticators(AUTHENTICATORS)
            .build()
        runCatching { prompt.authenticate(info) }.onFailure { authenticating = false; done(false) }
    }
}
