package nl.wiebenieuwenhuis.tender.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.CancellationException
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.api.CameraConfig
import nl.wiebenieuwenhuis.tender.app.AppLock
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.app.Appearance
import nl.wiebenieuwenhuis.tender.app.ServerConfig
import nl.wiebenieuwenhuis.tender.ui.LocalNav
import nl.wiebenieuwenhuis.tender.ui.components.Chip
import nl.wiebenieuwenhuis.tender.ui.components.EmptyState
import nl.wiebenieuwenhuis.tender.ui.components.ScreenScaffold
import nl.wiebenieuwenhuis.tender.ui.components.ServerBadge
import nl.wiebenieuwenhuis.tender.ui.components.readableWidth
import nl.wiebenieuwenhuis.tender.ui.theme.TenderTheme

/** Opens when a camera widget is added (or reconfigured): the camera to show, from one of the saved servers. */
class CameraWidgetConfigActivity : FragmentActivity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var askedToUnlock = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // Backing out leaves no widget behind.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        setContent {
            val dark = when (AppModel.appearance) {
                Appearance.System -> isSystemInDarkTheme()
                Appearance.Light -> false
                Appearance.Dark -> true
            }
            LaunchedEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(style, style)
            }
            TenderTheme(dark) {
                // ScreenScaffold's back button reads the navigation; here it only leaves.
                CompositionLocalProvider(LocalNav provides rememberNavController()) {
                    CameraPicker(onCancel = { finish() }, onPick = this::pick, onUnlock = { AppLock.unlock(this) })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Once: the system's prompt pauses the activity too, and asking again would turn Cancel into a loop.
        if (!askedToUnlock) { askedToUnlock = true; if (AppLock.enabled) AppLock.unlock(this) }
    }

    private fun pick(server: ServerConfig, camera: CameraConfig) {
        CameraWidgets.save(this, widgetId, CameraWidgetConfig(server.id, camera.name, camera.displayName))
        // The tile shows at once; its picture follows.
        CameraWidgets.render(this, widgetId)
        CameraWidgetProvider.refresh(this, intArrayOf(widgetId))
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }
}

private sealed interface CameraLoad {
    data object Loading : CameraLoad
    data class Loaded(val cameras: List<CameraConfig>) : CameraLoad
    data class Failed(val message: String?) : CameraLoad
}

@Composable
private fun CameraPicker(onCancel: () -> Unit, onPick: (ServerConfig, CameraConfig) -> Unit, onUnlock: () -> Unit) {
    ScreenScaffold(stringResource(R.string.widget_choose_camera), onBack = onCancel) { pad ->
        Column(Modifier.padding(pad).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            val servers = AppModel.servers
            when {
                servers.isEmpty() -> EmptyState(Icons.Outlined.Videocam, stringResource(R.string.widget_no_servers))
                // The camera names are behind the app lock as well.
                AppLock.enabled && AppLock.locked -> EmptyState(Icons.Outlined.Lock, stringResource(R.string.unlock_tender),
                    action = { Button(onClick = onUnlock) { Text(stringResource(R.string.unlock_tender)) } })
                else -> CameraChoice(servers, onPick)
            }
        }
    }
}

@Composable
private fun CameraChoice(servers: List<ServerConfig>, onPick: (ServerConfig, CameraConfig) -> Unit) {
    var serverId by remember { mutableStateOf(servers.first().id) }
    val server = servers.firstOrNull { it.id == serverId } ?: servers.first()
    // With more than one server, each camera says which server it is on.
    if (servers.size > 1) Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (s in servers) Chip(s.name, s.id == server.id, { serverId = s.id }, icon = { ServerBadge(s, 18.dp) })
    }

    var attempt by remember { mutableIntStateOf(0) }
    var load by remember { mutableStateOf<CameraLoad>(CameraLoad.Loading) }
    LaunchedEffect(server.id, attempt) {
        load = CameraLoad.Loading
        load = try {
            CameraLoad.Loaded(CameraWidgets.cameras(server))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CameraLoad.Failed(e.message)
        }
    }

    when (val state = load) {
        CameraLoad.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is CameraLoad.Failed -> EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.something_went_wrong),
            state.message ?: stringResource(R.string.not_reachable),
            action = { Button(onClick = { attempt++ }) { Text(stringResource(R.string.try_again)) } })
        is CameraLoad.Loaded -> if (state.cameras.isEmpty()) {
            EmptyState(Icons.Outlined.Videocam, stringResource(R.string.no_cameras))
        } else {
            LazyColumn(Modifier.readableWidth()) {
                items(state.cameras, key = { it.name }) { camera ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onPick(server, camera) }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Videocam, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(16.dp))
                        Text(camera.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
