package nl.wiebenieuwenhuis.tender.ui.camera

import androidx.compose.ui.draw.clipToBounds
import nl.wiebenieuwenhuis.tender.ui.explore.detectPinch
import nl.wiebenieuwenhuis.tender.ui.explore.pinchStep
import nl.wiebenieuwenhuis.tender.ui.explore.Panorama
import nl.wiebenieuwenhuis.tender.ui.explore.SpringBack
import nl.wiebenieuwenhuis.tender.ui.explore.doubleTapZoom
import nl.wiebenieuwenhuis.tender.ui.explore.PanoramaPosition
import nl.wiebenieuwenhuis.tender.ui.explore.clampOffset
import nl.wiebenieuwenhuis.tender.ui.explore.fillScale
import nl.wiebenieuwenhuis.tender.ui.explore.visibleSpan
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.foundation.layout.RowScope
import nl.wiebenieuwenhuis.tender.ui.playback.BarButton
import nl.wiebenieuwenhuis.tender.ui.playback.ControlCard
import nl.wiebenieuwenhuis.tender.ui.playback.FullscreenControls
import nl.wiebenieuwenhuis.tender.ui.playback.FullscreenTitle
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicNone
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.VideoSettings
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.withFrameNanos
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import nl.wiebenieuwenhuis.tender.ui.components.onTvFocusMoved
import nl.wiebenieuwenhuis.tender.ui.components.Tv
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.currentStateAsState
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.currentBackStackEntryAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import nl.wiebenieuwenhuis.tender.MainActivity
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.CameraConfig
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.FrigateClient
import nl.wiebenieuwenhuis.tender.api.FrigateException
import nl.wiebenieuwenhuis.tender.api.ReviewItem
import nl.wiebenieuwenhuis.tender.api.nowSeconds
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.app.Prefs
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import nl.wiebenieuwenhuis.tender.ui.AppChrome
import nl.wiebenieuwenhuis.tender.ui.CameraDebugRoute
import nl.wiebenieuwenhuis.tender.ui.CameraRoute
import nl.wiebenieuwenhuis.tender.ui.EventRoute
import nl.wiebenieuwenhuis.tender.ui.ItemCache
import nl.wiebenieuwenhuis.tender.ui.LocalNav
import nl.wiebenieuwenhuis.tender.ui.PlaybackRoute
import nl.wiebenieuwenhuis.tender.ui.components.EmptyState
import nl.wiebenieuwenhuis.tender.ui.components.KeepScreenOn
import nl.wiebenieuwenhuis.tender.ui.components.LabelIcon
import nl.wiebenieuwenhuis.tender.ui.tv.TvCameraOverlay
import androidx.compose.material.icons.filled.MoreHoriz
import nl.wiebenieuwenhuis.tender.ui.tv.TvCameraSwitchRows
import nl.wiebenieuwenhuis.tender.ui.tv.TvCheck
import nl.wiebenieuwenhuis.tender.ui.tv.TvChrome
import nl.wiebenieuwenhuis.tender.ui.tv.TvPanelHeader
import nl.wiebenieuwenhuis.tender.ui.tv.TvPanelRow
import nl.wiebenieuwenhuis.tender.ui.tv.TvPill
import nl.wiebenieuwenhuis.tender.ui.components.MessageDialog
import nl.wiebenieuwenhuis.tender.ui.components.MonoDigits
import nl.wiebenieuwenhuis.tender.ui.components.OverlayChip
import nl.wiebenieuwenhuis.tender.ui.components.RefreshingImage
import nl.wiebenieuwenhuis.tender.ui.components.RemoteImage
import nl.wiebenieuwenhuis.tender.ui.components.ScreenScaffold
import nl.wiebenieuwenhuis.tender.ui.components.SmallSpinner
import nl.wiebenieuwenhuis.tender.ui.components.StatusDot
import nl.wiebenieuwenhuis.tender.ui.components.isPhoneLandscape
import nl.wiebenieuwenhuis.tender.ui.components.isWideLayout
import nl.wiebenieuwenhuis.tender.ui.live.StreamSupport
import nl.wiebenieuwenhuis.tender.ui.live.CameraSwitchItems
import nl.wiebenieuwenhuis.tender.ui.live.LiveMode
import nl.wiebenieuwenhuis.tender.ui.live.LivePlayerState
import nl.wiebenieuwenhuis.tender.ui.live.LivePool
import nl.wiebenieuwenhuis.tender.ui.live.LivePlayerView
import nl.wiebenieuwenhuis.tender.ui.live.startOfToday
import nl.wiebenieuwenhuis.tender.ui.theme.Palette
import java.io.File
import java.util.Date

/**
 * A camera's live view, as the iOS app lays it out:
 * - phone upright: the video, its controls and the Today header stay put; only the events scroll;
 * - phone on its side (turned by hand or by the full-screen button): full-screen video with an
 *   overlay that hides itself;
 * - tablet: the video as large as fits with controls over it and today's events in a row under
 *   it; full screen fills the window without turning the device.
 */
