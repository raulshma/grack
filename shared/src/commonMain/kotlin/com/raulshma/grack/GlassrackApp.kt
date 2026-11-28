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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.designsystem.ExpressiveBadgeShape
import com.raulshma.grack.core.designsystem.ExpressiveShapeBadge
import com.raulshma.grack.core.designsystem.GlassrackTheme
import com.raulshma.grack.core.designsystem.WindowWidths
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.feature.audit.AuditScreen
import com.raulshma.grack.feature.overview.OverviewScreen
import com.raulshma.grack.feature.servers.ServersScreen
import com.raulshma.grack.feature.servers.WidgetPendingContainerAction
import com.raulshma.grack.feature.settings.SettingsScreen
import com.raulshma.grack.feature.terminal.TerminalScreen
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

sealed interface GlassrackRoute {
    data object Overview : GlassrackRoute
    data class Servers(
        val selectedServerId: String? = null,
    ) : GlassrackRoute
    data class Terminal(
        val serverId: String? = null,
        val initialCommand: String? = null,
    ) : GlassrackRoute

    /**
     * [searchQuery] seeds the audit search field — the last-run row on a runbook and the
     * AUTO update notification deep-link here filtered by node/snippet name.
     */
    data class Audit(
        val searchQuery: String? = null,
    ) : GlassrackRoute
    data object Settings : GlassrackRoute
}

private enum class TopTab(
    val label: String,
    val icon: ImageVector,
) {
    OVERVIEW("Rack", Icons.Rounded.Dashboard),
    SERVERS("Nodes", Icons.Rounded.Dns),
    TERMINAL("SSH", Icons.Rounded.Terminal),
    AUDIT("Audit", Icons.Rounded.History),
    SETTINGS("Vault", Icons.Rounded.Settings),
}

// NavDisplay uses route equality as its entry key, so revisit a destination without duplicating it.
internal fun MutableList<GlassrackRoute>.navigateTo(route: GlassrackRoute) {
    val existingIndex = indexOfLast(route::equals)
    if (existingIndex == lastIndex) return
    if (existingIndex >= 0) removeAt(existingIndex)
    add(route)
}

