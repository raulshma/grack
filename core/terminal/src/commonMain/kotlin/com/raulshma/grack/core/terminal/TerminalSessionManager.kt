package com.raulshma.grack.core.terminal

import co.touchlab.kermit.Logger
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.TerminalAppearance
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.ssh.SshShellSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random

/**
 * Typed identity of one interactive SSH session, carried from [TerminalSessionManager] to
 * [SshSessionNotifier] so notification taps can deep-link to the exact server/tab without
 * the Android adapter looking the manager back up through Koin. The manager always fills
 * both IDs; the foreground service may only have a name when reconstructing on timeout.
 */
data class SessionTarget(
    val serverId: String?,
    val tabId: String?,
    val serverName: String,
)

/**
 * Notification surface for the SSH foreground-service feature (Phase 7). The session
 * manager reports session-set changes and lost sessions; only the Android app provides an
 * implementation (bound in Koin), mirroring the `AlertNotifier` pattern. Every method
 * carries typed [SessionTarget]s so identity never has to be re-resolved from a display
 * name. The foreground service reports its own timeout through the same seam. Tests
 * observe the contract through a fake.
 */
interface SshSessionNotifier {
    /** Session set changed: start or update the ongoing "N sessions" foreground notification. */
    fun updateSessionNotification(targets: List<SessionTarget>)

    /** Last session ended: stop the foreground service cleanly. */
    fun clearSessionNotification()

    /** A session dropped and all reconnect attempts failed. */
    fun notifySessionLost(target: SessionTarget)

    /** The system called the foreground service's `onTimeout` — the service is stopping. */
    fun notifyServiceTimedOut(targets: List<SessionTarget>)
}

enum class TerminalConnectionState {
    /** Shell opening / handle creation in flight. */
    CONNECTING,
    CONNECTED,

    /** Automatic reconnect cycle in flight ([ManagedTerminalTab.reconnectAttempt] is 1-based). */
    RECONNECTING,

    /** All reconnect attempts failed; the Reconnect banner offers a manual retry. */
    DISCONNECTED,
}

/**
 * Manager-facing end of a terminal tab. Wraps the platform [TerminalController] so the
 * session manager (and its tests) never touch the platform emulator; the UI reaches the
 * emulator through [controller] to render [TerminalSurface]. Production binds
 * [DefaultTerminalTabHandle]; tests bind a recording fake whose [controller] is never read.
 */
interface TerminalTabHandle {
    /** The platform controller, rendered by [TerminalSurface]. */
    val controller: TerminalController

    fun sendText(text: String)
    fun sendExtraKey(key: ExtraKeyCode)
    fun pasteText(text: String)

    /** Swaps the underlying shell after a successful reconnect, keeping the emulator. */
    fun reattach(shell: SshShellSession)

    /** Reconciles the retained PTY size after [reattach]. */
    fun reconcileDimensions(cols: Int, rows: Int)

    /** Closes the emulator and the underlying SSH shell channel. */
    fun close()
}

class DefaultTerminalTabHandle(
    shell: SshShellSession,
    appearance: TerminalAppearance,
) : TerminalTabHandle {
    override val controller: TerminalController = TerminalController(shell, appearance)

    override fun sendText(text: String) = controller.sendText(text)

    override fun sendExtraKey(key: ExtraKeyCode) = controller.sendExtraKey(key)

    override fun pasteText(text: String) = controller.pasteText(text)

    override fun reattach(shell: SshShellSession) = controller.reattach(shell)

    override fun reconcileDimensions(cols: Int, rows: Int) = controller.reconcileDimensions(cols, rows)

    override fun close() = controller.close()
}

/** Opens the interactive PTY shell for a tab; production routes through HomelabController so the shell stays audited. */
fun interface TerminalShellOpener {
    suspend fun open(server: Server, cols: Int, rows: Int): SshShellSession
}

fun interface TerminalTabHandleFactory {
    fun create(shell: SshShellSession, appearance: TerminalAppearance): TerminalTabHandle
}

/**
 * Reconnect cadence (Phase 7 item 3): three attempts with exponential backoff before the
 * tab surfaces the manual Reconnect banner. Delays run before each attempt: 1s, 2s, 4s.
 */
object TerminalReconnectPolicy {
    const val MAX_ATTEMPTS: Int = 3

    fun delayBeforeAttemptMs(attempt: Int): Long = 1_000L shl (attempt - 1).coerceIn(0, 5)
}

