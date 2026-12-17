package nl.wiebenieuwenhuis.tender.ui.review

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.FrigateClient
import nl.wiebenieuwenhuis.tender.api.FrigateException
import nl.wiebenieuwenhuis.tender.api.L
import nl.wiebenieuwenhuis.tender.api.MotionSearchMetrics
import nl.wiebenieuwenhuis.tender.api.MotionSearchResult
import nl.wiebenieuwenhuis.tender.api.MotionSearchStatus
import nl.wiebenieuwenhuis.tender.api.cancelMotionSearch
import nl.wiebenieuwenhuis.tender.api.motionSearchStatus
import nl.wiebenieuwenhuis.tender.api.nowSeconds
import nl.wiebenieuwenhuis.tender.api.startMotionSearch
import nl.wiebenieuwenhuis.tender.api.toDate
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.ui.LocalNav
import nl.wiebenieuwenhuis.tender.ui.MotionSearchRoute
import nl.wiebenieuwenhuis.tender.ui.PlaybackRoute
import nl.wiebenieuwenhuis.tender.ui.components.EmptyState
import nl.wiebenieuwenhuis.tender.ui.components.ErrorBanner
import nl.wiebenieuwenhuis.tender.ui.components.MonoDigits
import nl.wiebenieuwenhuis.tender.ui.components.ProgressButton
import nl.wiebenieuwenhuis.tender.ui.components.RemoteImage
import nl.wiebenieuwenhuis.tender.ui.components.RowDivider
import nl.wiebenieuwenhuis.tender.ui.components.ScreenScaffold
import nl.wiebenieuwenhuis.tender.ui.components.SectionCard
import nl.wiebenieuwenhuis.tender.ui.components.SectionLabel
import nl.wiebenieuwenhuis.tender.ui.components.SmallSpinner
import nl.wiebenieuwenhuis.tender.ui.components.SwitchRow
import nl.wiebenieuwenhuis.tender.ui.components.isWideLayout
import nl.wiebenieuwenhuis.tender.ui.components.readableWidth
import nl.wiebenieuwenhuis.tender.ui.playback.DateTimeRow
import java.util.Calendar
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

// Frigate's Motion Search (0.18 and later), as MotionSearchView.swift: reached as in its web UI
// from a camera in Review's Motion tab and from playback's menu. Draw a region on the camera's
// picture, pick a time range and settings, and Frigate looks for changes inside the region in the
// recordings. The results come in while it searches; each opens playback a few seconds before the
// change.

/** Frigate's colour for the region. */
private val RoiColor = Color(0xFF4287F5)

/** A search Frigate is running. */
private class SearchJob(val id: String, val camera: String, val client: FrigateClient) {
    /** Done, failed or cancelled: nothing left to cancel. */
    @Volatile var finished = false
}

/**
 * The screen's state, kept while a result plays on top of it. Leaving the screen cancels a search
 * still running, as the web UI does.
 */
class MotionSearchModel(private val route: MotionSearchRoute) : ViewModel() {
    // Region of interest, corners 0…1 across the picture.
    var points by mutableStateOf<List<Pair<Float, Float>>>(emptyList())
    var drawing by mutableStateOf(true)

    // Settings, with the web UI's defaults.
    var threshold by mutableFloatStateOf(30f)
    var minArea by mutableFloatStateOf(20f)
    var maxResults by mutableFloatStateOf(25f)
    var parallel by mutableStateOf(false)
    var start by mutableDoubleStateOf(route.start)
    var end by mutableDoubleStateOf(minOf(route.end, nowSeconds()))

    // The search.
    var showingResults by mutableStateOf(false); private set
    private var job: SearchJob? = null
    private var poller: Job? = null
    var searching by mutableStateOf(false); private set
    var status by mutableStateOf<MotionSearchStatus?>(null); private set
    var results by mutableStateOf<List<MotionSearchResult>>(emptyList()); private set
    var starting by mutableStateOf(false); private set
    var cancelling by mutableStateOf(false); private set
    var cancelled by mutableStateOf(false); private set
    var startError by mutableStateOf<String?>(null); private set
    var searchError by mutableStateOf<String?>(null); private set

