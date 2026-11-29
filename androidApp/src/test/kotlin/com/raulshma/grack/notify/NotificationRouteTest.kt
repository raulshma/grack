package com.raulshma.grack.notify

import android.app.Application
import android.content.Context
import android.content.Intent
import com.raulshma.grack.DeepLinkParser
import com.raulshma.grack.DeepLinkRoute
import com.raulshma.grack.MainActivity
import com.raulshma.grack.NotificationPromptPolicy
import com.raulshma.grack.core.model.Server
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationRouteTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val alpha = Server(id = "alpha", name = "Alpha", primaryHost = "alpha.local")
    private val beta = Server(id = "beta", name = "Beta", primaryHost = "beta.local")

    @Test
    fun `alert destination carries explicit server identity`() {
        val intent = NotificationIntents.server(context, alpha.id)
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals(MainActivity.DEST_SERVER, intent.getStringExtra(MainActivity.EXTRA_DEST))
        assertEquals(alpha.id, intent.getStringExtra(MainActivity.EXTRA_SERVER_ID))
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
    }

    @Test
    fun `lost session notification preserves affected server and tab arrays`() {
        val intent = NotificationIntents.terminal(
            context,
            serverId = null,
            serverIds = listOf(alpha.id, beta.id),
            tabIds = listOf("tab-a", "tab-b"),
        )
        val route = DeepLinkParser.parse(intent)
        assertEquals(MainActivity.DEST_TERMINAL, route.destination)
        assertEquals(listOf(alpha.id, beta.id), route.serverIds)
        assertEquals(listOf("tab-a", "tab-b"), route.tabIds)
        assertNull(DeepLinkParser.terminalServerId(route))
        assertEquals(listOf(alpha, beta), DeepLinkParser.terminalChooserServers(route, listOf(alpha, beta)))
    }

    @Test
    fun `missing terminal target requires a chooser instead of first node`() {
        val route = DeepLinkParser.parse(NotificationIntents.terminal(context, serverId = null))
        assertNull(DeepLinkParser.terminalServerId(route))
        assertEquals(listOf(alpha, beta), DeepLinkParser.terminalChooserServers(route, listOf(alpha, beta)))
    }

    @Test
    fun `deleted affected ids do not widen terminal chooser`() {
        val route = DeepLinkRoute(MainActivity.DEST_TERMINAL, serverIds = listOf("deleted"))
        // The deleted id is still targeted so the app can show a recoverable unavailable screen;
        // what matters is that the chooser is not widened to every other node.
        assertEquals("deleted", DeepLinkParser.terminalServerId(route))
        assertTrue(DeepLinkParser.terminalChooserServers(route, listOf(alpha, beta)).isEmpty())
    }

    @Test
    fun `unknown destination is consumed as feedback and commands stay server-only`() {
        val intent = NotificationIntents.main(
            context,
            destination = "not-a-destination",
            serverId = alpha.id,
            action = MainActivity.ACTION_RESUME_SCHEDULES,
            feedback = "Recovery required",
        ).putExtra(MainActivity.EXTRA_PENDING_CONTAINER, "web")
            .putExtra(MainActivity.EXTRA_PENDING_ACTION, "STOP")
        val route = DeepLinkParser.parse(intent)
        assertNull(route.destination)
        assertEquals(MainActivity.ACTION_RESUME_SCHEDULES, route.action)
        assertNull(route.pendingContainer)
        assertNull(route.pendingAction)
        assertTrue(route.feedback?.startsWith("Unsupported destination") == true)
    }

    @Test
    fun `feedback-only fallback does not navigate or lose recovery action`() {
        val intent = NotificationIntents.main(
            context,
            destination = null,
            action = MainActivity.ACTION_RETRY_BACKGROUND_REFRESH,
            feedback = "Background refresh failed",
        )
        val route = DeepLinkParser.parse(intent)
        assertNull(route.destination)
        assertEquals(MainActivity.ACTION_RETRY_BACKGROUND_REFRESH, route.action)
        assertEquals("Background refresh failed", route.feedback)
    }

    @Test
    fun `blank ids and duplicate affected ids are normalized`() {
        val route = DeepLinkParser.parse(
            NotificationIntents.main(
                context,
                MainActivity.DEST_TERMINAL,
                serverId = " ",
                tabId = "",
                serverIds = listOf(alpha.id, alpha.id, " "),
                tabIds = listOf("tab-a", "tab-a"),
            ),
        )
        assertNull(route.serverId)
        assertNull(route.tabId)
        assertEquals(listOf(alpha.id), route.serverIds)
        assertEquals(listOf("tab-a"), route.tabIds)
    }

    @Test
    fun `notification permission prompt remains one-time and api gated`() {
        assertTrue(NotificationPromptPolicy.shouldRequest(33, alreadyRequested = false, granted = false))
        assertFalse(NotificationPromptPolicy.shouldRequest(32, alreadyRequested = false, granted = false))
        assertFalse(NotificationPromptPolicy.shouldRequest(34, alreadyRequested = true, granted = false))
        assertFalse(NotificationPromptPolicy.shouldRequest(34, alreadyRequested = false, granted = true))
    }
}
