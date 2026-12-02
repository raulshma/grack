package com.raulshma.grack

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.savedstate.serialization.SavedStateConfiguration
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.designsystem.ExpressiveBadgeShape
import com.raulshma.grack.core.designsystem.ExpressiveEmptyState
import com.raulshma.grack.core.designsystem.ExpressiveGroupedItem
import com.raulshma.grack.core.designsystem.ExpressiveSectionHeader
import com.raulshma.grack.core.designsystem.ExpressiveShapeBadge
import com.raulshma.grack.core.designsystem.AmoledPalette
import com.raulshma.grack.core.designsystem.GlassrackTheme
import com.raulshma.grack.core.designsystem.LocalGlassrackDesign
import com.raulshma.grack.core.designsystem.WindowWidths
import com.raulshma.grack.core.designsystem.expressiveGroupItemShape
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.feature.audit.AuditDateRange
import com.raulshma.grack.feature.audit.AuditFilterChip
import com.raulshma.grack.feature.audit.AuditScreen
import com.raulshma.grack.feature.audit.AuditViewModel
import com.raulshma.grack.feature.files.FilesScreen
import com.raulshma.grack.feature.overview.OverviewScreen
import com.raulshma.grack.feature.overview.OverviewViewModel
import com.raulshma.grack.feature.servers.ServersScreen
import com.raulshma.grack.feature.servers.ServersSortOption
import com.raulshma.grack.feature.servers.ServersViewModel
import com.raulshma.grack.feature.servers.WidgetPendingContainerAction
import com.raulshma.grack.feature.servers.serversSortOptionFromStored
import com.raulshma.grack.feature.settings.SettingsScreen
import com.raulshma.grack.feature.settings.SnippetScheduleHealth
import com.raulshma.grack.feature.terminal.TerminalScreen
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import kotlinx.serialization.serializer
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Serializable
sealed interface GlassrackRoute : NavKey {
    @Serializable
    @SerialName("glassrack.overview")
    data object Overview : GlassrackRoute

    @Serializable
    @SerialName("glassrack.servers")
    data class Servers(
        val selectedServerId: String? = null,
    ) : GlassrackRoute

    /**
     * Only the safe node identity belongs in saved navigation state. A command is a one-shot,
     * potentially sensitive execution intent and stays in ordinary memory outside this route.
     */
    /** Files is a first-class destination; only the safe node id is saved, never a remote path. */
    @Serializable
    @SerialName("glassrack.files")
    data class Files(
        val selectedServerId: String? = null,
    ) : GlassrackRoute

    @Serializable
    @SerialName("glassrack.terminal")
    data class Terminal(
        val serverId: String? = null,
    ) : GlassrackRoute

    /**
     * [searchQuery] seeds the audit search field — the last-run row on a runbook and the
     * AUTO update notification deep-link here filtered by node/snippet name.
     */
    @Serializable
    @SerialName("glassrack.audit")
    data class Audit(
        val searchQuery: String? = null,
    ) : GlassrackRoute

    @Serializable
    @SerialName("glassrack.settings")
    data object Settings : GlassrackRoute
}

/** Navigation3 requires an explicit polymorphic module for its open [NavKey] serializer. */
internal val GlassrackRouteSavedStateConfiguration = SavedStateConfiguration {
    serializersModule = SerializersModule {
        polymorphic(NavKey::class) {
            subclass(GlassrackRoute.Overview::class, serializer<GlassrackRoute.Overview>())
            subclass(GlassrackRoute.Servers::class, serializer<GlassrackRoute.Servers>())
            subclass(GlassrackRoute.Files::class, serializer<GlassrackRoute.Files>())
            subclass(GlassrackRoute.Terminal::class, serializer<GlassrackRoute.Terminal>())
            subclass(GlassrackRoute.Audit::class, serializer<GlassrackRoute.Audit>())
            subclass(GlassrackRoute.Settings::class, serializer<GlassrackRoute.Settings>())
        }
    }
}

/**
 * Vertical space kept free above the floating toolbar on phone layouts. Without it the last
 * row of a list and the terminal key dock sit underneath the toolbar and cannot be read or
 * tapped; tablets use a navigation rail and need no clearance.
 *
 * Applied together with [navigationBarsPadding]: the inset keeps content out of the
 * landscape nav bar (which sits on the right and used to cover the last pill of a row),
 * and this extra space keeps the last row clear of the floating toolbar itself.
 */
private val FloatingNavContentClearance = 72.dp

private interface NavDestination {
    val label: String
    val icon: ImageVector
    val route: GlassrackRoute
}

/** The always-available destinations on the floating nav / rail. */
private enum class TopTab(
    override val label: String,
    override val icon: ImageVector,
    override val route: GlassrackRoute,
) : NavDestination {
    OVERVIEW("Rack", Icons.Rounded.Dashboard, GlassrackRoute.Overview),
    SERVERS("Nodes", Icons.Rounded.Dns, GlassrackRoute.Servers(null)),
    TERMINAL("SSH", Icons.Rounded.Terminal, GlassrackRoute.Terminal(null)),
    SETTINGS("Vault", Icons.Rounded.Settings, GlassrackRoute.Settings),
}

/** Secondary destinations live in the expressive navigation drawer, not on the floating nav. */
private enum class DrawerDestination(
    override val label: String,
    override val icon: ImageVector,
    override val route: GlassrackRoute,
) : NavDestination {
    FILES("Files", Icons.Rounded.Folder, GlassrackRoute.Files(null)),
    AUDIT("Audit", Icons.Rounded.History, GlassrackRoute.Audit(null)),
}

private fun topTabFor(route: GlassrackRoute?): TopTab? = when (route) {
    is GlassrackRoute.Overview -> TopTab.OVERVIEW
    is GlassrackRoute.Servers -> TopTab.SERVERS
    is GlassrackRoute.Terminal -> TopTab.TERMINAL
    is GlassrackRoute.Settings -> TopTab.SETTINGS
    else -> null
}

private fun drawerDestinationFor(route: GlassrackRoute?): DrawerDestination? = when (route) {
    is GlassrackRoute.Files -> DrawerDestination.FILES
    is GlassrackRoute.Audit -> DrawerDestination.AUDIT
    else -> null
}

// NavDisplay uses route equality as its entry key, so revisit a destination without duplicating it.
internal fun MutableList<NavKey>.navigateTo(route: GlassrackRoute) {
    val existingIndex = indexOfLast(route::equals)
    if (existingIndex == lastIndex) return
    if (existingIndex >= 0) removeAt(existingIndex)
    add(route)
}