    val closed: Boolean get() = !drawing && points.size >= 3
    val rangeValid: Boolean get() = end > start
    private val client: FrigateClient? get() = AppModel.connection(route.serverId)?.client
    val canStart: Boolean get() = closed && rangeValid && client != null && !starting

    fun addPoint(x: Float, y: Float) { if (drawing) points = points + (x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f)) }
    fun move(i: Int, x: Float, y: Float) {
        if (i in points.indices) points = points.toMutableList().also { it[i] = x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f) }
    }
    fun undo() { if (points.isNotEmpty()) { points = points.dropLast(1); drawing = true } }
    fun reset() { points = emptyList(); drawing = true }

    /** As the web UI's right-click: a closed polygon keeps at least three corners; below three it is open again. */
    fun remove(i: Int) {
        if (i !in points.indices || (!drawing && points.size <= 3)) return
        points = points.filterIndexed { j, _ -> j != i }
        if (points.size < 3) drawing = true
    }

    fun startSearch() {
        val c = client ?: return
        if (!canStart) return
        starting = true
        startError = null
        viewModelScope.launch {
            try {
                val id = c.startMotionSearch(route.camera, start, end, points, threshold.roundToInt(), minArea.toDouble(), parallel,
                    maxResults.roundToInt())
                status = null
                results = emptyList()
                searchError = null
                cancelled = false
                val j = SearchJob(id, route.camera, c)
                job = j
                searching = true
                showingResults = true
                poll(j)
            } catch (e: Exception) {
                startError = e.message
            } finally {
                starting = false
            }
        }
    }

    /**
     * Asks Frigate for the job's state every second until it is done; the results found so far come
     * with each answer. A slow or failed answer is tried again.
     */
    private fun poll(j: SearchJob) {
        poller?.cancel()
        poller = viewModelScope.launch {
            var failures = 0
            while (isActive && !j.finished) {
                try {
                    val s = j.client.motionSearchStatus(j.camera, j.id)
                    if (job !== j || j.finished) return@launch
                    failures = 0
                    apply(s, j)
                } catch (e: Exception) {
                    if (!isActive || job !== j || j.finished) return@launch
                    failures++
                    // A job Frigate no longer knows (it restarted) will not come back.
                    if (e is FrigateException.Http && e.code == 404) failures = 10
                    if (failures >= 10) {
                        finish(j)
                        searchError = L(R.string.motion_search_failed, e.message ?: L(R.string.motion_search_unknown_error))
                        return@launch
                    }
                }
                delay(1000)
            }
        }
    }

    private fun finish(j: SearchJob) {
        j.finished = true
        if (job === j) searching = false
    }

    private fun apply(s: MotionSearchStatus, j: SearchJob) {
        status = s
        s.results?.let { results = it }
        when (s.status) {
            "success" -> finish(j)
            "failed" -> {
                finish(j)
                searchError = L(R.string.motion_search_failed, s.errorMessage ?: s.message ?: L(R.string.motion_search_unknown_error))
            }
            "cancelled" -> { finish(j); cancelled = true }
        }
    }

    fun cancelSearch() {
        val j = job ?: return
        if (j.finished) return
        cancelling = true
        viewModelScope.launch {
            runCatching { j.client.cancelMotionSearch(j.camera, j.id) }
            finish(j)
            cancelled = true
            cancelling = false
        }
    }

    /** Back to the settings, with the region and settings kept; a search still running stops. */
    fun newSearch() {
        job?.let { stopInBackground(it) }
        job = null
        poller?.cancel()
        searching = false
        status = null
        results = emptyList()
        searchError = null
        cancelled = false
        startError = null
        showingResults = false
    }

    private fun stopInBackground(j: SearchJob) {
        if (j.finished) return
        j.finished = true
        AppModel.scope.launch { runCatching { j.client.cancelMotionSearch(j.camera, j.id) } }
    }

    override fun onCleared() {
        job?.let { stopInBackground(it) }
    }
}

