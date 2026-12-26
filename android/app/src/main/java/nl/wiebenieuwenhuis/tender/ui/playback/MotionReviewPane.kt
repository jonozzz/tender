package nl.wiebenieuwenhuis.tender.ui.playback

import nl.wiebenieuwenhuis.tender.ui.tv.TvCheck
import nl.wiebenieuwenhuis.tender.ui.tv.TvChrome
import nl.wiebenieuwenhuis.tender.ui.tv.TvPanelRow
import nl.wiebenieuwenhuis.tender.ui.tv.TvPill
import nl.wiebenieuwenhuis.tender.ui.tv.TvSafeX
import nl.wiebenieuwenhuis.tender.ui.tv.TvSafeY
import nl.wiebenieuwenhuis.tender.ui.tv.focusSoon
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import nl.wiebenieuwenhuis.tender.api.Format
import java.util.Date
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import nl.wiebenieuwenhuis.tender.ui.MotionSearchRoute
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.window.core.layout.WindowSizeClass
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.CameraConfig
import nl.wiebenieuwenhuis.tender.api.MotionActivity
import nl.wiebenieuwenhuis.tender.api.nowSeconds
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import nl.wiebenieuwenhuis.tender.ui.LocalNav
import nl.wiebenieuwenhuis.tender.ui.PlaybackRoute
import nl.wiebenieuwenhuis.tender.ui.components.ServerBadge
import nl.wiebenieuwenhuis.tender.ui.theme.Palette
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min
import nl.wiebenieuwenhuis.tender.ui.components.KeepScreenOn

private const val BUCKET = 30.0

private class MotionCam(val conn: ServerConnection, val camera: CameraConfig) {
    val id: String = "${conn.id}/${camera.name}"
}

/**
 * Review's Motion view, like Frigate's: every camera's preview at one shared moment, with the
 * motion of all cameras on a timeline beside them. Dragging the timeline or playing (fast by
 * default) moves every preview together; cameras with motion at that moment get a border. A tap
 * on a camera opens its recording at that moment. Shown inside the Review tab, without its own bar.
 *
 * `cameraFilter`: only these cameras, as [ServerConnection.cameraKey]s (empty: all). `start`/`end`: the period, epoch seconds;
 * the last 24 hours by default.
 * `periodKey` names the period as the user chose it (`start` and `end` may move with the clock); the shared moment is kept until it changes.
 */
