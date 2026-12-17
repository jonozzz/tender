package nl.wiebenieuwenhuis.tender.widgets

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.app.Appearance
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.ui.theme.TenderTheme

/**
 * Chooses what a widget shows: a camera, up to four cameras, or a server. Opened when a widget
 * is placed, and again from the widget's settings. Without a choice a widget shows the first
 * server and its first cameras.
 */
class WidgetConfigActivity : ComponentActivity() {
    private enum class Mode { Camera, Cameras, Server }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widget = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // Backing out leaves the widget off the home screen.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget))
        if (widget == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(widget)?.provider?.className
        val mode = when (provider) {
            CamerasWidgetReceiver::class.java.name -> Mode.Cameras
            ReviewWidgetReceiver::class.java.name, LatestAlertWidgetReceiver::class.java.name -> Mode.Server
            else -> Mode.Camera
        }
        val glance: GlanceAppWidget = when (provider) {
            CamerasWidgetReceiver::class.java.name -> CamerasWidget()
            ReviewWidgetReceiver::class.java.name -> ReviewWidget()
            LatestAlertWidgetReceiver::class.java.name -> LatestAlertWidget()
            else -> CameraWidget()
        }
        enableEdgeToEdge()
        setContent {
            val dark = when (AppModel.appearance) {
                Appearance.System -> isSystemInDarkTheme()
                Appearance.Light -> false
                Appearance.Dark -> true
            }
            TenderTheme(dark) {
                val scope = rememberCoroutineScope()
                fun finishWith(save: () -> Unit) {
                    save()
                    scope.launch {
                        runCatching { glance.update(this@WidgetConfigActivity, GlanceAppWidgetManager(this@WidgetConfigActivity).getGlanceIdBy(widget)) }
                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget))
                        finish()
                    }
                }
                Chooser(mode, initial = WidgetChoices.cameras(this, widget), onServer = { id ->
                    finishWith { WidgetChoices.setServer(this, widget, id) }
                }, onCameras = { cameras ->
                    finishWith { WidgetChoices.setCameras(this, widget, cameras) }
                })
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Chooser(mode: Mode, initial: List<Pair<String, String>>, onServer: (String) -> Unit, onCameras: (List<Pair<String, String>>) -> Unit) {
        // Servers that are not connected yet connect first, for their cameras.
        var loading by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) {
            coroutineScope { AppModel.orderedConnections.map { c -> async { WidgetData.connection(c.id) } }.awaitAll() }
            loading = false
        }
        val picked = remember { mutableStateListOf<Pair<String, String>>().apply { addAll(initial) } }
        val title = when (mode) {
            Mode.Camera -> R.string.widget_choose_camera
            Mode.Cameras -> R.string.widget_choose_cameras
            Mode.Server -> R.string.widget_choose_server
        }
        Scaffold(
            topBar = { TopAppBar(title = { Text(stringResource(title)) }) },
            bottomBar = {
                if (mode == Mode.Cameras) {
                    Box(Modifier.fillMaxWidth().padding(16.dp)) {
                        Button(onClick = { onCameras(picked.toList()) }, enabled = picked.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.done))
                        }
                    }
                }
            },
        ) { padding ->
            val connections = AppModel.orderedConnections
            if (connections.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.widget_add_server), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                return@Scaffold
            }
            LazyColumn(contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp)) {
                if (mode == Mode.Server) {
                    items(connections, key = { it.id }) { conn ->
                        ChoiceRow(conn.server.name, selected = false, multi = false) { onServer(conn.id) }
                    }
                    return@LazyColumn
                }
                connections.forEach { conn ->
                    item(key = "h-${conn.id}") {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(conn.server.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            if (loading && conn.cameras.isEmpty()) CircularProgressIndicator(Modifier.padding(2.dp).then(Modifier), strokeWidth = 2.dp)
                        }
                    }
                    if (!loading && conn.cameras.isEmpty()) {
                        item(key = "e-${conn.id}") {
                            Text(WidgetData.problem(this@WidgetConfigActivity, conn), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    items(conn.cameras, key = { "${conn.id}/${it.name}" }) { camera ->
                        val key = conn.id to camera.name
                        val selected = key in picked
                        ChoiceRow(camera.displayName, selected, multi = mode == Mode.Cameras,
                            enabled = selected || picked.size < 4 || mode == Mode.Camera) {
                            if (mode == Mode.Camera) onCameras(listOf(key))
                            else if (selected) picked.remove(key) else picked.add(key)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ChoiceRow(title: String, selected: Boolean, multi: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
        Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (multi) Checkbox(selected, onCheckedChange = { onClick() }, enabled = enabled)
            else RadioButton(selected, onClick = onClick, enabled = enabled)
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
