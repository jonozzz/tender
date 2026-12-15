package nl.wiebenieuwenhuis.tender.ui.playback

import androidx.compose.ui.draw.clipToBounds
import nl.wiebenieuwenhuis.tender.ui.explore.detectPinch
import nl.wiebenieuwenhuis.tender.ui.explore.pinchStep
import android.content.Context
import android.content.ContextWrapper
import android.view.TextureView
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.LaunchedEffect
import nl.wiebenieuwenhuis.tender.ui.explore.Panorama
import nl.wiebenieuwenhuis.tender.ui.explore.SpringBack
import nl.wiebenieuwenhuis.tender.ui.explore.doubleTapZoom
import nl.wiebenieuwenhuis.tender.ui.explore.clampOffset
import nl.wiebenieuwenhuis.tender.ui.explore.fillScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.L
import nl.wiebenieuwenhuis.tender.app.Prefs
import nl.wiebenieuwenhuis.tender.ui.components.KeepScreenOn
import nl.wiebenieuwenhuis.tender.ui.components.newExoPlayer
import kotlin.math.abs

/**
 * The sound of recordings: off until it is turned on, as in Frigate's player, and the choice holds
 * for every recording after it (the playback, event and export screens).
 */
object PlaybackSound {
    private const val KEY = "playbackSound"
    var muted by mutableStateOf(!Prefs.bool(KEY, false)); private set
    fun toggle() {
        muted = !muted
        Prefs.setBool(KEY, !muted)
    }
}

/** Keeps the player's volume in step with [PlaybackSound]. */
@Composable
fun FollowPlaybackSound(player: ExoPlayer) {
    LaunchedEffect(player) { snapshotFlow { PlaybackSound.muted }.collect { player.volume = if (it) 0f else 1f } }
}

/**
 * Wraps an ExoPlayer for HLS recordings from Frigate's /vod endpoint, as `RecordingPlayer` in the
 * iOS app: position, duration, buffering and the user's wish to play, as Compose state.
 */
@Stable
@OptIn(UnstableApi::class)
class RecordingPlayer(private val scope: CoroutineScope) {
    val exo: ExoPlayer = newExoPlayer()
    var currentTime by mutableDoubleStateOf(0.0); private set
    var duration by mutableDoubleStateOf(0.0); private set
    var isPlaying by mutableStateOf(false); private set
    var isBuffering by mutableStateOf(false); private set
    var rate by mutableFloatStateOf(1f); private set
    var error by mutableStateOf<String?>(null); private set
    /** Incremented each time the current item plays to its end. */
    var finishedCount by mutableIntStateOf(0); private set
    /** Whether the user wants playback running. A stall must not count as pausing. */
    var wantsToPlay by mutableStateOf(false); private set
    /** The new item's start, until it is ready. */
    var pendingStart by mutableStateOf<Double?>(null); private set
    var videoAspect by mutableFloatStateOf(0f); private set
    /** Whether the recording has a sound track (from its tracks once they are known). */
    var hasAudio by mutableStateOf(false); private set
    private var url: String? = null
    private var retries = 0
    private var ticker: Job? = null
    /** Where and whether playing, from the moment the app went to the background. */
    private var suspendedAt: Pair<Double, Boolean>? = null