@Composable
fun MotionSearchScreen(route: MotionSearchRoute) {
    val vm: MotionSearchModel = viewModel { MotionSearchModel(route) }
    val conn = AppModel.connection(route.serverId)
    val nav = LocalNav.current
    val wide = isWideLayout()
    var dragging by remember { mutableStateOf<Int?>(null) }

    ScreenScaffold(
        title = stringResource(R.string.motion_search),
        subtitle = conn?.camera(route.camera)?.displayName ?: Format.prettyName(route.camera),
        actions = {
            if (vm.showingResults) TextButton(onClick = { vm.newSearch() }, modifier = Modifier.padding(end = 4.dp)) {
                Text(stringResource(R.string.motion_search_new), maxLines = 1)
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                // Dragging a corner must not scroll the page.
                Modifier.readableWidth(if (wide) 1100.dp else 720.dp).verticalScroll(rememberScrollState(), enabled = dragging == null)
                    .padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                vm.startError?.let { ErrorBanner(it) }
                val region: @Composable ColumnScope.() -> Unit = {
                    RegionSection(vm, conn?.client, route.camera, conn?.camera(route.camera)?.aspectRatio ?: (16f / 9f),
                        dragging, { dragging = it }, compact = vm.showingResults && !wide)
                }
                val side: @Composable ColumnScope.() -> Unit = {
                    if (vm.showingResults) ResultsSection(vm) { result ->
                        // As the web UI: start a few seconds before the change, so the motion is in view.
                        val t = result.timestamp - 4
                        val day = Calendar.getInstance().apply {
                            timeInMillis = (t * 1000).toLong()
                            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        nav.navigate(PlaybackRoute(route.serverId, route.camera, day, startTime = t))
                    } else SettingsSection(vm)
                }
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), content = region)
                        Column(Modifier.width(360.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = side)
                    }
                } else {
                    region()
                    side()
                }
            }
        }
    }
}

// MARK: Region

@Composable
private fun ColumnScope.RegionSection(
    vm: MotionSearchModel, client: FrigateClient?, camera: String, aspect: Float,
    dragging: Int?, onDragging: (Int?) -> Unit, compact: Boolean,
) {
    val editable = !vm.showingResults
    if (editable) Hint(stringResource(R.string.motion_search_description))
    RoiCanvas(vm, client?.latestImageUrl(camera, 720), aspect, editable, dragging, onDragging,
        Modifier.then(if (compact) Modifier.heightIn(max = 240.dp) else Modifier))
    if (!editable) return
    SectionCard {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(pluralStringResource(R.plurals.motion_search_points, vm.points.size, vm.points.size), style = MaterialTheme.typography.bodyLarge.merge(MonoDigits))
            if (vm.closed) Icon(Icons.Filled.CheckCircle, null, Modifier.padding(start = 8.dp).size(20.dp), tint = Color(0xFF34C759))
            Spacer(Modifier.weight(1f))
            FilledTonalIconButton(onClick = { vm.undo() }, enabled = vm.points.isNotEmpty()) {
                Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.motion_search_undo))
            }
            FilledTonalIconButton(onClick = { vm.reset() }, enabled = vm.points.isNotEmpty()) {
                Icon(Icons.Filled.RestartAlt, stringResource(R.string.motion_search_reset))
            }
        }
    }
    Hint(stringResource(if (vm.drawing) R.string.motion_search_draw_hint else R.string.motion_search_edit_hint))
}