/**
 * Command sent to a fresh shell when `tmuxAutoAttach` is on: the `command -v` guard
 * respects nodes without tmux (silently skipping instead of littering the prompt with
 * "command not found"), and `tmux new -A` attaches to the named session or creates it —
 * the canonical `tmux attach || tmux new` spelling.
 */
fun tmuxAttachCommand(sessionName: String = "grack"): String =
    "command -v tmux >/dev/null 2>&1 && tmux new -A -s $sessionName || true"

private const val DEFAULT_TERMINAL_COLS = 80
private const val DEFAULT_TERMINAL_ROWS = 24

/**
 * One interactive shell tab owned by [TerminalSessionManager]; survives leaving the SSH
 * tab. Plain class (not a data class): [handle] is a heavyweight runtime reference that
 * must never be duplicated or compared by value.
 */
class ManagedTerminalTab(
    val tabId: String,
    val server: Server,
    val title: String,
    internal val handle: TerminalTabHandle,
    val state: TerminalConnectionState = TerminalConnectionState.CONNECTING,
    /** 1-based attempt index while [state] is RECONNECTING, null otherwise. */
    val reconnectAttempt: Int? = null,
    /** Last open/reattach failure, retained across retries so the UI never invents a cause. */
    val failureReason: String? = null,
    /** Last measured emulator/PTY size; never persisted or restored from a route. */
    val cols: Int = DEFAULT_TERMINAL_COLS,
    val rows: Int = DEFAULT_TERMINAL_ROWS,
    /** Memory-only command review draft; dropped when this live tab closes. */
    val reviewCommand: String = "",
    /** False after user/history editing so a later intent cannot overwrite the draft. */
    val reviewCommandFromIntent: Boolean = false,
    /**
     * Runtime-only capture state: true while this tab's transcript is being recorded.
     * Never persisted; capture is a per-session opt-in. The exported transcript stays
     * available after capture stops ([hasSessionLog]) until the tab closes.
     */
    val captureEnabled: Boolean = false,
    /** True once a session log exists for this tab (capturing or stopped, not yet closed). */
    val hasSessionLog: Boolean = false,
) {
    /** Rendered by [TerminalSurface]; backed by the tab's platform controller. */
    val controller: TerminalController
        get() = handle.controller

    internal fun with(
        state: TerminalConnectionState = this.state,
        reconnectAttempt: Int? = this.reconnectAttempt,
        failureReason: String? = this.failureReason,
        cols: Int = this.cols,
        rows: Int = this.rows,
        reviewCommand: String = this.reviewCommand,
        reviewCommandFromIntent: Boolean = this.reviewCommandFromIntent,
        captureEnabled: Boolean = this.captureEnabled,
        hasSessionLog: Boolean = this.hasSessionLog,
    ): ManagedTerminalTab = ManagedTerminalTab(
        tabId, server, title, handle, state, reconnectAttempt, failureReason, cols, rows,
        reviewCommand, reviewCommandFromIntent, captureEnabled, hasSessionLog,
    )
}

internal class TabRuntime(
    val handle: TerminalTabHandle,
    /**
     * The live shell, swapped by a successful reconnect. As a flow so the session-log
     * capture collector can follow the swap (`flatMapLatest`) without the reconnect path
     * having to know about capture; readers of the plain shell keep their `.shell` accessor.
     */
    internal val shellFlow: MutableStateFlow<SshShellSession>,
    var watcherJob: Job? = null,
    var captureJob: Job? = null,
    /** Gates capture appends; flips under [TerminalSessionManager.tabMutex]. */
    @kotlin.concurrent.Volatile var capturing: Boolean = false,
) {
    val shell: SshShellSession get() = shellFlow.value

    fun swapShell(shell: SshShellSession) {
        shellFlow.value = shell
    }
}

/**
 * App-scoped owner of the interactive terminal tabs (Phase 7 item 1). Previously the tabs
 * lived in the terminal ViewModel and were torn down in its `onCleared`, so leaving the
 * SSH tab killed every shell. Now the manager is a Koin single: sessions survive leaving
 * the tab, and die only on an explicit [disconnect] (which stops the foreground service
 * when the last session goes) or process teardown.
 *
 * Reconnect (item 3): each tab watches its shell's `isConnected`; on drop the manager runs
 * [TerminalReconnectPolicy.MAX_ATTEMPTS] opens with backoff, reattaching the same emulator
 * on success (scrollback preserved). After the final failure the tab reports DISCONNECTED
 * and a manual [reconnect] retry re-runs the cycle.
 *
 * The open shells keep registering in the transport's `openShellsByServer` (Phase 1A), so
 * `disconnectIdle` never prunes a pooled session that backs a live tab.
 */
