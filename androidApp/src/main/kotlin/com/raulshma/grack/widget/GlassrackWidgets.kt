package com.raulshma.grack.widget

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.AppWidgetId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.components.Scaffold
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.raulshma.grack.MainActivity
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.designsystem.isAmoledActive
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.ContainerState
import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.WidgetClusterSnapshot
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.model.deriveWidgetClusterSnapshot
import com.raulshma.grack.core.ssh.ContainerStateCache
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.notify.WidgetNotifier
import com.raulshma.grack.worker.TelemetryRefreshWorker
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModel
import com.patrykandpatrick.vico.compose.cartesian.data.LineCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.glance.cartesian.CartesianChartImage
import kotlinx.coroutines.flow.first
import org.koin.core.context.GlobalContext

internal val PARAM_SERVER_ID = ActionParameters.Key<String>("server_id")
internal val PARAM_CONTAINER_NAME = ActionParameters.Key<String>("container_name")
internal val PARAM_ACTION_TYPE = ActionParameters.Key<String>("action_type")
internal val PARAM_WIDGET_KIND = ActionParameters.Key<String>("widget_kind")

/** The only Koin lookup on the widget edge; callbacks hand these to [WidgetActionRunner]. */
private data class WidgetDependencies(
    val repository: GlassrackRepository,
    val controller: HomelabController,
    val containerCache: ContainerStateCache?,
)

private fun widgetDependencies() = WidgetDependencies(
    repository = GlobalContext.get().get(),
    controller = GlobalContext.get().get(),
    containerCache = GlobalContext.get().getOrNull(),
)

private fun WidgetDependencies.runner() = WidgetActionRunner(repository, controller, containerCache)

/** Rendering is cache-only. Network telemetry arrives through RefreshWorker or an explicit Poll. */
private suspend fun loadSnapshot(deps: WidgetDependencies): WidgetClusterSnapshot {
    val servers = deps.repository.getServersOnce()
    val historyMap = deps.repository.recentMetricsByServer.first()
    val runtimeMap = deps.controller.runtimeStates.value
    val cachedContainers = deps.containerCache?.allEntries().orEmpty()
    return deriveWidgetClusterSnapshot(servers, historyMap, runtimeMap, cachedContainers)
}

private suspend fun loadSnapshot(): WidgetClusterSnapshot = loadSnapshot(widgetDependencies())

/** Appearance inputs a widget needs, read from the same preference store as the app. */
private data class WidgetAppearance(val isAmoled: Boolean, val seedArgb: Long)

private suspend fun widgetAppearance(context: Context): WidgetAppearance {
    val prefs = widgetDependencies().repository.preferences.first()
    val systemDark = context.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val dark = prefs.darkModeOverride ?: systemDark
    return WidgetAppearance(
        isAmoled = isAmoledActive(prefs.themeVariant, dark),
        seedArgb = prefs.seedColorArgb,
    )
}

/** Glance color roles; Obsidian keeps the seed hue but lifts it for readability on true black. */
private data class WidgetColors(
    val widgetBackground: ColorProvider,
    val primary: ColorProvider,
    val onSurface: ColorProvider,
    val onSurfaceVariant: ColorProvider,
    val secondaryContainer: ColorProvider,
    val onSecondaryContainer: ColorProvider,
    val primaryContainer: ColorProvider,
    val onPrimaryContainer: ColorProvider,
)

