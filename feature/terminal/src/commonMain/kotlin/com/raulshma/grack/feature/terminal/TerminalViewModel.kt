package com.raulshma.grack.feature.terminal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.Snippet
import com.raulshma.grack.core.model.TerminalAppearance
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.extractRunbookVariables
import com.raulshma.grack.core.ssh.substituteRunbookVariables
import com.raulshma.grack.core.terminal.ExtraKeyCode
import com.raulshma.grack.core.terminal.ManagedTerminalTab
import com.raulshma.grack.core.terminal.TerminalConnectionState
import com.raulshma.grack.core.terminal.TerminalSessionManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TerminalUiState(
    val tabs: List<ManagedTerminalTab> = emptyList(),
    val activeTabId: String? = null,
    val servers: List<Server> = emptyList(),
    val snippets: List<Snippet> = emptyList(),
    val preferences: UserPreferences = UserPreferences(),
    val broadcastEnabled: Boolean = false,
    val ctrlLatched: Boolean = false,
    val altLatched: Boolean = false,
    val showSnippetsDrawer: Boolean = false,
    val showServerPicker: Boolean = false,
    val showHistoryDrawer: Boolean = false,
    /** Most recent commands for the active tab's node, oldest first. */
    val commandHistory: List<String> = emptyList(),
    val historyQuery: String = "",
    val pendingSnippetVariables: Pair<Snippet, List<String>>? = null,
    /** Immutable preview captured before a snippet/broadcast execution is confirmed. */
    val pendingConfirmation: TerminalConfirmation? = null,
    val errorMessage: String? = null,
    /**
     * Font size the terminal surface renders right now: a pinch in flight/recently settled
     * overrides the persisted value until the debounced preference write lands.
     */
    val terminalFontSizeSp: Float = 13f,
    /** Active tab's session log capture switch (runtime-only; never persisted). */
    val captureEnabled: Boolean = false,
    /** A session log exists for the active tab, so "Export session log" is offered. */
    val hasSessionLog: Boolean = false,
    /** Capture/export feedback (export written, refused, or failed); dismissible card. */
    val captureNotice: String? = null,
)

enum class TerminalConfirmationKind { SNIPPET, BROADCAST_INPUT, BROADCAST_KEY }

data class TerminalConfirmation(
    val kind: TerminalConfirmationKind,
    val command: String? = null,
    val key: ExtraKeyCode? = null,
    val snippetName: String? = null,
    val targetTabIds: List<String> = emptyList(),
    val targetNames: List<String> = emptyList(),
)

/**
 * Thin view onto the app-scoped [TerminalSessionManager] (Phase 7): the tabs and their
 * shells live in the manager, so leaving the SSH tab (which destroys this ViewModel)
 * no longer closes anything. Teardown happens only through the manager's explicit
 * Disconnect paths — per-tab [closeTab], the foreground service's Disconnect action
 * ([TerminalSessionManager.disconnectAll]), or process death. There is intentionally no
 * `onCleared` teardown any more.
 */
