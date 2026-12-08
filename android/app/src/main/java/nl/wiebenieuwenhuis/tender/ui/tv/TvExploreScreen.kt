package nl.wiebenieuwenhuis.tender.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.FilterNone
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.nowSeconds
import nl.wiebenieuwenhuis.tender.api.toDate
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.ui.ItemCache
import nl.wiebenieuwenhuis.tender.ui.LocalNav
import nl.wiebenieuwenhuis.tender.ui.ObjectRoute
import nl.wiebenieuwenhuis.tender.ui.components.EmptyState
import nl.wiebenieuwenhuis.tender.ui.components.LabelIcon
import nl.wiebenieuwenhuis.tender.ui.components.LoadingBox
import nl.wiebenieuwenhuis.tender.ui.components.RemoteImage
import nl.wiebenieuwenhuis.tender.ui.explore.ExploreEntry
import nl.wiebenieuwenhuis.tender.ui.explore.ExploreFilter
import nl.wiebenieuwenhuis.tender.ui.explore.ExploreViewModel
import nl.wiebenieuwenhuis.tender.ui.review.startOfDay
import java.util.Calendar
import java.util.Date
import kotlin.math.roundToInt

/**
 * Explore on a TV: the focused object large at the top, a row per label under it, Filter in the
 * panel. OK opens the object; holding OK offers its details and "find similar". No search box:
 * typing with a remote is no way to search.
 */
