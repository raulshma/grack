package com.raulshma.grack.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.AppWidgetId
import androidx.lifecycle.lifecycleScope
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.designsystem.GlassrackTheme
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/** Explicit launcher configuration for node-specific widgets; there is no implicit first node. */
class WidgetConfigurationActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appWidgetId = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        // Launcher APPWIDGET_CONFIGURE intents only carry an ID. Resolve the provider rather than
        // silently selecting a target (or finishing) based on an optional in-widget reconfigure extra.
        val kind = WidgetKind.fromKey(intent.getStringExtra(EXTRA_WIDGET_KIND)) ?: kindForProvider(
            AppWidgetManager.getInstance(this)
                .getAppWidgetInfo(appWidgetId)
                ?.provider
                ?.className,
        )
        if (kind == null || !kind.requiresNode) {
            finish()
            return
        }
        val repository: GlassrackRepository = org.koin.core.context.GlobalContext.get().get()
        val targetStore = WidgetTargetStore(this)
        val glanceId = AppWidgetId(appWidgetId)
        var servers by mutableStateOf<List<Server>>(emptyList())
        lifecycleScope.launch { servers = repository.getServersOnce() }

        setContent {
            val preferences by repository.preferences.collectAsState(initial = UserPreferences())
            GlassrackTheme(preferences = preferences) {
                WidgetConfigurationContent(
                    title = when (kind) {
                        WidgetKind.SERVER_TELEMETRY -> "Choose node for Node Card"
                        WidgetKind.CONTAINER_CONTROL -> "Choose node for Container Deck"
                        WidgetKind.ACTION_STRIP -> "Choose node for Quick Strip"
                        WidgetKind.CLUSTER_PULSE -> error("Cluster widgets have no node configuration")
                    },
                    servers = servers,
                    initialSelection = targetStore.selectedServerId(kind, glanceId),
                    onSave = { serverId ->
                        targetStore.select(kind, glanceId, serverId)
                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
                        lifecycleScope.launch {
                            when (kind) {
                                WidgetKind.SERVER_TELEMETRY -> ServerTelemetryWidget().update(this@WidgetConfigurationActivity, glanceId)
                                WidgetKind.CONTAINER_CONTROL -> ContainerControlWidget().update(this@WidgetConfigurationActivity, glanceId)
                                WidgetKind.ACTION_STRIP -> ActionStripWidget().update(this@WidgetConfigurationActivity, glanceId)
                                WidgetKind.CLUSTER_PULSE -> Unit
                            }
                            finish()
                        }
                    },
                    onCancel = { finish() },
                )
            }
        }
    }

    companion object {
        const val EXTRA_WIDGET_KIND = "glassrack_widget_kind"

        private fun kindForProvider(className: String?): WidgetKind? = when (className) {
            ServerTelemetryWidgetReceiver::class.java.name -> WidgetKind.SERVER_TELEMETRY
            ContainerControlWidgetReceiver::class.java.name -> WidgetKind.CONTAINER_CONTROL
            ActionStripWidgetReceiver::class.java.name -> WidgetKind.ACTION_STRIP
            ClusterPulseWidgetReceiver::class.java.name -> WidgetKind.CLUSTER_PULSE
            else -> null
        }

        fun intent(context: Context, kind: WidgetKind, appWidgetId: Int): Intent =
            Intent(context, WidgetConfigurationActivity::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                .putExtra(EXTRA_WIDGET_KIND, kind.key)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

@Composable
private fun WidgetConfigurationContent(
    title: String,
    servers: List<Server>,
    initialSelection: String?,
    onSave: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var selected by remember { mutableStateOf(initialSelection) }
    Surface {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Text(
                "This widget always shows the selected node. Choose another node here after adding or deleting nodes.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (servers.isEmpty()) {
                Text("No nodes configured. Add a node in GRack, then configure this widget.")
            }
            servers.forEach { server ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = selected == server.id,
                            role = Role.RadioButton,
                            onClick = { selected = server.id },
                        )
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected == server.id, onClick = { selected = server.id })
                    Column(Modifier.padding(start = 10.dp)) {
                        Text(server.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "${server.primaryHost}:${server.port}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { selected?.let(onSave) }, enabled = selected != null) {
                    Text("Save target")
                }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    }
}