internal fun MutableList<NavKey>.selectServer(serverId: String?) {
    val current = lastOrNull() as? GlassrackRoute
    val route = GlassrackRoute.Servers(selectedServerId = serverId)
    when {
        current == route -> Unit
        serverId == null && current is GlassrackRoute.Servers &&
            current.selectedServerId != null && size > 1 -> removeAt(lastIndex)
        current is GlassrackRoute.Servers && current.selectedServerId != null -> this[lastIndex] = route
        else -> navigateTo(route)
    }
}

/** Files owns its node selection; picking a node replaces the Files entry instead of stacking one. */
internal fun MutableList<NavKey>.selectFilesNode(serverId: String?) {
    val route = GlassrackRoute.Files(selectedServerId = serverId)
    when (val current = lastOrNull()) {
        route -> Unit
        is GlassrackRoute.Files -> this[lastIndex] = route
        else -> navigateTo(route)
    }
}

/** Back exits node detail before it leaves Nodes, and never substitutes another target. */
internal fun MutableList<NavKey>.popForBack(): Boolean {
    val current = lastOrNull() as? GlassrackRoute ?: return false
    if (current is GlassrackRoute.Servers && current.selectedServerId != null) {
        selectServer(null)
        return true
    }
    if (current is GlassrackRoute.Files && size > 1) {
        // One Back leaves Files from any folder depth; node pickers no longer stack entries.
        while (lastOrNull() is GlassrackRoute.Files) removeAt(lastIndex)
        return true
    }
    if (size <= 1) return false
    removeAt(lastIndex)
    return true
}

/** Defaults are not evidence that app lock is disabled; unknown preferences fail closed. */
internal fun canRenderAppContent(
    preferencesLoaded: Boolean,
    biometricAppLock: Boolean,
    authenticated: Boolean,
): Boolean = preferencesLoaded && (!biometricAppLock || authenticated)

/** Some platforms report authentication success without supporting the prompt; never trust that. */
internal suspend fun authenticateIfAvailable(
    canAuthenticate: () -> Boolean,
    authenticate: suspend (String, String) -> Boolean,
): Boolean {
    val available = canAuthenticate()
    return available && authenticate("Unlock GRack", "Verify identity to access your homelab vault")
}

internal enum class NodeTargetStatus { NONE, LOADING, AVAILABLE, UNAVAILABLE }