class TerminalViewModel(
    private val repository: GlassrackRepository,
    private val sshController: HomelabController,
    private val sessionManager: TerminalSessionManager,
) : ViewModel() {

    private val _broadcast = MutableStateFlow(false)
    private val _modifiers = MutableStateFlow(false to false)
    private val _showSnippets = MutableStateFlow(false)
    private val _showPicker = MutableStateFlow(false)
    private val _showHistory = MutableStateFlow(false)
    private val _historyQuery = MutableStateFlow("")
    private val _pendingVars = MutableStateFlow<Pair<Snippet, List<String>>?>(null)
    private val _pendingConfirmation = MutableStateFlow<TerminalConfirmation?>(null)
    private val _error = MutableStateFlow<String?>(null)

    /** Live pinch font size; null renders the persisted [UserPreferences] value. */
    private val _fontSizeOverrideSp = MutableStateFlow<Float?>(null)
    private val _captureNotice = MutableStateFlow<String?>(null)
    private var fontSizeWriteJob: Job? = null

    /** Latest persisted font size, so a settled pinch can scale from the current value. */
    @kotlin.concurrent.Volatile
    private var persistedFontSizeSp: Float = TerminalAppearance().fontSizeSp

    init {
        // The manager surfaces shell-open failures; re-home them into the view's error card.
        viewModelScope.launch {
            sessionManager.errors.collect { err ->
                if (err != null) {
                    _error.value = err
                    sessionManager.clearError()
                }
            }
        }
        viewModelScope.launch {
            repository.preferences.collect { persistedFontSizeSp = it.terminalAppearance.fontSizeSp }
        }
    }

    val uiState: StateFlow<TerminalUiState> = combine(
        sessionManager.tabs,
        sessionManager.activeTabId,
        sessionManager.commandHistory,
        repository.servers,
        repository.snippets,
        repository.preferences,
        _broadcast,
        _modifiers,
        _showSnippets,
        _showPicker,
        _showHistory,
        _historyQuery,
        _pendingVars,
        _pendingConfirmation,
        _error,
        _fontSizeOverrideSp,
        _captureNotice,
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val tabs = arr[0] as List<ManagedTerminalTab>
        val activeId = arr[1] as String?
        @Suppress("UNCHECKED_CAST")
        val historyByServer = arr[2] as Map<String, List<String>>
        @Suppress("UNCHECKED_CAST")
        val servers = arr[3] as List<Server>
        @Suppress("UNCHECKED_CAST")
        val snippets = arr[4] as List<Snippet>
        val prefs = arr[5] as UserPreferences
        val broadcast = arr[6] as Boolean
        @Suppress("UNCHECKED_CAST")
        val modifiers = arr[7] as Pair<Boolean, Boolean>
        val showSnip = arr[8] as Boolean
        val showPick = arr[9] as Boolean
        val showHistory = arr[10] as Boolean
        val historyQuery = arr[11] as String
        @Suppress("UNCHECKED_CAST")
        val pendingVars = arr[12] as Pair<Snippet, List<String>>?
        val pendingConfirmation = arr[13] as TerminalConfirmation?
        val err = arr[14] as String?
        val fontSizeOverride = arr[15] as Float?
        val captureNotice = arr[16] as String?
        val activeTab = tabs.firstOrNull { it.tabId == activeId }
        TerminalUiState(
            tabs = tabs,
            activeTabId = activeId,
            servers = servers,
            snippets = snippets,
            preferences = prefs,
            broadcastEnabled = broadcast,
            ctrlLatched = modifiers.first,
            altLatched = modifiers.second,
            showSnippetsDrawer = showSnip,
            showServerPicker = showPick,
            showHistoryDrawer = showHistory,
            commandHistory = activeId?.let { id ->
                tabs.firstOrNull { it.tabId == id }?.server?.id?.let { serverId -> historyByServer[serverId].orEmpty() }
            }.orEmpty(),
            historyQuery = historyQuery,
            pendingSnippetVariables = pendingVars,
            pendingConfirmation = pendingConfirmation,
            errorMessage = err,
            terminalFontSizeSp = fontSizeOverride ?: prefs.terminalAppearance.fontSizeSp,
            captureEnabled = activeTab?.captureEnabled ?: false,
            hasSessionLog = activeTab?.hasSessionLog ?: false,
            captureNotice = captureNotice,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TerminalUiState())

    fun openSessionForServer(serverId: String, initialCommand: String? = null) {
        viewModelScope.launch {
            val server = repository.getServerById(serverId)
            if (server == null) {
                _error.value = "Node unavailable: $serverId. It may have been deleted. Choose another node."
                return@launch
            }
            sessionManager.openSession(server, initialCommand)
        }
    }

    fun selectTab(tabId: String) {
        sessionManager.selectTab(tabId)
        _modifiers.value = false to false
        _pendingConfirmation.value = null
    }

    /** Explicit Disconnect of one tab; the shell channel closes here and only here. */
    fun closeTab(tabId: String) {
        sessionManager.disconnect(tabId)
        _modifiers.value = false to false
        _pendingConfirmation.value = null
    }

    /** Retry from the Reconnect banner. */
    fun reconnectActive() {
        stateActiveTabId()?.let { sessionManager.reconnect(it) }
        _modifiers.value = false to false
        _pendingConfirmation.value = null
    }

    fun sendExtraKey(code: ExtraKeyCode) {
        when (code) {
            ExtraKeyCode.CTRL -> _modifiers.update { (ctrl, alt) -> !ctrl to alt }
            ExtraKeyCode.ALT -> _modifiers.update { (ctrl, alt) -> ctrl to !alt }
            else -> Unit
        }
        // Modifier latches are purely local UI state; staging them for broadcast would send
        // a stray CTRL/ALT to every tab as well as latching it here.
        if (isLocalModifierKey(code)) return
        if (_broadcast.value) {
            requestBroadcastConfirmation(key = code)
        } else {
            stateActiveTabId()?.let { sessionManager.sendExtraKey(it, code) }
        }
    }

    fun sendText(text: String) {
        _modifiers.value = false to false
        if (_broadcast.value) {
            requestBroadcastConfirmation(text)
        } else {
            stateActiveTabId()?.let { sessionManager.sendText(it, text) }
        }
    }

    /**
     * Clipboard paste routed through the emulator's `pasteText` (Phase 7 item 4): the
     * emulator handles bracketed paste and large payloads instead of blind byte writes.
     */
    fun pasteFromClipboard(text: String) {
        _modifiers.value = false to false
        if (_broadcast.value) {
            requestBroadcastConfirmation(text)
        } else {
            stateActiveTabId()?.let { sessionManager.pasteText(it, text) }
        }
    }

    fun updateReviewCommand(command: String) {
        stateActiveTabId()?.let { sessionManager.updateReviewCommand(it, command) }
    }

    fun submitReviewCommand() {
        stateActiveTabId()?.let { sessionManager.submitReviewCommand(it) }
    }

    fun clearReviewCommand() {
        stateActiveTabId()?.let { sessionManager.clearReviewCommand(it) }
    }

    fun stageHistoryCommand(command: String) {
        stateActiveTabId()?.let { sessionManager.updateReviewCommand(it, command) }
        _showHistory.value = false
    }

    fun toggleBroadcast() {
        _broadcast.update { !it }
        _pendingConfirmation.value = null
    }

    fun resizeTerminal(cols: Int, rows: Int) {
        stateActiveTabId()?.let { sessionManager.resizePty(it, cols, rows) }
    }

    /**
     * A pinch gesture settled on the terminal surface: [scale] is the gesture's accumulated
     * zoom (1 == no change). The rendering updates immediately through the override while
     * the final value is written to preferences after a quiet period, so Settings stays in
     * sync without a DataStore write per gesture.
     */
    fun onTerminalPinchZoom(scale: Float) {
        val current = _fontSizeOverrideSp.value ?: persistedFontSizeSp
        val next = TerminalFontSizePolicy.fontSizeFromScale(current, scale)
        if (next == current) return
        _fontSizeOverrideSp.value = next
        fontSizeWriteJob?.cancel()
        fontSizeWriteJob = viewModelScope.launch {
            delay(TerminalFontSizePolicy.PREFERENCES_WRITE_DEBOUNCE_MS)
            val value = _fontSizeOverrideSp.value ?: return@launch
            if (TerminalFontSizePolicy.shouldCommit(value, persistedFontSizeSp)) {
                // Cache the committed value here, not just via the preferences flow:
                // a back-to-back pinch must scale from the just-written base even if the
                // DataStore emission is still in flight.
                persistedFontSizeSp = value
                repository.updatePreferences { prefs ->
                    prefs.copy(terminalAppearance = prefs.terminalAppearance.copy(fontSizeSp = value))
                }
            }
            // Either way the pinch is over: rendering falls back to the persisted value,
            // which now matches it — except for sub-epsilon jitter, which snaps back
            // rather than churning a DataStore write.
            _fontSizeOverrideSp.value = null
        }
    }

    /** Opt-in per-session log capture on the active tab; runtime-only, never persisted. */
    fun setSessionLogCapture(enabled: Boolean) {
        val tabId = stateActiveTabId() ?: return
        sessionManager.setSessionCapture(tabId, enabled)
        if (!enabled) return
        // Fresh capture: the retained transcript of a previous capture is replaced.
        _captureNotice.value = "Recording this session's output — export it from the terminal."
    }

    /** Dismisses the capture/export feedback card. */
    fun clearCaptureNotice() {
        _captureNotice.value = null
    }

    /**
     * Builds the session log payload for the export saver. Returns null when there is
     * nothing to export (capture never enabled, or an empty transcript), which the caller
     * reports as a refused export — no file is written.
     */
    suspend fun buildSessionLogExport(): String? {
        val tabId = stateActiveTabId() ?: return null
        val transcript = sessionManager.sessionLogTranscript(tabId).orEmpty()
        if (transcript.isBlank()) return null
        return transcript
    }

    fun reportSessionLogExportSuccess(sizeChars: Int) {
        _captureNotice.value = "Session log exported ($sizeChars characters)."
    }

    fun reportEmptySessionLogExport() {
        _captureNotice.value = "Nothing to export: the session log has no captured content yet."
    }

    fun reportSessionLogExportFailure() {
        _captureNotice.value = "Could not export the session log. Check that the destination is writable, then try again."
    }

    fun setShowSnippets(show: Boolean) {
        _showSnippets.value = show
        if (!show) _pendingConfirmation.value = null
    }
    fun setShowServerPicker(show: Boolean) { _showPicker.value = show }
    fun setShowHistory(show: Boolean) {
        _showHistory.value = show
        if (!show) _historyQuery.value = ""
    }

    fun setHistoryQuery(q: String) { _historyQuery.value = q }

    fun triggerSnippet(snippet: Snippet) {
        // One resolver for Terminal and Settings runbooks; identical prompts and substitution.
        val vars = extractRunbookVariables(snippet.commandTemplate)
        _showSnippets.value = false
        if (vars.isEmpty()) {
            requestSnippetExecution(snippet, snippet.commandTemplate)
        } else {
            _pendingVars.value = snippet to vars
        }
    }

    fun submitSnippetWithVars(values: Map<String, String>) {
        val (snippet, _) = _pendingVars.value ?: return
        val status = evaluateSnippetInputs(snippet.commandTemplate, values)
        if (!status.canRun) {
            _error.value = "Fill required parameters: ${status.missing.joinToString(", ")}"
            return
        }
        _pendingVars.value = null
        requestSnippetExecution(snippet, status.resolvedCommand)
    }

    fun dismissSnippetVars() { _pendingVars.value = null }
    fun confirmPendingExecution() {
        val pending = _pendingConfirmation.value ?: return
        val keyError = broadcastKeyError(pending.kind, pending.key != null)
        if (keyError != null) {
            _pendingConfirmation.value = null
            _error.value = keyError
            return
        }
        _pendingConfirmation.value = null
        val delivery = reconcileConfirmationTargets(pending, _tabs())
        if (delivery.targetTabIds.isEmpty()) {
            _error.value = "No captured tab is connected; nothing was sent"
            return
        }
        if (!delivery.complete) {
            _error.value = "${delivery.skippedTabIds.size} target(s) no longer connected and were skipped"
        }
        val targetIds = delivery.targetTabIds
        when (pending.kind) {
            TerminalConfirmationKind.SNIPPET -> {
                targetIds.forEach { sessionManager.sendText(it, "${pending.command.orEmpty()}\n") }
            }
            TerminalConfirmationKind.BROADCAST_INPUT -> {
                // Do not add a second newline: reviewed input may already contain one.
                targetIds.forEach { sessionManager.sendText(it, pending.command.orEmpty()) }
            }
            TerminalConfirmationKind.BROADCAST_KEY -> {
                // Validated before the confirmation was consumed above.
                val key = pending.key ?: return
                targetIds.forEach { sessionManager.sendExtraKey(it, key) }
            }
        }
    }

    fun dismissPendingConfirmation() { _pendingConfirmation.value = null }
    fun clearError() { _error.value = null }

    private fun requestSnippetExecution(snippet: Snippet, command: String) {
        val targets = _tabs()
        val connected = connectedBroadcastTargets(targets)
        val activeId = stateActiveTabId()
        if (_broadcast.value && targets.none { it.state == TerminalConnectionState.CONNECTED }) {
            _error.value = "No connected terminal tabs are available for broadcast."
            return
        }
        if (!_broadcast.value && (activeId == null || targets.none { it.tabId == activeId })) {
            _error.value = "Open or select a terminal tab before running a snippet."
            return
        }
        if (snippet.requiresConfirmation || _broadcast.value) {
            _pendingConfirmation.value = TerminalConfirmation(
                kind = if (_broadcast.value) TerminalConfirmationKind.BROADCAST_INPUT else TerminalConfirmationKind.SNIPPET,
                command = command,
                snippetName = snippet.name,
                targetTabIds = if (_broadcast.value) {
                    connected.map { it.id }
                } else {
                    listOf(activeId!!)
                },
                targetNames = if (_broadcast.value) {
                    connected.map { it.name }
                } else {
                    listOf(targets.first { it.tabId == activeId }.title)
                },
            )
            if (_broadcast.value && _pendingConfirmation.value?.targetTabIds.isNullOrEmpty()) {
                _pendingConfirmation.value = null
                _error.value = "No connected terminal tabs are available for broadcast."
            }
        } else {
            sessionManager.sendText(activeId!!, "$command\n")
        }
    }

    private fun requestBroadcastConfirmation(text: String? = null, key: ExtraKeyCode? = null) {
        val targets = connectedBroadcastTargets(_tabs())
        if (targets.isEmpty()) {
            _error.value = "No connected terminal tabs are available for broadcast."
            return
        }
        _pendingConfirmation.value = TerminalConfirmation(
            kind = if (key != null) TerminalConfirmationKind.BROADCAST_KEY else TerminalConfirmationKind.BROADCAST_INPUT,
            command = text,
            key = key,
            targetTabIds = targets.map { it.id },
            targetNames = targets.map { it.name },
        )
    }

    private fun _tabs(): List<ManagedTerminalTab> = sessionManager.tabs.value

    private fun stateActiveTabId(): String? = sessionManager.activeTabId.value
}