internal fun MutableList<GlassrackRoute>.selectServer(serverId: String?) {
    val current = lastOrNull()
    val route = GlassrackRoute.Servers(selectedServerId = serverId)
    when {
        current == route -> Unit
        serverId == null && current is GlassrackRoute.Servers &&
            current.selectedServerId != null && size > 1 -> removeAt(lastIndex)
        current is GlassrackRoute.Servers && current.selectedServerId != null -> this[lastIndex] = route
        else -> navigateTo(route)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalComposeUiApi::class)
@Composable
fun GlassrackApp(
    deepLinkServerId: String? = null,
    deepLinkDestination: String? = null,
    deepLinkQuery: String? = null,
    deepLinkPendingContainer: String? = null,
    deepLinkPendingAction: String? = null,
    dynamicSeedColor: Color? = null,
    onConsumeDeepLink: () -> Unit = {},
    onDarkThemeChanged: (Boolean) -> Unit = {},
) {
    val repository: GlassrackRepository = koinInject()
    val controller: HomelabController = koinInject()
    val biometricGate: BiometricGate = koinInject()
    val prefs by repository.preferences.collectAsState(initial = UserPreferences())
    val servers by repository.servers.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()

    var unlocked by remember { mutableStateOf(false) }
    var fabMenuOpen by remember { mutableStateOf(false) }
    var pendingAddNode by remember { mutableStateOf(false) }
    var pendingTermServerId by remember { mutableStateOf<String?>(null) }
    var pendingTermCmd by remember { mutableStateOf<String?>(null) }
    // Destructive widget tap (Phase 8): staged until the node-detail dialog resolves it.
    var pendingWidgetServerId by remember { mutableStateOf<String?>(null) }
    var pendingWidgetContainer by remember { mutableStateOf<String?>(null) }
    var pendingWidgetAction by remember { mutableStateOf<String?>(null) }

    // The staged extras as the typed marker ServersScreen renders the confirmation dialog
    // from; an unparseable action name stages nothing (plain node deep link remains).
    val stagedWidgetAction: WidgetPendingContainerAction? = remember(
        pendingWidgetServerId,
        pendingWidgetContainer,
        pendingWidgetAction,
    ) {
        val serverId = pendingWidgetServerId ?: return@remember null
        val container = pendingWidgetContainer ?: return@remember null
        val actionName = pendingWidgetAction ?: return@remember null
        runCatching { ContainerAction.valueOf(actionName) }.getOrNull()?.let {
            WidgetPendingContainerAction(serverId, container, it)
        }
    }

    val backStack = remember { mutableStateListOf<GlassrackRoute>(GlassrackRoute.Overview) }

    val systemDark = isSystemInDarkTheme()
    val effectiveDark = prefs.darkModeOverride ?: systemDark
    LaunchedEffect(effectiveDark) {
        onDarkThemeChanged(effectiveDark)
    }

    LaunchedEffect(prefs.biometricAppLock) {
        if (prefs.biometricAppLock && !unlocked && biometricGate.canAuthenticate()) {
            unlocked = biometricGate.authenticate("Unlock GRack", "Verify identity to access your homelab vault")
        } else if (!prefs.biometricAppLock) {
            unlocked = true
        }
    }

    LaunchedEffect(deepLinkDestination, deepLinkServerId, deepLinkQuery, deepLinkPendingContainer, deepLinkPendingAction) {
        when (deepLinkDestination) {
            "terminal" -> {
                pendingTermServerId = deepLinkServerId ?: servers.firstOrNull()?.id
                backStack.navigateTo(GlassrackRoute.Terminal(pendingTermServerId, null))
                onConsumeDeepLink()
            }
            "server" -> {
                if (deepLinkServerId != null && backStack.singleOrNull() == GlassrackRoute.Overview) {
                    backStack[0] = GlassrackRoute.Servers()
                }
                backStack.navigateTo(GlassrackRoute.Servers(deepLinkServerId))
                // Phase 8: a destructive widget tap arrives with the container action to
                // stage; the node detail surfaces the confirmation dialog for it.
                if (deepLinkServerId != null && deepLinkPendingContainer != null && deepLinkPendingAction != null) {
                    pendingWidgetServerId = deepLinkServerId
                    pendingWidgetContainer = deepLinkPendingContainer
                    pendingWidgetAction = deepLinkPendingAction
                }
                onConsumeDeepLink()
            }
            "audit" -> {
                backStack.navigateTo(GlassrackRoute.Audit(searchQuery = deepLinkQuery))
                onConsumeDeepLink()
            }
        }
    }

    fun navigateTop(tab: TopTab) {
        fabMenuOpen = false
        val route = when (tab) {
            TopTab.OVERVIEW -> GlassrackRoute.Overview
            TopTab.SERVERS -> GlassrackRoute.Servers(null)
            TopTab.TERMINAL -> GlassrackRoute.Terminal(pendingTermServerId, pendingTermCmd)
            TopTab.AUDIT -> GlassrackRoute.Audit(null)
            TopTab.SETTINGS -> GlassrackRoute.Settings
        }
        backStack.navigateTo(route)
    }

    fun openTerminal(serverId: String?, command: String?) {
        fabMenuOpen = false
        pendingTermServerId = serverId
        pendingTermCmd = command
        backStack.navigateTo(GlassrackRoute.Terminal(serverId, command))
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
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            if (prefs.biometricAppLock && !unlocked && biometricGate.canAuthenticate()) {
                BiometricLockGate(
                    onUnlock = {
                        scope.launch {
                            unlocked = biometricGate.authenticate(
                                "Unlock GRack",
                                "Verify identity to access your homelab vault",
                            )
                        }
                    },
                )
            } else {
                val motionScheme = MaterialTheme.motionScheme
                val spatialSpec = motionScheme.defaultSpatialSpec<IntOffset>()
                val fastSpatialSpec = motionScheme.fastSpatialSpec<IntOffset>()
                val effectsSpec = motionScheme.defaultEffectsSpec<Float>()
                val fastEffectsSpec = motionScheme.fastEffectsSpec<Float>()

                val current = backStack.lastOrNull() ?: GlassrackRoute.Overview
                val activeTab = when (current) {
                    is GlassrackRoute.Overview -> TopTab.OVERVIEW
                    is GlassrackRoute.Servers -> TopTab.SERVERS
                    is GlassrackRoute.Terminal -> TopTab.TERMINAL
                    is GlassrackRoute.Audit -> TopTab.AUDIT
                    is GlassrackRoute.Settings -> TopTab.SETTINGS
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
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
                                    val selected = tab == activeTab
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
                                    backStack = backStack,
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
                                        pendingWidgetServerId = null
                                        pendingWidgetContainer = null
                                        pendingWidgetAction = null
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
                                        servers = servers,
                                        onWake = { target ->
                                            fabMenuOpen = false
                                            scope.launch { controller.sendWakeOnLan(target) }
                                        },
                                        onQuickSsh = { serverId -> openTerminal(serverId, null) },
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
                                .statusBarsPadding(),
                        ) {
                            GlassrackNavDisplay(
                                backStack = backStack,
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
                                    pendingWidgetServerId = null
                                    pendingWidgetContainer = null
                                    pendingWidgetAction = null
                                },
                            )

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
                                        servers = servers,
                                        onWake = { target ->
                                            fabMenuOpen = false
                                            scope.launch { controller.sendWakeOnLan(target) }
                                        },
                                        onQuickSsh = { serverId -> openTerminal(serverId, null) },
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
                                                selected = tab == activeTab,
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
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun GlassrackNavDisplay(
    backStack: MutableList<GlassrackRoute>,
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
) {
    val motionScheme = MaterialTheme.motionScheme
    val spatialSpec = motionScheme.defaultSpatialSpec<IntOffset>()
    val effectsSpec = motionScheme.defaultEffectsSpec<Float>()
    val fastEffectsSpec = motionScheme.fastEffectsSpec<Float>()

    NavDisplay(
        backStack = backStack,
        onBack = {
            if (backStack.size > 1) {
                backStack.removeAt(backStack.lastIndex)
            }
        },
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
                OverviewScreen(
                    onOpenServerDetail = { srvId ->
                        backStack.navigateTo(GlassrackRoute.Servers(selectedServerId = srvId))
                    },
                    onOpenTerminal = { srvId -> onOpenTerminal(srvId, null) },
                    onAddNode = onAddNode,
                )
            }
            entry<GlassrackRoute.Servers> { route ->
                ServersScreen(
                    selectedServerId = route.selectedServerId,
                    onSelectServer = backStack::selectServer,
                    onOpenTerminal = onOpenTerminal,
                    initialOpenAddSheet = pendingAddNode,
                    onConsumedOpenAddSheet = onConsumedOpenAddSheet,
                    pendingWidgetContainerAction = pendingWidgetAction,
                    onConsumePendingWidgetAction = onConsumePendingWidgetAction,
                )
            }
            entry<GlassrackRoute.Terminal> {
                TerminalScreen(
                    pendingOpenServerId = pendingTermServerId,
                    pendingInitialCommand = pendingTermCmd,
                    onConsumedPendingLaunch = onConsumedPendingTerminal,
                )
            }
            entry<GlassrackRoute.Audit> { route ->
                AuditScreen(initialSearchQuery = route.searchQuery)
            }
            entry<GlassrackRoute.Settings> {
                SettingsScreen(
                    onOpenAudit = { query ->
                        backStack.navigateTo(GlassrackRoute.Audit(searchQuery = query))
                    },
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
                    text = "Verify your identity to unlock SSH credentials, telemetry, and node controls.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onUnlock,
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
                    text = "Unlock with Biometrics",
                    style = MaterialTheme.typography.labelLarge,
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
    servers: List<Server>,
    onWake: (Server) -> Unit,
    onQuickSsh: (String) -> Unit,
    onAddNode: () -> Unit,
    horizontalAlignment: Alignment.Horizontal,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = horizontalAlignment,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        servers.firstOrNull { it.macAddress.isNotBlank() }?.let { wolTarget ->
            SpeedDialPill(
                label = "Wake ${wolTarget.name.substringBefore('.')}",
                icon = Icons.Rounded.Bolt,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                onClick = { onWake(wolTarget) },
            )
        }
        servers.firstOrNull()?.let { firstServer ->
            SpeedDialPill(
                label = "Quick SSH",
                icon = Icons.Rounded.Terminal,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                onClick = { onQuickSsh(firstServer.id) },
            )
        }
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