    init {
        scope.launch { snapshotFlow { PlaybackSound.muted }.collect { exo.volume = if (it) 0f else 1f } }
        exo.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) retries = 0
            }

            override fun onPlaybackStateChanged(state: Int) {
                isBuffering = state == Player.STATE_BUFFERING
                when (state) {
                    Player.STATE_READY -> {
                        pendingStart = null
                        exo.duration.takeIf { it != C.TIME_UNSET }?.let { duration = it / 1000.0 }
                    }
                    Player.STATE_ENDED -> {
                        isPlaying = false
                        wantsToPlay = false
                        finishedCount++
                    }
                }
            }

            override fun onPlayerError(e: PlaybackException) {
                // A dropped connection: open the recording again where it was, twice at most.
                val u = url
                if (u != null && retries < 2) {
                    retries++
                    val at = currentTime
                    val play = wantsToPlay
                    scope.launch { delay(800L * retries); replaceItem(u, at, play) }
                    return
                }
                error = L(R.string.playback_failed)
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) videoAspect = size.width * size.pixelWidthHeightRatio / size.height
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (!tracks.isEmpty) hasAudio = tracks.containsType(C.TRACK_TYPE_AUDIO)
            }
        })
        ticker = scope.launch {
            while (isActive) {
                delay(100)
                if (exo.playbackState == Player.STATE_IDLE || pendingStart != null) continue
                currentTime = exo.currentPosition / 1000.0
                exo.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { duration = it / 1000.0 }
            }
        }
    }

    fun load(url: String, startAt: Double = 0.0, autoplay: Boolean = true) {
        retries = 0
        replaceItem(url, startAt, autoplay)
    }

    private fun replaceItem(url: String, startAt: Double, autoplay: Boolean) {
        suspendedAt = null
        this.url = url
        error = null
        currentTime = startAt
        duration = 0.0
        pendingStart = startAt
        val item = MediaItem.Builder().setUri(url).apply { if (url.contains(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8) }.build()
        exo.setSeekParameters(SeekParameters.EXACT)
        exo.setMediaItem(item, (startAt * 1000).toLong())
        exo.prepare()
        wantsToPlay = autoplay
        exo.playWhenReady = autoplay
    }

    /** After a failure, the next play or seek opens the recording again. */
    private fun reloadIfFailed(at: Double, autoplay: Boolean): Boolean {
        val u = url ?: return false
        if (error == null) return false
        load(u, at, autoplay)
        return true
    }

    fun play() {
        if (reloadIfFailed(currentTime, true)) return
        if (exo.playbackState == Player.STATE_ENDED || (duration > 0 && currentTime >= duration - 0.3)) exo.seekTo(0)
        if (exo.playbackState == Player.STATE_IDLE && url != null) exo.prepare()
        wantsToPlay = true
        exo.playWhenReady = true
    }

    fun pause() {
        wantsToPlay = false
        exo.playWhenReady = false
    }

    fun toggle() = if (wantsToPlay) pause() else play()

    /**
     * `earlier`: how far before `seconds` the player may land, on a keyframe, to start sooner;
     * it never lands later than asked. An exact seek decodes from the keyframe before it, which
     * on cameras with few keyframes takes seconds.
     */
    fun seek(seconds: Double, precise: Boolean = false, earlier: Double = 0.0) {
        val t = maxOf(0.0, if (duration > 0) minOf(seconds, duration) else seconds)
        if (reloadIfFailed(t, wantsToPlay)) return
        currentTime = t
        exo.setSeekParameters(
            when {
                earlier > 0 -> SeekParameters((earlier * 1_000_000).toLong(), 0)
                precise -> SeekParameters.EXACT
                else -> SeekParameters(500_000, 500_000)
            }
        )
        exo.seekTo((t * 1000).toLong())
    }

    /** Exact, so the position does not snap back to a nearby keyframe once the seek lands. */
    fun skip(delta: Double) = seek(currentTime + delta, precise = true)

    fun changeRate(r: Float) {
        rate = r
        exo.setPlaybackSpeed(r)
    }

    /**
     * Frees the decoder while the app is in the background: Android reclaims a hardware decoder
     * an app in the background holds when another app (a share target transcoding the clip) needs
     * one, which leaves this player in error and starves that app meanwhile.
     */
    fun suspend() {
        if (url == null || suspendedAt != null) return
        suspendedAt = currentTime to wantsToPlay
        wantsToPlay = false
        exo.playWhenReady = false
        exo.stop()
    }

    /** Opens the recording again where [suspend] left it. */
    fun resume() {
        val (at, play) = suspendedAt ?: return
        val u = url
        suspendedAt = null
        if (u != null) replaceItem(u, at, play)
    }

    fun stop() {
        suspendedAt = null
        wantsToPlay = false
        url = null
        exo.playWhenReady = false
        exo.stop()
        exo.clearMediaItems()
        pendingStart = null
    }

    fun release() {
        ticker?.cancel()
        exo.release()
    }

    companion object {
        val rates = listOf(0.5f, 1f, 2f, 4f, 8f, 16f)
        fun rateTitle(r: Float): String = if (r == 0.5f) "½x" else "${r.toInt()}x"
    }
}