@Composable
fun MotionReviewPane(
    modifier: Modifier = Modifier,
    cameraFilter: Set<String> = emptySet(),
    start: Double? = null,
    end: Double? = null,
    periodKey: Any? = null,
    /** Only these servers, by id (empty: all in Live's choice). */
    servers: Set<String> = emptySet(),
) {
    KeepScreenOn()
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    // Tablet: larger previews, buttons and timeline. Not on a phone held sideways, nor in a window too low for it.
    val wide = nl.wiebenieuwenhuis.tender.ui.components.isWideLayout() &&
        currentWindowAdaptiveInfo().windowSizeClass.isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)
    val connections = AppModel.scopedConnections.filter { it.isOnline && (servers.isEmpty() || it.id in servers) }
    val cams = connections.flatMap { c ->
        c.camerasIn(cameraFilter).map { MotionCam(c, it) }
    }
    val periodStart = start ?: (nowSeconds() - 86400)

    /** The shared moment every preview shows. */
    // Saved, so coming back from a camera's recording keeps the moment (and the period it belongs to).
    var wallTime by rememberSaveable { mutableStateOf(nowSeconds() - 30) }
    var shownPeriod by rememberSaveable { mutableStateOf<String?>(null) }
    var rangeStart by remember { mutableDoubleStateOf(nowSeconds() - 86400) }
    var rangeEnd by remember { mutableDoubleStateOf(nowSeconds()) }
    val previews = remember { mutableStateMapOf<String, PreviewScrubber>() }
    /** Motion buckets per camera ("server/camera"), oldest first. */
    val activity = remember { mutableStateMapOf<String, List<MotionActivity>>() }
    /** All cameras' motion together, for the timeline. */
    var combined by remember { mutableStateOf<List<MotionActivity>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(false) }
    var rate by rememberSaveable { mutableStateOf(8.0) }

    val gridState = rememberLazyGridState()
    // Each preview is a video decoder, and a phone has only so many: only the cameras on screen run one.
    val visible by remember { derivedStateOf { gridState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.toSet() } }
    /** A span being picked on the timeline to save, as on the recording screen. */
    var clipRange by remember { mutableStateOf<ClipRange?>(null) }
    /** Picked from one camera's menu: that camera only, so the gallery and Share too. Null: every camera. */
    var clipCamId by remember { mutableStateOf<String?>(null) }
    val exporter = remember { ClipExporter() }
    var saveRequest by remember { mutableStateOf<SaveToFrigateRequest?>(null) }
    val context = LocalContext.current

    DisposableEffect(Unit) { onDispose { previews.values.forEach { it.release() } } }

    fun move(t: Double) {
        wallTime = min(max(t, rangeStart), rangeEnd)
        for ((id, p) in previews) if (id in visible) p.show(wallTime) else p.release()
    }
    // Cameras scrolled into view start showing.
    LaunchedEffect(visible) { if (!loading) move(wallTime) }

    /** Motion in the bucket around `t` for one camera. */
    fun hasMotion(id: String, t: Double): Boolean {
        val list = activity[id] ?: return false
        if (list.isEmpty()) return false
        var lo = 0
        var hi = list.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (list[mid].startTime <= t) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        if (found < 0 || t - list[found].startTime >= BUCKET) return false
        return (list[found].motion ?: 0.0) > 0
    }

    /** Motion anywhere in `s..e` for one camera. */
    fun hasMotion(id: String, s: Double, e: Double): Boolean =
        activity[id]?.any { it.startTime + BUCKET > s && it.startTime < e && (it.motion ?: 0.0) > 0 } == true

    fun startClip(cam: MotionCam?) {
        playing = false
        val s = max(rangeStart, wallTime - 30)
        val e = min(rangeEnd, max(wallTime + 30, s + 60))
        clipCamId = cam?.id
        clipRange = ClipRange(s, max(e, s + ClipRange.MINIMUM))
    }

    fun endClip() {
        clipRange = null
        clipCamId = null
        move(wallTime)
    }

    fun clamp(r: ClipRange): Pair<Double, Double> {
        val s = max(r.start, rangeStart)
        val e = minOf(r.end, rangeEnd, nowSeconds())
        return s to max(e, s + 1)
    }

    /**
     * Frigate's Export dialog for the span. From the bar: several cameras, those that moved in the
     * span ticked. From one camera's menu (`only`): that camera.
     */
    fun exportSpan(conn: ServerConnection, r: ClipRange, only: MotionCam? = null) {
        val client = conn.client ?: return
        val (s, e) = clamp(r)
        val shown = cams.filter { it.conn.id == conn.id }
        val moved = shown.filter { hasMotion(it.id, s, e) }.map { it.camera.name }
        val first = only?.camera ?: shown.firstOrNull { it.camera.name in moved }?.camera ?: shown.firstOrNull()?.camera ?: return
        val all = conn.cameras.toMutableList()
        for (cam in shown) if (all.none { it.name == cam.camera.name }) all.add(cam.camera)
        saveRequest = SaveToFrigateRequest(client, first.name, s, e,
            ClipExporter.exportName(first.name, first.displayName, s, null), all,
            preselected = if (only == null) moved.toSet() else null)
    }

    val loadKey = cams.map { it.id } + "$periodStart-$end"
    LaunchedEffect(loadKey) {
        loading = true
        val now = min(end ?: nowSeconds(), nowSeconds())
        // A new period starts at its end (most recent).
        val period = periodKey.toString()
        if (shownPeriod != period || wallTime > now || wallTime < periodStart) wallTime = now - 30
        shownPeriod = period
        rangeEnd = now
        rangeStart = periodStart
        for (cam in cams) if (previews[cam.id] == null) previews[cam.id] = PreviewScrubber(scope)
        coroutineScope {
            val jobs = cams.mapNotNull { cam ->
                val client = cam.conn.client ?: return@mapNotNull null
                val p = previews[cam.id] ?: return@mapNotNull null
                async { p.prepare(client, cam.camera.name, rangeStart - 3600, now) }
            } + connections.mapNotNull { conn ->
                // Motion per server, every camera on its own (Frigate merges cameras asked for together).
                val client = conn.client ?: return@mapNotNull null
                val names = conn.camerasIn(cameraFilter).map { it.name }
                async {
                    val byCamera = client.motionActivityByCamera(names, rangeStart, now, BUCKET.toInt())
                    for ((cam, items) in byCamera) activity["${conn.id}/$cam"] = items.sortedBy { it.startTime }
                }
            }
            jobs.awaitAll()
        }
        combined = combine(activity)
        loading = false
        move(wallTime)
    }

    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        val tick = 0.25
        while (playing) {
            delay((tick * 1000).toLong())
            if (!playing) break
            if (wallTime + tick * rate >= rangeEnd) { move(rangeEnd); playing = false; break }
            move(wallTime + tick * rate)
        }
    }

    if (nl.wiebenieuwenhuis.tender.ui.components.Tv.isTv) {
        TvMotionLayout(modifier, cams, previews, loading, connections.size > 1, { id -> hasMotion(id, wallTime) },
            wallTime = { wallTime }, rangeStart, rangeEnd, combined, playing, rate,
            onMove = { playing = false; move(it) }, onMoved = { move(it) },
            onTogglePlay = {
                if (!playing && wallTime >= rangeEnd - 5) move(rangeEnd - 600)
                playing = !playing
            },
            onRate = { rate = it },
            onOpen = { cam ->
                val t = wallTime
                playing = false
                val day = Calendar.getInstance().apply {
                    timeInMillis = (t * 1000).toLong()
                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                nav.navigate(PlaybackRoute(cam.conn.id, cam.camera.name, day, startTime = t))
            })
        return
    }

    // Picking a span: its bar across the whole width, under the grid and the timeline.
    val picking = clipRange
    val servers = connections.filter { conn -> cams.any { it.conn.id == conn.id } }
    Box(modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
    Row(Modifier.weight(1f).fillMaxWidth()) {
        // The controls under the grid, so they never cover a camera's name.
        Column(Modifier.weight(1f).fillMaxHeight()) {
            LazyVerticalGrid(
                GridCells.Adaptive(if (wide) 260.dp else 150.dp), Modifier.weight(1f).fillMaxWidth(), state = gridState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(cams, key = { it.id }) { cam ->
                    val preview = previews[cam.id]
                    val active by remember(cam.id) { derivedStateOf { hasMotion(cam.id, wallTime) } }
                    val shape = RoundedCornerShape(12.dp)
                    // As the web UI's camera options: Motion Search on this camera over the range shown;
                    // and a span of this camera to save.
                    val canSearch = cam.conn.client?.servesMotionSearch == true
                    val picked = clipCamId == cam.id
                    var menu by remember(cam.id) { mutableStateOf(false) }
                    val openSearch = {
                        menu = false
                        playing = false
                        nav.navigate(MotionSearchRoute(cam.conn.id, cam.camera.name, rangeStart, rangeEnd))
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(cam.camera.aspectRatio)
                            .clip(shape)
                            .background(Color.Black)
                            .border(if (active || picked) 3.dp else 1.dp,
                                when {
                                    picked -> MaterialTheme.colorScheme.primary
                                    active -> Palette.status.motion
                                    else -> MaterialTheme.colorScheme.outlineVariant
                                }, shape)
                            .combinedClickable(onLongClick = { menu = true }) {
                                val t = wallTime
                                playing = false
                                val day = Calendar.getInstance().apply {
                                    timeInMillis = (t * 1000).toLong()
                                    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                                }.timeInMillis
                                nav.navigate(PlaybackRoute(cam.conn.id, cam.camera.name, day, startTime = t))
                            }
                            .semantics { contentDescription = cam.camera.displayName },
                    ) {
                        if (preview != null) PreviewSurface(preview, Modifier.fillMaxSize())
                        if (preview?.showing != true && !loading) {
                            Text(stringResource(R.string.playback_no_preview), Modifier.align(Alignment.Center), color = Color.White.copy(alpha = 0.6f),
                                fontSize = 13.sp)
                        }
                        Row(
                            Modifier.align(Alignment.BottomStart).padding(8.dp)
                                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (connections.size > 1) ServerBadge(cam.conn.server, size = 18.dp)
                            Text(cam.camera.displayName, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        Box(Modifier.align(Alignment.BottomEnd)) {
                            IconButton(onClick = { menu = true }, Modifier.size(44.dp)) {
                                Box(Modifier.size(30.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.MoreVert, stringResource(R.string.motion_search_camera_options), Modifier.size(18.dp), tint = Color.White)
                                }
                            }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.playback_export_ellipsis)) },
                                    leadingIcon = { Icon(Icons.Outlined.VideoLibrary, null) },
                                    onClick = { menu = false; startClip(cam) },
                                )
                                if (canSearch) DropdownMenuItem(
                                    text = { Text(stringResource(R.string.motion_search)) },
                                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                                    onClick = openSearch,
                                )
                            }
                        }
                    }
                }
            }
            // The same bar as under the video on the recording screens, without sound (previews have
            // none) and fast by default: this runs through hours of previews.
            if (picking == null) ControlCard(Modifier.padding(start = if (wide) 16.dp else 12.dp, end = if (wide) 16.dp else 12.dp, bottom = 10.dp)
                .then(if (wide) Modifier.align(Alignment.CenterHorizontally) else Modifier.fillMaxWidth())) {
                PlaybackBarButtons(
                    playing = playing, rate = rate.toFloat(),
                    onSkip = { move(wallTime + it) },
                    onTogglePlay = {
                        // At the end: start ten minutes back.
                        if (!playing && wallTime >= rangeEnd - 5) move(rangeEnd - 600)
                        playing = !playing
                    },
                    onRate = { rate = it.toDouble() },
                    spread = !wide, gap = false, sound = false,
                    rates = listOf(4f, 8f, 12f, 16f), rateTitle = { "${it.toInt()}x" },
                ) {
                    // Every camera's recordings over a span, to Frigate's exports.
                    BarButton(Icons.Outlined.Download, stringResource(R.string.playback_export_ellipsis), !wide,
                        enabled = !exporter.isWorking && cams.isNotEmpty()) { startClip(null) }
                }
            }
        }
        Box(
            Modifier
                .width(if (wide) 220.dp else 136.dp)
                .fillMaxHeight()
                .padding(end = if (wide) 16.dp else 8.dp, top = 8.dp, bottom = 8.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.5f)),
        ) {
            PlaybackTimeline(
                rangeStart, rangeEnd, { wallTime }, combined, emptyList(), RecordingMap.full(rangeStart, rangeEnd),
                onScrub = { playing = false; move(it) },
                onScrubEnd = { t, _ -> move(t) },
                modifier = Modifier.fillMaxSize(),
                compact = !wide,
                clipRange = clipRange, onClipChange = { clipRange = it },
                clipBounds = rangeStart..max(rangeStart + 1, rangeEnd),
                // A handle is moving: every preview shows its moment; the timeline stays where it is.
                onClipMove = { t -> for ((id, p) in previews) if (id in visible) p.show(t) },
            )
            if (loading && combined.isEmpty()) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
    }
    if (picking != null) {
        val r = picking
        ClipRangeBar(
            r, exporter.isWorking, onCancel = ::endClip, onSaveLocal = {}, onSaveToFrigate = {}, onShare = {},
            modifier = Modifier.padding(horizontal = if (wide) 16.dp else 12.dp, vertical = 10.dp)
                .then(if (wide) Modifier.width(560.dp).align(Alignment.CenterHorizontally) else Modifier.fillMaxWidth())
                .clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) { close ->
            val cam = cams.firstOrNull { it.id == clipCamId }
            if (cam != null) {
                // One camera: to the gallery, to Frigate or to share.
                val client = cam.conn.client
                DropdownMenuItem(text = { Text(stringResource(R.string.playback_to_gallery)) },
                    leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, null) }, onClick = {
                        close()
                        val (s, e) = clamp(r)
                        if (client != null) AppModel.scope.launch { exporter.saveToGallery(client, cam.camera.name, s, e) }
                        endClip()
                    })
                DropdownMenuItem(text = { Text(stringResource(R.string.playback_save_to_frigate)) },
                    leadingIcon = { Icon(Icons.Outlined.Storage, null) },
                    onClick = { close(); exportSpan(cam.conn, r, only = cam); endClip() })
                DropdownMenuItem(text = { Text(stringResource(R.string.review_share)) },
                    leadingIcon = { Icon(Icons.Outlined.Share, null) }, onClick = {
                        close()
                        val (s, e) = clamp(r)
                        if (client != null) scope.launch { exporter.share(context, client, cam.camera.name, s, e) }
                        endClip()
                    })
            } else {
                // Every camera: Frigate's Export dialog, per server.
                servers.forEachIndexed { i, conn ->
                    if (servers.size > 1) {
                        if (i > 0) HorizontalDivider()
                        Text(conn.server.name, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    DropdownMenuItem(text = { Text(stringResource(R.string.playback_save_to_frigate)) },
                        leadingIcon = { Icon(Icons.Outlined.Storage, null) },
                        onClick = { close(); exportSpan(conn, r); endClip() })
                }
            }
        }
    }
    }
    ExportToast(exporter, Modifier.align(Alignment.TopCenter))
    }
    saveRequest?.let { SaveToFrigateSheet(it, exporter) { saveRequest = null } }
}