class TerminalSessionManager(
    private val shellOpener: TerminalShellOpener,
    private val handleFactory: TerminalTabHandleFactory,
    preferences: Flow<UserPreferences>,
    private val notifier: SshSessionNotifier? = null,
    backgroundDispatcher: CoroutineContext = Dispatchers.Default,
    private val maxHistoryPerServer: Int = DEFAULT_COMMAND_HISTORY_SIZE,
) {
    private val supervisorJob = SupervisorJob()
    private val scope = CoroutineScope(supervisorJob + backgroundDispatcher)
    private val tabMutex = Mutex()
    private val runtimes = mutableMapOf<String, TabRuntime>()

    /**
     * Per-tab session log, created on the first capture start and dropped when the tab
     * closes. Survives a capture stop so the transcript can still be exported; re-enabling
     * capture clears it and starts a fresh session log.
     */
    private val captureBuffers = mutableMapOf<String, SessionLogBuffer>()

    private val _tabs = MutableStateFlow<List<ManagedTerminalTab>>(emptyList())
    val tabs: StateFlow<List<ManagedTerminalTab>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow<String?>(null)
    val activeTabId: StateFlow<String?> = _activeTabId.asStateFlow()

    /** serverId -> most recent commands (oldest first); recorded only when the pref allows. */
    private val _commandHistory = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val commandHistory: StateFlow<Map<String, List<String>>> = _commandHistory.asStateFlow()

    private val _errors = MutableStateFlow<String?>(null)
    val errors: StateFlow<String?> = _errors.asStateFlow()

    @kotlin.concurrent.Volatile
    private var latestPreferences: UserPreferences = UserPreferences()

    init {
        scope.launch {
            preferences.collect { latestPreferences = it }
        }
        // The notifier owns the foreground-service lifecycle: every session-count change
        // starts/updates the ongoing notification; the last disconnect stops the service.
        // The StateFlow's initial empty value is skipped — there is no service to stop
        // before the first session ever opens.
        scope.launch {
            var hasSeenSessions = false
            _tabs.collect { tabList ->
                if (tabList.isEmpty() && !hasSeenSessions) return@collect
                hasSeenSessions = hasSeenSessions || tabList.isNotEmpty()
                runCatching {
                    if (tabList.isEmpty()) {
                        notifier?.clearSessionNotification()
                    } else {
                        notifier?.updateSessionNotification(
                            tabList.map { SessionTarget(it.server.id, it.tabId, it.server.name) },
                        )
                    }
                }.onFailure { Logger.w(it) { "SSH session notifier failed" } }
            }
        }
    }

    /**
     * Opens a shell for [server] (reusing an existing tab for the same node). A new tab may
     * receive an explicit one-shot [initialCommand] after start; an existing tab always selects
     * and stages that command in its memory-only review draft instead. The draft is never sent
     * or cleared by reconnect.
     */
    fun openSession(server: Server, initialCommand: String? = null) {
        scope.launch {
            tabMutex.withLock {
                _tabs.value.firstOrNull { it.server.id == server.id }?.let { existing ->
                    _activeTabId.value = existing.tabId
                    if (!initialCommand.isNullOrBlank() &&
                        (existing.reviewCommand.isBlank() || existing.reviewCommandFromIntent)
                    ) {
                        updateTab(existing.tabId) {
                            it.with(reviewCommand = initialCommand.trim(), reviewCommandFromIntent = true)
                        }
                    }
                    return@withLock
                }
                val prefs = latestPreferences
                val shell = try {
                    val opened = shellOpener.open(server, DEFAULT_TERMINAL_COLS, DEFAULT_TERMINAL_ROWS)
                    check(opened.isConnected.value) { "SSH shell closed before terminal attach" }
                    opened
                } catch (err: Exception) {
                    Logger.w(err) { "Interactive shell failed for ${server.name}" }
                    _errors.value = "SSH Shell failed: ${err.message}"
                    if (err is CancellationException) throw err
                    return@withLock
                }
                val handle = handleFactory.create(shell, prefs.terminalAppearance)
                val tabId = "tab-${Random.nextInt(10_000, 99_999)}"
                val tab = ManagedTerminalTab(
                    tabId = tabId,
                    server = server,
                    title = server.name.substringBefore('.'),
                    handle = handle,
                    state = TerminalConnectionState.CONNECTED,
                )
                runtimes[tabId] = TabRuntime(handle = handle, shellFlow = MutableStateFlow(shell))
                _tabs.update { it + tab }
                _activeTabId.value = tabId
                if (prefs.tmuxAutoAttach) {
                    handle.sendText(tmuxAttachCommand() + "\n")
                }
                if (!initialCommand.isNullOrBlank()) {
                    sendText(tabId, initialCommand.trim() + "\n")
                }
                scheduleWatcher(tabId)
            }
        }
    }

    fun selectTab(tabId: String) {
        if (_tabs.value.none { it.tabId == tabId }) return
        _activeTabId.value = tabId
    }

    /** Updates the active tab's memory-only review draft; never sends or records it. */
    fun updateReviewCommand(tabId: String, command: String) {
        if (_tabs.value.none { it.tabId == tabId }) return
        updateTab(tabId) { it.with(reviewCommand = command, reviewCommandFromIntent = false) }
    }

    fun clearReviewCommand(tabId: String) {
        if (_tabs.value.none { it.tabId == tabId }) return
        updateTab(tabId) { it.with(reviewCommand = "", reviewCommandFromIntent = false) }
    }

    /**
     * Explicitly sends the reviewed command. Only this path (or direct terminal input) can
     * execute a draft; reconnect and history/intent staging never call it.
     */
    fun submitReviewCommand(tabId: String): Boolean {
        val tab = _tabs.value.firstOrNull { it.tabId == tabId } ?: return false
        if (tab.state != TerminalConnectionState.CONNECTED) {
            _errors.value = "Reconnect ${tab.title} before running this command."
            return false
        }
        val command = tab.reviewCommand
        if (command.isBlank()) return false
        updateTab(tabId) { it.with(reviewCommand = "", reviewCommandFromIntent = false) }
        sendText(tabId, "$command\n")
        return true
    }

    /** Retains the last emulator measurement for open and every subsequent reattach. */
    fun resizePty(tabId: String, cols: Int, rows: Int) {
        if (cols <= 0 || rows <= 0 || _tabs.value.none { it.tabId == tabId }) return
        updateTab(tabId) { it.with(cols = cols, rows = rows) }
    }

    /**
     * Opt-in per-session log capture (Phase F). When [enabled], the tab's rendered PTY
     * output (the same hot `outputFlow` the emulator consumes, so this never steals bytes)
     * is recorded into a bounded [SessionLogBuffer]; the collector follows reconnect shell
     * swaps. When disabled the recording stops and the transcript is retained for export
     * until the tab closes or capture starts again (which clears and restarts it).
     */
    fun setSessionCapture(tabId: String, enabled: Boolean) {
        scope.launch {
            tabMutex.withLock {
                val runtime = runtimes[tabId] ?: return@withLock
                if (enabled) {
                    // Fresh capture: a previous capture's retained transcript is replaced.
                    captureBuffers[tabId] = SessionLogBuffer()
                    runtime.capturing = true
                    if (runtime.captureJob?.isActive != true) startCaptureCollector(tabId, runtime)
                    updateTab(tabId) { it.with(captureEnabled = true, hasSessionLog = true) }
                } else {
                    runtime.capturing = false
                    updateTab(tabId) { it.with(captureEnabled = false) }
                }
            }
        }
    }

    /**
     * The captured transcript for [tabId], or null when no session log exists (capture was
     * never enabled for the live tab). Exported verbatim: it is sanitized terminal screen
     * content, and credential deliveries never enter it (they ride stdin only).
     */
    suspend fun sessionLogTranscript(tabId: String): String? {
        val buffer = tabMutex.withLock { captureBuffers[tabId] } ?: return null
        return buffer.snapshot()
    }

    /**
     * One long-lived collector per tab, started at the first capture enable and running
     * until the tab closes. It stays subscribed while capture is off (gated by
     * [TabRuntime.capturing]) because re-subscribing to the shell's shared flow would
     * re-deliver its replayed tail — a fresh capture would start with pre-enable output.
     */
    private fun startCaptureCollector(tabId: String, runtime: TabRuntime) {
        val decoder = Utf8ChunkDecoder()
        runtime.captureJob = scope.launch {
            // Follow reconnect shell swaps: the previous shell's flow collection is
            // cancelled the moment the runtime reports a replacement (both are hot
            // shared flows, so cancelling a collection loses nothing).
            @OptIn(ExperimentalCoroutinesApi::class)
            runtime.shellFlow.flatMapLatest { shell -> shell.outputFlow }.collect { bytes ->
                // Decode before the gate so UTF-8 chunk carries stay continuous.
                val text = SessionLogTranscript.sanitize(decoder.decode(bytes))
                if (!runtime.capturing) return@collect
                val buffer = captureBuffers[tabId] ?: return@collect
                if (text.isNotEmpty()) buffer.append(text)
            }
        }
    }

    /** Explicit Disconnect: closes the shell channel and drops the tab; idempotent. */
    fun disconnect(tabId: String) {
        scope.launch {
            tabMutex.withLock {
                val tab = _tabs.value.firstOrNull { it.tabId == tabId } ?: return@withLock
                closeTabLocked(tab)
            }
        }
    }

    /** Closes every session — the foreground service's Disconnect action and app teardown. */
    fun disconnectAll() {
        scope.launch {
            tabMutex.withLock {
                _tabs.value.forEach { closeTabLocked(it) }
            }
        }
    }

    /** Manual retry from the Reconnect banner: a fresh full attempt cycle. */
    fun reconnect(tabId: String) {
        scope.launch {
            val tab = _tabs.value.firstOrNull { it.tabId == tabId } ?: return@launch
            if (tab.state != TerminalConnectionState.DISCONNECTED) return@launch
            runReconnectCycle(tab.tabId, tab.server.name)
        }
    }

    /**
     * Sends [text] to a tab, recording it in the per-server history when
     * `recordTerminalCommands` is on (Phase 7 item 4). Only newline-terminated input
     * counts as a command; character-level typing flows through the emulator, not here.
     */
    fun sendText(tabId: String, text: String) {
        scope.launch {
            val tab = _tabs.value.firstOrNull { it.tabId == tabId } ?: return@launch
            if (tab.state != TerminalConnectionState.CONNECTED) {
                _errors.value = "Reconnect ${tab.title} before sending terminal input."
                return@launch
            }
            tab.handle.sendText(text)
            if (latestPreferences.recordTerminalCommands && text.endsWith('\n')) {
                val command = text.trim()
                if (command.isNotEmpty()) {
                    _commandHistory.update { current ->
                        val updated = (current[tab.server.id].orEmpty() + command)
                            .takeLast(maxHistoryPerServer)
                        current + (tab.server.id to updated)
                    }
                }
            }
        }
    }

    fun sendExtraKey(tabId: String, key: ExtraKeyCode) {
        scope.launch {
            val tab = _tabs.value.firstOrNull { it.tabId == tabId } ?: return@launch
            if (tab.state != TerminalConnectionState.CONNECTED) {
                _errors.value = "Reconnect ${tab.title} before sending terminal input."
                return@launch
            }
            tab.handle.sendExtraKey(key)
        }
    }

    /** Clipboard paste routed through the emulator's `pasteText` (bracketed-paste aware). */
    fun pasteText(tabId: String, text: String) {
        scope.launch {
            val tab = _tabs.value.firstOrNull { it.tabId == tabId } ?: return@launch
            if (tab.state != TerminalConnectionState.CONNECTED) {
                _errors.value = "Reconnect ${tab.title} before pasting terminal input."
                return@launch
            }
            tab.handle.pasteText(text)
        }
    }

    fun clearError() {
        _errors.value = null
    }

    fun clearCommandHistory() {
        _commandHistory.value = emptyMap()
    }

    /** App teardown / tests: closes every session and stops the manager scope. */
    fun shutdown() {
        val drained = scope.launch {
            tabMutex.withLock {
                _tabs.value.forEach { closeTabLocked(it) }
            }
        }
        drained.invokeOnCompletion { supervisorJob.cancel() }
    }

    private suspend fun closeTabLocked(tab: ManagedTerminalTab) {
        runtimes.remove(tab.tabId)?.let { runtime ->
            runtime.watcherJob?.cancel()
            // Capture stops with the session and its buffer is released: the transcript is
            // a per-session artifact, never persisted anywhere.
            runtime.captureJob?.cancel()
        }
        captureBuffers.remove(tab.tabId)
        runCatching { tab.handle.close() }
            .onFailure { Logger.w(it) { "Failed to close terminal tab ${tab.tabId}" } }
        _tabs.update { current -> current.filterNot { it.tabId == tab.tabId } }
        if (_activeTabId.value == tab.tabId) {
            _activeTabId.value = _tabs.value.lastOrNull()?.tabId
        }
    }

    private fun scheduleWatcher(tabId: String) {
        val runtime = runtimes[tabId] ?: return
        val serverName = _tabs.value.firstOrNull { it.tabId == tabId }?.server?.name ?: return
        runtime.watcherJob = scope.launch {
            // Fires when the shell dies (network drop, server reboot); a user Disconnect
            // cancels this job first, so it never races a deliberate close.
            runtime.shell.isConnected.first { connected -> !connected }
            runReconnectCycle(tabId, serverName)
        }
    }

    private fun failureReason(err: Throwable): String =
        err.message?.takeIf { it.isNotBlank() } ?: err::class.simpleName.orEmpty().ifBlank { "Unknown failure" }

    private suspend fun runReconnectCycle(tabId: String, serverName: String) {
        val runtime = runtimes[tabId] ?: return
        val server = _tabs.value.firstOrNull { it.tabId == tabId }?.server ?: return
        updateTab(tabId) { it.with(state = TerminalConnectionState.RECONNECTING, reconnectAttempt = 0) }
        for (attempt in 1..TerminalReconnectPolicy.MAX_ATTEMPTS) {
            updateTab(tabId) { it.with(reconnectAttempt = attempt) }
            delay(TerminalReconnectPolicy.delayBeforeAttemptMs(attempt))
            val dims = _tabs.value.firstOrNull { it.tabId == tabId }?.let { it.cols to it.rows }
                ?: (DEFAULT_TERMINAL_COLS to DEFAULT_TERMINAL_ROWS)
            // Ownership of the replacement shell stays local until CONNECTED is published;
            // the finally block closes it on every other exit, including cancellation.
            var replacement: SshShellSession? = null
            try {
                val opened = try {
                    shellOpener.open(server, dims.first, dims.second).also {
                        check(it.isConnected.value) { "SSH shell closed before terminal reattach" }
                    }
                } catch (err: CancellationException) {
                    throw err
                } catch (err: Exception) {
                    Logger.d(err) { "Reconnect attempt $attempt failed for $serverName" }
                    updateTab(tabId) { it.with(failureReason = failureReason(err)) }
                    null
                }
                replacement = opened
                if (opened != null) {
                    val reattached = runCatching { runtime.handle.reattach(opened) }
                        .onFailure { err ->
                            Logger.w(err) { "Reattach failed for $serverName" }
                            updateTab(tabId) { it.with(failureReason = "Terminal reattach failed: ${failureReason(err)}") }
                        }
                    if (reattached.isSuccess) {
                        // Reconcile before publishing CONNECTED. A failed resize leaves the tab
                        // non-connected even though the shell exists, so the user can explicitly
                        // retry rather than trusting a PTY/emulator size mismatch.
                        val resized = runCatching { runtime.handle.reconcileDimensions(dims.first, dims.second) }
                            .onFailure { err ->
                                Logger.w(err) { "PTY resize reconciliation failed for $serverName" }
                                updateTab(tabId) { it.with(failureReason = "Terminal reattached, but PTY resize failed") }
                            }
                        if (resized.isFailure) {
                            runCatching { runtime.handle.reattach(runtime.shell) }
                                .onFailure { Logger.w(it) { "Terminal runtime rollback failed for $serverName" } }
                            continue
                        }
                        runtime.swapShell(opened)
                        replacement = null // ownership transferred to the live runtime
                        updateTab(tabId) {
                            it.with(state = TerminalConnectionState.CONNECTED, reconnectAttempt = null, failureReason = null)
                        }
                        scheduleWatcher(tabId)
                        return
                    }
                    // Reattach failed: the old runtime remains the dead shell and the tab stays
                    // non-connected. The finally block closes the unused replacement.
                }
            } finally {
                replacement?.let { runCatching { it.close() } }
            }
        }
        updateTab(tabId) { it.with(state = TerminalConnectionState.DISCONNECTED, reconnectAttempt = null) }
        runCatching { notifier?.notifySessionLost(SessionTarget(server.id, tabId, server.name)) }
    }

    private fun updateTab(tabId: String, transform: (ManagedTerminalTab) -> ManagedTerminalTab) {
        _tabs.update { current ->
            current.map { if (it.tabId == tabId) transform(it) else it }
        }
    }

    private companion object {
        const val DEFAULT_COMMAND_HISTORY_SIZE = 50
    }
}