@Composable
fun CameraScreen(route: CameraRoute) {
    KeepScreenOn()
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val conn = AppModel.connection(route.serverId)
    val client = conn?.client
    val camera = conn?.camera(route.camera)
    if (conn == null || client == null || camera == null) {
        ScreenScaffold(Format.prettyName(route.camera)) { pad ->
            EmptyState(Icons.Outlined.VideocamOff, stringResource(R.string.camera_unavailable), stringResource(R.string.camera_unavailable_info), Modifier.padding(pad))
        }
        return
    }
    val streamKey = "liveStream.${route.serverId}.${route.camera}"
    val streams = conn.liveStreams(camera)
    val player = remember {
        // Streams this device cannot decode (too large for its decoder) are left out, as in the tiles.
        val usable = StreamSupport.playable(route.serverId, streams)
        val saved = Prefs.string(streamKey)?.takeIf { s -> usable.any { it.name == s } }
        // On mobile data start with the lighter sub stream when the camera has one.
        val first = if (AppModel.isExpensiveNetwork && usable.size > 1) usable.last() else usable.firstOrNull()
        // No restream to play: straight to snapshots instead of waiting for MSE and WebRTC to time out.
        val mode = if (streams.isEmpty() && conn.go2rtcStreams != null) LiveMode.Mjpeg else LiveMode.saved(route.serverId, route.camera)
        LivePlayerState(saved ?: first?.name ?: camera.name, mode, muted = !LivePlayerState.soundOn).apply {
            // Opened from its overview tile: the tile's stream shows at once, until the stream
            // picked here has a frame of its own.
            bridgeStream = streams.firstOrNull { LivePool.isPlaying(client, it.name) }?.name
        }
    }
    // A stream the user picked in the menu is kept, even one this device turns out not to decode.
    var pickedStream by remember { mutableStateOf(false) }
    fun pickStream(s: String) { player.stream = s; Prefs.setString(streamKey, s); pickedStream = true }
    // The playback type, remembered per camera (also for its tile in Live).
    fun pickMode(m: LiveMode) { player.preferred = m; LiveMode.save(m, route.serverId, route.camera) }
    // The stream started but this device cannot decode it at its size: switch to a lighter one
    // rather than wait for MSE and WebRTC to fail and end up on snapshots.
    LaunchedEffect(player.mseInfo) {
        val info = player.mseInfo ?: return@LaunchedEffect
        val current = player.stream
        if (!StreamSupport.check(route.serverId, current, info) || pickedStream) return@LaunchedEffect
        StreamSupport.playable(route.serverId, streams).firstOrNull { it.name != current }?.let { player.stream = it.name }
    }
    val cameraOn = conn.isCameraEnabled(camera)
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycle by lifecycleOwner.lifecycle.currentStateAsState()
    // The screen underneath keeps its STARTED lifecycle until the transition to the next one has
    // finished; stop the stream when that navigation begins, not when it ends.
    // Going back is not that: the entry has left the back stack by then and the stream may linger.
    val topEntry by nav.currentBackStackEntryAsState()
    val stack by nav.currentBackStack.collectAsState()
    val covered = lifecycleOwner is NavBackStackEntry && topEntry != null && topEntry != lifecycleOwner && stack.contains(lifecycleOwner)
    player.stopOnRelease = covered
    player.suspended = !lifecycle.isAtLeast(Lifecycle.State.STARTED) || covered || !cameraOn

    val wide = isWideLayout()
    val phoneLandscape = isPhoneLandscape()
    /** A TV: the video fills the screen, as on a phone held sideways; the remote works the controls. */
    val tv = Tv.isTv
    // Tablet: the video fills the window. Phone: an upright picture (a doorbell) fills the upright
    // screen, which suits it better than turning the phone (#72).
    var filling by remember { mutableStateOf(route.fill) }
    val aspect = if (player.videoWidth > 0) (player.videoWidth / player.videoHeight).toFloat() else camera.aspectRatio
    val upright = aspect < 1f
    // Swapped for the next camera with the arrow keys while filling the window: that one fills
    // it too, so leaving does not bring the bars back.
    var handingOverFill by remember { mutableStateOf(false) }
    var turnedForFullscreen by remember { mutableStateOf(route.turned) } // phone turned by the button
    // Swapped for another camera while turned by the button: that one stays in full screen.
    var handingOverTurn by remember { mutableStateOf(false) }
    val landscapeLayout = phoneLandscape || filling || tv
    /** Full screen on a phone held upright: less fits on one line. */
    val narrow = !wide && !phoneLandscape && !tv

    var canTalk by remember { mutableStateOf(false) }
    var showPtz by remember { mutableStateOf(false) }
    val ptz = remember(conn, camera.name) { PtzSteering { conn.command("${camera.name}/ptz", it) } }
    // Closed, the camera switched off or the app left while it moved: it stops.
    LaunchedEffect(showPtz, cameraOn) { if (!showPtz || !cameraOn) ptz.stop() }
    androidx.lifecycle.compose.LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { ptz.stop() }
    DisposableEffect(ptz) { onDispose { ptz.stop() } }
    var error by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<Pair<String, Long>?>(null) }
    var snapshotBusy by remember { mutableStateOf(false) }
    var recordBusy by remember { mutableStateOf(false) }
    var manualEventId by remember { mutableStateOf<String?>(null) }
    var manualStarted by remember { mutableStateOf(0.0) }
    var recordingNow by remember { mutableStateOf<Boolean?>(null) }
    var micDenied by remember { mutableStateOf(false) }
    var switchingOn by remember { mutableStateOf(false) }
    val reviews = remember { mutableStateListOf<ReviewItem>() }
    val reviewActions = remember { nl.wiebenieuwenhuis.tender.ui.review.ReviewActions(scope) }
    reviewActions.onDeleted = { e -> reviews.removeAll { it.id == e.item.id } }
    var loadingReviews by remember { mutableStateOf(true) }
    var reviewsFailed by remember { mutableStateOf(false) }
    var reviewsToken by remember { mutableIntStateOf(0) }
    // The overlay (landscape, tablet): shown, and restarted by every touch.
    var overlayVisible by remember { mutableStateOf(true) }
    var overlayToken by remember { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var streamMenuOpen by remember { mutableStateOf(false) } // its own: menuOpen also opens the ⋯ menu
    var menuPage by remember { mutableStateOf(MenuPage.Main) }
    fun keepOverlay() { overlayVisible = true; overlayToken++ }

    fun stopManualRecording() {
        val id = manualEventId ?: return
        manualEventId = null
        AppModel.scope.launch { runCatching { client.endEvent(id) } }
    }

    LaunchedEffect(player.stream) {
        // go2rtc reaches the camera to answer this, and while a slow camera answers, Frigate can
        // hold every other request too. Today's events first, at most 2 s, like Frigate's web
        // view defers it.
        withTimeoutOrNull(2000) { snapshotFlow { loadingReviews }.first { !it } }
        canTalk = (!tv || Tv.hasMicrophone) && client.supportsTwoWayAudio(player.stream.ifEmpty { camera.name })
        if (!canTalk) player.talking = false
    }
    LaunchedEffect(client, reviewsToken) {
        loadingReviews = true
        reviewsFailed = false
        // A connection that went quiet (another network, a dropped NAT entry) only fails at the
        // timeout, and the spinner seemed stuck; a new try mostly gets through at once. A failure
        // is not "No activity today".
        for (attempt in 1..3) {
            val result = runCatching { client.reviews(cameras = listOf(camera.name), after = startOfToday() / 1000.0, limit = 50, timeoutSeconds = 8) }
            ensureActive()
            result.getOrNull()?.let {
                reviews.clear(); reviews.addAll(it)
                loadingReviews = false
                return@LaunchedEffect
            }
            if (attempt < 3) delay(1000)
        }
        reviewsFailed = true
        loadingReviews = false
    }
    // Shows REC only while Frigate is actually writing recordings: segments land 5 to 20 s late.
    LaunchedEffect(client) {
        var misses = 0
        while (isActive) {
            val now = nowSeconds()
            runCatching { client.recordings(camera.name, now - 120, now) }.getOrNull()?.let { segs ->
                val fresh = now - (segs.maxOfOrNull { it.endTime } ?: 0.0) < 45
                misses = if (fresh) 0 else misses + 1
                if (fresh) recordingNow = true
                else if (misses >= 2 || recordingNow == null) recordingNow = if (conn.isRecordEnabled(camera)) false else null
            }
            delay(10_000)
        }
    }
    // Switched on: Frigate starts the camera's stream a moment later; retry for half a minute.
    var wasOn by remember { mutableStateOf(cameraOn) }
    LaunchedEffect(cameraOn) {
        if (cameraOn && !wasOn) switchingOn = true
        if (!cameraOn) { switchingOn = false; stopManualRecording() }
        wasOn = cameraOn
    }
    LaunchedEffect(player.playing) { if (player.playing) switchingOn = false }
    LaunchedEffect(switchingOn) {
        if (!switchingOn) return@LaunchedEffect
        repeat(10) {
            delay(3000)
            if (!switchingOn) return@LaunchedEffect
            if (player.status.startsWith("Stream unavailable")) player.reloadToken++
        }
        switchingOn = false
    }
    LaunchedEffect(player.micError) {
        if (player.micError != null) { player.talking = false; player.micError = null; micDenied = true }
    }
    LaunchedEffect(toast) { toast?.let { delay(it.second); toast = null } }
    // The overlay hides after 4 s without touches, but not while talking, a menu or PTZ is open.
    LaunchedEffect(overlayToken, landscapeLayout, wide) {
        delay(4000)
        if (player.talking || showPtz || menuOpen || streamMenuOpen) return@LaunchedEffect
        overlayVisible = false
    }
    // Full screen on a phone (however it got there): no system bars.
    LaunchedEffect(landscapeLayout) { setSystemBars(hidden = landscapeLayout) }
    // Leaving for the background ends a manual recording, as on iOS.
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) stopManualRecording() }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    DisposableEffect(Unit) {
        onDispose {
            stopManualRecording()
            player.talking = false
            if (!handingOverFill) {
                setSystemBars(hidden = false)
                AppChrome.immersive = false
            }
            if (!handingOverTurn) MainActivity.current?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { player.talking = true; if (player.muted) player.setMutedNow(false) } else micDenied = true
    }
    fun toggleTalk() {
        if (player.talking) { player.talking = false; return }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            player.talking = true
            if (player.muted) player.setMutedNow(false)
        } else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    fun toggleSound() {
        player.setMutedNow(!player.muted)
        Prefs.setBool(LivePlayerState.SOUND_KEY, !player.muted)
    }
    fun snapshot() = scope.launch {
        snapshotBusy = true
        try {
            val bytes = client.fullSizeSnapshot(camera.name)
            val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
            val file = File(dir, "${camera.name}-${System.currentTimeMillis() / 1000}.jpg").apply { writeBytes(bytes) }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
            val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(send, null))
        } catch (e: Exception) { error = e.message } finally { snapshotBusy = false }
    }
    fun toggleRecording() = scope.launch {
        recordBusy = true
        try {
            val id = manualEventId
            if (id != null) {
                try { client.endEvent(id); manualEventId = null; toast = ctx.getString(R.string.recording_stopped) to 2500L }
                catch (e: Exception) { error = ctx.getString(R.string.could_not_stop_recording, e.message ?: "") }
            } else {
                try {
                    manualEventId = client.startManualRecording(camera.name)
                    manualStarted = nowSeconds()
                    toast = if (recordingNow == false) ctx.getString(R.string.recording_started_snapshot_only) to 5000L
                    else ctx.getString(R.string.recording_started) to 2500L
                } catch (e: FrigateException.Unauthorized) { error = ctx.getString(R.string.only_admins_record) }
                catch (e: Exception) { error = ctx.getString(R.string.could_not_start_recording, e.message ?: "") }
            }
        } finally { recordBusy = false }
    }
    /** Phone: turn sideways (full screen) or back upright. Tablet, or an upright picture: fill the window. */
    fun setFullscreen(on: Boolean) {
        val activity = MainActivity.current
        if (wide || (upright && !phoneLandscape)) {
            filling = on
            AppChrome.immersive = on
        } else if (activity != null) {
            // An upright picture that filled the screen, turned sideways by hand: this ends both.
            if (!on && filling) { filling = false; AppChrome.immersive = false }
            turnedForFullscreen = on
            activity.requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            // Back upright: let the sensor decide again a moment later (turning the phone gives full screen).
            if (!on) AppModel.scope.launch { delay(2500); if (!turnedForFullscreen) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        }
        keepOverlay()
    }
    BackHandler(enabled = filling || turnedForFullscreen) { setFullscreen(false) }
    // Back (and Esc) closes PTZ first, as it does a sheet.
    BackHandler(enabled = showPtz && !tv) { showPtz = false }
    LaunchedEffect(phoneLandscape, upright) {
        if (wide || tv) return@LaunchedEffect
        when {
            // Swiped in full screen from an upright camera to a wide one: turn the screen for it;
            // once it is turned, that is its full screen.
            filling && !upright -> if (phoneLandscape) { filling = false; AppChrome.immersive = false } else setFullscreen(true)
            // Turned upright again by hand: no longer "turned for full screen", but an upright
            // picture is full screen that way too.
            !phoneLandscape && turnedForFullscreen -> { turnedForFullscreen = false; if (upright) { filling = true; AppChrome.immersive = true } }
        }
    }
    // Opened filling the window (the previous camera filled it), or on a TV: keep the rail out of the way.
    LaunchedEffect(Unit) { if (filling || tv) AppChrome.immersive = true }
    nl.wiebenieuwenhuis.tender.ui.TvVideoScreen()

    /**
     * Keyboard (Esc is Back, see MainActivity): the left and right arrows open the previous and next camera in Live's order (around the end
     * to the other end), in place of this one, so Back still returns to where it was opened from. Swiping the picture does the same.
     * Full screen carries over to the next camera.
     */
    fun switchTo(name: String) {
        handingOverFill = landscapeLayout
        val turned = turnedForFullscreen && phoneLandscape
        // Also from an upright picture: the next camera may be turning the screen already.
        handingOverTurn = turned || (filling && !wide)
        nav.navigate(CameraRoute(route.serverId, name, fill = filling, turned = turned)) {
            popUpTo<CameraRoute> { inclusive = true }
        }
    }
    fun switchCamera(step: Int) {
        val order = nl.wiebenieuwenhuis.tender.ui.live.liveCameraOrder(conn, route.camera)
        val i = order.indexOf(route.camera)
        if (order.size < 2 || i < 0) return
        switchTo(order[(i + step + order.size) % order.size])
    }
    val keyFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { keyFocus.requestFocus() } }
    // TV: the screen itself has focus while the controls are hidden; OK or up and down bring
    // them up with the focus on Playback, and once they hide the focus comes back here.
    var rootFocused by remember { mutableStateOf(false) }
    val controlsFocus = remember { FocusRequester() }
    var focusControls by remember { mutableIntStateOf(0) }
    LaunchedEffect(focusControls) {
        if (focusControls == 0) return@LaunchedEffect
        withFrameNanos { }
        runCatching { controlsFocus.requestFocus() }
    }
    LaunchedEffect(overlayVisible) { if (tv && !overlayVisible) runCatching { keyFocus.requestFocus() } }
    DisposableEffect(Unit) { onDispose { Tv.arrowsTaken = false } }
    // TV: the controls stay up while a panel (stream, more) is open, and a while after.
    LaunchedEffect(nl.wiebenieuwenhuis.tender.ui.tv.TvChrome.panel) { if (tv) { menuOpen = nl.wiebenieuwenhuis.tender.ui.tv.TvChrome.panel != null; keepOverlay() } }

    val subtitle = buildList {
        add(conn.server.name)
        if (player.videoWidth > 0) add("${player.videoWidth.toInt()} × ${player.videoHeight.toInt()}")
        if (player.activeMode.isNotEmpty()) add(player.activeMode.uppercase())
    }.joinToString(" · ")
    val objects = conn.activeObjects[camera.name] ?: emptyList()

    // Swiping sideways on the picture goes to the previous or next camera, as the arrow keys do;
    // not on a TV (no touch) or while PTZ is open.
    val switchNow by rememberUpdatedState<(Int) -> Unit> { step -> switchCamera(step) }
    val swipeOrder = nl.wiebenieuwenhuis.tender.ui.live.liveCameraOrder(conn, route.camera)
    val swipeAt = swipeOrder.indexOf(route.camera)
    val swipeOn = !tv && !showPtz && swipeOrder.size > 1 && swipeAt >= 0
    val swipePrevious = if (swipeOn) swipeOrder[(swipeAt - 1 + swipeOrder.size) % swipeOrder.size] else null
    val swipeNext = if (swipeOn) swipeOrder[(swipeAt + 1) % swipeOrder.size] else null
    val swipeTargets = remember { mutableStateOf<CameraSwipe?>(null) }
    swipeTargets.value = remember(swipePrevious, swipeNext) {
        if (swipePrevious != null && swipeNext != null) CameraSwipe(swipePrevious, swipeNext) { switchNow(it) } else null
    }

    // The player keeps its connection when the layout changes (turning the phone, full screen).
    val playerContent = remember(client, camera.name) {
        movableContentOf { modifier: Modifier, chrome: Boolean, panorama: Boolean, onTap: () -> Unit ->
            VideoBox(client, camera, player, conn, modifier, chrome, panorama, onTap, switchingOn, recordingNow, manualEventId != null, manualStarted,
                swipeTargets.value, overlayVisible, streams.map { it.title to it.name },
                onStreamMenu = { open -> streamMenuOpen = open; keepOverlay() }) { s -> pickStream(s) }
        }
    }

    // Picture in picture: offered while the video plays, shaped as the video. With the setting on,
    // leaving the app takes it along (Android 12 and later by itself, earlier through the activity).
    val autoPip = AppModel.autoPip
    val pipParams = remember(player.playing, player.videoWidth, player.videoHeight, cameraOn, autoPip) {
        if (!player.playing || !cameraOn) null else {
            val w = player.videoWidth.takeIf { it > 0 } ?: 16.0
            val h = player.videoHeight.takeIf { it > 0 } ?: 9.0
            val ratio = (w / h).coerceIn(1 / 2.39, 2.39)
            android.app.PictureInPictureParams.Builder()
                .setAspectRatio(android.util.Rational((ratio * 1000).toInt(), 1000))
                .apply {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                        setAutoEnterEnabled(autoPip)
                        setSeamlessResizeEnabled(true)
                    }
                }
                .build()
        }
    }
    DisposableEffect(pipParams) {
        // Only the automatic entry on leaving the app (before Android 12) reads this.
        val published = pipParams?.takeIf { autoPip }
        AppChrome.pipParams = published
        val activity = MainActivity.current
        if (activity != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            runCatching {
                activity.setPictureInPictureParams(pipParams ?: android.app.PictureInPictureParams.Builder().setAutoEnterEnabled(false).build())
            }
        }
        onDispose {
            if (AppChrome.pipParams === published) AppChrome.pipParams = null
            if (activity != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                runCatching { activity.setPictureInPictureParams(android.app.PictureInPictureParams.Builder().setAutoEnterEnabled(false).build()) }
            }
        }
    }
    @Composable
    fun MoreMenu(tint: Color = MaterialTheme.colorScheme.onSurface) {
        Box {
            IconButton(onClick = { menuPage = MenuPage.Main; menuOpen = true; keepOverlay() }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more), tint = tint) }
            // A minimum width, so the menu keeps its size when a page of choices opens.
            DropdownMenu(menuOpen, { menuOpen = false; keepOverlay() }, Modifier.widthIn(min = 220.dp)) {
                val modes = listOf(LiveMode.Auto to stringResource(R.string.automatic), LiveMode.Mse to "MSE", LiveMode.WebRtc to "WebRTC", LiveMode.Mjpeg to "MJPEG")
                // The stream is picked on the video itself (StreamChip). The playback method opens its
                // choices in place, with a row back, as a submenu does on iOS; a Material menu has none.
                when (menuPage) {
                    MenuPage.Mode -> {
                        val title = stringResource(R.string.playback_method)
                        DropdownMenuItem(text = { Text(title, fontWeight = FontWeight.SemiBold) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.back)) },
                            onClick = { menuPage = MenuPage.Main; keepOverlay() })
                        HorizontalDivider()
                        modes.forEach { (m, t) ->
                            DropdownMenuItem(text = { Text(t) }, leadingIcon = { if (player.preferred == m) Icon(Icons.Filled.Check, null) },
                                onClick = { menuOpen = false; pickMode(m); keepOverlay() })
                        }
                    }
                    MenuPage.Main -> {
                SubmenuItem(stringResource(R.string.playback_method), modes.firstOrNull { it.first == player.preferred }?.second ?: "",
                    Icons.Outlined.VideoSettings) { menuPage = MenuPage.Mode; keepOverlay() }
                HorizontalDivider()
                DropdownMenuItem(text = { Text(stringResource(R.string.reload_stream)) }, leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                    onClick = { menuOpen = false; player.reloadToken++ })
                pipParams?.let { params ->
                    DropdownMenuItem(text = { Text(stringResource(R.string.picture_in_picture)) },
                        leadingIcon = { Icon(Icons.Outlined.PictureInPictureAlt, null) },
                        onClick = { menuOpen = false; runCatching { MainActivity.current?.enterPictureInPictureMode(params) } })
                }
                if (cameraOn) DropdownMenuItem(text = { Text(stringResource(R.string.debug)) }, leadingIcon = { Icon(Icons.Outlined.BugReport, null) },
                    onClick = { menuOpen = false; nav.navigate(CameraDebugRoute(route.serverId, route.camera)) })
                CameraSwitchItems(conn, camera) { menuOpen = false }
                    }
                }
            }
        }
    }

    val audioEnabled = player.hasAudio

    /**
     * The camera's buttons, icons only (the names are for TalkBack), the same under the video and in
     * full screen: sound, talk, snapshot, record, PTZ and (under the video) full screen. A button
     * that is on takes the colour of what it does. Nothing to hear, capture or record while the
     * camera is off.
     */
    @Composable
    fun RowScope.LiveButtons(spread: Boolean, fullscreen: Boolean = false) {
        val onTint = MaterialTheme.colorScheme.primary
        BarButton(if (player.muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
            stringResource(R.string.audio), spread, enabled = cameraOn && audioEnabled,
            tint = if (player.muted) MaterialTheme.colorScheme.onSurface else onTint) { toggleSound(); keepOverlay() }
        if (canTalk) BarButton(if (player.talking) Icons.Filled.Mic else Icons.Filled.MicNone, stringResource(R.string.talk), spread,
            enabled = cameraOn, tint = if (player.talking) onTint else MaterialTheme.colorScheme.onSurface) { toggleTalk(); keepOverlay() }
        // Not on a TV: it has nowhere to send a picture to.
        if (!tv) BarButton(Icons.Outlined.PhotoCamera, stringResource(R.string.snapshot), spread, enabled = cameraOn, busy = snapshotBusy) {
            snapshot(); keepOverlay()
        }
        BarButton(if (manualEventId == null) Icons.Outlined.FiberManualRecord else Icons.Filled.StopCircle, stringResource(R.string.record), spread,
            enabled = cameraOn, busy = recordBusy,
            tint = if (manualEventId != null) Palette.status.recording else MaterialTheme.colorScheme.onSurface) { toggleRecording(); keepOverlay() }
        if (camera.hasOnvif) BarButton(Icons.Outlined.OpenWith, stringResource(R.string.ptz), spread, enabled = cameraOn,
            tint = if (showPtz) onTint else MaterialTheme.colorScheme.onSurface) { showPtz = !showPtz; keepOverlay() }
        if (fullscreen) BarButton(Icons.Filled.Fullscreen, stringResource(R.string.fullscreen), spread, enabled = cameraOn) { setFullscreen(true) }
    }

    if (AppChrome.pip) {
        // In the small window: the video alone.
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            LivePlayerView(client, camera.name, player, Modifier.fillMaxSize())
        }
        return
    }

    nl.wiebenieuwenhuis.tender.ui.review.ReviewActionsHost(reviewActions, Modifier.fillMaxSize()
        .onPreviewKeyEvent { e ->
            // While PTZ is open the arrows, + and - and the digits steer the camera. On a TV the
            // arrows move between its buttons.
            if (showPtz && cameraOn && !tv && ptz.onKey(e)) return@onPreviewKeyEvent true
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            if (tv) {
                when (e.key) {
                    // The channel keys always zap; the arrows only while the controls have no focus.
                    Key.ChannelUp -> { switchCamera(1); true }
                    Key.ChannelDown -> { switchCamera(-1); true }
                    Key.DirectionRight -> if (rootFocused) { switchCamera(1); true } else { keepOverlay(); false }
                    Key.DirectionLeft -> if (rootFocused) { switchCamera(-1); true } else { keepOverlay(); false }
                    Key.DirectionUp, Key.DirectionDown, Key.DirectionCenter, Key.Enter, Key.NumPadEnter ->
                        if (rootFocused) { keepOverlay(); focusControls++; true } else { keepOverlay(); false }
                    else -> false
                }
            } else when (e.key) {
                Key.DirectionRight -> { switchCamera(1); true }
                Key.DirectionLeft -> { switchCamera(-1); true }
                else -> false
            }
        }
        .onFocusChanged { rootFocused = it.isFocused; if (tv) Tv.arrowsTaken = it.isFocused }
        .focusRequester(keyFocus).focusable()) {
    if (landscapeLayout) {
        // Full screen: video, and an overlay that hides on tap or after 4 s.
        nl.wiebenieuwenhuis.tender.ui.theme.DarkTheme { Box(Modifier.fillMaxSize().background(Color.Black)) {
            playerContent(Modifier.fillMaxSize(), false, false) { overlayVisible = !overlayVisible; if (overlayVisible) keepOverlay() }
            // Fades in and out as the controls do, instead of popping up; above the row of buttons at the bottom.
            androidx.compose.animation.AnimatedVisibility(showPtz, Modifier.align(Alignment.BottomStart).padding(start = 24.dp, bottom = 96.dp),
                enter = fadeIn(), exit = fadeOut()) {
                PtzControls(ptz, client, camera.name, overlay = true)
            }
            if (tv) androidx.compose.animation.AnimatedVisibility(overlayVisible, enter = fadeIn(), exit = fadeOut()) {
                // Moving between the controls with the remote keeps them up.
                Box(Modifier.fillMaxSize().onTvFocusMoved { keepOverlay() }) {
                        TvCameraOverlay(conn, camera, subtitle, objects,
                            nl.wiebenieuwenhuis.tender.ui.live.liveCameraOrder(conn, route.camera), ::switchTo,
                            status = {
                                StatusChips(conn, camera, recordingNow, manualEventId != null, manualStarted)
                                if (AppModel.liveLabels) Clock(recordingNow == true && !conn.isRecordSwitchedOff(camera))
                            }) {
                            TvPill(stringResource(R.string.playback), Modifier.focusRequester(controlsFocus), icon = Icons.Outlined.History, large = true) {
                                nav.navigate(PlaybackRoute(route.serverId, route.camera, startOfToday()))
                            }
                            if (cameraOn && audioEnabled) TvPill(stringResource(R.string.audio),
                                icon = if (player.muted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                selected = !player.muted, large = true) { toggleSound(); keepOverlay() }
                            if (cameraOn) TvPill(stringResource(R.string.record), icon = if (manualEventId == null) Icons.Outlined.FiberManualRecord else Icons.Filled.Stop,
                                selected = manualEventId != null, busy = recordBusy, large = true) { toggleRecording(); keepOverlay() }
                            if (cameraOn && canTalk) TvPill(stringResource(R.string.talk), icon = if (player.talking) Icons.Filled.Mic else Icons.Filled.MicNone,
                                selected = player.talking, large = true) { toggleTalk(); keepOverlay() }
                            if (cameraOn && camera.hasOnvif) TvPill(stringResource(R.string.ptz), icon = Icons.Outlined.OpenWith, selected = showPtz, large = true) {
                                showPtz = !showPtz; keepOverlay()
                            }
                            if (streams.size > 1) {
                                val streamTitle = stringResource(R.string.stream)
                                val streamFocus = remember { FocusRequester() }
                                TvPill(streams.firstOrNull { it.name == player.stream }?.title ?: player.stream, Modifier.focusRequester(streamFocus), icon = Icons.Outlined.Layers, large = true) {
                                    TvChrome.open(streamTitle, camera.displayName, streamFocus) { close ->
                                        for (st in streams) TvPanelRow(st.title, leading = { tint -> TvCheck(st.name == player.stream, tint) }) { close(); pickStream(st.name) }
                                    }
                                }
                            }
                            val moreTitle = stringResource(R.string.more)
                            val autoTitle = stringResource(R.string.automatic)
                            val moreFocus = remember { FocusRequester() }
                            TvPill(moreTitle, Modifier.focusRequester(moreFocus), icon = Icons.Filled.MoreHoriz, large = true) {
                                TvChrome.open(camera.displayName, moreTitle, moreFocus) { close ->
                                    TvPanelHeader(stringResource(R.string.live))
                                    listOf(LiveMode.Auto to autoTitle, LiveMode.Mse to "MSE", LiveMode.WebRtc to "WebRTC", LiveMode.Mjpeg to "MJPEG").forEach { (m, t) ->
                                        TvPanelRow(t, leading = { tint -> TvCheck(player.preferred == m, tint) }) { close(); pickMode(m) }
                                    }
                                    TvPanelRow(stringResource(R.string.reload_stream), icon = Icons.Outlined.Refresh) { close(); player.reloadToken++ }
                                    TvCameraSwitchRows(conn, camera, close)
                                }
                            }
                        }
                }
            } else {
                // The same full screen as every video screen: the way out at the top left, the
                // camera's own choices along the top, the buttons in one row at the bottom.
                val leaves = turnedForFullscreen || filling
                val chips: @Composable () -> Unit = {
                    StatusChips(conn, camera, recordingNow, manualEventId != null, manualStarted)
                    if (streams.size > 1) StreamChip(streams.map { it.title to it.name }, player.stream, Modifier,
                        onOpen = { streamMenuOpen = true; keepOverlay() }, onClose = { streamMenuOpen = false; keepOverlay() }) { s ->
                        pickStream(s)
                    }
                    if (AppModel.liveLabels) Clock(recordingNow == true && !conn.isRecordSwitchedOff(camera))
                }
                FullscreenControls(
                    overlayVisible, exitsFullscreen = leaves,
                    onExit = { if (leaves) setFullscreen(false) else nav.popBackStack() },
                    // Upright: the objects and the chips on a line of their own.
                    second = if (!narrow) null else ({
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (AppModel.liveLabels) objects.forEach { LabelIcon(it, size = 22.dp) }
                            androidx.compose.foundation.layout.FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) { chips() }
                        }
                    }),
                    top = {
                        FullscreenTitle(camera.displayName, subtitle, Modifier.weight(1f))
                        if (!narrow) chips()
                        MoreMenu(Color.White)
                    },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { LiveButtons(spread = false) }
                        Spacer(Modifier.weight(1f))
                        if (!narrow && AppModel.liveLabels) objects.forEach { LabelIcon(it, size = 22.dp) }
                        OutlinedButton(onClick = { nav.navigate(PlaybackRoute(route.serverId, route.camera, startOfToday())) },
                            modifier = Modifier.focusRequester(controlsFocus),
                            colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(containerColor = Color.Black.copy(alpha = 0.55f))) {
                            // Upright only the icon fits beside the buttons.
                            Icon(Icons.Outlined.History, if (narrow) stringResource(R.string.playback) else null, Modifier.size(18.dp))
                            if (!narrow) { Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.playback), maxLines = 1) }
                        }
                    }
                }
            }
        } }
    } else if (wide) {
        // Tablet: the video as large as fits, controls over it, today's events in a row under it.
        ScreenScaffold(camera.displayName, subtitle = subtitle, actions = { MoreMenu() }) { pad ->
            BoxWithConstraints(Modifier.padding(pad).fillMaxSize().padding(horizontal = 16.dp)) {
                val stripHeight = 196.dp
                // The control bar under the video.
                val controlsHeight = 64.dp
                val videoHeight = min(maxWidth / aspect, maxHeight - stripHeight - controlsHeight).coerceAtLeast(160.dp)
                // An upright camera (a hallway view, a doorbell): the full width, black bars beside
                // the picture, so the buttons and chips over it have room.
                val videoWidth = if (aspect < 1f) maxWidth else videoHeight * aspect
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.height(videoHeight).width(videoWidth).clip(RoundedCornerShape(12.dp))) {
                        playerContent(Modifier.fillMaxSize(), true, false) { overlayVisible = !overlayVisible; if (overlayVisible) keepOverlay() }
                        androidx.compose.animation.AnimatedVisibility(showPtz, Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 16.dp),
                            enter = fadeIn(), exit = fadeOut()) {
                            PtzControls(ptz, client, camera.name, overlay = true)
                        }
                    }
                    // Under the video, as wide as the picture, as in playback: the picture stays clear.
                    ControlCard(Modifier.width(videoWidth).padding(top = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { LiveButtons(spread = true, fullscreen = true) }
                    }
                    TodayHeader(route) { }
                    TodayRow(client, route, reviews, loadingReviews, reviewsFailed, { reviewsToken++ }, reviewActions)
                }
            }
        }
    } else {
        // Phone upright: video, controls and the Today header stay put; only the events scroll.
        ScreenScaffold(camera.displayName, subtitle = subtitle, actions = { MoreMenu() }) { pad ->
            BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
            val screenWidth = maxWidth
            val screenHeight = maxHeight
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                // A panoramic camera: a 16:9 box, filled and panned, instead of a thin strip.
                val panorama = Panorama.isPanoramic(aspect)
                val boxAspect = if (panorama) Panorama.BOX_ASPECT else aspect
                // An upright camera (a hallway view, a doorbell) on a short screen, such as a
                // foldable's cover screen: never so tall that the controls and the Today header
                // drop off the screen. The picture is then whole, with black bars beside it.
                val videoHeight = min(screenWidth / boxAspect, screenHeight - phoneControlsHeight).coerceAtLeast(160.dp)
                playerContent(Modifier.height(videoHeight).fillMaxWidth(), true, panorama) { overlayVisible = !overlayVisible; if (overlayVisible) keepOverlay() }
                // Under the video, in the same card as playback's controls: icons only.
                ControlCard(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { LiveButtons(spread = true, fullscreen = true) }
                }
                // PTZ under the controls: the video stays in view and usable while steering.
                // Only its height animates: the default (expandIn) also grows the width, so it would
                // slide in from the left.
                androidx.compose.animation.AnimatedVisibility(showPtz, enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
                    exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top)) { Box(Modifier.fillMaxWidth().padding(top = 8.dp)) { PtzControls(ptz, client, camera.name, overlay = false) } }
                TodayHeader(route, Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { }
                when {
                    loadingReviews && reviews.isEmpty() -> Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    reviewsFailed && reviews.isEmpty() -> TodayFailed { reviewsToken++ }
                    reviews.isEmpty() -> Text(stringResource(R.string.no_activity_today), Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> LazyVerticalGrid(
                        GridCells.Fixed(2), Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(reviews, key = { it.id }) { r -> EventTile(client, route.serverId, r, reviewActions, Modifier.fillMaxWidth()) }
                    }
                }
            }
            }
        }
    }

    }
    error?.let { MessageDialog(stringResource(R.string.something_went_wrong), it) { error = null } }
    if (micDenied) AlertDialog(
        onDismissRequest = { micDenied = false },
        title = { Text(stringResource(R.string.microphone_not_available)) },
        text = { Text(stringResource(R.string.microphone_not_available_info)) },
        confirmButton = {
            TextButton(onClick = {
                micDenied = false
                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
            }) { Text(stringResource(R.string.settings)) }
        },
        dismissButton = { TextButton(onClick = { micDenied = false }) { Text(stringResource(R.string.ok)) } },
    )
    // A short message at the top, in the same pill as saving clips.
    toast?.let { (t, _) ->
        Box(Modifier.fillMaxSize().statusBarsPadding().padding(top = 8.dp, start = 16.dp, end = 16.dp), contentAlignment = Alignment.TopCenter) {
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 4.dp) {
                Text(t, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Room under the video on a phone held upright: the controls (60 dp) and the Today header (64 dp), and a little of the events. */
private val phoneControlsHeight = 148.dp

/** Hides or shows the status and navigation bars (full-screen video). */
private fun setSystemBars(hidden: Boolean) {
    val activity = MainActivity.current ?: return
    val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
    if (hidden) {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    } else controller.show(WindowInsetsCompat.Type.systemBars())
}

/** The video with its picture underneath until it plays, status, the off cover and (with `chrome`) the clock and chips. */
@Composable
private fun VideoBox(
    client: FrigateClient, camera: CameraConfig, player: LivePlayerState, conn: ServerConnection,
    modifier: Modifier, chrome: Boolean, panorama: Boolean, onTap: () -> Unit, switchingOn: Boolean, recordingNow: Boolean?,
    manualRecording: Boolean, manualStarted: Double, swipe: CameraSwipe?,
    chipsVisible: Boolean, streams: List<Pair<String, String>>, onStreamMenu: (Boolean) -> Unit, onPickStream: (String) -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val springScope = rememberCoroutineScope()
    val spring = remember { SpringBack(springScope, maxScale = 6f) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var connectingShown by remember { mutableStateOf(false) }
    val cameraOn = conn.isCameraEnabled(camera)
    // The picture's shape, so zoom and pan stop at the picture and not at the black bars.
    val aspect = if (player.videoWidth > 0) (player.videoWidth / player.videoHeight).toFloat() else camera.aspectRatio
    // A panorama starts filled when the viewer left it so; a new box or picture keeps a deeper zoom.
    // No longer a panorama box (turned to landscape, which shows the whole picture as on iOS): back
    // to the whole picture.
    var wasPanorama by remember { mutableStateOf(false) }
    LaunchedEffect(box, aspect, panorama) {
        if (box == IntSize.Zero) return@LaunchedEffect
        val filled = fillScale(box, aspect)
        if (panorama && Panorama.fills(conn.id, camera.name) && scale < filled) { scale = filled; offset = Offset.Zero }
        else if (!panorama && wasPanorama) { scale = 1f; offset = Offset.Zero }
        wasPanorama = panorama
        offset = clampOffset(offset, scale, box, aspect)
    }
    LaunchedEffect(player.playing) { connectingShown = false; if (!player.playing) { delay(600); connectingShown = !player.playing } }
    // Swiped aside towards the previous or next camera (CameraSwipe): how far, in px.
    val shift = remember { Animatable(0f) }
    val swipeScope = rememberCoroutineScope()
    var switching by remember { mutableStateOf(false) }
    val swipeNow by rememberUpdatedState(swipe)
    val side by remember { derivedStateOf { kotlin.math.sign(shift.value) } }
    // A zoomed picture pans on a drag, as detectPinch decides.
    val zoomed = scale > 1f
    val canSwipe = swipe != null && !zoomed && !switching
    // Clipped: zoomed in, the video stays inside its frame instead of covering the controls and
    // the clips below it (where a pinch then went to the list instead of the video).
    Box(modifier.clipToBounds().background(Color.Black).pointerInput(canSwipe) {
        if (!canSwipe) return@pointerInput
        detectSideways(onMove = { dx -> swipeScope.launch { shift.snapTo(dx) } }) { dx, velocity, released ->
            val width = size.width.toFloat()
            val target = swipeNow
            // Past a third of the picture, or flung that way: on to that camera; otherwise back.
            val predicted = dx + velocity * 0.25f
            if (released && target != null && width > 0f &&
                (kotlin.math.abs(dx) > width / 3f || (kotlin.math.abs(predicted) > width / 2f && (predicted < 0f) == (dx < 0f)))) {
                val step = if (dx < 0f) 1 else -1
                switching = true
                swipeScope.launch {
                    shift.animateTo(if (step == 1) -width else width, tween(180, easing = FastOutSlowInEasing))
                    target.onSwitch(step)
                }
            } else swipeScope.launch { shift.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) }
        }
    }) {
        // The picture and what belongs to it slide aside together; the chips at the top stay.
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = shift.value }) {
        // The video moves when zoomed; its overlays stay.
        Box(Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }) {
            LivePlayerView(client, camera.name, player, Modifier.fillMaxSize())
            if (!player.playing) RefreshingImage(client.latestImageUrl(camera.name, 720), 1000, Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit, placeholderUrl = client.latestImageUrl(camera.name, 270))
        }
        // Pinch to zoom, double tap to reset, tap for the controls: on a layer above the web
        // view, which would otherwise take the touches itself.
        Box(Modifier.fillMaxSize()
            .onSizeChanged { box = it }
            .pointerInput(aspect, panorama) {
                // Ending filled or beyond counts as filled; back to the whole picture does not.
                // Written once the fingers lift, as on iOS.
                detectPinch({ scale > 1f }, onEnd = {
                    if (panorama) Panorama.setFills(conn.id, camera.name, scale >= fillScale(size, aspect) - 0.02f)
                    spring.end(scale, offset, size, aspect) { s, o -> scale = s; offset = o }
                }) { centroid, pan, zoom ->
                    spring.pinch(scale, offset, centroid, pan, zoom, size, aspect).let { (s, o) -> scale = s; offset = o }
                }
            }
            // Whole picture, filled, then three steps in on the tapped spot up to 600%, and back.
            .pointerInput(onTap, aspect, panorama) {
                detectTapGestures(onDoubleTap = { at ->
                    spring.cancel()
                    doubleTapZoom(scale, offset, at, size, aspect, 6f).let { (s, o) -> scale = s; offset = o }
                    if (panorama) Panorama.setFills(conn.id, camera.name, scale >= fillScale(size, aspect) - 0.02f)
                }, onTap = { onTap() })
            })
        if (panorama) {
            val (left, span) = visibleSpan(scale, offset, box, aspect)
            if (span < 0.98f) PanoramaPosition(left, span, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
        }
        if (!player.playing && cameraOn && !switchingOn) {
            if (player.status.startsWith("Stream unavailable")) Column(
                Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(12.dp)).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Filled.Warning, null, tint = Color.White)
                Text(player.statusText, color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center)
                TextButton(onClick = { player.reloadToken++ }) { Text(stringResource(R.string.retry)) }
            } else if (connectingShown) Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(12.dp), color = Color.White, strokeWidth = 1.5.dp)
                Spacer(Modifier.width(6.dp))
                Text(player.statusText, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (!cameraOn || (switchingOn && !player.playing)) OffCover(conn, camera, switching = cameraOn)
        }
        // The camera being swiped to: its latest frame comes in beside the picture.
        if (side != 0f) (if (side < 0f) swipe?.next else swipe?.previous)?.let { neighbour ->
            RefreshingImage(client.latestImageUrl(neighbour, 720), 1000,
                Modifier.fillMaxSize().graphicsLayer { translationX = shift.value + if (shift.value < 0f) size.width else -size.width }.background(Color.Black),
                contentScale = ContentScale.Fit, placeholderUrl = client.latestImageUrl(neighbour, 270))
        }
        // What lies over the video hides with the overlay (a tap shows it again), as in playback,
        // a running manual recording too: the red stop button in the controls shows it is on.
        if (chrome && cameraOn) Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.animation.AnimatedVisibility(chipsVisible, enter = fadeIn(), exit = fadeOut()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (AppModel.liveLabels) Clock(recordingNow == true && !conn.isRecordSwitchedOff(camera))
                    StatusChips(conn, camera, recordingNow, manualRecording, manualStarted)
                    if (AppModel.liveLabels) (conn.activeObjects[camera.name] ?: emptyList()).forEach { LabelIcon(it, size = 22.dp) }
                }
            }
        }
        if (chrome && cameraOn && streams.size > 1) androidx.compose.animation.AnimatedVisibility(chipsVisible, Modifier.align(Alignment.TopEnd).padding(8.dp),
            enter = fadeIn(), exit = fadeOut()) {
            StreamChip(streams, player.stream, Modifier, onOpen = { onStreamMenu(true) }, onClose = { onStreamMenu(false) }, onPick = onPickStream)
        }
    }
}