internal fun nodeTargetStatus(
    serverId: String?,
    servers: List<Server>,
    serversLoaded: Boolean,
): NodeTargetStatus = when {
    serverId == null -> NodeTargetStatus.NONE
    !serversLoaded -> NodeTargetStatus.LOADING
    servers.any { it.id == serverId } -> NodeTargetStatus.AVAILABLE
    else -> NodeTargetStatus.UNAVAILABLE
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalComposeUiApi::class)
@Composable
fun GlassrackApp(
    deepLinkServerId: String? = null,
    deepLinkDestination: String? = null,
    deepLinkRequestId: Long = 0L,
    deepLinkQuery: String? = null,
    deepLinkPendingContainer: String? = null,
    deepLinkPendingAction: String? = null,
    dynamicSeedColor: Color? = null,
    onConsumeDeepLink: () -> Unit = {},
    onDarkThemeChanged: (Boolean) -> Unit = {},
    scheduleHealth: Map<String, SnippetScheduleHealth> = emptyMap(),
    onResumeSchedule: (String) -> Unit = {},
    onClearTerminalHistory: (() -> Unit)? = null,
) {
    val repository: GlassrackRepository = koinInject()
    val controller: HomelabController = koinInject()
    val biometricGate: BiometricGate = koinInject()
    val loadedPreferences by repository.preferences.collectAsState(initial = null)
    val loadedServers by repository.servers.collectAsState(initial = null)
    val prefs = loadedPreferences ?: UserPreferences()
    val servers = loadedServers.orEmpty()
    val preferencesLoaded = loadedPreferences != null
    val serversLoaded = loadedServers != null
    val scope = rememberCoroutineScope()

    // Authentication and every execution intent are deliberately memory-only.
    var unlocked by remember { mutableStateOf(false) }
    var authenticationInProgress by remember { mutableStateOf(false) }
    var authenticationUnavailable by remember { mutableStateOf(false) }
    var previousLockEnabled by remember { mutableStateOf<Boolean?>(null) }
    var fabMenuOpen by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    var quickAction by remember { mutableStateOf<QuickAction?>(null) }
    var lastQuickSshServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var lastWakeServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingAddNode by remember { mutableStateOf(false) }
    var pendingTermServerId by remember { mutableStateOf<String?>(null) }
    var pendingTermCmd by remember { mutableStateOf<String?>(null) }
    // Node action launcher -> Updates sheet focus. Memory-only: no execution intent is saved.
    var pendingUpdatesFocusServerId by remember { mutableStateOf<String?>(null) }
    // Destructive widget tap (Phase 8): one typed staged intent, resolved by the node-detail dialog.
    var stagedWidgetAction by remember { mutableStateOf<WidgetPendingContainerAction?>(null) }

    val backStack = rememberNavBackStack(
        configuration = GlassrackRouteSavedStateConfiguration,
        elements = arrayOf(GlassrackRoute.Overview),
    )
    // One holder shared by the rail and bottom-bar layouts keeps entry state across resize too.
    val navEntryDecorator = rememberSaveableStateHolderNavEntryDecorator<NavKey>()

    val systemDark = isSystemInDarkTheme()
    val effectiveDark = prefs.darkModeOverride ?: systemDark
    LaunchedEffect(effectiveDark) {
        onDarkThemeChanged(effectiveDark)
    }

    suspend fun requestUnlock() {
        if (!preferencesLoaded || !prefs.biometricAppLock || unlocked || authenticationInProgress) return
        authenticationInProgress = true
        authenticationUnavailable = false
        try {
            val available = biometricGate.canAuthenticate()
            unlocked = authenticateIfAvailable(
                canAuthenticate = { available && biometricGate.canAuthenticate() },
                authenticate = biometricGate::authenticate,
            )
            authenticationUnavailable = !available
        } finally {
            authenticationInProgress = false
        }
    }

    LaunchedEffect(preferencesLoaded, prefs.biometricAppLock) {
        if (!preferencesLoaded) return@LaunchedEffect
        if (!prefs.biometricAppLock) {
            unlocked = true
            authenticationUnavailable = false
        } else {
            if (previousLockEnabled != true) {
                unlocked = false
                authenticationUnavailable = false
            }
            if (!unlocked) requestUnlock()
        }
        previousLockEnabled = prefs.biometricAppLock
    }

    LaunchedEffect(
        deepLinkRequestId,
        deepLinkDestination,
        deepLinkServerId,
        deepLinkQuery,
        deepLinkPendingContainer,
        deepLinkPendingAction,
        serversLoaded,
    ) {
        when (deepLinkDestination) {
            "terminal" -> {
                val status = nodeTargetStatus(deepLinkServerId, servers, serversLoaded)
                if (status == NodeTargetStatus.LOADING) return@LaunchedEffect
                // A missing target remains visible as an unavailable route, never a first-node fallback.
                pendingTermServerId = deepLinkServerId.takeIf { status == NodeTargetStatus.AVAILABLE }
                pendingTermCmd = null
                backStack.navigateTo(GlassrackRoute.Terminal(deepLinkServerId))
                onConsumeDeepLink()
            }
            "server" -> {
                val status = nodeTargetStatus(deepLinkServerId, servers, serversLoaded)
                if (status == NodeTargetStatus.LOADING) return@LaunchedEffect
                if (status != NodeTargetStatus.AVAILABLE) {
                    stagedWidgetAction = null
                } else {
                    if (deepLinkServerId != null && backStack.singleOrNull() == GlassrackRoute.Overview) {
                        backStack[0] = GlassrackRoute.Servers()
                    }
                    // A destructive widget tap is staged only for a node that still exists,
                    // and only when the action name resolves to a real ContainerAction.
                    val pendingContainer = deepLinkPendingContainer
                    val pendingAction = deepLinkPendingAction
                    stagedWidgetAction = if (pendingContainer != null && pendingAction != null && deepLinkServerId != null) {
                        runCatching { ContainerAction.valueOf(pendingAction) }.getOrNull()?.let {
                            WidgetPendingContainerAction(deepLinkServerId, pendingContainer, it)
                        }
                    } else {
                        null
                    }
                }
                backStack.navigateTo(GlassrackRoute.Servers(deepLinkServerId))
                onConsumeDeepLink()
            }
            "files" -> {
                // A missing target stays visible as an unavailable Files route, never a fallback.
                backStack.navigateTo(GlassrackRoute.Files(deepLinkServerId))
                onConsumeDeepLink()
            }
            "audit" -> {
                backStack.navigateTo(GlassrackRoute.Audit(searchQuery = deepLinkQuery))
                onConsumeDeepLink()
            }
            "settings" -> {
                backStack.navigateTo(GlassrackRoute.Settings)
                onConsumeDeepLink()
            }
            null -> Unit
            else -> onConsumeDeepLink()
        }
    }

    // If a staged action's node disappears while the app is alive, drop only that action;
    // the route remains available for explicit recovery.
    LaunchedEffect(serversLoaded, servers, stagedWidgetAction) {
        val staged = stagedWidgetAction
        if (serversLoaded && staged != null && servers.none { it.id == staged.serverId }) {
            stagedWidgetAction = null
        }
    }

    LaunchedEffect(serversLoaded, servers, lastQuickSshServerId) {
        if (serversLoaded && lastQuickSshServerId != null && servers.none { it.id == lastQuickSshServerId }) {
            lastQuickSshServerId = null
        }
    }
    LaunchedEffect(serversLoaded, servers, lastWakeServerId) {
        val eligible = servers.filter { it.macAddress.isNotBlank() }
        if (serversLoaded && lastWakeServerId != null && eligible.none { it.id == lastWakeServerId }) {
            lastWakeServerId = null
        }
    }

    fun navigateTop(tab: TopTab) {
        fabMenuOpen = false
        quickAction = null
        val current = backStack.lastOrNull() as? GlassrackRoute
        if (topTabFor(current) == tab) {
            if (tab == TopTab.SERVERS) backStack.selectServer(null)
            return
        }
        backStack.navigateTo(tab.route)
    }

    fun openDrawer() {
        fabMenuOpen = false
        quickAction = null
        scope.launch { drawerState.open() }
    }

    fun navigateDrawer(destination: DrawerDestination) {
        fabMenuOpen = false
        quickAction = null
        scope.launch { drawerState.close() }
        val current = backStack.lastOrNull() as? GlassrackRoute
        if (current == destination.route) {
            if (destination == DrawerDestination.FILES) backStack.selectFilesNode(null)
            return
        }
        backStack.navigateTo(destination.route)
    }

    fun openTerminal(serverId: String?, command: String?) {
        fabMenuOpen = false
        quickAction = null
        pendingTermServerId = serverId
        pendingTermCmd = command
        backStack.navigateTo(GlassrackRoute.Terminal(serverId))
    }

    fun openAddNodeSheet() {
        fabMenuOpen = false
        pendingAddNode = true
        backStack.navigateTo(GlassrackRoute.Servers())
    }

    GlassrackTheme(
        preferences = prefs,
        dynamicSeedOverride = dynamicSeedColor,
    ) {
        val rootBackground = if (LocalGlassrackDesign.current.isAmoled) {
            AmoledPalette.Background
        } else {
            MaterialTheme.colorScheme.background
        }
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = rootBackground,
        ) {
            if (!preferencesLoaded) {
                VaultLoadingGate()
            } else if (prefs.biometricAppLock && !unlocked) {
                BiometricLockGate(
                    onUnlock = { scope.launch { requestUnlock() } },
                    unavailable = authenticationUnavailable,
                    inProgress = authenticationInProgress,
                )
            } else {
                val motionScheme = MaterialTheme.motionScheme
                val spatialSpec = motionScheme.defaultSpatialSpec<IntOffset>()
                val fastSpatialSpec = motionScheme.fastSpatialSpec<IntOffset>()
                val effectsSpec = motionScheme.defaultEffectsSpec<Float>()
                val fastEffectsSpec = motionScheme.fastEffectsSpec<Float>()

                val current = backStack.lastOrNull() as? GlassrackRoute ?: GlassrackRoute.Overview
                val activeTopTab = topTabFor(current)
                val activeDrawerDestination = drawerDestinationFor(current)
                val showFloatingNav = current !is GlassrackRoute.Files

                LaunchedEffect(showFloatingNav) {
                    if (!showFloatingNav) fabMenuOpen = false
                }

                ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = !fabMenuOpen,
                    drawerContent = {
                        GlassrackDrawerSheet(
                            selected = activeDrawerDestination,
                            onDestinationClick = { destination -> navigateDrawer(destination) },
                            onClose = { scope.launch { drawerState.close() } },
                        )
                    },
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(rootBackground),
                    ) {
                        val isExpanded = maxWidth >= WindowWidths.navigationRail

                        if (isExpanded) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                NavigationRail(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                    header = {
                                        FloatingActionButton(
                                            onClick = { fabMenuOpen = !fabMenuOpen },
                                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                        ) {
                                            MorphingFabIcon(fabMenuOpen = fabMenuOpen)
                                        }
                                    },
                                ) {
                                    TopTab.entries.forEach { tab ->
                                        val selected = tab == activeTopTab
                                        NavigationRailItem(
                                            selected = selected,
                                            onClick = { navigateTop(tab) },
                                            icon = {
                                                Icon(
                                                    imageVector = tab.icon,
                                                    contentDescription = tab.label,
                                                )
                                            },
                                            label = {
                                                Text(
                                                    text = tab.label,
                                                    style = MaterialTheme.typography.labelMedium,
                                                )
                                            },
                                            alwaysShowLabel = true,
                                            colors = NavigationRailItemDefaults.colors(
                                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                                selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            ),
                                        )
                                    }
                                }

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .statusBarsPadding(),
                                ) {
                                    GlassrackNavDisplay(
                                        onOpenDrawer = ::openDrawer,
                                        backStack = backStack,
                                        entryDecorator = navEntryDecorator,
                                        servers = servers,
                                        serversLoaded = serversLoaded,
                                        onOpenNodes = { backStack.navigateTo(GlassrackRoute.Servers()) },
                                        onChooseTerminalNode = {
                                            pendingTermServerId = null
                                            pendingTermCmd = null
                                            backStack.navigateTo(GlassrackRoute.Terminal())
                                        },
                                        quickActionsOpen = fabMenuOpen,
                                        onDismissQuickActions = { fabMenuOpen = false },
                                        onOpenTerminal = ::openTerminal,
                                        onAddNode = ::openAddNodeSheet,
                                        onConsumedPendingTerminal = {
                                            pendingTermServerId = null
                                            pendingTermCmd = null
                                        },
                                        pendingTermServerId = pendingTermServerId,
                                        pendingTermCmd = pendingTermCmd,
                                        pendingAddNode = pendingAddNode,
                                        onConsumedOpenAddSheet = { pendingAddNode = false },
                                        pendingWidgetAction = stagedWidgetAction,
                                        onConsumePendingWidgetAction = {
                                            stagedWidgetAction = null
                                        },
                                        pendingUpdatesFocusServerId = pendingUpdatesFocusServerId,
                                        onConsumeUpdatesFocus = { pendingUpdatesFocusServerId = null },
                                        onOpenNodeFiles = { id -> backStack.navigateTo(GlassrackRoute.Files(selectedServerId = id)) },
                                        onOpenNodeUpdates = { id ->
                                            pendingUpdatesFocusServerId = id
                                            backStack.navigateTo(GlassrackRoute.Overview)
                                        },
                                        onOpenNodeAudit = { name ->
                                            backStack.navigateTo(GlassrackRoute.Audit(searchQuery = name))
                                        },
                                        scheduleHealth = scheduleHealth,
                                        onResumeSchedule = onResumeSchedule,
                                        onClearTerminalHistory = onClearTerminalHistory,
                                        onQuickSsh = {
                                            pendingTermServerId = null
                                            pendingTermCmd = null
                                            quickAction = QuickAction.SSH
                                        },
                                    )

                                    SpeedDialScrim(
                                        visible = fabMenuOpen,
                                        onDismiss = { fabMenuOpen = false },
                                    )

                                    androidx.compose.animation.AnimatedVisibility(
                                        visible = fabMenuOpen,
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(start = 16.dp, top = 16.dp),
                                        enter = fadeIn(animationSpec = effectsSpec) +
                                            slideInVertically(animationSpec = fastSpatialSpec) { -it / 3 },
                                        exit = fadeOut(animationSpec = fastEffectsSpec) +
                                            slideOutVertically(animationSpec = fastSpatialSpec) { -it / 3 },
                                    ) {
                                        SpeedDialActionsColumn(
                                            onOpenWake = {
                                                fabMenuOpen = false
                                                quickAction = QuickAction.WAKE
                                            },
                                            onOpenQuickSsh = {
                                                fabMenuOpen = false
                                                quickAction = QuickAction.SSH
                                            },
                                            onAddNode = ::openAddNodeSheet,
                                            horizontalAlignment = Alignment.Start,
                                        )
                                    }
                                }
                            }
                        } else {
                            val textMeasurer = rememberTextMeasurer()
                            val density = LocalDensity.current
                            val labelStyle = MaterialTheme.typography.labelLarge
                            val widestSelectedTabWidth = TopTab.entries.maxOf { tab ->
                                val labelWidth = with(density) {
                                    textMeasurer.measure(
                                        text = AnnotatedString(tab.label),
                                        style = labelStyle,
                                        softWrap = false,
                                        maxLines = 1,
                                    ).size.width.toDp()
                                }
                                20.dp + 6.dp + labelWidth + 24.dp
                            }
                            // Clickable Surface keeps unselected pills at the 48dp minimum touch target.
                            val toolbarContentWidth = 48.dp * (TopTab.entries.size - 1) + widestSelectedTabWidth

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .statusBarsPadding()
                                    // Landscape puts the nav bar on the right: without this inset
                                    // it covered the last pill of a row (e.g. "Hidden off" in Files).
                                    .navigationBarsPadding(),
                            ) {
                                // The floating toolbar is an overlay: reserve its height so the last
                                // row of every screen (and the terminal key dock) can scroll clear of it.
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .padding(bottom = if (showFloatingNav) FloatingNavContentClearance else 0.dp),
                                ) {
                                    GlassrackNavDisplay(
                                        onOpenDrawer = ::openDrawer,
                                        backStack = backStack,
                                        entryDecorator = navEntryDecorator,
                                        servers = servers,
                                        serversLoaded = serversLoaded,
                                        onOpenNodes = { backStack.navigateTo(GlassrackRoute.Servers()) },
                                        onChooseTerminalNode = {
                                            pendingTermServerId = null
                                            pendingTermCmd = null
                                            backStack.navigateTo(GlassrackRoute.Terminal())
                                        },
                                        quickActionsOpen = fabMenuOpen,
                                        onDismissQuickActions = { fabMenuOpen = false },
                                        onOpenTerminal = ::openTerminal,
                                        onAddNode = ::openAddNodeSheet,
                                        onConsumedPendingTerminal = {
                                            pendingTermServerId = null
                                            pendingTermCmd = null
                                        },
                                        pendingTermServerId = pendingTermServerId,
                                        pendingTermCmd = pendingTermCmd,
                                        pendingAddNode = pendingAddNode,
                                        onConsumedOpenAddSheet = { pendingAddNode = false },
                                        pendingWidgetAction = stagedWidgetAction,
                                        onConsumePendingWidgetAction = {
                                            stagedWidgetAction = null
                                        },
                                        pendingUpdatesFocusServerId = pendingUpdatesFocusServerId,
                                        onConsumeUpdatesFocus = { pendingUpdatesFocusServerId = null },
                                        onOpenNodeFiles = { id -> backStack.navigateTo(GlassrackRoute.Files(selectedServerId = id)) },
                                        onOpenNodeUpdates = { id ->
                                            pendingUpdatesFocusServerId = id
                                            backStack.navigateTo(GlassrackRoute.Overview)
                                        },
                                        onOpenNodeAudit = { name ->
                                            backStack.navigateTo(GlassrackRoute.Audit(searchQuery = name))
                                        },
                                        scheduleHealth = scheduleHealth,
                                        onResumeSchedule = onResumeSchedule,
                                        onClearTerminalHistory = onClearTerminalHistory,
                                        onQuickSsh = {
                                            pendingTermServerId = null
                                            pendingTermCmd = null
                                            quickAction = QuickAction.SSH
                                        },
                                    )
                                }

                                if (showFloatingNav) {
                                    SpeedDialScrim(
                                        visible = fabMenuOpen,
                                        onDismiss = { fabMenuOpen = false },
                                    )

                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .navigationBarsPadding()
                                            .padding(horizontal = 16.dp)
                                            .fillMaxWidth(),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        AnimatedVisibility(
                                            visible = fabMenuOpen,
                                            modifier = Modifier.align(Alignment.End),
                                            enter = fadeIn(animationSpec = effectsSpec) +
                                                slideInVertically(animationSpec = spatialSpec) { it / 3 },
                                            exit = fadeOut(animationSpec = fastEffectsSpec) +
                                                slideOutVertically(animationSpec = spatialSpec) { it / 3 },
                                        ) {
                                            SpeedDialActionsColumn(
                                                onOpenWake = {
                                                    fabMenuOpen = false
                                                    quickAction = QuickAction.WAKE
                                                },
                                                onOpenQuickSsh = {
                                                    fabMenuOpen = false
                                                    quickAction = QuickAction.SSH
                                                },
                                                onAddNode = ::openAddNodeSheet,
                                                horizontalAlignment = Alignment.End,
                                                modifier = Modifier.padding(bottom = 12.dp),
                                            )
                                        }

                                        HorizontalFloatingToolbar(
                                            expanded = true,
                                            shape = RoundedCornerShape(32.dp),
                                            expandedShadowElevation = 6.dp,
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
                                                toolbarContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            ),
                                            floatingActionButton = {
                                                FloatingToolbarDefaults.VibrantFloatingActionButton(
                                                    onClick = { fabMenuOpen = !fabMenuOpen },
                                                ) {
                                                    MorphingFabIcon(fabMenuOpen = fabMenuOpen)
                                                }
                                            },
                                        ) {
                                            Row(
                                                modifier = Modifier.width(toolbarContentWidth),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                TopTab.entries.forEach { tab ->
                                                    FloatingToolbarTabPill(
                                                        tab = tab,
                                                        selected = tab == activeTopTab,
                                                        onClick = { navigateTop(tab) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    // Register drawer BackHandler after NavDisplay so an open drawer always closes first.
                    BackHandler(enabled = drawerState.isOpen) {
                        scope.launch { drawerState.close() }
                    }
                }

                quickAction?.let { action ->
                    QuickActionPickerSheet(
                        action = action,
                        servers = servers,
                        serversLoaded = serversLoaded,
                        lastSshServerId = lastQuickSshServerId,
                        lastWakeServerId = lastWakeServerId,
                        onDismiss = { quickAction = null },
                        onOpenNodes = {
                            quickAction = null
                            backStack.navigateTo(GlassrackRoute.Servers())
                        },
                        onAddNode = {
                            quickAction = null
                            openAddNodeSheet()
                        },
                        onChooseSsh = { serverId ->
                            lastQuickSshServerId = serverId
                            openTerminal(serverId, null)
                        },
                        onChooseWake = { target ->
                            lastWakeServerId = target.id
                            quickAction = null
                            scope.launch { controller.sendWakeOnLan(target) }
                        },
                    )
                }
            }
        }
    }
}

