package nl.wiebenieuwenhuis.tender.ui.live

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import nl.wiebenieuwenhuis.tender.ui.components.RefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.CameraConfig
import nl.wiebenieuwenhuis.tender.api.Format
import nl.wiebenieuwenhuis.tender.api.nowSeconds
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.app.LocalNetwork
import nl.wiebenieuwenhuis.tender.app.ConnectionStatus
import nl.wiebenieuwenhuis.tender.app.Prefs
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import nl.wiebenieuwenhuis.tender.ui.CameraRoute
import nl.wiebenieuwenhuis.tender.ui.LocalNav
import nl.wiebenieuwenhuis.tender.ui.PlaybackRoute
import nl.wiebenieuwenhuis.tender.ui.components.Chip
import nl.wiebenieuwenhuis.tender.ui.components.ConfirmDialog
import nl.wiebenieuwenhuis.tender.ui.components.DestructiveMenuItem
import nl.wiebenieuwenhuis.tender.ui.components.EmptyState
import nl.wiebenieuwenhuis.tender.ui.tv.TvGroup
import nl.wiebenieuwenhuis.tender.ui.tv.TvLiveScreen
import nl.wiebenieuwenhuis.tender.ui.components.LoadingBox
import nl.wiebenieuwenhuis.tender.ui.components.LucideIcon
import nl.wiebenieuwenhuis.tender.ui.components.MessageDialog
import nl.wiebenieuwenhuis.tender.ui.components.ProgressButton
import nl.wiebenieuwenhuis.tender.ui.components.ServerBadge
import nl.wiebenieuwenhuis.tender.ui.components.onLongPress
import java.util.Calendar

/** The scroll position of each group's tiles (by group, "" for all cameras), kept while the screen is away. */
private object LiveScroll {
    val positions = HashMap<String, Pair<Int, Int>>()
}

/** The "Now active" chip: cameras where an object moves, across all servers. Frigate group names cannot hold a period, so it never clashes with one. */
private const val NOW_ACTIVE = ".active"

/** A server's cameras in a camera group (null: all of them), in the order they were arranged in on this device,
 *  else the group's order as set in the group editor. */
fun groupCameras(conn: ServerConnection, group: String?): List<CameraConfig> =
    AppModel.arrangedCameras(frigateCameras(conn, group), conn.id, group)

private fun frigateCameras(conn: ServerConnection, group: String?): List<CameraConfig> = when (group) {
    null -> conn.cameras
    else -> conn.config?.cameraGroups?.get(group)?.cameras?.let { m ->
        val byName = conn.cameras.associateBy { it.name }
        m.distinct().mapNotNull { byName[it] }
    } ?: emptyList()
}

/**
 * The order the arrow keys go through on a camera screen: the camera group shown in Live, or all
 * of the server's cameras ("Now active" changes too often to step through, and a camera opened
 * from elsewhere may not be in the group).
 */
fun liveCameraOrder(conn: ServerConnection, camera: String): List<String> {
    val group = AppModel.liveGroup?.takeIf { it != NOW_ACTIVE }
    val names = groupCameras(conn, group).map { it.name }
    return if (camera in names) names else groupCameras(conn, null).map { it.name }
}

/** Columns on wide screens. */
private val ColumnChoices = listOf(2, 3, 4)

fun startOfToday(): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

