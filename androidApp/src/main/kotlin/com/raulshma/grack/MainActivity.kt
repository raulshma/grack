package com.raulshma.grack

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.designsystem.GlassrackTheme
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.security.ActivityHolder
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.terminal.TerminalSessionManager
import com.raulshma.grack.notify.SurfaceNotifications
import com.raulshma.grack.notify.WidgetNotifier
import com.raulshma.grack.updates.AppUpdateOverlays
import com.raulshma.grack.updates.KairnAppRuntime
import com.raulshma.grack.feature.settings.SnippetScheduleHealth
import com.raulshma.grack.worker.TelemetryRefreshWorker
import com.raulshma.grack.worker.WorkScheduler
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class MainActivity : FragmentActivity(), KoinComponent {
    private val repository: GlassrackRepository by inject()
    private val controller: HomelabController by inject()
    private val sessionManager: TerminalSessionManager by inject()
    private val workScheduler: WorkScheduler by inject()

    private var appRoute by mutableStateOf<DeepLinkRoute?>(null)
    private var deepLinkRequestId by mutableStateOf(0L)
    private var deepLinkConsumed by mutableStateOf(false)
    private var hostMessage by mutableStateOf<String?>(null)
    private var notificationsDenied by mutableStateOf(false)
    private var wakeChooserVisible by mutableStateOf(false)
    private var terminalChooserIds by mutableStateOf<List<String>?>(null)
    private var recoveryVisible by mutableStateOf(false)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationsDenied = !granted
        if (!granted) {
            hostMessage = "Notifications denied. Alerts and background outcomes will stay silent until enabled in Settings."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            consumeIntent(intent)
        } else {
            restoreState(savedInstanceState)
        }
        requestNotificationPermissionOnce()

        setContent {
            val ctx = LocalContext.current
            val systemDark = isSystemInDarkTheme()
            var isAppDark by remember(systemDark) { mutableStateOf(systemDark) }
            val view = LocalView.current
            val preferences by repository.preferences.collectAsState(initial = UserPreferences())
            val servers by repository.servers.collectAsState(initial = emptyList())
            val scheduler: WorkScheduler = koinInject()
            val appUpdates: KairnAppRuntime = koinInject()
            val scheduleHealth by scheduler.scheduleHealth.collectAsState()
            val refreshHealth by scheduler.refreshHealth.collectAsState()

            if (!view.isInEditMode) {
                SideEffect {
                    val windowController = WindowCompat.getInsetsController(window, view)
                    windowController.isAppearanceLightStatusBars = !isAppDark
                    windowController.isAppearanceLightNavigationBars = !isAppDark
                }
            }
            val dynamicPrimary = if (isAppDark) dynamicDarkColorScheme(ctx).primary else dynamicLightColorScheme(ctx).primary
            var lastAppearanceKey by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(preferences.themeVariant, preferences.darkModeOverride) {
                val appearanceKey = "${preferences.themeVariant}|${preferences.darkModeOverride}"
                if (lastAppearanceKey != null && lastAppearanceKey != appearanceKey) {
                    TelemetryRefreshWorker.refreshAllWidgets(applicationContext)
                }
                lastAppearanceKey = appearanceKey
            }
            val refreshStale = refreshHealth.updatedAtEpochMs?.let {
                servers.isNotEmpty() && currentTimeEpochMs() - it >= 30 * 60 * 1000L
            } == true

            Box(Modifier.fillMaxSize()) {
                App(
                    deepLinkServerId = appRoute?.serverId,
                    deepLinkDestination = appRoute?.destination,
                    deepLinkRequestId = deepLinkRequestId,
                    deepLinkQuery = appRoute?.query,
                    deepLinkPendingContainer = appRoute?.pendingContainer,
                    deepLinkPendingAction = appRoute?.pendingAction,
                    dynamicSeedColor = dynamicPrimary,
                    onConsumeDeepLink = {
                        deepLinkConsumed = true
                        appRoute = null
                        ROUTE_EXTRAS.forEach(intent::removeExtra)
                    },
                    onDarkThemeChanged = { isAppDark = it },
                    scheduleHealth = scheduleHealth.stopped.associate { stopped ->
                        stopped.snippetId to SnippetScheduleHealth(
                            status = stopped.status,
                            reason = stopped.reason,
                            resumable = stopped.resumable,
                        )
                    },
                    onResumeSchedule = ::resumeSchedule,
                    onClearTerminalHistory = sessionManager::clearCommandHistory,
                )
                GlassrackTheme(
                    preferences = preferences,
                    dynamicSeedOverride = dynamicPrimary,
                ) {
                    AndroidSurfaceOverlay(
                        scheduleHealth = scheduleHealth,
                        refreshHealth = refreshHealth,
                        refreshStale = refreshStale,
                        notificationsDenied = notificationsDenied,
                        wakeChooserVisible = wakeChooserVisible,
                        wakeServers = servers.filter { it.macAddress.isNotBlank() },
                        terminalChooserVisible = terminalChooserIds != null,
                        terminalServers = servers.filter { it.id in terminalChooserIds.orEmpty() },
                        recoveryVisible = recoveryVisible,
                        hostMessage = hostMessage,
                        onMessageConsumed = { hostMessage = null },
                        onDismissNotificationRecovery = {},
                        onDismissScheduleRecovery = {},
                        onDismissRefreshRecovery = {},
                        onOpenNotificationSettings = ::openNotificationSettings,
                        onOpenSettings = { appRoute = DeepLinkRoute(DEST_SETTINGS) },
                        onWake = ::wake,
                        onTerminal = { server -> handleRoute(DeepLinkRoute(DEST_TERMINAL, serverId = server.id)) },
                        onDismissChooser = {
                            wakeChooserVisible = false
                            terminalChooserIds = null
                        },
                        onResumeRecovery = ::resumeRecovery,
                        onDismissRecoveryDialog = { recoveryVisible = false },
                        onRetryRefresh = ::retryBackgroundRefresh,
                    )
                    AppUpdateOverlays(runtime = appUpdates)
                }
            }
        }
    }

    /** Requests POST_NOTIFICATIONS once per install; denial recovery remains available in-app. */
    private fun requestNotificationPermissionOnce() {
        val prefs = getSharedPreferences(PREFERENCES, MODE_PRIVATE)
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!NotificationPromptPolicy.shouldRequest(
                sdkInt = Build.VERSION.SDK_INT,
                alreadyRequested = prefs.getBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, false),
                granted = granted,
            )
        ) {
            return
        }
        prefs.edit().putBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, true).apply()
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deepLinkConsumed = false
        consumeIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        ActivityHolder.set(this)
        notificationsDenied = !SurfaceNotifications.canPost(this)
    }

    override fun onPause() {
        ActivityHolder.set(null)
        super.onPause()
    }

    private fun consumeIntent(intent: Intent?) {
        deepLinkRequestId += 1L
        deepLinkConsumed = false
        val route = DeepLinkParser.parse(intent)
        route.feedback?.let { hostMessage = it }
        // Consume at the host boundary: rotation/process recreation cannot replay the action.
        intent?.let { nonNull -> ROUTE_EXTRAS.forEach(nonNull::removeExtra) }
        handleRoute(route)
    }

    private fun handleRoute(route: DeepLinkRoute) {
        when (route.action) {
            ACTION_RESUME_SCHEDULES -> recoveryVisible = true
            ACTION_RETRY_BACKGROUND_REFRESH -> retryBackgroundRefresh()
        }
        when (route.destination) {
            DEST_WAKE -> wakeChooserVisible = true
            DEST_TERMINAL -> lifecycleScope.launch { routeTerminal(route) }
            DEST_SERVER -> {
                // Shared navigation validates after repository emission. Preserve a missing id
                // so it can render recoverable unavailable UI instead of falling back to inventory.
                appRoute = route
            }
            DEST_FILES, DEST_AUDIT, DEST_SETTINGS -> appRoute = route
            null -> Unit
        }
    }

    private suspend fun routeTerminal(route: DeepLinkRoute) {
        val targetId = DeepLinkParser.terminalServerId(route)
        if (targetId == null) {
            val candidates = DeepLinkParser.terminalChooserServers(route, repository.servers.first())
            if (candidates.isEmpty()) {
                hostMessage = "Node unavailable. Choose a node from the SSH screen."
                appRoute = DeepLinkRoute(DEST_TERMINAL)
            } else {
                terminalChooserIds = candidates.map { it.id }
            }
            return
        }
        lifecycleScope.launch {
            val server = repository.getServerById(targetId)
            if (server == null) {
                hostMessage = "Node unavailable. It may have been deleted; choose another node."
                appRoute = route.copy(serverId = targetId)
                return@launch
            }
            val affectedTab = DeepLinkParser.existingTab(route, sessionManager.tabs.value)
            if ((route.tabId ?: route.tabIds.singleOrNull()) != null && affectedTab == null) {
                hostMessage = "That SSH tab is no longer active. Open the node to reconnect explicitly."
                appRoute = DeepLinkRoute(DEST_SERVER, serverId = server.id)
                return@launch
            }
            affectedTab?.let { sessionManager.selectTab(it.tabId) }
            appRoute = route.copy(serverId = server.id)
        }
    }

    private fun wake(server: Server) {
        wakeChooserVisible = false
        lifecycleScope.launch {
            val current = repository.getServerById(server.id)
            if (current == null) {
                hostMessage = "Node unavailable. Choose another wake target."
                return@launch
            }
            if (repository.preferences.first().safeReadOnlyMode) {
                controller.recordBlockedAction(
                    current,
                    AuditCategory.POWER,
                    "Quick Settings Wake-on-LAN",
                    "wol ${current.macAddress}",
                    "Safe Read-Only Mode is active",
                    TriggerSource.QUICK_TILE,
                )
                WidgetNotifier.actionOutcome(this@MainActivity, current, "Wake blocked", false, "Safe Read-Only Mode is active")
                return@launch
            }
            val result = controller.sendWakeOnLan(current, TriggerSource.QUICK_TILE)
            WidgetNotifier.actionOutcome(
                this@MainActivity,
                current,
                "Wake ${current.name.substringBefore('.')}",
                result.isSuccess,
                result.exceptionOrNull()?.message ?: "Magic packet sent",
            )
        }
    }

    private fun resumeRecovery() {
        recoveryVisible = false
        lifecycleScope.launch {
            workScheduler.resumeRecovery()
            hostMessage = "Stopped failure streaks cleared and desired schedules re-armed."
        }
    }

    private fun resumeSchedule(snippetId: String) {
        lifecycleScope.launch {
            val resumed = workScheduler.resumeSnippet(snippetId)
            hostMessage = if (resumed) {
                "Runbook schedule resumed."
            } else {
                "This runbook schedule cannot be resumed. It may require confirmation or already be active."
            }
        }
    }

    private fun retryBackgroundRefresh() {
        lifecycleScope.launch {
            val preferences = repository.preferences.first()
            TelemetryRefreshWorker.schedulePeriodic(this@MainActivity, preferences.pausePollingOnMetered, preferences.globalPollIntervalSec)
            TelemetryRefreshWorker.enqueueManualPoll(this@MainActivity)
            hostMessage = "Background refresh re-armed; an immediate poll was requested."
        }
    }

    private fun openNotificationSettings() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
            )
        }.onFailure { hostMessage = "Open Android Settings → Apps → GRack → Notifications to enable alerts." }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val route = appRoute
        outState.putString(STATE_DEST, route?.destination)
        outState.putString(STATE_SERVER_ID, route?.serverId)
        outState.putString(STATE_TAB_ID, route?.tabId)
        outState.putString(STATE_QUERY, route?.query)
        outState.putLong(STATE_DEEP_LINK_REQUEST_ID, deepLinkRequestId)
        outState.putBoolean(STATE_DEEP_LINK_CONSUMED, deepLinkConsumed)
        // Pending container/action commands are deliberately not persisted in saved state.
        outState.putString(STATE_FEEDBACK, hostMessage)
        outState.putBoolean(STATE_WAKE_CHOOSER, wakeChooserVisible)
        outState.putStringArrayList(STATE_TERMINAL_CHOOSER, terminalChooserIds?.let { ArrayList(it) })
        outState.putBoolean(STATE_RECOVERY, recoveryVisible)
    }

    private fun restoreState(state: Bundle) {
        deepLinkRequestId = state.getLong(STATE_DEEP_LINK_REQUEST_ID, 0L)
        deepLinkConsumed = state.getBoolean(STATE_DEEP_LINK_CONSUMED, false)
        val destination = state.getString(STATE_DEST)
        val route = if (deepLinkConsumed) null else destination?.let {
            DeepLinkRoute(
                destination = it,
                serverId = state.getString(STATE_SERVER_ID),
                tabId = state.getString(STATE_TAB_ID),
                query = state.getString(STATE_QUERY),
            )
        }
        hostMessage = state.getString(STATE_FEEDBACK)
        wakeChooserVisible = state.getBoolean(STATE_WAKE_CHOOSER, false)
        terminalChooserIds = state.getStringArrayList(STATE_TERMINAL_CHOOSER)
        recoveryVisible = state.getBoolean(STATE_RECOVERY, false)
        // Revalidate saved identities against current rows/tabs before exposing them to shared
        // navigation; a deleted terminal target must never hit its legacy first-node fallback.
        route?.let(::handleRoute)
    }

    companion object {
        const val DEST_SERVER = "server"
        const val DEST_FILES = "files"
        const val DEST_TERMINAL = "terminal"
        const val DEST_AUDIT = "audit"
        const val DEST_SETTINGS = "settings"
        const val DEST_WAKE = "wake"
        const val EXTRA_DEST = "glassrack_dest"
        const val EXTRA_SERVER_ID = "glassrack_server_id"
        const val EXTRA_TAB_ID = "glassrack_tab_id"
        const val EXTRA_SERVER_IDS = "glassrack_server_ids"
        const val EXTRA_TAB_IDS = "glassrack_tab_ids"
        const val EXTRA_QUERY = "glassrack_query"
        const val EXTRA_PENDING_CONTAINER = "glassrack_pending_container"
        const val EXTRA_PENDING_ACTION = "glassrack_pending_action"
        const val EXTRA_ACTION = "glassrack_action"
        const val EXTRA_FEEDBACK = "glassrack_feedback"
        const val ACTION_RESUME_SCHEDULES = "glassrack_resume_schedules"
        const val ACTION_RETRY_BACKGROUND_REFRESH = "glassrack_retry_background_refresh"
        private const val PREFERENCES = "glassrack_main"
        private const val KEY_NOTIFICATION_PERMISSION_REQUESTED = "notification_permission_requested"
        private val ROUTE_EXTRAS = listOf(
            EXTRA_DEST, EXTRA_SERVER_ID, EXTRA_TAB_ID, EXTRA_SERVER_IDS, EXTRA_TAB_IDS,
            EXTRA_QUERY, EXTRA_PENDING_CONTAINER, EXTRA_PENDING_ACTION, EXTRA_ACTION, EXTRA_FEEDBACK,
        )
        private const val STATE_DEST = "route_dest"
        private const val STATE_SERVER_ID = "route_server"
        private const val STATE_TAB_ID = "route_tab"
        private const val STATE_QUERY = "route_query"
        private const val STATE_DEEP_LINK_REQUEST_ID = "deep_link_request_id"
        private const val STATE_DEEP_LINK_CONSUMED = "deep_link_consumed"
        private const val STATE_FEEDBACK = "host_feedback"
        private const val STATE_WAKE_CHOOSER = "wake_chooser"
        private const val STATE_TERMINAL_CHOOSER = "terminal_chooser"
        private const val STATE_RECOVERY = "schedule_recovery"
    }
}