/**
 * One bucket per moment for the timeline: the strongest motion of any camera, each camera
 * measured against its own busiest moment. Otherwise one camera that always moves (trees, a road)
 * would make every other camera's motion a thin line.
 */
private fun combine(activity: Map<String, List<MotionActivity>>): List<MotionActivity> {
    val byTime = HashMap<Double, Double>()
    for (list in activity.values) {
        val peak = list.maxOfOrNull { it.motion ?: 0.0 } ?: 0.0
        if (peak <= 0) continue
        for (a in list) {
            val m = a.motion ?: 0.0
            if (m > 0) byTime[a.startTime] = max(byTime[a.startTime] ?: 0.0, m / peak)
        }
    }
    return byTime.keys.sorted().map { MotionActivity(it, byTime[it], null) }
}

/**
 * Motion on a TV: the previews as large as fit, with the timeline across the bottom. The
 * timeline has the focus: left and right move a minute (further while held), OK plays and
 * pauses, up goes to the cameras, where OK opens one's recording at that moment.
 */
@Composable
private fun TvMotionLayout(
    modifier: Modifier,
    cams: List<MotionCam>,
    previews: Map<String, PreviewScrubber>,
    loading: Boolean,
    showServer: Boolean,
    hasMotion: (String) -> Boolean,
    wallTime: () -> Double,
    rangeStart: Double,
    rangeEnd: Double,
    combined: List<MotionActivity>,
    playing: Boolean,
    rate: Double,
    onMove: (Double) -> Unit,
    onMoved: (Double) -> Unit,
    onTogglePlay: () -> Unit,
    onRate: (Double) -> Unit,
    onOpen: (MotionCam) -> Unit,
) {
    val timelineFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { timelineFocus.focusSoon() }
    var scale by remember { mutableDoubleStateOf(6.0) }
    Column(modifier.fillMaxSize()) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = TvSafeX, vertical = 4.dp)) {
            if (cams.isEmpty()) return@BoxWithConstraints
            val gap = 10.dp
            val n = cams.size
            val columns = (1..n).maxBy { c ->
                val rows = (n + c - 1) / c
                val w = (maxWidth - gap * (c - 1)) / c
                val h = (maxHeight - gap * (rows - 1)) / rows
                minOf(w.value, h.value * 16f / 9f)
            }
            val rows = (n + columns - 1) / columns
            val tileWidth = (maxWidth - gap * (columns - 1)) / columns
            val tileHeight = minOf((maxHeight - gap * (rows - 1)) / rows, tileWidth * 9f / 16f)
            val width = minOf(tileWidth, tileHeight * 16f / 9f)
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically)) {
                for (r in 0 until rows) Row(Modifier.fillMaxWidth().height(tileHeight), horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally)) {
                    for (c in 0 until columns) {
                        val i = r * columns + c
                        if (i >= n) break
                        val cam = cams[i]
                        val preview = previews[cam.id]
                        val active = hasMotion(cam.id)
                        val shape = RoundedCornerShape(10.dp)
                        Box(
                            Modifier.fillMaxHeight().width(width).clip(shape).background(Color.Black)
                                .border(if (active) 3.dp else 1.dp, if (active) Palette.status.motion else Color.White.copy(alpha = 0.12f), shape)
                                .clickable(interactionSource = null, indication = null) { onOpen(cam) },
                        ) {
                            if (preview != null) PreviewSurface(preview, Modifier.fillMaxSize())
                            if (preview?.showing != true && !loading) {
                                Text(stringResource(R.string.playback_no_preview), Modifier.align(Alignment.Center), color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
                            }
                            Row(
                                Modifier.align(Alignment.BottomStart).padding(8.dp)
                                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (showServer) ServerBadge(cam.conn.server, size = 16.dp)
                                Text(cam.camera.displayName, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        Box(contentAlignment = Alignment.TopCenter) {
            HorizontalTimeline(
                rangeStart, rangeEnd, wallTime, combined, emptyList(), RecordingMap.full(rangeStart, rangeEnd),
                scale = scale, onScaleChange = { scale = it },
                onScrub = onMove, onScrubEnd = { t, _ -> onMoved(t) },
                modifier = Modifier.padding(top = 6.dp).focusRequester(timelineFocus)
                    .onKeyEvent { e ->
                        val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                        if (ok && e.type == KeyEventType.KeyUp) onTogglePlay()
                        ok
                    },
                tvStep = 60.0,
            )
            Box(Modifier.width(2.dp).height(60.dp).background(MaterialTheme.colorScheme.primary))
        }
        Row(Modifier.fillMaxWidth().padding(start = TvSafeX, end = TvSafeX, top = 4.dp, bottom = TvSafeY),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvPill(stringResource(if (playing) R.string.playback_pause else R.string.playback_play),
                icon = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow) { onTogglePlay() }
            val speedTitle = stringResource(R.string.playback_speed)
            val rateFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            TvPill("${rate.toInt()}x", Modifier.focusRequester(rateFocus), icon = Icons.Outlined.Speed) {
                TvChrome.open(speedTitle, returnTo = rateFocus) { close ->
                    for (r in listOf(4.0, 8.0, 12.0, 16.0)) TvPanelRow("${r.toInt()}x", leading = { TvCheck(rate == r, it) }) { close(); onRate(r) }
                }
            }
            Text(Format.dayTitle(Date((wallTime() * 1000).toLong())) + " · " + Format.time(wallTime(), seconds = true),
                Modifier.padding(start = 8.dp), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text(stringResource(R.string.tv_motion_hint), color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1)
        }
    }
}