/** Recording switched off (tap to switch on), and a running manual recording. */
@Composable
private fun StatusChips(conn: ServerConnection, camera: CameraConfig, recordingNow: Boolean?, manualRecording: Boolean, manualStarted: Double) {
    // A running manual recording always shows: it is the way to see it is on.
    if (AppModel.liveLabels) {
        if (recordingNow == false) WarningChip(stringResource(R.string.not_recording))
        if (conn.isCameraEnabled(camera)) {
            // Only an admin may switch them on again, as in Frigate.
            val admin = conn.isAdmin
            if (!conn.isDetectEnabled(camera)) WarningChip(stringResource(R.string.detect_off), stringResource(R.string.switch_detection_on),
                if (admin) ({ conn.setDetectEnabled(camera, true) }) else null)
            if (conn.isRecordSwitchedOff(camera)) WarningChip(stringResource(R.string.recording_off), stringResource(R.string.switch_recording_on),
                if (admin) ({ conn.setRecordEnabled(camera, true) }) else null)
        }
    }
    if (manualRecording) ManualRecordingBadge(manualStarted)
}

@Composable
private fun TodayHeader(route: CameraRoute, modifier: Modifier = Modifier, unused: () -> Unit) {
    val nav = LocalNav.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.today), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Button(onClick = { nav.navigate(PlaybackRoute(route.serverId, route.camera, startOfToday())) }) {
            Icon(Icons.Outlined.History, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.playback))
        }
    }
}

