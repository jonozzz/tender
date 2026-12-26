package nl.wiebenieuwenhuis.tender.ui.components

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.util.IdentityHashMap

private val outputs = IdentityHashMap<ExoPlayer, PlayerOutput>()

/** The player's output, for as long as the player lives. */
val ExoPlayer.output: PlayerOutput get() = outputs.getOrPut(this) { PlayerOutput(this) }

/** Releases the player and the surface it drew on. */
fun ExoPlayer.releaseWithOutput() {
    release()
    outputs.remove(this)?.release()
}

/**
 * Where a player draws its picture: the surface of a TextureView, which may come and go.
 *
 * When a view goes away the player keeps drawing on its surface (whose frames then go nowhere)
 * until the next view or the end of the player, rather than being told to let go of it: ExoPlayer
 * waits on the main thread for that, up to 2 s per player, and a row of videos scrolling away or a
 * screen of tiles leaving at once made Android report the app as not responding.
 *
 * Main thread only. The player is released with [releaseWithOutput].
 */
@OptIn(UnstableApi::class)
class PlayerOutput(private val exo: ExoPlayer) {
    /** The player got another surface: a paused one draws nothing on it until it seeks. */
    var onAttached: (() -> Unit)? = null

    private var surface: Surface? = null
    private var texture: SurfaceTexture? = null
    /** [texture]'s view went away, so it is ours to release. */
    private var ownsTexture = false
    private var released = false

    val listener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) = attach(texture)
        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {}
        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
            if (texture !== this@PlayerOutput.texture || released) return true
            ownsTexture = true
            return false
        }
    }

    /** Draws on this view's surface from now on; a surface left by an earlier view is released. */
    private fun attach(new: SurfaceTexture) {
        if (released || new === texture) return
        val oldSurface = surface
        val oldTexture = texture.takeIf { ownsTexture }
        surface = Surface(new)
        texture = new
        ownsTexture = false
        exo.setVideoSurface(surface)
        oldSurface?.release()
        oldTexture?.release()
        onAttached?.invoke()
    }

    internal fun release() {
        if (released) return
        released = true
        surface?.release()
        if (ownsTexture) texture?.release()
        surface = null
        texture = null
        ownsTexture = false
    }
}

/**
 * The picture of a player on a TextureView (so other pictures can lie over it, and it can be
 * clipped and zoomed), centred: fitted to its own aspect ratio, or (`fill`) covering the frame, cropped.
 */
@Composable
fun PlayerTexture(player: ExoPlayer, aspect: Float, modifier: Modifier = Modifier, fill: Boolean = false) {
    Box(if (fill) modifier.clipToBounds() else modifier, contentAlignment = Alignment.Center) {
        // A view of its own per player: a surface takes the pictures of one player only.
        key(player) {
            // A view back on screen gets a new surface, and with it the picture again.
            AndroidView(
                factory = { c -> TextureView(c).also { it.surfaceTextureListener = player.output.listener } },
                modifier = when {
                    aspect <= 0f -> Modifier.fillMaxSize()
                    fill -> Modifier.cover(aspect)
                    else -> Modifier.aspectRatio(aspect)
                },
            )
        }
    }
}

/** As large as needed to cover the frame at `aspect`, centred (the overflow is clipped). */
private fun Modifier.cover(aspect: Float) = layout { measurable, constraints ->
    val w = constraints.maxWidth
    val h = constraints.maxHeight
    var cw = w
    var ch = (w / aspect).toInt()
    if (ch < h) { ch = h; cw = (h * aspect).toInt() }
    val placeable = measurable.measure(Constraints.fixed(cw, ch))
    layout(w, h) { placeable.place((w - cw) / 2, (h - ch) / 2) }
}
