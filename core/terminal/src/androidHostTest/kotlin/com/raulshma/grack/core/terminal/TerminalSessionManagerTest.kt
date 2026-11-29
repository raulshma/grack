package com.raulshma.grack.core.terminal

import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.ssh.SshShellSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalSessionManagerTest {

    // ---------------------------------------------------------------- fakes

    private class FakeShellSession : SshShellSession {
        override val outputFlow: Flow<ByteArray> = emptyFlow()
        private val _connected = MutableStateFlow(true)
        override val isConnected: StateFlow<Boolean> = _connected.asStateFlow()
        var closed = false
            private set

        fun dropConnection() {
            _connected.value = false
        }

        override suspend fun sendBytes(bytes: ByteArray) = Unit

        override suspend fun resizePty(cols: Int, rows: Int) = Unit

        override suspend fun close() {
            _connected.value = false
            closed = true
        }
    }

    /** The manager never reads [controller]; that getter explodes if it ever does. */
    private class RecordingHandle(private val shell: SshShellSession) : TerminalTabHandle {
        override val controller: TerminalController
            get() = error("TerminalController is never rendered in tests")

        val sentTexts = mutableListOf<String>()
        val sentKeys = mutableListOf<ExtraKeyCode>()
        val pastedTexts = mutableListOf<String>()
        val reattachedTo = mutableListOf<SshShellSession>()
        val reconciledDimensions = mutableListOf<Pair<Int, Int>>()
        var resizeFailure: Throwable? = null
        var reattachHandler: (SshShellSession) -> Unit = { reattachedTo += it }
        var closed = false
            private set

        override fun sendText(text: String) {
            sentTexts += text
        }

        override fun sendExtraKey(key: ExtraKeyCode) {
            sentKeys += key
        }

        override fun pasteText(text: String) {
            pastedTexts += text
        }

        override fun reattach(shell: SshShellSession) {
            reattachHandler(shell)
        }

        override fun reconcileDimensions(cols: Int, rows: Int) {
            reconciledDimensions += cols to rows
            resizeFailure?.let { throw it }
        }

        override fun close() {
            closed = true
            // Mirror DefaultTerminalTabHandle: closing the handle closes the underlying
            // shell (the fake's close is instantaneous, so a blocking call is safe here).
            runBlocking { shell.close() }
        }
    }

    private class ScriptableOpener : TerminalShellOpener {
        val openedServers = mutableListOf<Server>()
        val openDimensions = mutableListOf<Pair<Int, Int>>()
        val shells = mutableListOf<FakeShellSession>()

        /** Default: every open succeeds with a fresh connected shell. */
        var handler: suspend (Server) -> SshShellSession = { _ ->
            FakeShellSession().also { shells += it }
        }

        override suspend fun open(server: Server, cols: Int, rows: Int): SshShellSession {
            openedServers += server
            openDimensions += cols to rows
            return handler(server)
        }
    }

    private class RecordingNotifier : SshSessionNotifier {
        data class Event(val kind: Kind, val count: Int? = null, val targets: List<SessionTarget> = emptyList())

        enum class Kind { UPDATE, CLEAR, LOST, TIMED_OUT }

        val events = mutableListOf<Event>()

        override fun updateSessionNotification(targets: List<SessionTarget>) {
            events += Event(Kind.UPDATE, targets.size, targets)
        }

        override fun clearSessionNotification() {
            events += Event(Kind.CLEAR)
        }

        override fun notifySessionLost(target: SessionTarget) {
            events += Event(Kind.LOST, targets = listOf(target))
        }

        override fun notifyServiceTimedOut(targets: List<SessionTarget>) {
            events += Event(Kind.TIMED_OUT, targets = targets)
        }
    }

    private class Harness(testScope: TestScope, initialPrefs: UserPreferences = UserPreferences()) {
        val preferences = MutableStateFlow(initialPrefs)
        val opener = ScriptableOpener()
        val notifier = RecordingNotifier()
        val handles = mutableListOf<RecordingHandle>()
        val server = Server(id = "srv-1", name = "node1.example.com", primaryHost = "10.0.0.1")

        val manager = TerminalSessionManager(
            shellOpener = opener,
            handleFactory = TerminalTabHandleFactory { shell, _ ->
                RecordingHandle(shell).also { handles += it }
            },
            preferences = preferences,
            notifier = notifier,
            // Standalone supervisor on the test scheduler: virtual time drives the manager,
            // but runTest does not await its long-lived watcher coroutines.
            backgroundDispatcher = testScope.coroutineContext + SupervisorJob(),
        )
    }

    private inline fun withHarness(
        scope: TestScope,
        initialPrefs: UserPreferences = UserPreferences(),
        block: (Harness) -> Unit,
    ) {
        val h = Harness(scope, initialPrefs)
        try {
            block(h)
        } finally {
            // shutdown() is asynchronous on the test scheduler; drain it so watcher/output
            // loops are gone before runTest checks quiescence, even when an assertion throws.
            h.manager.shutdown()
            scope.testScheduler.runCurrent()
        }
    }

    private fun connectedFakeShell() = FakeShellSession()

    @Test
    fun tmuxCommandConstructionUsesGuardedAttachOrCreate() {
        val command = tmuxAttachCommand()
        // Missing tmux must not spam the prompt: guard with `command -v`, silently skip.
        assertTrue(command.startsWith("command -v tmux"))
        assertTrue(command.endsWith("|| true"))
        // `tmux new -A` = attach to the session or create it (`tmux attach || tmux new` style).
        assertTrue(command.contains("tmux new -A -s grack"))
    }

    @Test
    fun reconnectPolicyRunsThreeAttemptsWithExponentialBackoff() {
        assertEquals(3, TerminalReconnectPolicy.MAX_ATTEMPTS)
        assertEquals(1_000L, TerminalReconnectPolicy.delayBeforeAttemptMs(1))
        assertEquals(2_000L, TerminalReconnectPolicy.delayBeforeAttemptMs(2))
        assertEquals(4_000L, TerminalReconnectPolicy.delayBeforeAttemptMs(3))
    }

    @Test
    fun sessionSurvivesLeavingTabAndDisconnectClosesIt() = runTest {
        withHarness(this) { h ->
            h.manager.openSession(h.server)
            runCurrent()

            // Leaving the route destroys only its ViewModel; ownership stays with the manager.
            runCurrent()
            assertEquals(1, h.manager.tabs.value.size)
            assertEquals(TerminalConnectionState.CONNECTED, h.manager.tabs.value.single().state)
            val handle = h.handles.single()
            val shell = h.opener.shells.single()
            val tabId = h.manager.tabs.value.single().tabId
            assertFalse(handle.closed)
            assertFalse(shell.closed)

            // Re-opening the same node activates the existing tab instead of a second shell.
            h.manager.openSession(h.server)
            runCurrent()
            assertEquals(1, h.manager.tabs.value.size)
            assertEquals(1, h.opener.openedServers.size)

            // Explicit Disconnect closes the emulator handle and underlying shell.
            h.manager.disconnect(h.manager.tabs.value.single().tabId)
            runCurrent()
            assertEquals(0, h.manager.tabs.value.size)
            assertTrue(handle.closed)
            assertTrue(shell.closed)

            assertEquals(
                listOf(
                    RecordingNotifier.Event(
                        RecordingNotifier.Kind.UPDATE,
                        1,
                        listOf(SessionTarget(h.server.id, tabId, "node1.example.com")),
                    ),
                    RecordingNotifier.Event(RecordingNotifier.Kind.CLEAR),
                ),
                h.notifier.events,
            )
        }
    }

    @Test
    fun reconnectMakesThreeBackoffAttemptsThenSurfacesBannerAndManualRetrySucceeds() = runTest {
        withHarness(this) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            val tabId = h.manager.tabs.value.single().tabId
            val handle = h.handles.single()

            h.opener.handler = { _ -> error("node unreachable") }
            h.opener.shells.single().dropConnection()

            runCurrent()
            assertEquals(TerminalConnectionState.RECONNECTING, h.manager.tabs.value.single().state)
            assertEquals(1, h.manager.tabs.value.single().reconnectAttempt)
            assertEquals(1, h.opener.openedServers.size)

            advanceTimeBy(TerminalReconnectPolicy.delayBeforeAttemptMs(1))
            runCurrent()
            assertEquals(2, h.opener.openedServers.size)
            assertEquals(TerminalConnectionState.RECONNECTING, h.manager.tabs.value.single().state)
            assertEquals(2, h.manager.tabs.value.single().reconnectAttempt)
            assertEquals("node unreachable", h.manager.tabs.value.single().failureReason)

            advanceTimeBy(
                TerminalReconnectPolicy.delayBeforeAttemptMs(2) + TerminalReconnectPolicy.delayBeforeAttemptMs(3),
            )
            runCurrent()
            assertEquals(4, h.opener.openedServers.size)
            assertEquals(TerminalConnectionState.DISCONNECTED, h.manager.tabs.value.single().state)
            assertEquals(null, h.manager.tabs.value.single().reconnectAttempt)
            assertEquals("node unreachable", h.manager.tabs.value.single().failureReason)
            assertEquals(
                listOf(
                    RecordingNotifier.Event(
                        RecordingNotifier.Kind.LOST,
                        targets = listOf(SessionTarget(h.server.id, tabId, "node1.example.com")),
                    ),
                ),
                h.notifier.events.filter { it.kind == RecordingNotifier.Kind.LOST },
            )

            h.opener.handler = { _ -> connectedFakeShell().also { h.opener.shells += it } }
            h.manager.reconnect(tabId)
            runCurrent()
            advanceTimeBy(TerminalReconnectPolicy.delayBeforeAttemptMs(1))
            runCurrent()

            assertEquals(TerminalConnectionState.CONNECTED, h.manager.tabs.value.single().state)
            assertEquals(5, h.opener.openedServers.size)
            assertEquals(h.opener.shells.last(), handle.reattachedTo.single())
            assertTrue(h.handles.single().sentTexts.isEmpty(), "reconnect must not replay terminal input")
            assertEquals(null, h.manager.tabs.value.single().failureReason)
        }
    }

    @Test
    fun reconnectSucceedsMidCycleAndSkipsRemainingAttempts() = runTest {
        withHarness(this) { h ->
            h.manager.openSession(h.server)
            runCurrent()

            var attempts = 0
            h.opener.handler = { _ ->
                attempts += 1
                if (attempts <= 1) error("still unreachable")
                connectedFakeShell().also { h.opener.shells += it }
            }
            h.opener.shells.single().dropConnection()

            advanceTimeBy(
                TerminalReconnectPolicy.delayBeforeAttemptMs(1) + TerminalReconnectPolicy.delayBeforeAttemptMs(2),
            )
            runCurrent()

            assertEquals(TerminalConnectionState.CONNECTED, h.manager.tabs.value.single().state)
            assertEquals(3, h.opener.openedServers.size)
            advanceTimeBy(TerminalReconnectPolicy.delayBeforeAttemptMs(3) * 2)
            runCurrent()
            assertEquals(3, h.opener.openedServers.size)
            assertEquals(0, h.notifier.events.count { it.kind == RecordingNotifier.Kind.LOST })
        }
    }

    @Test
    fun manualReconnectIsIgnoredWhileConnected() = runTest {
        withHarness(this) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            val tabId = h.manager.tabs.value.single().tabId

            h.manager.reconnect(tabId)
            runCurrent()
            advanceTimeBy(10_000)
            runCurrent()

            assertEquals(1, h.opener.openedServers.size)
            assertEquals(TerminalConnectionState.CONNECTED, h.manager.tabs.value.single().state)
        }
    }

    @Test
    fun shellDropWithoutReachableNodeLeavesOldSessionClosedStateIntact() = runTest {
        withHarness(this) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            val oldShell = h.opener.shells.single()

            h.opener.handler = { _ -> connectedFakeShell().also { h.opener.shells += it } }
            oldShell.dropConnection()
            advanceTimeBy(TerminalReconnectPolicy.delayBeforeAttemptMs(1))
            runCurrent()

            assertEquals(TerminalConnectionState.CONNECTED, h.manager.tabs.value.single().state)
            val newShell = h.opener.shells.last()
            oldShell.dropConnection()
            advanceTimeBy(10_000)
            runCurrent()
            assertEquals(TerminalConnectionState.CONNECTED, h.manager.tabs.value.single().state)
            assertEquals(2, h.opener.openedServers.size)
            assertFalse(newShell.closed)
        }
    }

    @Test
    fun commandHistoryIsRecordedPerServerOnlyWhenThePreferenceAllows() = runTest {
        withHarness(this, UserPreferences(recordTerminalCommands = true)) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            val tabId = h.manager.tabs.value.single().tabId

            h.manager.sendText(tabId, "ls -la\n")
            h.manager.sendText(tabId, "echo hi")
            runCurrent()
            assertEquals(listOf("ls -la"), h.manager.commandHistory.value["srv-1"])

            h.manager.sendText(tabId, "df -h\n")
            runCurrent()
            assertEquals(listOf("ls -la", "df -h"), h.manager.commandHistory.value["srv-1"])

            h.preferences.value = UserPreferences(recordTerminalCommands = false)
            runCurrent()
            h.manager.sendText(tabId, "cat /etc/shadow\n")
            runCurrent()
            assertEquals(listOf("ls -la", "df -h"), h.manager.commandHistory.value["srv-1"])
        }
    }

    @Test
    fun commandHistoryIsCappedPerServer() = runTest {
        withHarness(this, UserPreferences(recordTerminalCommands = true)) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            val tabId = h.manager.tabs.value.single().tabId

            repeat(60) { index -> h.manager.sendText(tabId, "cmd-$index\n") }
            runCurrent()

            val history = h.manager.commandHistory.value["srv-1"].orEmpty()
            assertEquals(50, history.size)
            assertEquals("cmd-10", history.first())
            assertEquals("cmd-59", history.last())
        }
    }

    @Test
    fun tmuxAutoAttachSendsCommandOnSessionStartAndRespectsDisabledPref() = runTest {
        withHarness(this, UserPreferences(tmuxAutoAttach = true)) { enabled ->
            enabled.manager.openSession(enabled.server)
            runCurrent()
            assertEquals(listOf(tmuxAttachCommand() + "\n"), enabled.handles.single().sentTexts)
        }
        withHarness(this, UserPreferences(tmuxAutoAttach = false)) { disabled ->
            disabled.manager.openSession(disabled.server)
            runCurrent()
            assertTrue(disabled.handles.single().sentTexts.none { it.contains("tmux") })
        }
    }

    @Test
    fun notifierContractTracksSessionCountsAcrossTwoSessions() = runTest {
        withHarness(this) { h ->
            val second = Server(id = "srv-2", name = "node2.example.com", primaryHost = "10.0.0.2")
            h.manager.openSession(h.server)
            runCurrent()
            val firstTabId = h.manager.tabs.value.single().tabId
            h.manager.openSession(second)
            runCurrent()
            val secondTabId = h.manager.tabs.value.single { it.server.id == second.id }.tabId

            assertEquals(
                listOf(
                    RecordingNotifier.Event(
                        RecordingNotifier.Kind.UPDATE,
                        1,
                        listOf(SessionTarget(h.server.id, firstTabId, "node1.example.com")),
                    ),
                    RecordingNotifier.Event(
                        RecordingNotifier.Kind.UPDATE,
                        2,
                        listOf(
                            SessionTarget(h.server.id, firstTabId, "node1.example.com"),
                            SessionTarget(second.id, secondTabId, "node2.example.com"),
                        ),
                    ),
                ),
                h.notifier.events,
            )

            h.manager.disconnectAll()
            runCurrent()
            assertEquals(RecordingNotifier.Event(RecordingNotifier.Kind.CLEAR), h.notifier.events.last())
            assertTrue(h.handles.all { it.closed })
            assertEquals(null, h.manager.activeTabId.value)
        }
    }

    @Test
    fun existingTabIntentStagesForReviewAndOnlyExplicitSubmitSendsOnce() = runTest {
        withHarness(this, UserPreferences(recordTerminalCommands = true)) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            val firstTabId = h.manager.tabs.value.single().tabId
            val handle = h.handles.single()
            val second = Server(id = "srv-2", name = "node2.example.com", primaryHost = "10.0.0.2")
            h.manager.openSession(second)
            runCurrent()

            h.manager.openSession(h.server, "uptime")
            runCurrent()

            assertEquals(firstTabId, h.manager.activeTabId.value)
            assertEquals(firstTabId, h.manager.tabs.value.single { it.tabId == firstTabId }.tabId)
            val tab = h.manager.tabs.value.single { it.tabId == firstTabId }
            assertEquals("uptime", tab.reviewCommand)
            assertEquals(2, h.opener.openedServers.size, "an intent must not open another shell")
            assertTrue(handle.sentTexts.isEmpty(), "existing-tab intent executed implicitly")
            assertTrue(h.manager.commandHistory.value.isEmpty(), "staged input is not command history")

            assertTrue(h.manager.submitReviewCommand(firstTabId))
            runCurrent()
            assertEquals(listOf("uptime\n"), handle.sentTexts)
            assertEquals(listOf("uptime"), h.manager.commandHistory.value[h.server.id])
            assertEquals("", h.manager.tabs.value.single { it.tabId == firstTabId }.reviewCommand)
            assertFalse(h.manager.submitReviewCommand(firstTabId))
            runCurrent()
            assertEquals(listOf("uptime\n"), handle.sentTexts, "a consumed draft must not execute twice")
        }
    }

    @Test
    fun newTabIntentIsOneShotAndReconnectNeverReplaysItOrTheReviewDraft() = runTest {
        withHarness(this, UserPreferences(recordTerminalCommands = true)) { h ->
            h.manager.openSession(h.server, "uname -a")
            runCurrent()
            val tabId = h.manager.tabs.value.single().tabId
            val handle = h.handles.single()
            assertEquals(listOf("uname -a\n"), handle.sentTexts)
            assertEquals("", h.manager.tabs.value.single().reviewCommand)

            h.manager.updateReviewCommand(tabId, "pending-review-only")
            h.manager.openSession(h.server, "later-intent-must-not-overwrite")
            runCurrent()
            assertEquals("pending-review-only", h.manager.tabs.value.single().reviewCommand)
            assertFalse(h.manager.tabs.value.single().reviewCommandFromIntent)
            assertEquals(listOf("uname -a\n"), handle.sentTexts)

            h.opener.handler = { _ -> connectedFakeShell().also { h.opener.shells += it } }
            h.opener.shells.single().dropConnection()
            advanceTimeBy(TerminalReconnectPolicy.delayBeforeAttemptMs(1))
            runCurrent()

            assertEquals(TerminalConnectionState.CONNECTED, h.manager.tabs.value.single().state)
            assertEquals("pending-review-only", h.manager.tabs.value.single().reviewCommand)
            assertEquals(listOf("uname -a\n"), handle.sentTexts)
            assertEquals(listOf("uname -a"), h.manager.commandHistory.value[h.server.id])
        }
    }

    @Test
    fun reconnectUsesRetainedDimensionsAndReconcilesBeforeConnected() = runTest {
        withHarness(this) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            val tabId = h.manager.tabs.value.single().tabId
            val handle = h.handles.single()
            h.manager.resizePty(tabId, 132, 43)
            runCurrent()
            assertEquals(132 to 43, h.manager.tabs.value.single().let { it.cols to it.rows })

            h.opener.handler = { _ -> connectedFakeShell().also { h.opener.shells += it } }
            h.opener.shells.single().dropConnection()
            runCurrent()
            handle.reattachHandler = { shell ->
                assertEquals(TerminalConnectionState.RECONNECTING, h.manager.tabs.value.single().state)
                handle.reattachedTo += shell
            }
            advanceTimeBy(TerminalReconnectPolicy.delayBeforeAttemptMs(1))
            runCurrent()

            assertEquals(80 to 24, h.opener.openDimensions.first())
            assertEquals(132 to 43, h.opener.openDimensions.last())
            assertEquals(listOf(132 to 43), handle.reconciledDimensions)
            assertEquals(TerminalConnectionState.CONNECTED, h.manager.tabs.value.single().state)
        }
    }

    @Test
    fun reattachFailureKeepsNonConnectedStateClosesReplacementAndAllowsRetry() = runTest {
        withHarness(this) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            val tabId = h.manager.tabs.value.single().tabId
            val handle = h.handles.single()
            h.manager.resizePty(tabId, 120, 40)
            runCurrent()
            h.manager.updateReviewCommand(tabId, "do not replay")

            h.opener.handler = { _ -> connectedFakeShell().also { h.opener.shells += it } }
            h.opener.shells.single().dropConnection()
            runCurrent()
            handle.reattachHandler = { error("emulator unavailable") }
            advanceTimeBy(
                TerminalReconnectPolicy.delayBeforeAttemptMs(1) +
                    TerminalReconnectPolicy.delayBeforeAttemptMs(2) +
                    TerminalReconnectPolicy.delayBeforeAttemptMs(3),
            )
            runCurrent()

            val failed = h.manager.tabs.value.single()
            assertEquals(TerminalConnectionState.DISCONNECTED, failed.state)
            assertEquals("Terminal reattach failed: emulator unavailable", failed.failureReason)
            assertEquals("do not replay", failed.reviewCommand)
            assertEquals(120 to 40, h.opener.openDimensions.last())
            assertTrue(h.opener.shells.drop(1).all { it.closed }, "unused replacement shells must close")
            assertFalse(h.manager.submitReviewCommand(tabId))
            runCurrent()
            assertEquals("Reconnect node1 before running this command.", h.manager.errors.value)

            handle.reattachHandler = { handle.reattachedTo += it }
            h.manager.reconnect(tabId)
            advanceTimeBy(TerminalReconnectPolicy.delayBeforeAttemptMs(1))
            runCurrent()
            assertEquals(TerminalConnectionState.CONNECTED, h.manager.tabs.value.single().state)
            assertEquals(null, h.manager.tabs.value.single().failureReason)
            assertTrue(handle.sentTexts.isEmpty())
        }
    }

    @Test
    fun dimensionReconcileFailureDoesNotPublishConnectedOrSwapRuntime() = runTest {
        withHarness(this) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            val tabId = h.manager.tabs.value.single().tabId
            val oldShell = h.opener.shells.single()
            val handle = h.handles.single()
            h.manager.resizePty(tabId, 101, 37)
            runCurrent()
            handle.resizeFailure = IllegalStateException("resize refused")

            h.opener.handler = { _ -> connectedFakeShell().also { h.opener.shells += it } }
            oldShell.dropConnection()
            advanceTimeBy(
                TerminalReconnectPolicy.delayBeforeAttemptMs(1) +
                    TerminalReconnectPolicy.delayBeforeAttemptMs(2) +
                    TerminalReconnectPolicy.delayBeforeAttemptMs(3),
            )
            runCurrent()

            assertEquals(TerminalConnectionState.DISCONNECTED, h.manager.tabs.value.single().state)
            assertEquals("Terminal reattached, but PTY resize failed", h.manager.tabs.value.single().failureReason)
            assertTrue(h.opener.shells.drop(1).all { it.closed })

            handle.resizeFailure = null
            h.manager.reconnect(tabId)
            advanceTimeBy(TerminalReconnectPolicy.delayBeforeAttemptMs(1))
            runCurrent()
            assertEquals(TerminalConnectionState.CONNECTED, h.manager.tabs.value.single().state)
            assertFalse(oldShell.closed, "the old runtime stays owned until the handle is explicitly closed")
        }
    }

    @Test
    fun reconnectFailureReasonSurvivesUntilSuccessfulReattach() = runTest {
        withHarness(this) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            h.opener.handler = { _ -> error("network down") }
            h.opener.shells.single().dropConnection()
            advanceTimeBy(
                TerminalReconnectPolicy.delayBeforeAttemptMs(1) +
                    TerminalReconnectPolicy.delayBeforeAttemptMs(2) +
                    TerminalReconnectPolicy.delayBeforeAttemptMs(3),
            )
            runCurrent()
            assertEquals("network down", h.manager.tabs.value.single().failureReason)

            h.opener.handler = { _ -> error("manual retry refused") }
            h.manager.reconnect(h.manager.tabs.value.single().tabId)
            advanceTimeBy(TerminalReconnectPolicy.delayBeforeAttemptMs(1))
            runCurrent()
            assertEquals("manual retry refused", h.manager.tabs.value.single().failureReason)
            assertEquals(TerminalConnectionState.RECONNECTING, h.manager.tabs.value.single().state)
        }
    }

    @Test
    fun disconnectDropsMemoryOnlyReviewDraft() = runTest {
        withHarness(this) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            val tabId = h.manager.tabs.value.single().tabId
            h.manager.updateReviewCommand(tabId, "edited secret draft")
            assertTrue(h.manager.tabs.value.single().reviewCommand.isNotEmpty())

            h.manager.disconnect(tabId)
            runCurrent()
            assertTrue(h.manager.tabs.value.isEmpty())
            assertTrue(h.manager.commandHistory.value.isEmpty())

            h.manager.openSession(h.server)
            runCurrent()
            assertEquals("", h.manager.tabs.value.single().reviewCommand)
        }
    }

    @Test
    fun laterIntentReplacesOnlyAnUntouchedSystemStagedDraft() = runTest {
        withHarness(this) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            val tabId = h.manager.tabs.value.single().tabId

            h.manager.openSession(h.server, "first intent")
            runCurrent()
            assertTrue(h.manager.tabs.value.single().reviewCommandFromIntent)

            h.manager.openSession(h.server, "replacement intent")
            runCurrent()
            assertEquals("replacement intent", h.manager.tabs.value.single().reviewCommand)
            assertTrue(h.handles.single().sentTexts.isEmpty())
        }
    }

    @Test
    fun clearHistoryLeavesLiveTabsAndReviewDraftsUntouched() = runTest {
        withHarness(this, UserPreferences(recordTerminalCommands = true)) { h ->
            h.manager.openSession(h.server)
            runCurrent()
            val tabId = h.manager.tabs.value.single().tabId
            val handle = h.handles.single()
            h.manager.sendText(tabId, "pwd\n")
            h.manager.updateReviewCommand(tabId, "still private")
            runCurrent()
            assertEquals(listOf("pwd"), h.manager.commandHistory.value[h.server.id])

            h.manager.clearCommandHistory()
            runCurrent()

            assertTrue(h.manager.commandHistory.value.isEmpty())
            assertEquals(1, h.manager.tabs.value.size)
            assertEquals(TerminalConnectionState.CONNECTED, h.manager.tabs.value.single().state)
            assertEquals("still private", h.manager.tabs.value.single().reviewCommand)
            assertFalse(handle.closed)
        }
    }

    @Test
    fun openFailureSurfacesErrorAndKeepsTabListEmpty() = runTest {
        withHarness(this) { h ->
            h.opener.handler = { _ -> error("connection refused") }
            h.manager.openSession(h.server)
            runCurrent()

            assertEquals(0, h.manager.tabs.value.size)
            assertEquals("SSH Shell failed: connection refused", h.manager.errors.value)
            assertEquals(0, h.notifier.events.size)
            h.manager.clearError()
            runCurrent()
            assertEquals(null, h.manager.errors.value)
        }
    }
}