fun startOfDay(epochSeconds: Double): Long = Calendar.getInstance().apply {
    timeInMillis = (epochSeconds * 1000).toLong()
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

@Composable
fun LiveScreen() {
    val scope = rememberCoroutineScope()
    // Kept across sections and app launches.
    val group = AppModel.liveGroup
    fun setGroup(g: String?) = AppModel.updateLiveGroup(g)
    // When each camera ("<server id>|<camera>") last had a moving object, so it stays a while (as Birdseye does).
    val lastActive = remember { mutableStateMapOf<String, Double>() }
    var clock by remember { mutableStateOf(nowSeconds()) }
    var editingGroup by remember { mutableStateOf<GroupTarget?>(null) }
    var deletingGroup by remember { mutableStateOf<GroupTarget?>(null) }
    var busyGroup by remember { mutableStateOf<String?>(null) }
    var groupError by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    // Arrange mode ([ArrangeGrid]); leaving Live ends it.
    var arranging by remember { mutableStateOf(false) }
    val wide = nl.wiebenieuwenhuis.tender.ui.components.isWideLayout()
    var wideColumns by remember { mutableIntStateOf(Prefs.prefs.getInt("liveWideColumns", 3).takeIf { it in ColumnChoices } ?: 3) }
    val large = AppModel.largeTiles
    val columns = if (wide) wideColumns else if (large) 1 else 2

    val conns = AppModel.scopedConnections
    val movingNow: Set<String> = conns.flatMap { c -> c.activity.filter { it.value.tracking.isNotEmpty() }.keys.map { "${c.id}|$it" } }.toSet()
    LaunchedEffect(movingNow) { val now = nowSeconds(); movingNow.forEach { lastActive[it] = now } }
    // Lets a quiet camera leave "Now active" once its time is up.
    LaunchedEffect(Unit) { while (isActive) { delay(5000); clock = nowSeconds() } }
    // Keep object badges, status and counts fresh while the tab is visible.
    LaunchedEffect(Unit) { while (isActive) { delay(10_000); AppModel.refreshAll() } }

    fun isActive(conn: ServerConnection, cam: String): Boolean {
        val key = "${conn.id}|$cam"
        if (key in movingNow) return true
        val linger = conn.config?.inactivityThreshold ?: 30.0
        return lastActive[key]?.let { clock - it < linger } ?: false
    }
    fun cameras(conn: ServerConnection, group: String?): List<CameraConfig> =
        if (group == NOW_ACTIVE) groupCameras(conn, null).filter { isActive(conn, it.name) } else groupCameras(conn, group)
    val groupNames = conns.flatMap { c -> c.config?.orderedGroups?.map { it.first } ?: emptyList() }.distinct()
    // The chips' order, for swiping between groups.
    val groupOrder = listOf<String?>(null, NOW_ACTIVE) + groupNames
    val chipsState = rememberLazyListState()
    LaunchedEffect(group) {
        val i = groupOrder.indexOf(group)
        if (i >= 0 && chipsState.layoutInfo.visibleItemsInfo.none { it.index == i }) chipsState.animateScrollToItem(i)
    }
    // Servers where this user may change camera groups (admins, as in Frigate).
    // Not on a TV: the group editor picks and drags cameras by touch.
    val groupAdmins = if (nl.wiebenieuwenhuis.tender.ui.components.Tv.isTv) emptyList()
        else conns.filter { it.isOnline && it.config != null && it.isAdmin }
    // The group shown was removed (here or in Frigate): show all cameras again. Only once every server has its
    // config, so one still connecting doesn't drop it.
    val allLoaded = conns.isNotEmpty() && conns.all { it.config != null }
    LaunchedEffect(groupNames, allLoaded) {
        if (allLoaded && group != null && group != NOW_ACTIVE && group !in groupNames) setGroup(null)
    }

    // TV: the camera wall is the home screen.
    if (nl.wiebenieuwenhuis.tender.ui.components.Tv.isTv) {
        val groups = listOf(TvGroup(null, stringResource(R.string.all)), TvGroup(NOW_ACTIVE, stringResource(R.string.now_active), nowActive = true)) +
            groupNames.map { TvGroup(it, Format.prettyName(it), groupIcon(conns, it)) }
        val nowActive = group == NOW_ACTIVE
        TvLiveScreen(groups, group, ::setGroup,
            cams = conns.filter { it.config != null }.flatMap { c -> cameras(c, group).map { c to it } },
            loading = conns.any { it.config == null && it.status !is ConnectionStatus.Offline },
            emptyTitle = stringResource(if (nowActive) R.string.nothing_moving else R.string.no_cameras),
            emptyMessage = if (nowActive) stringResource(R.string.nothing_moving_info) else if (group != null) stringResource(R.string.group_has_no_cameras) else null)
        return
    }

    nl.wiebenieuwenhuis.tender.ui.components.KeepScreenOn()
    val columnPicker = @Composable {
        SingleChoiceSegmentedButtonRow(Modifier.padding(horizontal = 8.dp)) {
            ColumnChoices.forEachIndexed { i, n ->
                SegmentedButton(wideColumns == n, { wideColumns = n; Prefs.prefs.edit().putInt("liveWideColumns", n).apply() },
                    SegmentedButtonDefaults.itemShape(i, ColumnChoices.size), icon = {}) { Text("$n") }
            }
        }
    }
    // Cameras can be moved in a camera group or all cameras; "Now active" changes too often.
    val canArrange = group != NOW_ACTIVE && conns.any { cameras(it, group).size > 1 }
    if (arranging && canArrange) {
        ArrangeScreen(conns, group, columns, { cameras(it, group) }, columnPicker.takeIf { wide }) { arranging = false }
        return
    }
    val activeGroup = group

    // One page of tiles for a camera group; the pager shows the neighbouring group beside it while swiping.
    @Composable
    fun GroupPage(group: String?) {
        val canSizeTiles = group != NOW_ACTIVE && columns > 1
        // Where the user last scrolled to. Opening a camera hides the tab bar, which makes this grid taller and
        // moves it when it is scrolled to the end; the position the grid is left in would not be the one it was at.
        val scroll = remember(group) { LiveScroll.positions[group ?: ""]?.let { LazyGridState(it.first, it.second) } ?: LazyGridState() }
        // Only where the user stops scrolling: when the grid is made taller or shorter it moves by itself, which is not where
        // the user left it.
        LaunchedEffect(scroll) {
            snapshotFlow { scroll.isScrollInProgress }.drop(1).filter { !it }.collect {
                LiveScroll.positions[group ?: ""] = scroll.firstVisibleItemIndex to scroll.firstVisibleItemScrollOffset
            }
        }
        // Coming back from a camera the tab bar is still hidden for a moment, so the grid starts taller and moves to fit; put
        // it back where the user left it when its height settles.
        LaunchedEffect(scroll) {
            snapshotFlow { scroll.layoutInfo.viewportSize.height }.collect {
                val saved = LiveScroll.positions[group ?: ""] ?: return@collect
                if (saved != (scroll.firstVisibleItemIndex to scroll.firstVisibleItemScrollOffset)) {
                    scroll.scrollToItem(saved.first, saved.second)
                }
            }
        }
        LazyVerticalGrid(
            GridCells.Fixed(columns), Modifier.fillMaxSize(), scroll,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Android 17 blocks servers at home until local network access is allowed.
            val blocked = if (LocalNetwork.granted) emptyList() else conns.filter { it.localNetworkBlocked }
            if (blocked.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "local-network") {
                LocalNetworkBanner(blocked.map { it.server.name })
            }
            val shown = if (group == null) conns else conns.filter { cameras(it, group).isNotEmpty() }
            if (conns.size > 1 && shown.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                    if (group == NOW_ACTIVE) EmptyState(Icons.AutoMirrored.Filled.DirectionsRun, stringResource(R.string.nothing_moving), stringResource(R.string.nothing_moving_info))
                    else EmptyState(Icons.Outlined.VideocamOff, stringResource(R.string.no_cameras), stringResource(R.string.group_has_no_cameras))
                }
            }
            for (conn in if (conns.size == 1) conns else shown) {
                if (conns.size > 1) item(span = { GridItemSpan(maxLineSpan) }, key = "h-${conn.id}") {
                    Row(Modifier.padding(top = 6.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        ServerBadge(conn.server, 20.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(conn.server.name.uppercase(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Text(conn.metaLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                val status = conn.status
                when {
                    conn.loginExpired ->
                        item(span = { GridItemSpan(maxLineSpan) }, key = "x-${conn.id}") { LoginExpiredCard(conn) }
                    conn.config == null && status is ConnectionStatus.Offline ->
                        item(span = { GridItemSpan(maxLineSpan) }, key = "o-${conn.id}") { OfflineCard(conn, status.message) }
                    conn.config == null ->
                        item(span = { GridItemSpan(maxLineSpan) }, key = "l-${conn.id}") { LoadingBox() }
                    else -> {
                        // Only when something is wrong; nothing at all when Frigate is fine.
                        if (conn.problems.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "p-${conn.id}") { ServerProblemsBanner(conn) }
                        val cams = cameras(conn, group)
                        if (cams.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "e-${conn.id}") {
                            if (group == NOW_ACTIVE && conns.size == 1)
                                EmptyState(Icons.AutoMirrored.Filled.DirectionsRun, stringResource(R.string.nothing_moving), stringResource(R.string.nothing_moving_info))
                            else EmptyState(Icons.Outlined.VideocamOff, stringResource(R.string.no_cameras),
                                if (group == null) null else stringResource(R.string.group_has_no_cameras_on, conn.server.name))
                        }
                        // A size chosen in the tile menu, else the camera's shape with whole picture on, else one cell.
                        val sizeGroup = group.takeIf { canSizeTiles }
                        val shown = cams.map { it.name }
                        val arrange = if (canArrange && group == activeGroup) ({ arranging = true }) else null
                        val spans = cams.map { cam ->
                            if (canSizeTiles) AppModel.tileSpan(cam, conn.id, sizeGroup)
                            else if (AppModel.tileWholePicture) cam.tileSpan else TileSpan()
                        }
                        if (columns > 1 && (AppModel.tileWholePicture || spans.any { it != TileSpan() })) {
                            // Frigate's dashboard shapes, in bands of rows so the grid stays lazy.
                            val cells = placeTiles(spans, columns)
                            for (band in tileBands(cells)) {
                                val top = cells[band.first()].row
                                item(span = { GridItemSpan(maxLineSpan) }, key = "b-${conn.id}|${cams[band.first()].name}") {
                                    TileBand(columns, 10.dp, 12.dp, band.map { cells[it].copy(row = cells[it].row - top) }) {
                                        for (i in band) TileWithMenu(conn, cams[i], wholePicture = false, fill = true,
                                            sizeGroup = if (canSizeTiles) sizeGroup ?: "" else null, shown = shown, onArrange = arrange)
                                    }
                                }
                            }
                        } else {
                            items(cams, key = { "${conn.id}|${it.name}" }) { cam ->
                                TileWithMenu(conn, cam, wholePicture = large && !wide, sizeGroup = if (canSizeTiles) sizeGroup ?: "" else null, shown = shown,
                                    onArrange = arrange)
                            }
                        }
                    }
                }
            }
        }
    }

    val pager = rememberPagerState(remember { groupOrder.indexOf(group).coerceAtLeast(0) }) { groupOrder.size }
    val currentGroup by rememberUpdatedState(group)
    val currentOrder by rememberUpdatedState(groupOrder)
    // A swipe that settles on another page picks that group; a group picked elsewhere (a chip) scrolls the pager.
    LaunchedEffect(Unit) {
        snapshotFlow { pager.settledPage }.collect { page ->
            val order = currentOrder
            if (order.indexOf(currentGroup) >= 0 && order.getOrNull(page) != currentGroup) setGroup(order[page])
        }
    }
    LaunchedEffect(group, groupOrder) {
        val i = groupOrder.indexOf(group)
        if (i >= 0 && i != pager.currentPage) pager.animateScrollToPage(i)
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.tab_live)) },
            actions = {
                ProfileSwitcher()
                if (wide) {
                    columnPicker()
                    if (canArrange) IconButton(onClick = { arranging = true }) {
                        Icon(Icons.Outlined.Dashboard, stringResource(R.string.arrange_cameras))
                    }
                } else {
                    IconButton(onClick = { AppModel.updateLargeTiles(!large) }) {
                        Icon(if (large) Icons.Outlined.GridView else Icons.Outlined.ViewAgenda,
                            stringResource(if (large) R.string.small_tiles else R.string.large_tiles))
                    }
                }
            },
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (AppModel.showRecentAlerts) RecentAlertsStrip(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
            if (conns.isNotEmpty()) {
                LazyRow(state = chipsState, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    item { Chip(stringResource(R.string.all), group == null, { setGroup(null) }) }
                    item {
                        Chip(stringResource(R.string.now_active), group == NOW_ACTIVE, { setGroup(NOW_ACTIVE) },
                            icon = { Icon(Icons.AutoMirrored.Filled.DirectionsRun, null, Modifier.size(16.dp)) })
                    }
                    items(groupNames, key = { it }) { name ->
                        GroupChip(name, selected = group == name, busy = busyGroup == name, icon = groupIcon(conns, name),
                            canEdit = groupAdmins.any { it.config?.cameraGroups?.containsKey(name) == true },
                            onClick = { setGroup(name) },
                            onEdit = { editingGroup = GroupTarget(name, groupAdmins.map { it.id }) },
                            onDelete = { deletingGroup = GroupTarget(name, groupAdmins.map { it.id }) })
                    }
                    if (groupAdmins.isNotEmpty()) item {
                        IconButton(onClick = { editingGroup = GroupTarget(null, groupAdmins.map { it.id }) }) {
                            Icon(Icons.Filled.Add, stringResource(R.string.new_group), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            RefreshBox(refreshing, onRefresh = {
                scope.launch { refreshing = true; AppModel.refreshAll(reloadConfig = true); refreshing = false }
            }, Modifier.fillMaxWidth().weight(1f)) {
                HorizontalPager(pager, Modifier.fillMaxSize(), pageSpacing = 16.dp, key = { groupOrder.getOrNull(it) ?: "all-$it" }) {
                    // The pager may still ask for a page the (changed) chip list no longer has.
                    if (it in groupOrder.indices) GroupPage(groupOrder[it])
                }
            }
        }
    }

    editingGroup?.let { t ->
        CameraGroupEditor(t, onDismiss = { editingGroup = null }) { newName ->
            if (t.name != null && group == t.name) setGroup(newName)
        }
    }
    deletingGroup?.let { t ->
        ConfirmDialog(
            title = stringResource(R.string.delete_named, Format.prettyName(t.name ?: "")),
            message = stringResource(R.string.delete_group_message),
            confirmText = stringResource(R.string.delete),
            onConfirm = {
                val name = t.name ?: return@ConfirmDialog
                scope.launch {
                    busyGroup = name
                    try {
                        for (id in t.serverIds) {
                            val conn = AppModel.connection(id) ?: continue
                            val client = conn.client ?: continue
                            if (conn.config?.cameraGroups?.containsKey(name) != true) continue
                            try {
                                client.setConfig(mapOf("camera_groups" to mapOf(name to "")), false, null)
                                conn.refresh(reloadConfig = true)
                            } catch (e: Exception) {
                                groupError = "${conn.server.name}: ${e.message}"; return@launch
                            }
                        }
                    } finally { busyGroup = null }
                }
            },
            onDismiss = { deletingGroup = null },
        )
    }
    groupError?.let { MessageDialog(stringResource(R.string.not_saved), it) { groupError = null } }
}

/** Live's arrange mode: what to do, the way out and the cameras. The alerts and groups make room for them. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ArrangeScreen(conns: List<ServerConnection>, group: String?, columns: Int, cameras: (ServerConnection) -> List<CameraConfig>,
                          columnPicker: (@Composable () -> Unit)?, onDone: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onDone)
    var resetting by remember { mutableStateOf(false) }
    var viewport by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val scroll = rememberScrollState()
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.arrange), maxLines = 1) }, actions = {
            columnPicker?.invoke()
            if (conns.any { AppModel.isArranged(it.id, group) }) TextButton(onClick = { resetting = true }) { Text(stringResource(R.string.reset)) }
            Button(onClick = onDone, Modifier.padding(start = 4.dp, end = 12.dp)) { Text(stringResource(R.string.done)) }
        })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().onGloballyPositioned { viewport = it }.verticalScroll(scroll)
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(if (columns > 1) R.string.arrange_hint else R.string.arrange_hint_order),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (conn in conns) androidx.compose.runtime.key(conn.id) {
                val cams = cameras(conn)
                if (cams.isNotEmpty()) {
                    if (conns.size > 1) Row(Modifier.padding(top = 6.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        ServerBadge(conn.server, 20.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(conn.server.name.uppercase(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                    ArrangeGrid(conn, cams, group, columns, 10.dp, 12.dp, scroll) { viewport }
                }
            }
        }
    }
    if (resetting) ConfirmDialog(
        title = stringResource(R.string.reset_arrangement),
        message = stringResource(R.string.reset_arrangement_message),
        confirmText = stringResource(R.string.reset),
        onConfirm = { conns.forEach { AppModel.resetArrangement(it.id, group) } },
        onDismiss = { resetting = false },
    )
}

private fun groupIcon(conns: List<ServerConnection>, name: String): String? =
    conns.firstNotNullOfOrNull { it.config?.cameraGroups?.get(name)?.icon }

@Composable
private fun GroupChip(name: String, selected: Boolean, busy: Boolean, icon: String?, canEdit: Boolean,
                      onClick: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Chip(Format.prettyName(name), selected, onClick = onClick, busy = busy,
            modifier = Modifier.onLongPress(canEdit) { menu = true },
            icon = icon?.let { { LucideIcon(it, size = 16.dp) } })
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.edit)) }, leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                onClick = { menu = false; onEdit() })
            DestructiveMenuItem(stringResource(R.string.delete), Icons.Outlined.DeleteOutline) { menu = false; onDelete() }
        }
    }
}

/** A tile that opens the camera; a long press offers live, playback, the tile's size and Frigate's switches.
 *  `sizeGroup`: the camera group its size is kept for ("" for all cameras), null where sizes do not apply. */
@Composable
private fun TileWithMenu(conn: ServerConnection, cam: CameraConfig, wholePicture: Boolean, fill: Boolean = false, sizeGroup: String? = null,
                         shown: List<String> = emptyList(), onArrange: (() -> Unit)? = null) {
    val nav = LocalNav.current
    var menu by remember { mutableStateOf(false) }
    // The menu shows the sizes instead of its items, as a submenu.
    var sizing by remember { mutableStateOf(false) }
    Box {
        CameraTile(conn, cam, Modifier.combinedClickable(
            onClick = { nav.navigate(CameraRoute(conn.id, cam.name)) },
            onLongClick = { sizing = false; menu = true },
        ), wholePicture = wholePicture, fill = fill, crop = !AppModel.tileWholePicture)
        DropdownMenu(menu, { menu = false }) {
            if (sizing && sizeGroup != null) {
                val group = sizeGroup.ifEmpty { null }
                val current = AppModel.tileSize(conn.id, group, cam.name)
                Text(stringResource(R.string.tile_size), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                (listOf<TileSize?>(null) + TileSize.entries).forEach { size ->
                    DropdownMenuItem(
                        text = { Text(stringResource(size?.title ?: R.string.automatic)) },
                        leadingIcon = { RadioButton(selected = size == current, onClick = null) },
                        onClick = { menu = false; AppModel.setTileSize(size, conn.id, group, cam.name) })
                }
            } else {
                DropdownMenuItem(text = { Text(stringResource(R.string.open_live)) }, onClick = { menu = false; nav.navigate(CameraRoute(conn.id, cam.name)) })
                DropdownMenuItem(text = { Text(stringResource(R.string.playback)) }, onClick = {
                    menu = false; nav.navigate(PlaybackRoute(conn.id, cam.name, startOfToday()))
                })
                if (sizeGroup != null) DropdownMenuItem(text = { Text(stringResource(R.string.tile_size)) },
                    trailingIcon = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                    onClick = { sizing = true })
                if (onArrange != null) DropdownMenuItem(text = { Text(stringResource(R.string.arrange_cameras)) },
                    leadingIcon = { Icon(Icons.Outlined.Dashboard, null) },
                    onClick = { menu = false; onArrange() })
                // Like the tile menu on Frigate's dashboard: this camera's sound, and all cameras shown.
                val sound = AppModel.hasTileSound(conn.id, cam.name)
                DropdownMenuItem(text = { Text(stringResource(if (sound) R.string.tile_mute else R.string.tile_unmute)) },
                    leadingIcon = { Icon(if (sound) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, null) },
                    onClick = { menu = false; AppModel.setTileSound(!sound, conn.id, listOf(cam.name)) })
                if (shown.size > 1) {
                    if (shown.any { !AppModel.hasTileSound(conn.id, it) }) DropdownMenuItem(
                        text = { Text(stringResource(R.string.unmute_all_cameras)) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.VolumeUp, null) },
                        onClick = { menu = false; AppModel.setTileSound(true, conn.id, shown) })
                    if (shown.any { AppModel.hasTileSound(conn.id, it) }) DropdownMenuItem(
                        text = { Text(stringResource(R.string.mute_all_cameras)) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.VolumeOff, null) },
                        onClick = { menu = false; AppModel.setTileSound(false, conn.id, shown) })
                }
                CameraSwitchItems(conn, cam) { menu = false }
            }
        }
    }
}

@Composable
private fun OfflineCard(conn: ServerConnection, message: String) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.server_is_offline, conn.server.name), style = MaterialTheme.typography.titleSmall)
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ProgressButton(stringResource(R.string.try_again), busy, { scope.launch { busy = true; conn.connect(); busy = false } }, filled = false)
        }
    }
}

/** The sign-in on the proxy's login page has expired ([nl.wiebenieuwenhuis.tender.api.ProxyLogin]): sign in again here. */
@Composable
private fun LoginExpiredCard(conn: ServerConnection) {
    val scope = rememberCoroutineScope()
    var signingIn by remember { mutableStateOf(false) }
    // The remote address, which is the one behind a proxy as a rule.
    val address = (conn.server.remoteUrl ?: conn.server.url).let { nl.wiebenieuwenhuis.tender.api.ServerAddress.candidates(it).firstOrNull() }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.sign_in_again), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.login_expired, conn.server.name), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.material3.Button(onClick = { signingIn = true }, enabled = address != null) { Text(stringResource(R.string.sign_in)) }
        }
    }
    if (signingIn && address != null) {
        nl.wiebenieuwenhuis.tender.ui.servers.ProxyLoginDialog(address) { visited ->
            signingIn = false
            if (visited != null) {
                nl.wiebenieuwenhuis.tender.api.ProxyLogin.save(conn.server, visited)
                scope.launch { conn.connect() }
            }
        }
    }
}