private enum class QuickAction { SSH, WAKE }

/** Bridge the existing node search/tag/sort ViewModel state through safe saveable identities. */
@Composable
private fun RestorableServersScreen(
    selectedServerId: String?,
    onSelectServer: (String?) -> Unit,
    onOpenTerminal: (String, String?) -> Unit,
    onOpenFiles: (String) -> Unit,
    onOpenUpdates: (String) -> Unit,
    onOpenAudit: (String) -> Unit,
    initialOpenAddSheet: Boolean,
    onConsumedOpenAddSheet: () -> Unit,
    pendingWidgetContainerAction: WidgetPendingContainerAction?,
    onConsumePendingWidgetAction: () -> Unit,
    onOpenDrawer: () -> Unit,
) {
    val viewModel: ServersViewModel = koinViewModel()
    val state by viewModel.uiState.collectAsState()
    var restoredQuery by rememberSaveable { mutableStateOf("") }
    var restoredTag by rememberSaveable { mutableStateOf("All") }
    // Phase E: persisted as the option name (a plain String saveable), parsed leniently so
    // states saved before the sort control existed — or before an enum rename — restore as
    // Custom instead of crashing.
    var restoredSort by rememberSaveable { mutableStateOf(ServersSortOption.CUSTOM.name) }
    var restorationReady by remember { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.setSearch(restoredQuery)
        viewModel.setSelectedTag(restoredTag)
        viewModel.setSortOption(serversSortOptionFromStored(restoredSort))
    }
    LaunchedEffect(state.searchQuery, state.selectedTag, state.sortOption, restorationReady) {
        if (!restorationReady) {
            if (state.searchQuery == restoredQuery &&
                state.selectedTag == restoredTag &&
                state.sortOption == serversSortOptionFromStored(restoredSort)
            ) {
                restorationReady = true
            }
        } else {
            restoredQuery = state.searchQuery
            restoredTag = state.selectedTag
            restoredSort = state.sortOption.name
        }
    }

    ServersScreen(
        selectedServerId = selectedServerId,
        onSelectServer = onSelectServer,
        onOpenTerminal = onOpenTerminal,
        onOpenFiles = onOpenFiles,
        onOpenUpdates = onOpenUpdates,
        onOpenAudit = onOpenAudit,
        initialOpenAddSheet = initialOpenAddSheet,
        onConsumedOpenAddSheet = onConsumedOpenAddSheet,
        pendingWidgetContainerAction = pendingWidgetContainerAction,
        onConsumePendingWidgetAction = onConsumePendingWidgetAction,
        onOpenDrawer = onOpenDrawer,
        viewModel = viewModel,
    )
}