@Composable
private fun widgetColors(appearance: WidgetAppearance): WidgetColors {
    if (!appearance.isAmoled) {
        val base = GlanceTheme.colors
        return WidgetColors(
            widgetBackground = base.widgetBackground,
            primary = base.primary,
            onSurface = base.onSurface,
            onSurfaceVariant = base.onSurfaceVariant,
            secondaryContainer = base.secondaryContainer,
            onSecondaryContainer = base.onSecondaryContainer,
            primaryContainer = base.primaryContainer,
            onPrimaryContainer = base.onPrimaryContainer,
        )
    }
    val accent = lerp(Color(appearance.seedArgb), Color.White, 0.55f)
    return WidgetColors(
        widgetBackground = ColorProvider(Color.Black),
        primary = ColorProvider(accent),
        onSurface = ColorProvider(Color(0xFFE6EDF7)),
        onSurfaceVariant = ColorProvider(Color(0xFF9AA4B2)),
        secondaryContainer = ColorProvider(Color(0xFF121212)),
        onSecondaryContainer = ColorProvider(Color(0xFFE6EDF7)),
        primaryContainer = ColorProvider(Color(0xFF0A0A0A)),
        onPrimaryContainer = ColorProvider(accent),
    )
}

private fun resolveTarget(context: Context, glanceId: GlanceId, kind: WidgetKind, servers: List<Server>): WidgetTarget =
    WidgetTargetResolver.resolve(kind, WidgetTargetStore(context).selectedServerId(kind, glanceId), servers)

/** Cache-only Refresh: never schedules SSH and says so in its outcome notification. */
class RefreshAllWidgetsCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        if (TelemetryRefreshWorker.refreshAllWidgets(context)) {
            WidgetNotifier.refreshed(context)
        } else {
            WidgetNotifier.actionOutcome(context, null, "Widget refresh incomplete", false, "One or more widget surfaces could not be updated.")
        }
    }
}

/** Explicit Poll: one configured node for node widgets, all nodes for ClusterPulse. */
class PollWidgetsCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val kind = WidgetKind.fromKey(parameters[PARAM_WIDGET_KIND]) ?: return
        val deps = widgetDependencies()
        val target = resolveTarget(context, glanceId, kind, deps.repository.getServersOnce())
        val result = deps.runner().perform(WidgetAction.Poll(kind, target))
        if (result.status == WidgetActionStatus.BLOCKED) {
            WidgetNotifier.missingTarget(context, result.title)
            return
        }
        TelemetryRefreshWorker.enqueueManualPoll(context, target.server?.id)
        WidgetNotifier.pollStarted(context, target.server)
    }
}

class ToggleContainerWidgetCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val containerName = parameters[PARAM_CONTAINER_NAME] ?: return
        val actionName = parameters[PARAM_ACTION_TYPE] ?: return
        val deps = widgetDependencies()
        val target = resolveTarget(context, glanceId, WidgetKind.CONTAINER_CONTROL, deps.repository.getServersOnce())
        val result = deps.runner().perform(WidgetAction.ToggleContainer(target, containerName, actionName))
        when (result.status) {
            WidgetActionStatus.BLOCKED -> if (result.missingTarget) {
                WidgetNotifier.missingTarget(context, result.title)
            } else {
                WidgetNotifier.actionOutcome(context, target.server, result.title, false, result.detail)
            }
            WidgetActionStatus.STAGED -> {
                val staged = result.staged ?: return
                context.startActivity(
                    launchAppIntent(
                        context,
                        dest = MainActivity.DEST_SERVER,
                        serverId = staged.serverId,
                        pendingContainer = staged.containerName,
                        pendingAction = staged.action.name,
                    ),
                )
            }
            WidgetActionStatus.DONE -> {
                WidgetNotifier.actionOutcome(context, target.server, result.title, result.success, result.detail)
                TelemetryRefreshWorker.refreshAllWidgets(context)
            }
        }
    }
}

class SendWolWidgetCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val deps = widgetDependencies()
        val target = resolveTarget(context, glanceId, WidgetKind.ACTION_STRIP, deps.repository.getServersOnce())
        val result = deps.runner().perform(WidgetAction.SendWol(target))
        when (result.status) {
            WidgetActionStatus.BLOCKED -> if (result.missingTarget) {
                WidgetNotifier.missingTarget(context, result.title)
            } else {
                WidgetNotifier.actionOutcome(context, target.server, result.title, false, result.detail)
            }
            WidgetActionStatus.STAGED, WidgetActionStatus.DONE ->
                WidgetNotifier.actionOutcome(context, target.server, result.title, result.success, result.detail)
        }
    }
}

