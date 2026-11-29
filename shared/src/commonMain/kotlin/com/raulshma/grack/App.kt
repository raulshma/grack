package com.raulshma.grack

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.raulshma.grack.di.initGlassrackKoin
import com.raulshma.grack.feature.settings.SnippetScheduleHealth

@Composable
fun App(
    deepLinkServerId: String? = null,
    deepLinkDestination: String? = null,
    deepLinkRequestId: Long = 0L,
    deepLinkQuery: String? = null,
    /** Destructive widget tap (Phase 8): container name + action name staged for in-app confirmation. */
    deepLinkPendingContainer: String? = null,
    deepLinkPendingAction: String? = null,
    dynamicSeedColor: Color? = null,
    onConsumeDeepLink: () -> Unit = {},
    onDarkThemeChanged: (Boolean) -> Unit = {},
    scheduleHealth: Map<String, SnippetScheduleHealth> = emptyMap(),
    onResumeSchedule: (String) -> Unit = {},
    onClearTerminalHistory: (() -> Unit)? = null,
) {
    initGlassrackKoin()
    GlassrackApp(
        deepLinkServerId = deepLinkServerId,
        deepLinkDestination = deepLinkDestination,
        deepLinkRequestId = deepLinkRequestId,
        deepLinkQuery = deepLinkQuery,
        deepLinkPendingContainer = deepLinkPendingContainer,
        deepLinkPendingAction = deepLinkPendingAction,
        dynamicSeedColor = dynamicSeedColor,
        onConsumeDeepLink = onConsumeDeepLink,
        onDarkThemeChanged = onDarkThemeChanged,
        scheduleHealth = scheduleHealth,
        onResumeSchedule = onResumeSchedule,
        onClearTerminalHistory = onClearTerminalHistory,
    )
}