/**
 * Overview owns dashboard content; this bridge only restores the safe selection identity.
 * Live runtime/session data remains owned by the existing ViewModel.
 */
@Composable
private fun RestorableOverviewScreen(
    onOpenServerDetail: (String) -> Unit,
    onOpenTerminal: (String) -> Unit,
    onQuickSsh: () -> Unit,
    onAddNode: () -> Unit,
    onOpenAudit: (String) -> Unit,
    onOpenDrawer: () -> Unit,
    focusUpdatesServerId: String? = null,
    onConsumeUpdatesFocus: () -> Unit = {},
) {
    val viewModel: OverviewViewModel = koinViewModel()
    val state by viewModel.uiState.collectAsState()
    var restoredDashboardId by rememberSaveable { mutableStateOf<String?>(null) }
    var restorationReady by remember { mutableStateOf(false) }

    LaunchedEffect(state.dashboards, state.selectedDashboardId, restorationReady) {
        if (state.dashboards.isEmpty()) return@LaunchedEffect
        if (!restorationReady) {
            val target = restoredDashboardId?.takeIf { id -> state.dashboards.any { it.id == id } }
                ?: state.selectedDashboardId
            restoredDashboardId = target
            if (state.selectedDashboardId == target) {
                restorationReady = true
            } else {
                viewModel.selectDashboard(target)
            }
        } else {
            restoredDashboardId = state.selectedDashboardId
        }
    }

    OverviewScreen(
        onOpenServerDetail = onOpenServerDetail,
        onOpenTerminal = onOpenTerminal,
        onQuickSsh = onQuickSsh,
        onAddNode = onAddNode,
        onOpenAudit = onOpenAudit,
        onOpenDrawer = onOpenDrawer,
        focusUpdatesServerId = focusUpdatesServerId,
        onConsumeUpdatesFocus = onConsumeUpdatesFocus,
        viewModel = viewModel,
    )
}

