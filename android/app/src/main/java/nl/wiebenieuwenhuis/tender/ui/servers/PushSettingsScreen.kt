package nl.wiebenieuwenhuis.tender.ui.servers

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import nl.wiebenieuwenhuis.tender.R
import nl.wiebenieuwenhuis.tender.app.AppModel
import nl.wiebenieuwenhuis.tender.app.ConnectionStatus
import nl.wiebenieuwenhuis.tender.app.ServerConnection
import nl.wiebenieuwenhuis.tender.push.PushManager
import nl.wiebenieuwenhuis.tender.push.PushSound
import nl.wiebenieuwenhuis.tender.ui.components.ChoiceRow
import nl.wiebenieuwenhuis.tender.ui.components.ConfirmDialog
import nl.wiebenieuwenhuis.tender.ui.components.ScreenScaffold
import nl.wiebenieuwenhuis.tender.ui.components.SectionCard
import nl.wiebenieuwenhuis.tender.ui.components.SectionLabel
import nl.wiebenieuwenhuis.tender.ui.components.SwitchRow
import nl.wiebenieuwenhuis.tender.ui.components.TextPromptDialog
import nl.wiebenieuwenhuis.tender.ui.components.readableWidth

/** The push screen: a switch per server, as `PushSettingsView` in the iOS app. */
@Composable
fun PushSettingsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmRestart by remember { mutableStateOf<ServerConnection?>(null) }
    /** The server whose Frigate settings still lack something, and what (see `PushManager.enable`). */
    var setupFor by remember { mutableStateOf<ServerConnection?>(null) }
    var setup by remember { mutableStateOf<PushManager.FrigateSetup?>(null) }
    var askEmail by remember { mutableStateOf(false) }
    var askEnable by remember { mutableStateOf(false) }
    /** The server to turn on once Android allows notifications. */
    var waitingForPermission by remember { mutableStateOf<ServerConnection?>(null) }

    LaunchedEffect(Unit) { PushManager.sync() }

    fun turnOn(conn: ServerConnection) = scope.launch {
        val need = PushManager.enable(conn) ?: return@launch
        setupFor = conn
        setup = need
        if (need.email) askEmail = true else askEnable = true
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val conn = waitingForPermission ?: return@rememberLauncherForActivityResult
        waitingForPermission = null
        if (granted) turnOn(conn) else PushManager.errors[conn.id] = context.getString(R.string.push_denied)
    }

    fun toggle(conn: ServerConnection, on: Boolean) {
        if (!on) { scope.launch { PushManager.disable(conn.id) }; return }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            waitingForPermission = conn
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            turnOn(conn)
        }
    }

    ScreenScaffold(stringResource(R.string.push_notifications)) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.readableWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.push_intro), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
                if (!PushManager.available) {
                    Text(stringResource(R.string.push_unavailable), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 4.dp))
                }
                // The sound of every notification on this device; choosing one plays it.
                SectionCard(Modifier.padding(top = 10.dp)) {
                    ChoiceRow(stringResource(R.string.push_sound), PushSound.entries, PushSound.current,
                        label = { stringResource(it.title) }, onSelect = { PushSound.select(context, it) })
                }
                SectionLabel(stringResource(R.string.push_servers), Modifier.padding(top = 10.dp))
                for (conn in AppModel.orderedConnections) {
                    ServerPushCard(conn, onToggle = { toggle(conn, it) }, onRestart = { confirmRestart = conn })
                }
            }
        }
    }

    confirmRestart?.let { conn ->
        ConfirmDialog(stringResource(R.string.settings_restart_question), stringResource(R.string.settings_restart_message),
            stringResource(R.string.settings_restart), onConfirm = { scope.launch { PushManager.restartFrigate(conn) } },
            onDismiss = { confirmRestart = null })
    }
    if (askEmail) {
        val required = stringResource(R.string.push_email_required)
        val alsoOn = stringResource(R.string.push_also_turn_on)
        TextPromptDialog(
            title = stringResource(R.string.push_notification_email), initial = PushManager.DEFAULT_EMAIL, confirmText = stringResource(R.string.save),
            label = stringResource(R.string.settings_email),
            message = if (setup?.enable == true) "$required $alsoOn" else required,
            email = true,
            validate = { if (it.isEmpty() || PushManager.validEmail(it)) null else context.getString(R.string.push_invalid_email) },
            onConfirm = { email -> val conn = setupFor; val need = setup; if (conn != null && need != null) scope.launch { PushManager.setUpFrigate(conn, need, email) } },
            onDismiss = { askEmail = false },
        )
    }
    if (askEnable) {
        ConfirmDialog(stringResource(R.string.push_turn_on_question), stringResource(R.string.push_turn_on_message),
            stringResource(R.string.push_turn_on), destructive = false,
            onConfirm = { val conn = setupFor; val need = setup; if (conn != null && need != null) scope.launch { PushManager.setUpFrigate(conn, need, "") } },
            onDismiss = { askEnable = false })
    }
}

@Composable
private fun ServerPushCard(conn: ServerConnection, onToggle: (Boolean) -> Unit, onRestart: () -> Unit) {
    val id = conn.id
    val on = PushManager.subscription(id) != null
    val busy = PushManager.busy[id] == true
    val error = PushManager.errors[id]
    // Turning on needs the server: the app asks Frigate for its key.
    val unreachable = !on && conn.client == null
    val status = when {
        error != null -> null
        unreachable -> stringResource(if (conn.status is ConnectionStatus.Connecting) R.string.connecting else R.string.push_server_offline)
        else -> null
    }
    SectionCard {
        SwitchRow(conn.server.name, on, onToggle, subtitle = status, enabled = PushManager.available && !unreachable, busy = busy)
        if (error != null) {
            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
        }
        if (on && PushManager.needsRestart(id)) {
            Text(stringResource(R.string.push_restart_note), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
            TextButton(onClick = onRestart, enabled = !busy && conn.client != null, modifier = Modifier.padding(horizontal = 4.dp)) {
                Text(stringResource(R.string.settings_restart_frigate))
            }
        } else if (on) {
            TextButton(onClick = { conn.command("notification_test", "notification_test") }, modifier = Modifier.padding(horizontal = 4.dp)) {
                Text(stringResource(R.string.push_send_test))
            }
        }
    }
}
