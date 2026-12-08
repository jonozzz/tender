package nl.wiebenieuwenhuis.tender.ui.theme

import android.os.Build
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** Tints that tell servers apart (badges, chips). */
val ServerTints = listOf(
    Color(0xFF5B9BFF), Color(0xFF3DD6B5), Color(0xFFFFB547),
    Color(0xFFFF6B9B), Color(0xFFB48CFF), Color(0xFF64D2FF),
)

fun serverTint(index: Int): Color = ServerTints[Math.floorMod(index, ServerTints.size)]

/** Colours with a meaning, as in Frigate's web UI; a little deeper in light mode so they read on white. */
@Immutable
data class StatusColors(
    val online: Color = Color(0xFF34C759),
    val offline: Color = Color(0xFF8E8E93),
    val warning: Color = Color(0xFFFF9F43),
    val destructive: Color = Color(0xFFE5483D),
    val recording: Color = Color(0xFFFF453A),
    val motion: Color = Color(0xFFE5B33E),
    /** Text on a label colour. */
    val onLabel: Color = Color(0xFF1A1206),
)

private val DarkStatus = StatusColors()
private val LightStatus = StatusColors(
    online = Color(0xFF1E9E46), warning = Color(0xFFD9730D), destructive = Color(0xFFD93A30),
    recording = Color(0xFFE0352B), motion = Color(0xFFB7860F),
)

val LocalStatusColors = staticCompositionLocalOf { DarkStatus }

/** Whether the app is drawn dark here: the chosen appearance, or dark over video (see [DarkTheme]). */
val LocalDarkTheme = staticCompositionLocalOf { true }

object Palette {
    val status: StatusColors @Composable get() = LocalStatusColors.current
    val isDark: Boolean @Composable get() = LocalDarkTheme.current

    fun labelColor(label: String): Color = when (label.lowercase()) {
        "person", "face" -> Color(0xFFFF9F43)
        "car", "truck", "motorcycle", "bus", "license_plate" -> Color(0xFFFFD60A)
        "dog", "cat", "bird", "horse", "squirrel", "skunk", "deer", "rabbit", "fox" -> Color(0xFF64D2FF)
        "package", "amazon", "ups", "fedex", "dhl", "dpd", "gls", "postnl", "usps", "postnord", "an_post", "canada_post", "nzpost" -> Color(0xFF5B9BFF)
        "bicycle" -> Color(0xFF3DD6B5)
        "on_demand" -> Color(0xFFFF5A5F)
        else -> if (label.startsWith("audio:") || label in setOf("speech", "bark", "yell", "fire_alarm")) Color(0xFFB48CFF) else Color(0xFFC9CFD6)
    }

    /** Faint tint behind timeline rows for an event's span. */
    fun labelTint(label: String): Color = labelColor(label).copy(alpha = 0.13f)
}

private val DarkFallback = darkColorScheme(
    primary = Color(0xFF5B9BFF), onPrimary = Color(0xFF0A0B0D),
    background = Color(0xFF0A0B0D), surface = Color(0xFF0A0B0D),
    surfaceContainer = Color(0xFF15171B), surfaceContainerHigh = Color(0xFF1A1D22),
    surfaceContainerHighest = Color(0xFF23272E), surfaceContainerLow = Color(0xFF111316),
    onSurface = Color(0xFFF2F4F7), onSurfaceVariant = Color(0xFF9AA3AF),
    outline = Color(0xFF2A2E35), outlineVariant = Color(0xFF23272E),
)

/** The iOS app's light colours: white cards on a light grey background. */
private val LightFallback = lightColorScheme(
    primary = Color(0xFF2F6FE0), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE7FB), onPrimaryContainer = Color(0xFF0E2A5C),
    secondaryContainer = Color(0xFFDCE7FB), onSecondaryContainer = Color(0xFF0E2A5C),
    background = Color(0xFFF2F3F5), onBackground = Color(0xFF111418),
    surface = Color(0xFFF2F3F5), onSurface = Color(0xFF111418),
    surfaceVariant = Color(0xFFECEEF1), onSurfaceVariant = Color(0xFF5D6672),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF7F8FA),
    surfaceContainer = Color(0xFFFFFFFF), surfaceContainerHigh = Color(0xFFECEEF1),
    surfaceContainerHighest = Color(0xFFDFE2E7), surfaceBright = Color(0xFFFFFFFF), surfaceDim = Color(0xFFE3E6EA),
    outline = Color(0xFFD3D7DD), outlineVariant = Color(0xFFDFE2E7),
    error = Color(0xFFD93A30), onError = Color(0xFFFFFFFF),
)

/**
 * Dark by default, as the iOS app and Frigate's own UI: camera pictures read best on a dark
 * background. Light or the system's look when chosen in Settings (Appearance). The wallpaper's
 * colours are used where Android offers them.
 */
@Composable
fun TenderTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val scheme = when {
        dark && dynamic -> dynamicDarkColorScheme(ctx)
        dark -> DarkFallback
        dynamic -> dynamicLightColorScheme(ctx)
        else -> LightFallback
    }
    CompositionLocalProvider(
        LocalStatusColors provides if (dark) DarkStatus else LightStatus,
        LocalDarkTheme provides dark,
    ) {
        MaterialTheme(colorScheme = scheme) {
            if (nl.wiebenieuwenhuis.tender.ui.components.Tv.isTv) {
                // Across a room Material's faint focus shade is hard to see: a stronger one, also
                // in menus and dialogs, where the focus ring of the main window does not reach.
                CompositionLocalProvider(
                    androidx.compose.material3.LocalRippleConfiguration provides androidx.compose.material3.RippleConfiguration(
                        rippleAlpha = androidx.compose.material.ripple.RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0.32f, hoveredAlpha = 0.08f, pressedAlpha = 0.12f)),
                    content = content,
                )
            } else content()
        }
    }
}

/**
 * Keeps the dark colours for what is drawn over video or a camera picture (full-screen players and
 * their panels and menus), also when the app is light.
 */
@Composable
fun DarkTheme(content: @Composable () -> Unit) {
    if (LocalDarkTheme.current) { content(); return }
    TenderTheme(dark = true) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface, content = content)
    }
}