/** Persist only the query, named filter, and date range; audit verification/export state stays transient. */
@Composable
private fun RestorableAuditScreen(
    initialSearchQuery: String?,
    onOpenDrawer: () -> Unit,
) {
    val viewModel: AuditViewModel = koinViewModel()
    val state by viewModel.uiState.collectAsState()
    var restoredQuery by rememberSaveable { mutableStateOf(initialSearchQuery.orEmpty()) }
    var restoredFilterName by rememberSaveable { mutableStateOf(AuditFilterChip.ALL.name) }
    var restoredRangeName by rememberSaveable { mutableStateOf(AuditDateRange.ANY.name) }
    val restoredFilter = remember(restoredFilterName) {
        runCatching { AuditFilterChip.valueOf(restoredFilterName) }.getOrDefault(AuditFilterChip.ALL)
    }
    val restoredRange = remember(restoredRangeName) {
        runCatching { AuditDateRange.valueOf(restoredRangeName) }.getOrDefault(AuditDateRange.ANY)
    }
    var restorationReady by remember { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.setSearch(restoredQuery)
        viewModel.setFilter(restoredFilter)
        viewModel.setRange(restoredRange)
    }
    LaunchedEffect(state.searchQuery, state.selectedFilter, state.selectedRange, restorationReady) {
        if (!restorationReady) {
            if (state.searchQuery == restoredQuery &&
                state.selectedFilter == restoredFilter &&
                state.selectedRange == restoredRange
            ) {
                restorationReady = true
            }
        } else {
            restoredQuery = state.searchQuery
            restoredFilterName = state.selectedFilter.name
            restoredRangeName = state.selectedRange.name
        }
    }

    AuditScreen(
        initialSearchQuery = null,
        onOpenDrawer = onOpenDrawer,
        viewModel = viewModel,
    )
}

