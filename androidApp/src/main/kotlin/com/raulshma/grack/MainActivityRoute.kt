package com.raulshma.grack

import android.content.Intent
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.terminal.ManagedTerminalTab

/** One-shot host routing state. Route extras are removed from the Intent after parsing. */
internal data class DeepLinkRoute(
    val destination: String?,
    val serverId: String? = null,
    val tabId: String? = null,
    val serverIds: List<String> = emptyList(),
    val tabIds: List<String> = emptyList(),
    val query: String? = null,
    val pendingContainer: String? = null,
    val pendingAction: String? = null,
    val action: String? = null,
    val feedback: String? = null,
)

internal object DeepLinkParser {
    fun parse(intent: Intent?): DeepLinkRoute {
        if (intent == null) return DeepLinkRoute(null)
        val rawDestination = intent.getStringExtra(MainActivity.EXTRA_DEST)?.trim()?.lowercase()
        val destination = rawDestination?.takeIf {
            it in setOf(
                MainActivity.DEST_SERVER,
                MainActivity.DEST_TERMINAL,
                MainActivity.DEST_AUDIT,
                MainActivity.DEST_SETTINGS,
                MainActivity.DEST_WAKE,
            )
        }
        // An unknown destination is itself the strongest feedback: it must be consumed and
        // reported even when the sender also attached a generic message.
        val feedback = rawDestination?.takeIf { destination == null }?.let { "Unsupported destination: $it" }
            ?: intent.getStringExtra(MainActivity.EXTRA_FEEDBACK)?.takeIf { it.isNotBlank() }
        return DeepLinkRoute(
            destination = destination,
            serverId = intent.getStringExtra(MainActivity.EXTRA_SERVER_ID)?.takeIf { it.isNotBlank() },
            tabId = intent.getStringExtra(MainActivity.EXTRA_TAB_ID)?.takeIf { it.isNotBlank() },
            serverIds = intent.getStringArrayExtra(MainActivity.EXTRA_SERVER_IDS).orEmpty().filter { it.isNotBlank() }.distinct(),
            tabIds = intent.getStringArrayExtra(MainActivity.EXTRA_TAB_IDS).orEmpty().filter { it.isNotBlank() }.distinct(),
            query = intent.getStringExtra(MainActivity.EXTRA_QUERY)?.takeIf { it.isNotBlank() },
            pendingContainer = intent.getStringExtra(MainActivity.EXTRA_PENDING_CONTAINER)?.takeIf { destination == MainActivity.DEST_SERVER && it.isNotBlank() },
            pendingAction = intent.getStringExtra(MainActivity.EXTRA_PENDING_ACTION)?.takeIf { destination == MainActivity.DEST_SERVER && it.isNotBlank() },
            action = intent.getStringExtra(MainActivity.EXTRA_ACTION)?.takeIf {
                it in setOf(MainActivity.ACTION_RESUME_SCHEDULES, MainActivity.ACTION_RETRY_BACKGROUND_REFRESH)
            },
            feedback = feedback,
        )
    }

    /** A missing/deleted terminal target never becomes the first eligible node. */
    fun terminalServerId(route: DeepLinkRoute): String? =
        route.serverId ?: route.serverIds.singleOrNull()

    fun existingTab(route: DeepLinkRoute, tabs: List<ManagedTerminalTab>): ManagedTerminalTab? {
        val serverId = terminalServerId(route) ?: return null
        val affectedTabId = route.tabId ?: route.tabIds.singleOrNull()
        return affectedTabId?.let { id -> tabs.firstOrNull { it.tabId == id && it.server.id == serverId } }
            ?: tabs.firstOrNull { it.server.id == serverId }
    }

    fun terminalChooserServers(route: DeepLinkRoute, servers: List<Server>): List<Server> {
        val affected = (listOfNotNull(terminalServerId(route)) + route.serverIds).toSet()
        return if (affected.isEmpty()) servers else servers.filter { it.id in affected }
    }
}

internal object NotificationPromptPolicy {
    fun shouldRequest(sdkInt: Int, alreadyRequested: Boolean, granted: Boolean): Boolean =
        sdkInt >= 33 && !alreadyRequested && !granted
}