/** The camera's picture with the region on it: taps add corners while drawing, corners can be dragged. */
@Composable
private fun RoiCanvas(
    vm: MotionSearchModel, imageUrl: String?, aspect: Float, editable: Boolean,
    dragging: Int?, onDragging: (Int?) -> Unit, modifier: Modifier,
) {
    val density = LocalDensity.current
    val longPressMs = LocalViewConfiguration.current.longPressTimeoutMillis.coerceAtLeast(500)
    val points = vm.points
    val drawing = vm.drawing
    BoxWithConstraints(
        modifier.fillMaxWidth().aspectRatio(aspect, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(12.dp)).background(Color.Black)
            .pointerInput(editable, drawing) {
                if (editable && drawing) detectTapGestures { o -> vm.addPoint(o.x / size.width, o.y / size.height) }
            },
    ) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val currentPoints by rememberUpdatedState(points)
        if (imageUrl != null) RemoteImage(imageUrl, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Canvas(Modifier.fillMaxSize()) {
            if (points.isEmpty()) return@Canvas
            val closed = !drawing && points.size >= 3
            val path = Path().apply {
                moveTo(points[0].first * w, points[0].second * h)
                points.drop(1).forEach { lineTo(it.first * w, it.second * h) }
                if (closed) close()
            }
            if (closed) drawPath(path, RoiColor.copy(alpha = 0.2f))
            drawPath(path, RoiColor.copy(alpha = 0.9f), style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round,
                pathEffect = if (closed) null else PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx()))))
        }
        if (!editable) return@BoxWithConstraints
        // Corners: drag to move, hold still to remove; while drawing, a tap on the first one closes the polygon
        // (drawn larger then, as the web UI does on hover).
        for (i in points.indices) {
            val p = points[i]
            val closesHere = i == 0 && drawing && points.size >= 3
            val r = with(density) { 22.dp.toPx() }
            Box(
                Modifier.offset { IntOffset((p.first * w - r).roundToInt(), (p.second * h - r).roundToInt()) }.size(44.dp)
                    .semantics { contentDescription = if (closesHere) L(R.string.motion_search_close_polygon) else L(R.string.motion_search_point, i + 1) }
                    .pointerInput(i, w, h, closesHere) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            var moved = false
                            var pos = Offset(currentPoints[i].first * w, currentPoints[i].second * h)
                            val slop = viewConfiguration.touchSlop
                            var travelled = 0f
                            val heldUp = withTimeoutOrNull(longPressMs) {
                                while (true) {
                                    val e = awaitPointerEvent()
                                    val c = e.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                                    if (!c.pressed) return@withTimeoutOrNull true
                                    travelled += c.positionChange().let { hypot(it.x, it.y) }
                                    pos += c.positionChange()
                                    c.consume()
                                    if (travelled > slop) { moved = true; return@withTimeoutOrNull false }
                                }
                                @Suppress("UNREACHABLE_CODE") false
                            }
                            if (heldUp == null && !moved) { vm.remove(i); return@awaitEachGesture }
                            if (heldUp == true) {
                                if (closesHere) vm.drawing = false
                                return@awaitEachGesture
                            }
                            onDragging(i)
                            vm.move(i, pos.x / w, pos.y / h)
                            while (true) {
                                val e = awaitPointerEvent()
                                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                if (!c.pressed) break
                                pos += c.positionChange()
                                c.consume()
                                vm.move(i, pos.x / w, pos.y / h)
                            }
                            onDragging(null)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val d = if (closesHere) 24.dp else 14.dp
                Box(Modifier.size(d).background(if (dragging == i) Color.White else RoiColor, CircleShape).border(2.dp, Color.White, CircleShape))
            }
        }
        // A magnifier above the finger while dragging, so the corner can be placed exactly.
        val di = dragging
        if (di != null && di in points.indices && imageUrl != null) {
            val p = points[di]
            val zoom = 2.5f
            val diameter = with(density) { 96.dp.toPx() }
            val px = p.first * w; val py = p.second * h
            val mx = px.coerceIn(diameter / 2, w - diameter / 2)
            val my = if (py > diameter + with(density) { 20.dp.toPx() }) py - diameter / 2 - with(density) { 24.dp.toPx() }
                else py + diameter / 2 + with(density) { 24.dp.toPx() }
            Box(
                Modifier.offset { IntOffset((mx - diameter / 2).roundToInt(), (my - diameter / 2).roundToInt()) }.size(96.dp)
                    .shadow(6.dp, CircleShape).clip(CircleShape).background(Color.Black).border(2.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                val zw = with(density) { (w * zoom).toDp() }
                val zh = with(density) { (h * zoom).toDp() }
                RemoteImage(
                    imageUrl,
                    Modifier.requiredSize(zw, zh).offset {
                        IntOffset((w * zoom / 2 - px * zoom).roundToInt(), (h * zoom / 2 - py * zoom).roundToInt())
                    },
                    contentScale = ContentScale.FillBounds,
                )
                Icon(Icons.Filled.Add, null, Modifier.size(16.dp), tint = RoiColor)
            }
        }
    }
}