@Composable
private fun NodeLoadingScreen() {
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator()
            Text(
                text = "Loading nodes…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun NodeUnavailableScreen(
    onBack: () -> Unit,
    onOpenNodes: () -> Unit,
    onChooseAnother: (() -> Unit)? = null,
    chooseAnotherLabel: String? = null,
) {
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ExpressiveEmptyState(
                icon = Icons.Rounded.CloudOff,
                title = "Node unavailable",
                description = "This node was deleted or is no longer available. Choose another node " +
                    "or return to the node list without losing your place.",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onBack) { Text("Go Back") }
                TextButton(onClick = onOpenNodes) { Text("Open Nodes") }
            }
            if (onChooseAnother != null && chooseAnotherLabel != null) {
                Button(onClick = onChooseAnother) { Text(chooseAnotherLabel) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun QuickActionPickerSheet(
    action: QuickAction,
    servers: List<Server>,
    serversLoaded: Boolean,
    lastSshServerId: String?,
    lastWakeServerId: String?,
    onDismiss: () -> Unit,
    onOpenNodes: () -> Unit,
    onAddNode: () -> Unit,
    onChooseSsh: (String) -> Unit,
    onChooseWake: (Server) -> Unit,
) {
    val eligible = remember(servers, action) {
        if (action == QuickAction.SSH) servers else servers.filter { it.macAddress.isNotBlank() }
    }
    val lastSelectedId = if (action == QuickAction.SSH) lastSshServerId else lastWakeServerId
    val isWake = action == QuickAction.WAKE

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (isWake) "Choose Wake Target" else "Choose SSH Node",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = if (isWake) {
                        "Select a node with a configured MAC address. GRack never chooses the first node for you."
                    } else {
                        "Select the node to open in SSH. Your last explicit choice is marked when it is still available."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                !serversLoaded -> Box(
                    modifier = Modifier.fillMaxWidth().height(160.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }
                eligible.isEmpty() -> ExpressiveEmptyState(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    icon = if (isWake) Icons.Rounded.Bolt else Icons.Rounded.Dns,
                    title = if (servers.isEmpty()) "No nodes yet" else "No Wake targets",
                    description = if (servers.isEmpty()) {
                        "Add a node before starting SSH or sending a Wake-on-LAN packet."
                    } else {
                        "Configure a MAC address on at least one node, then choose a Wake target."
                    },
                    actionLabel = if (servers.isEmpty()) "Add Node" else "Manage Nodes",
                    onAction = if (servers.isEmpty()) onAddNode else onOpenNodes,
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    item {
                        ExpressiveSectionHeader(
                            title = if (isWake) "Wake-capable nodes" else "Saved nodes",
                            count = eligible.size,
                        )
                    }
                    itemsIndexed(eligible, key = { _, server -> server.id }) { index, server ->
                        ExpressiveGroupedItem(
                            index = index,
                            count = eligible.size,
                            onClick = {
                                if (isWake) onChooseWake(server) else onChooseSsh(server.id)
                            },
                        ) {
                            Text(
                                text = server.name,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = buildString {
                                    append(server.primaryHost)
                                    if (server.id == lastSelectedId) append(" · Last used")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultLoadingGate() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator()
            Text(
                text = "Opening vault…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun GlassrackNavDisplay(
    backStack: NavBackStack<NavKey>,
    entryDecorator: NavEntryDecorator<NavKey>,
    servers: List<Server>,
    serversLoaded: Boolean,
    onOpenNodes: () -> Unit,
    onChooseTerminalNode: () -> Unit,
    quickActionsOpen: Boolean,
    onDismissQuickActions: () -> Unit,
    onOpenTerminal: (String?, String?) -> Unit,
    onAddNode: () -> Unit,
    onConsumedPendingTerminal: () -> Unit,
    pendingTermServerId: String?,
    pendingTermCmd: String?,
    pendingAddNode: Boolean,
    onConsumedOpenAddSheet: () -> Unit,
    pendingWidgetAction: WidgetPendingContainerAction?,
    onConsumePendingWidgetAction: () -> Unit,
    pendingUpdatesFocusServerId: String?,
    onConsumeUpdatesFocus: () -> Unit,
    onOpenNodeFiles: (String) -> Unit,
    onOpenNodeUpdates: (String) -> Unit,
    onOpenNodeAudit: (String) -> Unit,
    scheduleHealth: Map<String, SnippetScheduleHealth>,
    onResumeSchedule: (String) -> Unit,
    onClearTerminalHistory: (() -> Unit)?,
    onQuickSsh: () -> Unit,
    onOpenDrawer: () -> Unit,
) {
    val motionScheme = MaterialTheme.motionScheme
    val spatialSpec = motionScheme.defaultSpatialSpec<IntOffset>()
    val effectsSpec = motionScheme.defaultEffectsSpec<Float>()
    val fastEffectsSpec = motionScheme.fastEffectsSpec<Float>()

    NavDisplay(
        backStack = backStack,
        onBack = {
            if (quickActionsOpen) onDismissQuickActions() else backStack.popForBack()
        },
        entryDecorators = listOf(entryDecorator),
        transitionSpec = {
            (fadeIn(animationSpec = effectsSpec) +
                slideInHorizontally(animationSpec = spatialSpec) { it / 12 })
                .togetherWith(fadeOut(animationSpec = fastEffectsSpec))
        },
        popTransitionSpec = {
            (fadeIn(animationSpec = effectsSpec) +
                slideInHorizontally(animationSpec = spatialSpec) { -it / 12 })
                .togetherWith(fadeOut(animationSpec = fastEffectsSpec))
        },
        predictivePopTransitionSpec = { _ ->
            (fadeIn(animationSpec = effectsSpec) +
                slideInHorizontally(animationSpec = spatialSpec) { -it / 12 })
                .togetherWith(fadeOut(animationSpec = fastEffectsSpec))
        },
        entryProvider = entryProvider {
            entry<GlassrackRoute.Overview> {
                RestorableOverviewScreen(
                    onOpenServerDetail = { srvId ->
                        backStack.navigateTo(GlassrackRoute.Servers(selectedServerId = srvId))
                    },
                    onOpenTerminal = { srvId -> onOpenTerminal(srvId, null) },
                    onQuickSsh = onQuickSsh,
                    onAddNode = onAddNode,
                    onOpenAudit = { query -> backStack.navigateTo(GlassrackRoute.Audit(searchQuery = query)) },
                    onOpenDrawer = onOpenDrawer,
                    focusUpdatesServerId = pendingUpdatesFocusServerId,
                    onConsumeUpdatesFocus = onConsumeUpdatesFocus,
                )
            }
            entry<GlassrackRoute.Servers> { route ->
                when (nodeTargetStatus(route.selectedServerId, servers, serversLoaded)) {
                    NodeTargetStatus.LOADING -> NodeLoadingScreen()
                    NodeTargetStatus.UNAVAILABLE -> NodeUnavailableScreen(
                        onBack = { backStack.popForBack() },
                        onOpenNodes = onOpenNodes,
                    )
                    NodeTargetStatus.NONE, NodeTargetStatus.AVAILABLE -> RestorableServersScreen(
                        selectedServerId = route.selectedServerId,
                        onSelectServer = backStack::selectServer,
                        onOpenTerminal = onOpenTerminal,
                        onOpenFiles = onOpenNodeFiles,
                        onOpenUpdates = onOpenNodeUpdates,
                        onOpenAudit = onOpenNodeAudit,
                        initialOpenAddSheet = pendingAddNode,
                        onConsumedOpenAddSheet = onConsumedOpenAddSheet,
                        pendingWidgetContainerAction = pendingWidgetAction,
                        onConsumePendingWidgetAction = onConsumePendingWidgetAction,
                        onOpenDrawer = onOpenDrawer,
                    )
                }
            }
            entry<GlassrackRoute.Files> { route ->
                when (nodeTargetStatus(route.selectedServerId, servers, serversLoaded)) {
                    NodeTargetStatus.LOADING -> NodeLoadingScreen()
                    NodeTargetStatus.UNAVAILABLE -> NodeUnavailableScreen(
                        onBack = { backStack.popForBack() },
                        onOpenNodes = onOpenNodes,
                    )
                    NodeTargetStatus.NONE, NodeTargetStatus.AVAILABLE -> FilesScreen(
                        selectedServerId = route.selectedServerId,
                        onSelectServer = backStack::selectFilesNode,
                        onBack = { backStack.popForBack() },
                        onOpenDrawer = onOpenDrawer,
                    )
                }
            }
            entry<GlassrackRoute.Terminal> { route ->
                val targetStatus = nodeTargetStatus(route.serverId, servers, serversLoaded)
                LaunchedEffect(route.serverId, targetStatus) {
                    if (targetStatus == NodeTargetStatus.UNAVAILABLE) onConsumedPendingTerminal()
                }
                when (targetStatus) {
                    NodeTargetStatus.LOADING -> NodeLoadingScreen()
                    NodeTargetStatus.UNAVAILABLE -> NodeUnavailableScreen(
                        onBack = { backStack.popForBack() },
                        onOpenNodes = onOpenNodes,
                        onChooseAnother = onChooseTerminalNode,
                        chooseAnotherLabel = "Choose SSH Node",
                    )
                    NodeTargetStatus.NONE, NodeTargetStatus.AVAILABLE -> TerminalScreen(
                        // Only the matching entry may consume a one-shot launch. Outgoing
                        // animated entries must never replay a command intended for another route.
                        pendingOpenServerId = pendingTermServerId?.takeIf { it == route.serverId },
                        pendingInitialCommand = pendingTermCmd?.takeIf { pendingTermServerId == route.serverId },
                        onConsumedPendingLaunch = onConsumedPendingTerminal,
                        onOpenDrawer = onOpenDrawer,
                    )
                }
            }
            entry<GlassrackRoute.Audit> { route ->
                RestorableAuditScreen(
                    initialSearchQuery = route.searchQuery,
                    onOpenDrawer = onOpenDrawer,
                )
            }
            entry<GlassrackRoute.Settings> {
                SettingsScreen(
                    onOpenAudit = { query ->
                        backStack.navigateTo(GlassrackRoute.Audit(searchQuery = query))
                    },
                    scheduleHealth = scheduleHealth,
                    onResumeSchedule = onResumeSchedule,
                    onClearTerminalHistory = onClearTerminalHistory,
                    onOpenDrawer = onOpenDrawer,
                )
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
    BackHandler(enabled = quickActionsOpen) {
        onDismissQuickActions()
    }
}

@Composable
private fun BiometricLockGate(
    onUnlock: () -> Unit,
    unavailable: Boolean,
    inProgress: Boolean,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ExpressiveShapeBadge(
                shape = ExpressiveBadgeShape.Cookie12Sided,
                size = 84.dp,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                icon = Icons.Rounded.Fingerprint,
                contentDescription = "Vault Locked",
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "GRack Vault Locked",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = if (unavailable) {
                        "Biometric authentication is unavailable. Check device lock and biometric " +
                            "enrollment in system settings, then retry. GRack stays locked until " +
                            "your identity is verified."
                    } else {
                        "Verify your identity to unlock SSH credentials, telemetry, and node controls."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onUnlock,
                enabled = !inProgress,
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Fingerprint,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        inProgress -> "Authenticating…"
                        unavailable -> "Retry Authentication"
                        else -> "Unlock with Biometrics"
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

/**
 * Expressive drawer holding the destinations that no longer fit on the floating nav.
 * Tonal, connected item containers and geometric icon badges follow the same shape language
 * as the rest of the app instead of the flat stock drawer look.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GlassrackDrawerSheet(
    selected: DrawerDestination?,
    onDestinationClick: (DrawerDestination) -> Unit,
    onClose: () -> Unit,
) {
    val isAmoled = LocalGlassrackDesign.current.isAmoled
    val itemCount = DrawerDestination.entries.size
    ModalDrawerSheet(
        drawerShape = RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp),
        drawerContainerColor = if (isAmoled) {
            AmoledPalette.ContainerSurface
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ExpressiveShapeBadge(
                shape = ExpressiveBadgeShape.SoftBurst,
                size = 64.dp,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                icon = Icons.Rounded.Dashboard,
                contentDescription = null,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "GRack",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Homelab control",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalIconButton(
                onClick = onClose,
                shape = CircleShape,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close navigation menu",
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        ExpressiveSectionHeader(
            title = "Destinations",
            count = itemCount,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(8.dp))
        Column(modifier = Modifier.padding(horizontal = 12.dp)) {
            DrawerDestination.entries.forEachIndexed { index, destination ->
                val itemSelected = selected == destination
                NavigationDrawerItem(
                    label = {
                        Text(
                            text = destination.label,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (itemSelected) FontWeight.Bold else FontWeight.Medium,
                        )
                    },
                    icon = {
                        ExpressiveShapeBadge(
                            shape = if (itemSelected) {
                                ExpressiveBadgeShape.Cookie9Sided
                            } else {
                                ExpressiveBadgeShape.Circle
                            },
                            size = 36.dp,
                            containerColor = when {
                                itemSelected -> MaterialTheme.colorScheme.secondary
                                isAmoled -> AmoledPalette.ElevatedSurface
                                else -> MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                            contentColor = if (itemSelected) {
                                MaterialTheme.colorScheme.onSecondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            icon = destination.icon,
                            contentDescription = null,
                        )
                    },
                    selected = itemSelected,
                    onClick = { onDestinationClick(destination) },
                    shape = expressiveGroupItemShape(
                        index = index,
                        count = itemCount,
                        outerRadius = 28.dp,
                        innerRadius = 8.dp,
                    ),
                    colors = NavigationDrawerItemDefaults.colors(
                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        unselectedContainerColor = if (isAmoled) {
                            AmoledPalette.ElevatedSurface
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        selectedTextColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    modifier = Modifier.height(64.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FloatingToolbarTabPill(
    tab: TopTab,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val motionScheme = MaterialTheme.motionScheme
    val effectsSpec = motionScheme.defaultEffectsSpec<Color>()
    val fadeSpec = motionScheme.defaultEffectsSpec<Float>()
    val fastFadeSpec = motionScheme.fastEffectsSpec<Float>()

    val containerColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        animationSpec = effectsSpec,
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = effectsSpec,
    )

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier
            .height(42.dp)
            .animateContentSize(animationSpec = motionScheme.fastSpatialSpec()),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (selected) 12.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = tab.icon,
                contentDescription = tab.label,
                modifier = Modifier.size(20.dp),
            )
            AnimatedVisibility(
                visible = selected,
                enter = fadeIn(animationSpec = fadeSpec) +
                    expandHorizontally(animationSpec = motionScheme.fastSpatialSpec()),
                exit = fadeOut(animationSpec = fastFadeSpec) +
                    shrinkHorizontally(animationSpec = motionScheme.fastSpatialSpec()),
            ) {
                Text(
                    text = tab.label,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 6.dp),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MorphingFabIcon(fabMenuOpen: Boolean) {
    val motionScheme = MaterialTheme.motionScheme
    val rotation by animateFloatAsState(
        targetValue = if (fabMenuOpen) 90f else 0f,
        animationSpec = motionScheme.fastSpatialSpec(),
    )
    Crossfade(
        targetState = fabMenuOpen,
        animationSpec = motionScheme.fastEffectsSpec(),
    ) { isOpen ->
        Icon(
            imageVector = if (isOpen) Icons.Rounded.Close else Icons.Rounded.Add,
            contentDescription = if (isOpen) "Close quick actions" else "Quick actions",
            modifier = Modifier.rotate(if (isOpen) rotation - 90f else rotation),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SpeedDialScrim(
    visible: Boolean,
    onDismiss: () -> Unit,
) {
    val motionScheme = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = motionScheme.defaultEffectsSpec()),
        exit = fadeOut(animationSpec = motionScheme.fastEffectsSpec()),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
    }
}

@Composable
private fun SpeedDialActionsColumn(
    onOpenWake: () -> Unit,
    onOpenQuickSsh: () -> Unit,
    onAddNode: () -> Unit,
    horizontalAlignment: Alignment.Horizontal,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = horizontalAlignment,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SpeedDialPill(
            label = "Wake Node",
            icon = Icons.Rounded.Bolt,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            onClick = onOpenWake,
        )
        SpeedDialPill(
            label = "Quick SSH",
            icon = Icons.Rounded.Terminal,
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            onClick = onOpenQuickSsh,
        )
        SpeedDialPill(
            label = "Add Node",
            icon = Icons.Rounded.Add,
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            onClick = onAddNode,
        )
    }
}

@Composable
private fun SpeedDialPill(
    label: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