@Composable
fun TvExploreScreen(vm: ExploreViewModel) {
    val nav = LocalNav.current
    val filter = vm.filter
    val showsGrid = filter.showsGrid
    val all: List<ExploreEntry> = if (showsGrid) vm.grid else vm.rows.flatMap { it.entries }
    var focusedKey by rememberSaveable { mutableStateOf<String?>(null) }
    val focused = all.firstOrNull { it.key == focusedKey } ?: all.firstOrNull()
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    fun requester(e: ExploreEntry) = requesters.getOrPut(e.key) { FocusRequester() }

    fun open(e: ExploreEntry) {
        ItemCache.put(e.event)
        nav.navigate(ObjectRoute(e.serverId, e.event.id))
    }
    fun menu(e: ExploreEntry) {
        val conn = AppModel.connection(e.serverId)
        TvChrome.open(Format.labelName(e.event.label), cameraTitle(e.serverId, e.event.camera), requester(e)) { close ->
            TvPanelRow(stringResource(R.string.tv_details), icon = Icons.Outlined.Info) { close(); open(e) }
            if (conn?.config?.semanticSearch == true) TvPanelRow(stringResource(R.string.explore_find_similar), icon = Icons.Outlined.FilterNone) {
                close(); vm.filter = ExploreFilter(similar = e)
            }
        }
    }
    // A new list: the focus goes to its first object, or back to the one it was on.
    LaunchedEffect(vm.filterKey(), all.isNotEmpty()) {
        if (all.isEmpty()) return@LaunchedEffect
        val target = all.firstOrNull { it.key == focusedKey } ?: all.first()
        requester(target).focusSoon()
    }
    LaunchedEffect(focusedKey, all.size) {
        val i = all.indexOfFirst { it.key == focusedKey }
        if (showsGrid && i >= 0 && i >= all.size - 10 && vm.canLoadMore && !vm.loading) vm.loadMore()
    }

    Column(Modifier.fillMaxSize()) {
        val f = focused
        if (f != null) {
            val e = f.event
            val client = AppModel.connection(f.serverId)?.client
            val score = e.bestScore?.let { " · ${(it * 100).roundToInt()}%" } ?: ""
            val extra = listOfNotNull(e.subLabel?.takeIf { it.isNotBlank() }, e.recognizedPlate, e.zones.takeIf { it.isNotEmpty() }?.joinToString(", ") { Format.prettyName(it) })
            TvHero(
                imageUrl = client?.let { if (e.hasSnapshot == true) it.snapshotUrl(e, bbox = false) else it.thumbnailUrl(e) },
                videoUrl = null,
                overline = Format.labelName(e.label) + score,
                title = cameraTitle(f.serverId, e.camera),
                line = (listOf(Format.dayTitle(e.startTime.toDate()) + " · " + Format.time(e.startTime)) + extra).joinToString(" · "),
                labels = emptyList(),
                hint = stringResource(R.string.tv_explore_hint),
            )
        } else Spacer(Modifier.height(24.dp))

        Row(Modifier.fillMaxWidth().padding(horizontal = TvSafeX, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val similar = filter.similar
            if (similar != null) TvPill(stringResource(R.string.explore_similar_to, Format.labelName(similar.event.label)), icon = Icons.Outlined.Close, selected = true) {
                vm.filter = vm.filter.copy(similar = null)
            }
            if (filter.labels.isNotEmpty()) TvPill(filter.labels.joinToString(", ") { Format.labelName(it) }, icon = Icons.Outlined.Close, selected = true) {
                vm.filter = vm.filter.copy(labels = emptySet())
            }
            Spacer(Modifier.weight(1f))
            val filterTitle = stringResource(R.string.tv_filter)
            val filterFocus = remember { FocusRequester() }
            val exploreTitle = stringResource(R.string.tab_explore)
            TvPill(filterTitle, Modifier.focusRequester(filterFocus), icon = Icons.Outlined.FilterList, selected = filter.isActive) {
                TvChrome.open(filterTitle, exploreTitle, filterFocus) { close -> TvExploreFilters(vm, close) }
            }
        }

        when {
            vm.connections.isEmpty() -> EmptyState(Icons.Outlined.WifiOff, stringResource(R.string.explore_no_servers), stringResource(R.string.explore_no_servers_message))
            all.isEmpty() && vm.loading -> LoadingBox(Modifier.fillMaxSize())
            all.isEmpty() && vm.loadError != null -> EmptyState(Icons.Outlined.WarningAmber, stringResource(R.string.explore_could_not_load), vm.loadError)
            all.isEmpty() -> EmptyState(Icons.Outlined.Search, stringResource(R.string.explore_nothing_found), stringResource(R.string.explore_nothing_found_message))
            showsGrid -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = TvSafeY)) {
                items(all.chunked(5), key = { it.first().key }) { row ->
                    Row(Modifier.padding(horizontal = TvSafeX, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (e in row) ObjectCard(e, Modifier.size(158.dp, 89.dp).focusRequester(requester(e)), showLabel = filter.labels.size != 1,
                            onFocus = { focusedKey = e.key }, onLongClick = { menu(e) }) { open(e) }
                    }
                }
            }
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = TvSafeY)) {
                items(vm.rows, key = { it.label }) { row ->
                    Column(Modifier.padding(bottom = 10.dp)) {
                        TvRowTitle(Format.labelName(row.label), row.count?.toString(), Modifier.padding(horizontal = TvSafeX))
                        LazyRow(contentPadding = PaddingValues(horizontal = TvSafeX, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            itemsIndexed(row.entries, key = { _, e -> e.key }) { _, e ->
                                ObjectCard(e, Modifier.size(170.dp, 96.dp).focusRequester(requester(e)), showLabel = false,
                                    onFocus = { focusedKey = e.key }, onLongClick = { menu(e) }) { open(e) }
                            }
                            // The rest of the label: all its objects, in the grid.
                            if ((row.count ?: 0) > row.entries.size) item(key = "more") {
                                TvCard(Modifier.size(120.dp, 96.dp), onClick = { vm.filter = vm.filter.copy(labels = setOf(row.label)) }) { focused ->
                                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(26.dp), tint = Color.White)
                                        Text(stringResource(R.string.tv_show_all), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A tracked object as a card: its thumbnail, its label, when. */
@Composable
private fun ObjectCard(e: ExploreEntry, modifier: Modifier, showLabel: Boolean, onFocus: () -> Unit, onLongClick: () -> Unit, onClick: () -> Unit) {
    val client = AppModel.connection(e.serverId)?.client
    TvCard(modifier, onLongClick = onLongClick, onFocus = onFocus, onClick = onClick) {
        RemoteImage(client?.thumbnailUrl(e.event), Modifier.fillMaxSize())
        if (showLabel) Box(Modifier.padding(6.dp)) { LabelIcon(e.event.label, size = 18.dp) }
        Text(
            Format.time(e.event.startTime),
            Modifier.align(Alignment.BottomStart).padding(6.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(5.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
        )
    }
}

/** Explore's filters in the panel: day, cameras, labels, zones, sub labels. */
@Composable
private fun ColumnScope.TvExploreFilters(vm: ExploreViewModel, close: () -> Unit) {
    val filter = vm.filter
    val conns = vm.connections
    val several = conns.size > 1
    if (filter.isActive) TvPanelRow(stringResource(R.string.explore_clear_filters), icon = Icons.Outlined.FilterList) { vm.filter = ExploreFilter(); close() }

    TvPanelHeader(stringResource(R.string.tv_day))
    TvPanelRow(stringResource(R.string.explore_all_dates), leading = { TvCheck(filter.day == null, it) }) { vm.filter = vm.filter.copy(day = null) }
    val today = startOfDay(nowSeconds())
    for (i in 0 until 7) {
        val day = Calendar.getInstance().apply { timeInMillis = today; add(Calendar.DAY_OF_YEAR, -i) }.timeInMillis
        TvPanelRow(Format.dayTitle(Date(day)), leading = { TvCheck(filter.day == day, it) }) { vm.filter = vm.filter.copy(day = day) }
    }

    TvPanelHeader(stringResource(R.string.explore_cameras))
    TvPanelRow(stringResource(R.string.explore_all_cameras), leading = { TvCheck(filter.cameras.isEmpty(), it) }) { vm.filter = vm.filter.copy(cameras = emptySet()) }
    for (cam in conns.flatMap { it.cameras }.distinctBy { it.name }) TvPanelRow(cam.displayName, leading = { TvCheck(cam.name in filter.cameras, it) }) {
        vm.filter = vm.filter.copy(cameras = vm.filter.cameras.toggle(cam.name))
    }

    if (vm.knownLabels.isNotEmpty()) {
        TvPanelHeader(stringResource(R.string.explore_labels))
        TvPanelRow(stringResource(R.string.explore_all_labels), leading = { TvCheck(filter.labels.isEmpty(), it) }) { vm.filter = vm.filter.copy(labels = emptySet()) }
        for (l in vm.knownLabels) TvPanelRow(Format.labelName(l), leading = { TvCheck(l in filter.labels, it) }) {
            vm.filter = vm.filter.copy(labels = vm.filter.labels.toggle(l))
        }
    }

    val zonesByServer = conns.map { it to it.zones(filter.cameras) }.filter { it.second.isNotEmpty() }
    if (zonesByServer.isNotEmpty()) {
        TvPanelHeader(stringResource(R.string.explore_zones))
        TvPanelRow(stringResource(R.string.explore_all_zones), leading = { TvCheck(filter.zones.isEmpty(), it) }) { vm.filter = vm.filter.copy(zones = emptySet()) }
        for ((conn, zones) in zonesByServer) {
            if (several) TvPanelHeader(conn.server.name)
            for (z in zones) TvPanelRow(Format.prettyName(z), leading = { TvCheck(z in filter.zones, it) }) {
                vm.filter = vm.filter.copy(zones = vm.filter.zones.toggle(z))
            }
        }
    }

    if (vm.knownSubLabels.isNotEmpty()) {
        TvPanelHeader(stringResource(R.string.explore_sub_labels))
        for (s in vm.knownSubLabels) TvPanelRow(s, leading = { TvCheck(s in filter.subLabels, it) }) {
            vm.filter = vm.filter.copy(subLabels = vm.filter.subLabels.toggle(s))
        }
    }
}

private fun Set<String>.toggle(v: String): Set<String> = if (v in this) this - v else this + v