// MARK: Settings

@Composable
private fun ColumnScope.SettingsSection(vm: MotionSearchModel) {
    val now = nowSeconds()
    SectionLabel(stringResource(R.string.motion_search_range), Modifier.padding(top = 4.dp))
    SectionCard {
        DateTimeRow(stringResource(R.string.motion_search_start_time), vm.start, max = now) { vm.start = it }
        RowDivider()
        DateTimeRow(stringResource(R.string.motion_search_end_time), vm.end, max = now) { vm.end = it }
    }
    if (!vm.rangeValid) ErrorLine(stringResource(R.string.motion_search_invalid_range))

    SectionLabel(stringResource(R.string.motion_search_settings), Modifier.padding(top = 4.dp))
    SectionCard {
        SliderRow(stringResource(R.string.motion_search_threshold), vm.threshold, 1f..255f, "",
            stringResource(R.string.motion_search_threshold_desc)) { vm.threshold = it }
        RowDivider()
        SliderRow(stringResource(R.string.motion_search_min_area), vm.minArea, 1f..100f, "%",
            stringResource(R.string.motion_search_min_area_desc)) { vm.minArea = it }
        RowDivider()
        SwitchRow(stringResource(R.string.motion_search_parallel), vm.parallel, { vm.parallel = it },
            subtitle = stringResource(R.string.motion_search_parallel_desc))
        RowDivider()
        SliderRow(stringResource(R.string.motion_search_max_results), vm.maxResults, 1f..200f, "",
            stringResource(R.string.motion_search_max_results_desc)) { vm.maxResults = it }
    }
    ProgressButton(stringResource(R.string.motion_search_start), busy = vm.starting, onClick = { vm.startSearch() },
        enabled = vm.canStart, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp))
    if (!vm.closed) {
        Text(stringResource(if (vm.points.size < 3) R.string.motion_search_polygon_too_small else R.string.motion_search_close_hint),
            Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun SliderRow(title: String, value: Float, range: ClosedFloatingPointRange<Float>, unit: String, detail: String, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text("${value.roundToInt()}$unit", style = MaterialTheme.typography.bodyLarge.merge(MonoDigits),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // Whole numbers, without a tick for each of them.
        Slider(value, { onChange(it.roundToInt().toFloat()) }, valueRange = range)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// MARK: Results

@Composable
private fun ColumnScope.ResultsSection(vm: MotionSearchModel, onOpen: (MotionSearchResult) -> Unit) {
    var showMetrics by remember { mutableStateOf(false) }
    SectionCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${moment(vm.start, false)} – ${moment(vm.end, false)}", style = MaterialTheme.typography.titleSmall)
            val s = vm.status
            when {
                vm.searching -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(progress = { (s?.progress ?: 0.0).toFloat().coerceIn(0f, 1f) }, Modifier.weight(1f))
                        Spacer(Modifier.width(10.dp))
                        FilledTonalIconButton(onClick = { vm.cancelSearch() }, enabled = !vm.cancelling, modifier = Modifier.size(36.dp)) {
                            if (vm.cancelling) SmallSpinner() else Icon(Icons.Filled.Close, stringResource(R.string.cancel), Modifier.size(18.dp))
                        }
                    }
                    Text(s?.scanningTimestamp?.let { stringResource(R.string.motion_search_scanning, moment(it)) }
                        ?: stringResource(R.string.motion_search_in_progress),
                        style = MaterialTheme.typography.bodySmall.merge(MonoDigits), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                vm.searchError != null -> ErrorLine(vm.searchError ?: "")
                vm.cancelled -> Text(stringResource(R.string.motion_search_cancelled), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> Text(stringResource(R.string.motion_search_complete), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            s?.metrics?.let { m ->
                Row(Modifier.fillMaxWidth().clickable { showMetrics = !showMetrics }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.motion_search_metrics), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.Filled.ExpandMore, null, Modifier.rotate(if (showMetrics) 0f else -90f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (showMetrics) MetricsRows(m)
            }
        }
    }

    if (vm.results.isNotEmpty()) {
        SectionLabel(pluralStringResource(R.plurals.motion_search_found, vm.results.size, vm.results.size), Modifier.padding(top = 4.dp))
        SectionCard {
            vm.results.forEachIndexed { i, r ->
                if (i > 0) RowDivider()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { onOpen(r) }.padding(start = 16.dp, end = 8.dp)
                        .semantics { contentDescription = L(R.string.motion_search_jump) + ", " + moment(r.timestamp) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(moment(r.timestamp), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge.merge(MonoDigits))
                    Text(String.format(Locale.getDefault(), "%.1f%%", r.changePercentage), style = MaterialTheme.typography.bodyMedium.merge(MonoDigits),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    } else if (!vm.searching && vm.searchError == null && !vm.cancelled) {
        EmptyState(Icons.Outlined.Timeline, stringResource(R.string.motion_search_no_changes))
    }
}

@Composable
private fun MetricsRows(m: MotionSearchMetrics) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MetricRow(stringResource(R.string.motion_search_segments_scanned), "${m.segmentsScanned}")
        if (m.segmentsProcessed > 0) MetricRow(stringResource(R.string.motion_search_processed), "${m.segmentsProcessed}")
        if (m.metadataInactiveSegments > 0) MetricRow(stringResource(R.string.motion_search_skipped_inactive), "${m.metadataInactiveSegments}")
        if (m.heatmapRoiSkipSegments > 0) MetricRow(stringResource(R.string.motion_search_skipped_heatmap), "${m.heatmapRoiSkipSegments}")
        if (m.fallbackFullRangeSegments > 0) MetricRow(stringResource(R.string.motion_search_fallback), "${m.fallbackFullRangeSegments}")
        MetricRow(stringResource(R.string.motion_search_frames_decoded), "${m.framesDecoded}")
        MetricRow(stringResource(R.string.motion_search_time), Format.shortDuration(m.wallTimeSeconds))
        if (m.segmentsWithErrors > 0) MetricRow(stringResource(R.string.motion_search_segment_errors), "${m.segmentsWithErrors}", warn = true)
    }
}

@Composable
private fun MetricRow(title: String, value: String, warn: Boolean = false) {
    val color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.bodySmall
    Row {
        Text(title, Modifier.weight(1f), style = style, color = color)
        Text(value, style = style.merge(MonoDigits), color = color)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ErrorLine(text: String) {
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
    }
}

/** "14 Dec 13:05:22": results can span days. */
private fun moment(t: Double, seconds: Boolean = true): String = "${Format.shortDay(t.toDate())} ${Format.time(t, seconds)}"