@Composable
fun rememberRecordingPlayer(): RecordingPlayer {
    val scope = rememberCoroutineScope()
    val player = remember { RecordingPlayer(scope) }
    DisposableEffect(player) { onDispose { player.release() } }
    KeepScreenOn(player.wantsToPlay)
    // The activity's own lifecycle, not the screen's: a screen covered by another one keeps playing.
    var owner: Context? = LocalContext.current
    while (owner != null && owner !is LifecycleOwner) owner = (owner as? ContextWrapper)?.baseContext
    val activity = owner as? LifecycleOwner
    DisposableEffect(player, activity) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_STOP -> player.suspend()
                Lifecycle.Event.ON_START -> player.resume()
                else -> {}
            }
        }
        activity?.lifecycle?.addObserver(obs)
        onDispose { activity?.lifecycle?.removeObserver(obs) }
    }
    return player
}

/**
 * The picture of an ExoPlayer on a TextureView (so other pictures can lie over it and it can be
 * zoomed), fitted to its own aspect ratio and centred.
 */
@Composable
fun PlayerTexture(player: ExoPlayer, aspect: Float, modifier: Modifier = Modifier, onView: (TextureView) -> Unit = {}) {
    Box(modifier, contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { c -> TextureView(c).also { player.setVideoTextureView(it); onView(it) } },
            update = { player.setVideoTextureView(it) },
            onRelease = { player.clearVideoTextureView(it) },
            modifier = if (aspect > 0) Modifier.aspectRatio(aspect) else Modifier.fillMaxSize(),
        )
    }
}

/**
 * A recording with pinch to zoom and drag to pan while zoomed; a tap toggles the controls. A
 * double tap zooms back out, or fills the box with a letterboxed picture. `panoramaCamera`: a
 * panoramic camera's name when its box is 16:9 on a phone; it then starts filled and a double tap
 * switches between filled and the whole picture (remembered per camera of server `serverId`, as live).
 *
 * `key`: when it changes (another camera in the same player), the zoom starts over.
 *
 * Double-tap is only listened for while it does something (a panorama, zoomed in, or a
 * letterboxed picture to fill): with a double-tap handler a single tap waits out the double-tap
 * timeout (about 300 ms) before it toggles the controls, and an unzoomed picture that already
 * fills its box need not.
 */
@Composable
fun ZoomableVideo(player: RecordingPlayer, modifier: Modifier = Modifier, key: Any? = null, serverId: String = "", panoramaCamera: String? = null, onTap: () -> Unit) {
    ZoomableContent(player.videoAspect, modifier, key, serverId, panoramaCamera, onTap) { aspect ->
        PlayerTexture(player.exo, aspect, Modifier.fillMaxSize())
    }
}

/**
 * The zoom, pan, fill and tap behaviour of [ZoomableVideo] around any picture of shape `videoAspect`
 * (0: not known yet). `content` is drawn with the zoom applied and gets the shape.
 */