/** Today's events did not load, even after retrying. */
@Composable
private fun TodayFailed(retry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.today_failed), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = retry) { Text(stringResource(R.string.try_again)) }
    }
}

/** Tablet: today's events as one row under the video. */
@Composable
private fun TodayRow(client: FrigateClient, route: CameraRoute, reviews: List<ReviewItem>, loading: Boolean, failed: Boolean,
                     retry: () -> Unit, actions: nl.wiebenieuwenhuis.tender.ui.review.ReviewActions) {
    when {
        loading && reviews.isEmpty() -> Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        failed && reviews.isEmpty() -> TodayFailed(retry)
        reviews.isEmpty() -> Text(stringResource(R.string.no_activity_today), Modifier.fillMaxWidth().padding(vertical = 20.dp),
            textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(reviews, key = { it.id }) { r -> EventTile(client, route.serverId, r, actions, Modifier.width(168.dp)) }
        }
    }
}

@Composable
private fun EventTile(client: FrigateClient, serverId: String, r: ReviewItem, actions: nl.wiebenieuwenhuis.tender.ui.review.ReviewActions, modifier: Modifier) {
    val nav = LocalNav.current
    nl.wiebenieuwenhuis.tender.ui.live.ReviewMenuBox(serverId, r, actions, onClick = { ItemCache.put(r); nav.navigate(EventRoute(serverId, r.id)) }, modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color.Black)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))) {
                RemoteImage(client.thumbnailUrl(r), Modifier.fillMaxSize())
                Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) { r.labels.take(3).forEach { LabelIcon(it, size = 18.dp) } }
                r.endTime?.let { end -> OverlayChip(Format.duration(maxOf(0.0, end - r.startTime)), Modifier.align(Alignment.BottomEnd).padding(6.dp)) }
            }
            Text(Format.time(r.startTime), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Instead of the video while the camera is off in Frigate, or while it starts after being switched on. */
@Composable
private fun OffCover(conn: ServerConnection, camera: CameraConfig, switching: Boolean) {
    Column(Modifier.fillMaxSize().background(Color(0xFF0D0E10)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        if (switching) CircularProgressIndicator(color = Color.White)
        else Icon(Icons.Outlined.VideocamOff, null, tint = Color(0xFF9AA3AF), modifier = Modifier.size(30.dp))
        Text(stringResource(if (switching) R.string.switching_camera_on else R.string.camera_is_off), color = Color.White, fontWeight = FontWeight.SemiBold)
        Text(stringResource(if (switching) R.string.switching_camera_on_info else R.string.camera_is_off_info), color = Color(0xFF9AA3AF),
            fontSize = 13.sp, textAlign = TextAlign.Center)
        if (!switching && conn.isAdmin && camera.canSwitchOff) {
            val pending = conn.isSwitchPending(camera, "enabled")
            Button(onClick = { conn.setCameraEnabled(camera, true) }, enabled = !pending) {
                if (pending) SmallSpinner() else Text(stringResource(R.string.switch_on))
            }
        }
    }
}

/** The running clock, with a red dot while the camera is recording. */
@Composable
private fun Clock(recording: Boolean) {
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) { while (isActive) { now = Date(); delay(1000) } }
    Row(Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp).height(22.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (recording) { StatusDot(Palette.status.recording, size = 7.dp); Spacer(Modifier.width(5.dp)) }
        Text(Format.time(now, seconds = true), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, style = MonoDigits)
    }
}

@Composable
private fun ManualRecordingBadge(started: Double) {
    var now by remember { mutableStateOf(nowSeconds()) }
    LaunchedEffect(Unit) { while (isActive) { now = nowSeconds(); delay(1000) } }
    Row(Modifier.background(Palette.status.recording, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp).height(22.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("● REC " + Format.duration(now - started), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, style = MonoDigits)
    }
}

/** "Detect off" / "Recording off" by the clock; a tap offers to switch it on again. */
@Composable
private fun WarningChip(text: String, switchOnText: String? = null, onSwitchOn: (() -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(text, Modifier.background(Palette.status.warning, RoundedCornerShape(6.dp))
            .clickable(enabled = onSwitchOn != null) { open = true }.padding(horizontal = 8.dp, vertical = 3.dp),
            color = Palette.status.onLabel, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        if (onSwitchOn != null) DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text(switchOnText ?: stringResource(R.string.switch_on)) }, onClick = { open = false; onSwitchOn() })
        }
    }
}

private enum class MenuPage { Main, Mode }

/** A menu row that opens a page of choices: its name, the current choice under it, and an arrow. */
@Composable
private fun SubmenuItem(title: String, value: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Column {
                Text(title)
                Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        leadingIcon = { Icon(icon, null) },
        trailingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
        onClick = onClick,
    )
}

@Composable
private fun StreamChip(
    streams: List<Pair<String, String>>, current: String, modifier: Modifier,
    onOpen: () -> Unit = {}, onClose: () -> Unit = {}, onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).clickable { open = true; onOpen() }.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Layers, stringResource(R.string.stream), Modifier.size(14.dp), tint = Color.White)
            Spacer(Modifier.width(4.dp))
            Text(streams.firstOrNull { it.second == current }?.first ?: current, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(16.dp), tint = Color.White)
        }
        DropdownMenu(open, { open = false; onClose() }) {
            for ((title, name) in streams) DropdownMenuItem(text = { Text(title) }, leadingIcon = { if (name == current) Icon(Icons.Filled.Check, null) },
                onClick = { open = false; onClose(); onPick(name) })
        }
    }
}