private fun launchAppIntent(
    context: Context,
    dest: String? = null,
    serverId: String? = null,
    pendingContainer: String? = null,
    pendingAction: String? = null,
): Intent = Intent(context, MainActivity::class.java).apply {
    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    dest?.let { putExtra(MainActivity.EXTRA_DEST, it) }
    serverId?.let { putExtra(MainActivity.EXTRA_SERVER_ID, it) }
    pendingContainer?.let { putExtra(MainActivity.EXTRA_PENDING_CONTAINER, it) }
    pendingAction?.let { putExtra(MainActivity.EXTRA_PENDING_ACTION, it) }
}

@Composable
private fun WidgetControls(context: Context, kind: WidgetKind, serverId: String?, colors: WidgetColors) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "↻ Cache",
            style = TextStyle(color = colors.primary, fontWeight = FontWeight.Bold, fontSize = 16.sp),
            modifier = GlanceModifier
                .clickable(actionRunCallback<RefreshAllWidgetsCallback>())
                .padding(6.dp),
        )
        Text(
            text = "▶ Poll",
            style = TextStyle(color = colors.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp),
            modifier = GlanceModifier
                .clickable(
                    actionRunCallback<PollWidgetsCallback>(
                        actionParametersOf(
                            PARAM_WIDGET_KIND to kind.key,
                            PARAM_SERVER_ID to serverId.orEmpty(),
                        ),
                    ),
                )
                .padding(6.dp),
        )
    }
}

@Composable
private fun ConfigureNodeButton(context: Context, glanceId: GlanceId, kind: WidgetKind, label: String, colors: WidgetColors) {
    val id = glanceId as? AppWidgetId ?: return
    Text(
        text = label,
        style = TextStyle(color = colors.primary, fontWeight = FontWeight.Bold, fontSize = 12.sp),
        modifier = GlanceModifier
            .clickable(actionStartActivity(WidgetConfigurationActivity.intent(context, kind, id.appWidgetId)))
            .padding(8.dp),
    )
}

class ClusterPulseWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = loadSnapshot()
        val appearance = widgetAppearance(context)
        provideContent { GlanceTheme { ClusterPulseContent(context, data, appearance) } }
    }
}

@Composable
private fun ClusterPulseContent(context: Context, data: WidgetClusterSnapshot, appearance: WidgetAppearance) {
    val colors = widgetColors(appearance)
    val metrics = data.latestByServer.values
    val onlineCount = metrics.size
    val avgCpu = metrics.takeIf { it.isNotEmpty() }?.map { it.cpuPct }?.average()?.toFloat()
    val knownContainers = metrics.size == data.servers.size && metrics.isNotEmpty()
    val freshness = WidgetFreshnessResolver.resolve(data.lastUpdateEpochMs)

    Scaffold(
        backgroundColor = colors.widgetBackground,
        modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity(launchAppIntent(context))),
    ) {
        Column(modifier = GlanceModifier.fillMaxSize().padding(12.dp)) {
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "GLASSRACK PULSE",
                    style = TextStyle(color = colors.primary, fontWeight = FontWeight.Bold, fontSize = 12.sp),
                    modifier = GlanceModifier.defaultWeight(),
                )
                Text(
                    "$onlineCount/${data.servers.size} Up",
                    style = TextStyle(color = colors.onSurface, fontSize = 12.sp),
                )
                WidgetControls(context, WidgetKind.CLUSTER_PULSE, null, colors)
            }
            Spacer(GlanceModifier.height(6.dp))
            Text(
                "CPU ${avgCpu?.let(Formatters::formatPercent) ?: "Unknown"} · Containers " +
                    if (knownContainers) {
                        "${metrics.sumOf { it.runningContainers }}/${metrics.sumOf { it.totalContainers }}"
                    } else {
                        "Unknown"
                    },
                style = TextStyle(color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium),
            )
            Text(
                freshness.statusLabel ?: "No cached telemetry",
                style = TextStyle(color = colors.onSurfaceVariant, fontSize = 10.sp),
                maxLines = 1,
            )
            Spacer(GlanceModifier.height(8.dp))
            Row(modifier = GlanceModifier.fillMaxWidth()) {
                data.servers.take(3).forEach { srv ->
                    val snap = data.latestByServer[srv.id]
                    Column(
                        modifier = GlanceModifier
                            .defaultWeight()
                            .padding(end = 6.dp)
                            .cornerRadius(10.dp)
                            .background(colors.secondaryContainer)
                            .padding(6.dp)
                            .clickable(actionStartActivity(launchAppIntent(context, MainActivity.DEST_SERVER, srv.id))),
                    ) {
                        Text(
                            "${if (snap != null) "●" else "○"} ${srv.name.substringBefore('.')}",
                            style = TextStyle(color = colors.onSecondaryContainer, fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                        Text(
                            snap?.let { Formatters.formatPercent(it.cpuPct) } ?: "No cache",
                            style = TextStyle(color = colors.onSecondaryContainer, fontSize = 11.sp),
                        )
                    }
                }
            }
        }
    }
}

class ServerTelemetryWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = loadSnapshot()
        val target = resolveTarget(context, id, WidgetKind.SERVER_TELEMETRY, data.servers)
        val server = target.server
        val snap = server?.let { data.latestByServer[it.id] }
        val hist = server?.let { data.historyByServer[it.id].orEmpty() }.orEmpty()
        val freshness = WidgetFreshnessResolver.resolve(snap?.timestampEpochMs, currentTimeEpochMs(), server?.pollIntervalSec ?: 900)
        val appearance = widgetAppearance(context)
        provideContent {
            GlanceTheme {
                val colors = widgetColors(appearance)
                Scaffold(
                    backgroundColor = colors.widgetBackground,
                    modifier = GlanceModifier.fillMaxSize().clickable(
                        actionStartActivity(launchAppIntent(context, MainActivity.DEST_SERVER, server?.id)),
                    ),
                ) {
                    Column(modifier = GlanceModifier.fillMaxSize().padding(10.dp)) {
                        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (target.isMissing) "Node unavailable" else "● ${server?.name?.substringBefore('.') ?: "Choose node"}",
                                style = TextStyle(color = colors.onSurface, fontWeight = FontWeight.Bold, fontSize = 13.sp),
                                modifier = GlanceModifier.defaultWeight(),
                                maxLines = 1,
                            )
                            if (server != null) {
                                Text(
                                    ">_",
                                    style = TextStyle(color = colors.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp),
                                    modifier = GlanceModifier
                                        .clickable(actionStartActivity(launchAppIntent(context, MainActivity.DEST_TERMINAL, server.id)))
                                        .padding(4.dp),
                                )
                            }
                            WidgetControls(context, WidgetKind.SERVER_TELEMETRY, server?.id, colors)
                        }
                        if (server == null) {
                            ConfigureNodeButton(context, id, WidgetKind.SERVER_TELEMETRY, "Choose node", colors)
                            Text(
                                if (target.isMissing) "The saved node was deleted. Choose another target." else "Select a node for this widget.",
                                style = TextStyle(color = colors.onSurfaceVariant, fontSize = 11.sp),
                            )
                        } else {
                            Text(
                                "CPU ${snap?.let { Formatters.formatPercent(it.cpuPct) } ?: "Unknown"} · " +
                                    "RAM ${snap?.let { Formatters.formatPercent(it.memPct) } ?: "Unknown"}",
                                style = TextStyle(color = colors.onSurfaceVariant, fontSize = 11.sp),
                            )
                            Text(
                                "Temp ${snap?.tempC?.let { "${it.toInt()}°C" } ?: "Unknown"}",
                                style = TextStyle(color = colors.onSurfaceVariant, fontSize = 11.sp),
                            )
                            Text(
                                freshness.statusLabel ?: "No cached telemetry",
                                style = TextStyle(color = colors.onSurfaceVariant, fontSize = 10.sp),
                                maxLines = 1,
                            )
                            if (hist.size >= 2) {
                                Spacer(GlanceModifier.height(4.dp))
                                val vals = hist.takeLast(16).map { it.cpuPct.toDouble() }
                                val chart = rememberCartesianChart(
                                    rememberLineCartesianLayer(
                                        lineProvider = LineCartesianLayer.LineProvider.series(
                                            LineCartesianLayer.rememberLine(
                                                fill = LineCartesianLayer.LineFill.single(Fill(Color(0xFF00D1FF))),
                                                areaFill = LineCartesianLayer.AreaFill.single(Fill(Color(0x3300D1FF))),
                                            ),
                                        ),
                                    ),
                                )
                                CartesianChartImage(
                                    chart = chart,
                                    model = CartesianChartModel(LineCartesianLayerModel.build { series(vals) }),
                                    contentDescription = "CPU History",
                                    modifier = GlanceModifier.fillMaxWidth().height(38.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override suspend fun onDelete(context: Context, glanceId: GlanceId) {
        WidgetTargetStore(context).clear(WidgetKind.SERVER_TELEMETRY, glanceId)
    }
}

class ContainerControlWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = loadSnapshot()
        val target = resolveTarget(context, id, WidgetKind.CONTAINER_CONTROL, data.servers)
        val server = target.server
        val containers = server?.let { selected -> data.containers.filter { it.first.id == selected.id } }.orEmpty()
        val fetchedAt = server?.let { selected ->
            widgetDependencies().containerCache?.allEntries()?.firstOrNull { it.serverId == selected.id }?.fetchedAtEpochMs
        }
        val freshness = WidgetFreshnessResolver.resolve(fetchedAt, currentTimeEpochMs(), server?.pollIntervalSec ?: 900)
        val appearance = widgetAppearance(context)
        provideContent {
            GlanceTheme {
                val colors = widgetColors(appearance)
                Scaffold(
                    backgroundColor = colors.widgetBackground,
                    modifier = GlanceModifier.fillMaxSize().clickable(actionStartActivity(launchAppIntent(context, MainActivity.DEST_SERVER, server?.id))),
                ) {
                    Column(modifier = GlanceModifier.fillMaxSize().padding(12.dp)) {
                        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (target.isMissing) "NODE UNAVAILABLE" else "CONTAINERS · ${server?.name?.substringBefore('.') ?: "CHOOSE NODE"}",
                                style = TextStyle(color = colors.primary, fontWeight = FontWeight.Bold, fontSize = 12.sp),
                                modifier = GlanceModifier.defaultWeight(),
                                maxLines = 1,
                            )
                            WidgetControls(context, WidgetKind.CONTAINER_CONTROL, server?.id, colors)
                        }
                        Spacer(GlanceModifier.height(6.dp))
                        if (server == null) {
                            ConfigureNodeButton(context, id, WidgetKind.CONTAINER_CONTROL, "Choose node", colors)
                            Text(
                                if (target.isMissing) "The saved node was deleted. Choose another target." else "Select a node for this widget.",
                                style = TextStyle(color = colors.onSurfaceVariant, fontSize = 11.sp),
                            )
                        } else if (containers.isEmpty()) {
                            Text(
                                "No cached container state yet — open the node to populate",
                                style = TextStyle(color = colors.onSurfaceVariant, fontSize = 11.sp),
                                maxLines = 2,
                            )
                        } else {
                            Text(
                                freshness.statusLabel ?: "Cache age unknown",
                                style = TextStyle(color = colors.onSurfaceVariant, fontSize = 10.sp),
                                maxLines = 1,
                            )
                        }
                        containers.forEach { (srv, ctr) ->
                            val running = ctr.state == ContainerState.RUNNING
                            val nextAction = if (running) ContainerAction.STOP else ContainerAction.START
                            Row(
                                modifier = GlanceModifier.fillMaxWidth().padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${if (running) "●" else "○"} ${ctr.name}",
                                    style = TextStyle(color = colors.onSurface, fontSize = 12.sp),
                                    modifier = GlanceModifier.defaultWeight(),
                                    maxLines = 1,
                                )
                                Text(
                                    if (running) "■" else "▶",
                                    style = TextStyle(
                                        color = if (running) ColorProvider(Color(0xFFF43F5E)) else ColorProvider(Color(0xFF22D3A6)),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    modifier = GlanceModifier
                                        .clickable(
                                            actionRunCallback<ToggleContainerWidgetCallback>(
                                                actionParametersOf(
                                                    PARAM_SERVER_ID to srv.id,
                                                    PARAM_CONTAINER_NAME to ctr.name,
                                                    PARAM_ACTION_TYPE to nextAction.name,
                                                ),
                                            ),
                                        )
                                        .padding(horizontal = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override suspend fun onDelete(context: Context, glanceId: GlanceId) {
        WidgetTargetStore(context).clear(WidgetKind.CONTAINER_CONTROL, glanceId)
    }
}

class ActionStripWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = loadSnapshot()
        val target = resolveTarget(context, id, WidgetKind.ACTION_STRIP, data.servers)
        val server = target.server
        val appearance = widgetAppearance(context)
        provideContent {
            GlanceTheme {
                val colors = widgetColors(appearance)
                Scaffold(backgroundColor = colors.widgetBackground, modifier = GlanceModifier.fillMaxSize()) {
                    if (server == null) {
                        Column(
                            modifier = GlanceModifier.fillMaxSize().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ConfigureNodeButton(context, id, WidgetKind.ACTION_STRIP, "Choose node", colors)
                            Text(
                                if (target.isMissing) "Node unavailable — choose another target" else "Choose a node for Wake and SSH",
                                style = TextStyle(color = colors.onSurfaceVariant, fontSize = 11.sp),
                            )
                        }
                    } else {
                        Row(
                            modifier = GlanceModifier.fillMaxSize().padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = GlanceModifier
                                    .defaultWeight()
                                    .cornerRadius(12.dp)
                                    .background(colors.primaryContainer)
                                    .padding(8.dp)
                                    .clickable(
                                        actionRunCallback<SendWolWidgetCallback>(
                                            actionParametersOf(PARAM_SERVER_ID to server.id),
                                        ),
                                    ),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    if (server.macAddress.isBlank()) "⚡ Wake unavailable" else "⚡ Wake ${server.name.substringBefore('.')}",
                                    style = TextStyle(color = colors.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                )
                            }
                            Spacer(GlanceModifier.width(8.dp))
                            Row(
                                modifier = GlanceModifier
                                    .defaultWeight()
                                    .cornerRadius(12.dp)
                                    .background(colors.secondaryContainer)
                                    .padding(8.dp)
                                    .clickable(actionStartActivity(launchAppIntent(context, MainActivity.DEST_TERMINAL, server.id))),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    ">_ SSH ${server.name.substringBefore('.')}",
                                    style = TextStyle(color = colors.onSecondaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override suspend fun onDelete(context: Context, glanceId: GlanceId) {
        WidgetTargetStore(context).clear(WidgetKind.ACTION_STRIP, glanceId)
    }
}

class ClusterPulseWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ClusterPulseWidget()
}

class ServerTelemetryWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ServerTelemetryWidget()
}

class ContainerControlWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ContainerControlWidget()
}

class ActionStripWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ActionStripWidget()
}