@Composable
fun ZoomableContent(
    videoAspect: Float, modifier: Modifier = Modifier, key: Any? = null, serverId: String = "", panoramaCamera: String? = null,
    onTap: () -> Unit, content: @Composable (aspect: Float) -> Unit,
) {
    var scale by remember(key) { mutableFloatStateOf(1f) }
    var offset by remember(key) { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    val spring = remember { SpringBack(scope, maxScale = 6f) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val aspect = videoAspect.takeIf { it > 0f }
    val panorama = panoramaCamera != null && aspect != null && Panorama.isPanoramic(aspect)
    // No longer a panorama (the next camera's picture turned out not to be one, after the previous
    // camera's shape had made it look like one): back to the whole picture.
    var wasPanorama by remember(key) { mutableStateOf(false) }
    LaunchedEffect(box, aspect, panorama) {
        if (box == IntSize.Zero) return@LaunchedEffect
        val filled = fillScale(box, aspect)
        if (panorama && Panorama.fills(serverId, panoramaCamera!!) && scale < filled) { scale = filled; offset = Offset.Zero }
        else if (!panorama && wasPanorama) { scale = 1f; offset = Offset.Zero }
        wasPanorama = panorama
        offset = clampOffset(offset, scale, box, aspect)
    }
    Box(
        modifier
            // Zoomed in, the video stays inside its frame instead of covering the controls.
            .clipToBounds()
            .background(Color.Black)
            .onSizeChanged { box = it }
            .pointerInput(key, aspect, panorama) {
                detectTapGestures(
                    onTap = { onTap() },
                    // Whole picture, filled, then three steps in on the tapped spot up to 600%, and back.
                    onDoubleTap = { at ->
                        spring.cancel()
                        doubleTapZoom(scale, offset, at, size, aspect, 6f).let { (s, o) -> scale = s; offset = o }
                        if (panorama) Panorama.setFills(serverId, panoramaCamera!!, scale >= fillScale(size, aspect) - 0.02f)
                    },
                )
            }
            .pointerInput(key, aspect, panorama) {
                // Ending filled or beyond counts as filled; back to the whole picture does not.
                detectPinch({ scale > 1f }, onEnd = {
                    if (panorama) Panorama.setFills(serverId, panoramaCamera!!, scale >= fillScale(size, aspect) - 0.02f)
                    spring.end(scale, offset, size, aspect) { s, o -> scale = s; offset = o }
                }) { centroid, pan, zoom ->
                    spring.pinch(scale, offset, centroid, pan, zoom, size, aspect).let { (s, o) -> scale = s; offset = o }
                }
            },
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }) {
            content(videoAspect)
        }
    }
}

/** Round translucent button used over video. `busy`: a spinner instead of the icon, and no second tap. */
@Composable
fun OverlayButton(
    icon: ImageVector,
    description: String,
    size: Dp = 44.dp,
    busy: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .size(size)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.6f))
            .clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(size * 0.45f), color = Color.White, strokeWidth = 2.dp)
        else Icon(icon, null, Modifier.size(size * 0.5f), tint = Color.White)
    }
}

/**
 * A round button over video with a text (the speed) that opens a menu of choices. `onOpen` and
 * `onClose` bracket the open menu, so the controls around it can stay while it is open.
 */
@Composable
fun <T> OverlayMenuButton(
    title: String,
    description: String,
    options: List<T>,
    selected: T,
    optionTitle: (T) -> String,
    size: Dp = 44.dp,
    onOpen: () -> Unit = {},
    onClose: () -> Unit = {},
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    fun close() { if (open) { open = false; onClose() } }
    // Gone while open (the controls faded out after all): the menu counts as closed.
    DisposableEffect(Unit) { onDispose { if (open) { open = false; onClose() } } }
    Box {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.6f))
                .clickable(role = Role.Button) { if (!open) { open = true; onOpen() } }
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = if (size > 50.dp) 16.sp else 13.sp, maxLines = 1)
        }
        DropdownMenu(open, onDismissRequest = ::close) {
            for (o in options) {
                DropdownMenuItem(
                    text = { Text(optionTitle(o)) },
                    leadingIcon = { if (o == selected) Icon(Icons.Filled.Check, null) else Box(Modifier.size(24.dp)) },
                    onClick = { close(); onSelect(o) },
                )
            }
        }
    }
}

/**
 * The playback controls drawn over a recording: back 10 s, play/pause, forward 10 s, the speed
 * and the sound. `togglePlay`: the playback screen also jumps over gaps. `onUse`: keeps the controls up.
 * `onMenuOpen`/`onMenuClose`: the speed menu opens and closes (the controls stay while it is open).
 */
