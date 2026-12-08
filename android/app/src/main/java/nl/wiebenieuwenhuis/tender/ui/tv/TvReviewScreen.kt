package nl.wiebenieuwenhuis.tender.ui.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.nowSeconds
import nl.wiebenieuwenhuis.tender.api.toDate
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.ui.LocalNav
import nl.wiebenieuwenhuis.tender.ui.PlaybackRoute
import nl.wiebenieuwenhuis.tender.ui.components.EmptyState
import nl.wiebenieuwenhuis.tender.ui.components.LoadingBox
import nl.wiebenieuwenhuis.tender.ui.review.ReviewEntry
import nl.wiebenieuwenhuis.tender.ui.review.ReviewKind
import nl.wiebenieuwenhuis.tender.ui.review.ReviewModel
import nl.wiebenieuwenhuis.tender.ui.review.ReviewRange
import nl.wiebenieuwenhuis.tender.ui.review.isReviewed
import nl.wiebenieuwenhuis.tender.ui.review.startOfDay
import java.util.Calendar
import java.util.Date

/**
 * Review on a TV: the focused item large at the top, the kinds and one Filter button under it,
 * and the items in a row per day. OK plays the recordings, holding OK offers the rest.
 */
@Composable
fun TvReviewScreen(vm: ReviewModel) {
    val nav = LocalNav.current
    val shown = vm.shown
    var focusedKey by rememberSaveable { mutableStateOf<String?>(null) }
    val focused = shown.firstOrNull { it.key == focusedKey } ?: shown.firstOrNull()

    fun play(entry: ReviewEntry) {
        val item = entry.item
        nav.navigate(PlaybackRoute(entry.serverId, item.camera, startOfDay(item.startTime), reviewId = item.id))
        if (!item.isReviewed) vm.markReviewed(listOf(entry))
    }
    // The next page once the focus nears the end of what is loaded.
    LaunchedEffect(focusedKey, shown.size) {
        val i = shown.indexOfFirst { it.key == focusedKey }
        if (i >= 0 && i >= shown.size - 8 && vm.canLoadMore) vm.loadMore()
    }

    Column(Modifier.fillMaxSize()) {
        if (vm.kind != ReviewKind.Motion) {
            val f = focused
            if (f != null) {
                val item = f.item
                val client = AppModel.connection(f.serverId)?.client
                val kindTitle = stringResource(if (item.severity == nl.wiebenieuwenhuis.tender.api.Severity.Alert) R.string.tv_alert else R.string.tv_detection)
                TvHero(
                    imageUrl = client?.thumbnailUrl(item),
                    videoUrl = if (AppModel.playAlertPreviews && !item.inProgress) client?.reviewPreviewUrl(item) else null,
                    overline = if (item.isReviewed) kindTitle else "$kindTitle · ${stringResource(R.string.review_unreviewed)}",
                    title = cameraTitle(f.serverId, item.camera),
                    line = Format.dayTitle(item.startTime.toDate()) + " · " + Format.time(item.startTime) + " · " + Format.reviewDuration(item),
                    labels = item.labels,
                    hint = stringResource(R.string.tv_review_hint),
                )
            } else Spacer(Modifier.height(24.dp))
        }
        TvReviewBar(vm, Modifier.padding(horizontal = TvSafeX, vertical = 6.dp))
        if (vm.kind == ReviewKind.Motion) {
            nl.wiebenieuwenhuis.tender.ui.playback.MotionReviewPane(Modifier.weight(1f).fillMaxWidth(), vm.cameraFilter, vm.range.bounds.first, vm.range.bounds.second)
            return@Column
        }
        val all = AppModel.scopedConnections
        when {
            all.isNotEmpty() && all.none { it.isOnline } ->
                EmptyState(Icons.Outlined.WifiOff, stringResource(R.string.review_no_servers_online), stringResource(R.string.review_no_servers_online_message))
            vm.loading && shown.isEmpty() -> LoadingBox(Modifier.fillMaxSize())
            vm.loadError != null && shown.isEmpty() -> EmptyState(Icons.Outlined.WarningAmber, stringResource(R.string.review_could_not_load), vm.loadError)
            shown.isEmpty() -> EmptyState(
                Icons.Outlined.TaskAlt,
                stringResource(if (vm.unreviewedOnly) R.string.review_all_caught_up else R.string.review_nothing_here),
                if (!vm.unreviewedOnly) null
                else stringResource(if (vm.kind == ReviewKind.Alert) R.string.review_no_unreviewed_alerts else R.string.review_no_unreviewed_detections),
            )
            else -> {
                val days = shown.groupBy { startOfDay(it.item.startTime) }.toList()
                val requesters = remember { mutableMapOf<String, FocusRequester>() }
                // Back from the recordings, or a new list: the focus goes to the item it was on.
                LaunchedEffect(vm.kind, shown.isNotEmpty()) {
                    val k = (focusedKey?.takeIf { key -> shown.any { it.key == key } } ?: shown.first().key)
                    requesters.getOrPut(k) { FocusRequester() }.focusSoon()
                }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = TvSafeY)) {
                    items(days, key = { it.first }) { (day, entries) ->
                        Column(Modifier.padding(bottom = 10.dp)) {
                            TvRowTitle(Format.dayTitle(Date(day)), entries.size.toString(), Modifier.padding(horizontal = TvSafeX))
                            LazyRow(contentPadding = PaddingValues(horizontal = TvSafeX, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                items(entries, key = { it.key }) { e ->
                                    TvReviewCard(e.serverId, e.item,
                                        Modifier.size(170.dp, 96.dp).focusRequester(requesters.getOrPut(e.key) { FocusRequester() }),
                                        onFocus = { focusedKey = e.key },
                                        onLongClick = { openReviewPanel(e, vm.actions, nav, onPlay = { play(e) }, onMarkReviewed = { vm.markReviewed(listOf(e)) }, returnTo = requesters[e.key]) },
                                        onClick = { play(e) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The kinds as pills, then Filter and "mark all reviewed". */
@Composable
private fun TvReviewBar(vm: ReviewModel, modifier: Modifier) {
    val conns = vm.connections
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (k in ReviewKind.entries) {
            val title = when (k) {
                ReviewKind.Alert -> count(stringResource(R.string.review_alerts), conns.sumOf { it.unreviewedAlerts })
                ReviewKind.Detection -> count(stringResource(R.string.review_detections), conns.sumOf { it.unreviewedDetections })
                ReviewKind.Motion -> stringResource(R.string.review_motion)
            }
            TvPill(title, selected = vm.kind == k) { if (vm.kind != k) vm.kind = k }
        }
        Spacer(Modifier.weight(1f))
        val filterTitle = stringResource(R.string.tv_filter)
        val active = vm.filtersActive
        val filterFocus = remember { FocusRequester() }
        TvPill(if (active) "$filterTitle · ${filterCount(vm)}" else filterTitle, Modifier.focusRequester(filterFocus), icon = Icons.Outlined.FilterList, selected = active) {
            TvChrome.open(filterTitle, vm.range.title, filterFocus) { close -> TvReviewFilters(vm, close) }
        }
        if (vm.kind != ReviewKind.Motion) TvPill(stringResource(R.string.review_mark_all_reviewed), icon = Icons.Outlined.DoneAll, busy = vm.markingAll) {
            if (vm.shown.any { !it.item.isReviewed } && !vm.markingAll) vm.markAllReviewed()
        }
    }
}

private fun filterCount(vm: ReviewModel): String =
    (vm.cameraFilter.size + vm.labelFilter.size + vm.zoneFilter.size + (if (vm.range != ReviewRange.Last24Hours) 1 else 0)).toString()

@Composable
private fun count(title: String, n: Int): String = if (n > 0) stringResource(R.string.review_count_title, title, n) else title

/** Review's filters in the panel: the day, unreviewed only, cameras, labels and zones. */
@Composable
private fun ColumnScope.TvReviewFilters(vm: ReviewModel, close: () -> Unit) {
    val conns = vm.connections
    val several = conns.size > 1
    if (vm.filtersActive) TvPanelRow(stringResource(R.string.explore_clear_filters), icon = Icons.Outlined.FilterList) { vm.clearFilters(); close() }
    if (vm.kind != ReviewKind.Motion) TvSwitchRow(stringResource(R.string.review_unreviewed), vm.unreviewedOnly) { vm.unreviewedOnly = it }

    TvPanelHeader(stringResource(R.string.tv_day))
    TvPanelRow(stringResource(R.string.review_last_24_hours), leading = { TvCheck(vm.range == ReviewRange.Last24Hours, it) }) { vm.range = ReviewRange.Last24Hours }
    // No date picker on a TV: the last week, a day per row.
    val today = startOfDay(nowSeconds())
    for (i in 0 until 7) {
        val day = Calendar.getInstance().apply { timeInMillis = today; add(Calendar.DAY_OF_YEAR, -i) }.timeInMillis
        TvPanelRow(Format.dayTitle(Date(day)), leading = { TvCheck(vm.range == ReviewRange.Day(day), it) }) { vm.range = ReviewRange.Day(day) }
    }

    TvPanelHeader(stringResource(R.string.review_cameras))
    TvPanelRow(stringResource(R.string.review_all_cameras), leading = { TvCheck(vm.cameraFilter.isEmpty(), it) }) { vm.cameraFilter = emptySet() }
    for (conn in conns) {
        if (several) TvPanelHeader(conn.server.name)
        for (cam in conn.cameras) {
            val key = conn.cameraKey(cam.name)
            TvPanelRow(cam.displayName, leading = { TvCheck(key in vm.cameraFilter, it) }) {
                vm.cameraFilter = if (key in vm.cameraFilter) vm.cameraFilter - key else vm.cameraFilter + key
            }
        }
    }

    if (vm.kind == ReviewKind.Motion) return
    val labels = (vm.entries.flatMap { it.item.labels } + vm.labelFilter).distinct().sortedBy { Format.labelName(it) }
    if (labels.isNotEmpty()) {
        TvPanelHeader(stringResource(R.string.review_labels))
        TvPanelRow(stringResource(R.string.review_all_labels), leading = { TvCheck(vm.labelFilter.isEmpty(), it) }) { vm.labelFilter = emptySet() }
        for (l in labels) TvPanelRow(Format.labelName(l), leading = { TvCheck(l in vm.labelFilter, it) }) {
            vm.labelFilter = if (l in vm.labelFilter) vm.labelFilter - l else vm.labelFilter + l
        }
    }
    val zonesByServer = conns.map { it to it.zonesIn(vm.cameraFilter) }.filter { it.second.isNotEmpty() }
    if (zonesByServer.isNotEmpty()) {
        TvPanelHeader(stringResource(R.string.review_zones))
        TvPanelRow(stringResource(R.string.review_all_zones), leading = { TvCheck(vm.zoneFilter.isEmpty(), it) }) { vm.zoneFilter = emptySet() }
        for ((conn, zones) in zonesByServer) {
            if (several) TvPanelHeader(conn.server.name)
            for (z in zones) TvPanelRow(Format.prettyName(z), leading = { TvCheck(z in vm.zoneFilter, it) }) {
                vm.zoneFilter = if (z in vm.zoneFilter) vm.zoneFilter - z else vm.zoneFilter + z
            }
        }
    }
}