@Composable
fun PlaybackOverlayControls(
    player: RecordingPlayer,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    togglePlay: (() -> Unit)? = null,
    onUse: () -> Unit = {},
    onMenuOpen: () -> Unit = {},
    onMenuClose: () -> Unit = {},
    onSnapshot: (() -> Unit)? = null,
    snapshotBusy: Boolean = false,
) {
    VideoOverlayControls(
        playing = player.wantsToPlay, rate = player.rate,
        onSkip = { player.skip(it) }, onTogglePlay = togglePlay ?: player::toggle, onRate = { player.changeRate(it) },
        modifier = modifier, large = large, onUse = onUse, onMenuOpen = onMenuOpen, onMenuClose = onMenuClose,
        onSnapshot = onSnapshot, snapshotBusy = snapshotBusy, hasAudio = player.hasAudio,
    )
}

/** [PlaybackOverlayControls] for any player: the same buttons, with the player's state and calls passed in. */
@Composable
fun VideoOverlayControls(
    playing: Boolean,
    rate: Float,
    onSkip: (Double) -> Unit,
    onTogglePlay: () -> Unit,
    onRate: (Float) -> Unit,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    onUse: () -> Unit = {},
    onMenuOpen: () -> Unit = {},
    onMenuClose: () -> Unit = {},
    onSnapshot: (() -> Unit)? = null,
    snapshotBusy: Boolean = false,
    hasAudio: Boolean = true,
) {
    val size = if (large) 56.dp else 44.dp
    Row(modifier.padding(if (large) 16.dp else 10.dp), horizontalArrangement = Arrangement.spacedBy(if (large) 16.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        OverlayButton(Icons.Filled.Replay10, stringResource(R.string.playback_back_10), size) { onSkip(-10.0); onUse() }
        OverlayButton(
            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            stringResource(if (playing) R.string.playback_pause else R.string.playback_play),
            if (large) 64.dp else 44.dp,
        ) { onTogglePlay(); onUse() }
        OverlayButton(Icons.Filled.Forward10, stringResource(R.string.playback_forward_10), size) { onSkip(10.0); onUse() }
        OverlayMenuButton(
            RecordingPlayer.rateTitle(rate), stringResource(R.string.playback_speed), RecordingPlayer.rates, rate,
            RecordingPlayer::rateTitle, size, onOpen = { onMenuOpen(); onUse() }, onClose = { onMenuClose(); onUse() },
        ) { onRate(it); onUse() }
        if (onSnapshot != null) OverlayButton(Icons.Filled.PhotoCamera, stringResource(R.string.snapshot), size, busy = snapshotBusy) { onSnapshot(); onUse() }
        PlaybackSoundButton(size, onUse, enabled = hasAudio)
    }
}

/** Turns the sound of recordings off and on ([PlaybackSound]). `enabled` false: the recording has no sound. */
@Composable
fun PlaybackSoundButton(size: Dp = 44.dp, onUse: () -> Unit = {}, enabled: Boolean = true) {
    val muted = PlaybackSound.muted
    OverlayButton(
        if (muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
        stringResource(if (muted) R.string.playback_unmute else R.string.playback_mute), size, enabled = enabled,
    ) { PlaybackSound.toggle(); onUse() }
}

/** Enters or leaves full screen over a video. */
@Composable
fun FullscreenButton(isOn: Boolean, size: Dp = 36.dp, onClick: () -> Unit) {
    OverlayButton(
        if (isOn) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
        stringResource(if (isOn) R.string.playback_exit_fullscreen else R.string.playback_fullscreen), size, onClick = onClick,
    )
}

/** A loading spinner that stands out on any picture: on a dark disc; large where the video is large. */
@Composable
fun VideoSpinner(large: Boolean = false) {
    val d = if (large) 64.dp else 36.dp
    Box(Modifier.size(d).background(Color.Black.copy(alpha = 0.55f), CircleShape), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(d * 0.55f), color = Color.White, strokeWidth = if (large) 3.dp else 2.dp)
    }
}
