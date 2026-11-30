package com.raulshma.grack.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raulshma.grack.core.database.BackupRestorePlan
import com.raulshma.grack.core.database.BackupRestorePreview
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.database.PreferencesReadIssue
import com.raulshma.grack.core.model.AlertMetric
import com.raulshma.grack.core.model.AlertRule
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.DensityMode
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.Snippet
import com.raulshma.grack.core.model.SshKeyAlgorithm
import com.raulshma.grack.core.model.SshKeyRecord
import com.raulshma.grack.core.model.StorageUnit
import com.raulshma.grack.core.model.TemperatureUnit
import com.raulshma.grack.core.model.TerminalCursorShape
import com.raulshma.grack.core.model.TerminalThemePreset
import com.raulshma.grack.core.model.ThemeVariant
import com.raulshma.grack.core.model.ScheduleValidation
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.model.selectingThemeVariant
import com.raulshma.grack.core.model.parseScheduleSpec
import com.raulshma.grack.core.model.snippetTargetServers
import com.raulshma.grack.core.model.validateSnippetSchedule
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.security.NotificationGate
import com.raulshma.grack.core.security.SshKeyGenerator
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.OperationReceipt
import com.raulshma.grack.core.ssh.extractRunbookVariables
import com.raulshma.grack.core.ssh.missingRunbookVariables
import com.raulshma.grack.core.ssh.substituteRunbookVariables
import com.raulshma.grack.feature.actiongate.ActionGate
import com.raulshma.grack.feature.actiongate.GateEffect
import com.raulshma.grack.feature.actiongate.PendingActionConfirmation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Bounded fan-out: a large cluster never opens one concurrent shell per node at once. */
const val RUNBOOK_MAX_CONCURRENCY: Int = 3

data class SettingsUiState(
    val preferences: UserPreferences = UserPreferences(),
    val sshKeys: List<SshKeyRecord> = emptyList(),
    val snippets: List<Snippet> = emptyList(),
    val snippetQuery: String = "",
    val alertRules: List<AlertRule> = emptyList(),
    val servers: List<Server> = emptyList(),
    val statusMessage: String? = null,
    val notificationsEnabled: Boolean = true,
    val preferencesReadIssue: PreferencesReadIssue? = null,
    val pendingBroadcastSnippet: Snippet? = null,
    val backupPreview: BackupRestorePreview? = null,
    val backupBusy: Boolean = false,
    val runbookExecution: RunbookExecutionState = RunbookExecutionState(),
)

/** Deterministic, collision-free id for a newly created local entity. */
internal fun nextEntityId(prefix: String, existing: Set<String>, attempt: Int = 0): String {
    var candidate = "$prefix-${10000 + (kotlin.math.abs(attempt) % 90000)}"
    while (candidate in existing) {
        candidate = "$prefix-${candidate.substringAfterLast('-').toInt() + 1}"
    }
    return candidate
}

/** Display/persist clamp for the scrollback preference; termlib caps at 1000 lines. */
internal fun clampedScrollback(lines: Int): Int =
    lines.coerceIn(SettingsViewModel.MIN_SCROLLBACK_LINES, SettingsViewModel.MAX_SCROLLBACK_LINES)

/** Shared by the editor and ViewModel; invalid text never falls back to a default threshold. */
internal fun alertThresholdError(metric: AlertMetric, thresholdRaw: String): String? {
    val threshold = thresholdRaw.trim().toFloatOrNull()
        ?: return "Enter a finite numeric threshold."
    if (!threshold.isFinite()) return "Enter a finite numeric threshold."
    return when (metric) {
        AlertMetric.CPU_PCT, AlertMetric.RAM_PCT, AlertMetric.DISK_PCT ->
            if (threshold in 0f..100f) null else "Percentage thresholds must be between 0% and 100%."
        AlertMetric.TEMP_C ->
            if (threshold in -100f..200f) null else "Temperature thresholds must be between -100°C and 200°C."
        AlertMetric.SERVER_OFFLINE -> when {
            // The engine compares an integer failed-poll count; a fractional threshold would
            // be accepted here but never fire at the value the operator typed.
            threshold % 1f != 0f -> "Offline thresholds must be a whole number of polls."
            threshold in 1f..100f -> null
            else -> "Offline thresholds must be a positive count no greater than 100."
        }
    }
}

internal fun alertThresholdHint(metric: AlertMetric): String = when (metric) {
    AlertMetric.CPU_PCT, AlertMetric.RAM_PCT, AlertMetric.DISK_PCT -> "0–100%"
    AlertMetric.TEMP_C -> "-100–200°C"
    AlertMetric.SERVER_OFFLINE -> "1–100 whole failed polls; the engine alerts after 3 failed polls"
}

class SettingsViewModel private constructor(
    private val repository: GlassrackRepository,
    private val controller: HomelabController,
    private val notificationGate: NotificationGate,
    private val biometrics: ActionGate.BiometricAdapter,
) : ViewModel() {

    constructor(
        repository: GlassrackRepository,
        controller: HomelabController,
        notificationGate: NotificationGate,
        biometricGate: BiometricGate,
    ) : this(repository, controller, notificationGate, object : ActionGate.BiometricAdapter {
        override fun canAuthenticate(): Boolean = biometricGate.canAuthenticate()
        override suspend fun authenticate(title: String, subtitle: String): Boolean =
            biometricGate.authenticate(title, subtitle)
    })

    internal constructor(
        repository: GlassrackRepository,
        controller: HomelabController,
        notificationGate: NotificationGate,
        canAuthenticate: () -> Boolean,
        authenticate: suspend (String, String) -> Boolean,
    ) : this(repository, controller, notificationGate, object : ActionGate.BiometricAdapter {
        override fun canAuthenticate(): Boolean = canAuthenticate()
        override suspend fun authenticate(title: String, subtitle: String): Boolean = authenticate(title, subtitle)
    })

    private val _message = MutableStateFlow<String?>(null)
    // Synchronous counters: two rapid saves must get different ids even before the
    // repository's observable flow catches up with the first write.
    private var snippetIdAttempt = 0
    private var ruleIdAttempt = 0
    private val _snippetQuery = MutableStateFlow("")
    private val _notificationsEnabled = MutableStateFlow(notificationGate.areNotificationsEnabled())
    private val _pendingBroadcastSnippet = MutableStateFlow<Snippet?>(null)
    private val _runbookExecution = MutableStateFlow(RunbookExecutionState())
    val runbookExecution: StateFlow<RunbookExecutionState> = _runbookExecution.asStateFlow()

    /**
     * The canonical gate: Safe Read-Only, biometric and hold-to-confirm decisions all come
     * from one place; a refusal writes exactly one honest BLOCKED audit per target.
     */
    private val runbookGate = ActionGate(
        scope = viewModelScope,
        preferences = { uiState.value.preferences },
        biometrics = biometrics,
        onEffect = { effect -> applyRunbookGateEffect(effect) },
        recordRefusal = { request, reason ->
            controller.recordBlockedAction(
                server = request.server,
                category = request.category,
                actionTitle = request.actionTitle,
                command = request.command,
                reason = reason,
                triggerSource = com.raulshma.grack.core.model.TriggerSource.UI,
            )
            _runbookExecution.update { state ->
                state.copy(rows = state.rows.map {
                    if (it.status == RunbookRowStatus.QUEUED) it.copy(
                        status = RunbookRowStatus.BLOCKED,
                        error = reason,
                    ) else it
                })
            }
        },
    )
    private var restorePlan: BackupRestorePlan? = null
    private val _backupPreview = MutableStateFlow<BackupRestorePreview?>(null)
    private val _backupBusy = MutableStateFlow(false)
    private var preferencesRecoveryJob: Job? = null

    val uiState: StateFlow<SettingsUiState> = combine(
        repository.preferences,
        repository.sshKeys,
        repository.snippets,
        repository.alertRules,
        repository.servers,
        _message,
        _snippetQuery,
        _notificationsEnabled,
        repository.preferencesReadIssue,
        _pendingBroadcastSnippet,
        _backupPreview,
        _backupBusy,
        _runbookExecution,
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        SettingsUiState(
            preferences = arr[0] as UserPreferences,
            sshKeys = arr[1] as List<SshKeyRecord>,
            snippets = arr[2] as List<Snippet>,
            alertRules = arr[3] as List<AlertRule>,
            servers = arr[4] as List<Server>,
            statusMessage = arr[5] as String?,
            snippetQuery = arr[6] as String,
            notificationsEnabled = arr[7] as Boolean,
            preferencesReadIssue = arr[8] as PreferencesReadIssue?,
            pendingBroadcastSnippet = arr[9] as Snippet?,
            backupPreview = arr[10] as BackupRestorePreview?,
            backupBusy = arr[11] as Boolean,
            runbookExecution = arr[12] as RunbookExecutionState,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsUiState())

    fun setSnippetQuery(q: String) { _snippetQuery.value = q }

    fun updatePreferences(transform: (UserPreferences) -> UserPreferences) {
        viewModelScope.launch { repository.updatePreferences(transform) }
    }

    /** Coalesces repeated taps and becomes a no-op once the damaged data has been repaired. */
    fun recoverPreferencesWithDefaults() {
        if (preferencesRecoveryJob?.isActive == true || repository.preferencesReadIssue.value == null) return
        preferencesRecoveryJob = viewModelScope.launch {
            try {
                repository.recoverPreferencesWithDefaults()
                _message.value = "Damaged settings were reset to defaults"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                _message.value = "Could not reset settings: ${err.message ?: "unknown error"}"
            }
        }
    }

    /** Re-reads the OS notification permission, e.g. after returning from system settings. */
    fun refreshNotificationState() {
        _notificationsEnabled.value = notificationGate.areNotificationsEnabled()
    }

    fun openNotificationSettings() {
        notificationGate.openNotificationSettings()
    }

    fun generateSshKey(alias: String, algorithm: SshKeyAlgorithm, passphrase: String?) {
        viewModelScope.launch {
            runCatching {
                val generated = SshKeyGenerator.generateKeyPair(alias.ifBlank { "glassrack-${algorithm.name.lowercase()}" }, algorithm, passphrase)
                repository.saveSshKey(generated.record, generated.privateKeyPem, generated.passphrase)
                _message.value = "Generated ${algorithm.name} key '${generated.record.alias}' (${generated.record.fingerprintSha256})"
            }.onFailure { err ->
                _message.value = "Key generation failed: ${err.message}"
            }
        }
    }

    fun importSshKey(alias: String, privateKeyPem: String, passphrase: String?) {
        viewModelScope.launch {
            runCatching {
                val imported = SshKeyGenerator.parseImportedPrivateKey(alias.ifBlank { "imported-key" }, privateKeyPem, passphrase)
                repository.saveSshKey(imported.record, imported.privateKeyPem, imported.passphrase)
                _message.value = "Imported key '${imported.record.alias}' (${imported.record.fingerprintSha256})"
            }.onFailure { err ->
                _message.value = "Import failed: ${err.message}"
            }
        }
    }

    fun deployPublicKey(key: SshKeyRecord, server: Server) {
        viewModelScope.launch {
            val res = controller.deployPublicKey(server, key.publicKeyOpenSsh)
            _message.value = if (res.exitCode == 0) {
                "Deployed '${key.alias}' to ${server.name}"
            } else {
                "Deploy failed: ${res.stderr.ifBlank { "exit ${res.exitCode}" }}"
            }
        }
    }

    fun deleteSshKey(id: String) {
        viewModelScope.launch {
            try {
                repository.deleteSshKey(id)
                _message.value = "SSH key deleted"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                _message.value = "Could not delete SSH key: ${err.message ?: "unknown error"}"
            }
        }
    }

    /**
     * Known-hosts manager (Phase 8): clears the node's trusted host-key fingerprint so the
     * next connect re-runs the TOFU verification. Audited as CONFIG by the controller.
     */
    fun forgetHostKey(server: Server) {
        viewModelScope.launch {
            controller.forgetHostKey(server).fold(
                onSuccess = { _message.value = "Forgot host key for ${server.name}; the next connect verifies it again" },
                onFailure = { err -> _message.value = "Forget failed: ${err.message}" },
            )
        }
    }

    fun saveSnippet(
        name: String,
        template: String,
        tagsCsv: String,
        requiresConfirm: Boolean,
        snippetId: String? = null,
    ) {
        if (name.isBlank() || template.isBlank()) {
            _message.value = "Runbook name and command are required"
            return
        }
        val existing = snippetId?.let { id -> uiState.value.snippets.firstOrNull { it.id == id } }
        if (snippetId != null && existing == null) {
            _message.value = "Runbook no longer exists; reload Settings and try again"
            return
        }
        if (existing != null && !existing.requiresConfirmation && requiresConfirm &&
            parseScheduleSpec(existing.scheduleSpec) != null
        ) {
            _message.value = "Remove this runbook's schedule before enabling confirmation. Scheduled runs cannot be gated."
            return
        }
        val idAttempt = snippetIdAttempt++
        viewModelScope.launch {
            try {
                val tags = tagsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val snippet = existing?.copy(
                    name = name.trim(),
                    commandTemplate = template.trim(),
                    targetTags = tags,
                    requiresConfirmation = requiresConfirm,
                ) ?: Snippet(
                    id = nextEntityId(
                        "snip",
                        repository.snippets.first().mapTo(mutableSetOf()) { it.id },
                        idAttempt,
                    ),
                    name = name.trim(),
                    commandTemplate = template.trim(),
                    targetTags = tags,
                    requiresConfirmation = requiresConfirm,
                    sortOrder = uiState.value.snippets.size,
                )
                repository.upsertSnippet(snippet)
                _message.value = if (existing == null) "Runbook '${snippet.name}' saved" else "Runbook '${snippet.name}' updated"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                _message.value = "Could not save runbook: ${err.message ?: "unknown error"}"
            }
        }
    }

    /**
     * Starts a manual broadcast. A confirmation-requiring runbook only exposes a pending
     * request here; no SSH call is made until [confirmBroadcastSnippet] after the UI gate.
     */
    /** A refused broadcast is a fact for every target, not just a message in the sheet. */
    private fun recordBroadcastBlocked(snippet: Snippet) {
        val targets = snippetTargetServers(uiState.value.servers, snippet.targetTags)
        if (targets.isEmpty()) return
        viewModelScope.launch {
            // Ledger writes must survive the sheet closing immediately after the refusal.
            withContext(NonCancellable) {
                targets.forEach { target ->
                    controller.recordBlockedAction(
                        server = target,
                        category = AuditCategory.SSH,
                        actionTitle = "Broadcast: ${snippet.name}",
                        command = snippet.commandTemplate,
                        reason = "Safe Read-Only Mode is active",
                    )
                }
            }
        }
    }

    fun broadcastSnippet(snippet: Snippet) {
        if (uiState.value.preferences.safeReadOnlyMode) {
            _message.value = "Blocked: Safe Read-Only Mode active"
            recordBroadcastBlocked(snippet)
            return
        }
        if (snippetTargetServers(uiState.value.servers, snippet.targetTags).isEmpty()) {
            _message.value = "No nodes match '${snippet.name}'"
            return
        }
        if (snippet.requiresConfirmation) {
            _pendingBroadcastSnippet.value = snippet
            return
        }
        executeBroadcast(snippet)
    }

    fun confirmBroadcastSnippet() {
        val snippet = _pendingBroadcastSnippet.value ?: return
        _pendingBroadcastSnippet.value = null
        executeBroadcast(snippet)
    }

    fun dismissBroadcastConfirmation() {
        _pendingBroadcastSnippet.value = null
    }

    private fun executeBroadcast(snippet: Snippet) {
        if (uiState.value.preferences.safeReadOnlyMode) {
            _message.value = "Blocked: Safe Read-Only Mode active"
            recordBroadcastBlocked(snippet)
            return
        }
        viewModelScope.launch {
            try {
                val targets = snippetTargetServers(uiState.value.servers, snippet.targetTags)
                if (targets.isEmpty()) {
                    _message.value = "No nodes match '${snippet.name}'"
                    return@launch
                }
                val results = coroutineScope {
                    targets.map { srv ->
                        async {
                            controller.executeAuditedAction(
                                server = srv,
                                category = AuditCategory.SSH,
                                actionTitle = "Broadcast: ${snippet.name}",
                                command = snippet.commandTemplate,
                                streaming = true,
                            )
                        }
                    }.awaitAll()
                }
                val succeeded = results.count { it.exitCode == 0 }
                val failed = results.size - succeeded
                _message.value = if (failed == 0) {
                    "Broadcast '${snippet.name}' succeeded on $succeeded/${results.size} node(s)"
                } else {
                    "Broadcast '${snippet.name}': $succeeded succeeded, $failed failed. See audit history."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                _message.value = "Broadcast '${snippet.name}' failed: ${err.message ?: "unknown error"}"
            }
        }
    }

    // ------------------------------------------------------------------
    // Runbook execution center: immutable preview, audited fan-out, honest receipts.
    // ------------------------------------------------------------------

    /** Snapshot the fully resolved command and target list before any node is dispatched. */
    fun prepareRunbookExecution(snippet: Snippet, values: Map<String, String> = emptyMap()) {
        // Re-preparing under a staged gate or biometric prompt would leave confirm() holding
        // the old command/targets while the sheet displays the new ones.
        if (!canReprepareRunbook(_runbookExecution.value)) return
        val resolved = substituteRunbookVariables(snippet.commandTemplate, values)
        val targets = snippetTargetServers(uiState.value.servers, snippet.targetTags)
        val preview = RunbookExecutionPreview(
            runbookId = snippet.id,
            runbookName = snippet.name,
            resolvedCommand = resolved,
            variables = extractRunbookVariables(snippet.commandTemplate),
            missingVariables = missingRunbookVariables(snippet.commandTemplate, values),
            targetIds = targets.map { it.id },
            targetNames = targets.map { it.name },
            createdAtEpochMs = currentTimeEpochMs(),
        )
        _runbookExecution.value = RunbookExecutionState(
            preview = preview,
            rows = targets.map {
                RunbookNodeRow(serverId = it.id, serverName = it.name, status = RunbookRowStatus.QUEUED)
            },
        )
    }

    /** Request execution through the one gate; Safe Mode, biometrics and dialogs are honoured. */
    fun requestRunbookExecution(values: Map<String, String>? = null) {
        if (values != null) {
            // Reprepare with what the operator actually typed; the preview snapshot would
            // otherwise still report those variables as missing.
            val id = _runbookExecution.value.preview?.runbookId
            val snippet = uiState.value.snippets.firstOrNull { it.id == id } ?: return
            prepareRunbookExecution(snippet, values)
        }
        val state = _runbookExecution.value
        val preview = state.preview ?: return
        val ready = if (values != null) {
            RunbookInputPolicy.readyFor(preview, values)
        } else preview.canExecute
        if (!ready || state.isRunning) return
        val anchor = uiState.value.servers.firstOrNull { it.id == preview.targetIds.first() } ?: return
        runbookGate.submit(
            PendingActionConfirmation(
                server = anchor,
                category = AuditCategory.SSH,
                actionTitle = "Runbook: ${preview.runbookName}",
                command = preview.resolvedCommand,
                dialogTitle = "Run ${preview.runbookName}?",
                dialogDescription = "Targets: ${preview.targetNames.joinToString(", ")}\n" +
                    "Command: ${preview.resolvedCommand}",
                execute = { executeRunbook() },
            ),
            destructive = false,
        )
    }

    private fun applyRunbookGateEffect(effect: GateEffect) {
        when (effect) {
            is GateEffect.Stage -> _runbookExecution.update { it.copy(pendingConfirmation = true) }
            is GateEffect.Execute -> {
                _runbookExecution.update { it.copy(pendingConfirmation = false, isAuthenticating = false) }
                runbookJob = viewModelScope.launch { effect.request.execute() }
            }
            is GateEffect.Blocked -> _runbookExecution.update {
                it.copy(pendingConfirmation = false, isAuthenticating = false)
            }
            is GateEffect.BusyRefusal -> Unit // the running runbook keeps its staged confirmation
            is GateEffect.Cancelled -> _runbookExecution.update {
                it.copy(pendingConfirmation = false, isAuthenticating = false)
            }
            is GateEffect.Authenticating -> _runbookExecution.update {
                it.copy(isAuthenticating = effect.active)
            }
        }
    }

    fun confirmRunbookExecution() = runbookGate.confirm()
    fun cancelRunbookGate() = runbookGate.cancel()

    private var runbookJob: Job? = null

    private suspend fun executeRunbook(retryFailuresOnly: Boolean = false) {
        val snapshot = _runbookExecution.value.preview ?: return
        val allTargets = uiState.value.servers.filter { it.id in snapshot.targetIds }
        val targets = if (retryFailuresOnly) {
            val retryIds = _runbookExecution.value.rows
                .filter { it.status in setOf(RunbookRowStatus.FAILED, RunbookRowStatus.CANCELLED, RunbookRowStatus.BLOCKED) }
                .map { it.serverId }.toSet()
            allTargets.filter { it.id in retryIds }
        } else allTargets
        if (targets.isEmpty()) {
            _runbookExecution.update { it.copy(isRunning = false) }
            return
        }

        _runbookExecution.update { state ->
            state.copy(
                isRunning = true,
                rows = state.rows.map { row ->
                    if (row.status == RunbookRowStatus.SUCCESS || !retryFailuresOnly) {
                        if (row.serverId in targets.map { it.id }) {
                            row.copy(status = RunbookRowStatus.QUEUED, error = null, output = "", auditId = null)
                        } else row
                    } else row
                },
            )
        }
        val permits = Semaphore(RUNBOOK_MAX_CONCURRENCY)
        val job = try {
            coroutineScope {
                targets.map { server ->
                async {
                    permits.withPermit {
                        val started = currentTimeEpochMs()
                        _runbookExecution.update { state ->
                            state.copy(rows = state.rows.map {
                                if (it.serverId == server.id) it.copy(
                                    status = RunbookRowStatus.RUNNING,
                                    error = null,
                                    durationMs = 0L,
                                ) else it
                            })
                        }
                        val outcome: RunbookNodeRow = try {
                            val receipt: OperationReceipt = controller.executeAuditedOperation(
                                server = server,
                                category = AuditCategory.SSH,
                                actionTitle = "Runbook: ${snapshot.runbookName}",
                                command = snapshot.resolvedCommand,
                                streaming = true,
                                onStreamChunk = { chunk ->
                                    _runbookExecution.update { state ->
                                        state.copy(rows = state.rows.map {
                                            if (it.serverId == server.id) it.copy(output = (it.output + chunk).takeLast(4000)) else it
                                        })
                                    }
                                },
                            )
                            val ok = receipt.outcome == com.raulshma.grack.core.model.AuditOutcome.SUCCESS
                            RunbookNodeRow(
                                serverId = server.id,
                                serverName = server.name,
                                status = if (ok) RunbookRowStatus.SUCCESS else RunbookRowStatus.FAILED,
                                output = receipt.exec.stdout.takeLast(4000),
                                error = receipt.exec.stderr.takeIf { it.isNotBlank() },
                                auditId = receipt.auditId,
                                durationMs = currentTimeEpochMs() - started,
                            )
                        } catch (cancelled: CancellationException) {
                            RunbookNodeRow(
                                serverId = server.id,
                                serverName = server.name,
                                status = RunbookRowStatus.CANCELLED,
                                error = "Cancelled before completion",
                                durationMs = currentTimeEpochMs() - started,
                            )
                        } catch (err: Exception) {
                            RunbookNodeRow(
                                serverId = server.id,
                                serverName = server.name,
                                status = RunbookRowStatus.FAILED,
                                error = err.message ?: "Execution failed",
                                durationMs = currentTimeEpochMs() - started,
                            )
                        }
                        _runbookExecution.update { state ->
                            state.copy(rows = state.rows.map { if (it.serverId == server.id) outcome else it })
                        }
                    }
                }
            }
            }
        } finally {
            // Cancellation must settle the sheet even when it throws out of coroutineScope.
            _runbookExecution.update { it.copy(isRunning = false) }
        }
    }

    fun cancelRemainingRunbookNodes() {
        runbookJob?.cancel()
        _runbookExecution.update {
            it.withCancelledNodes("Cancelled before dispatch")
        }
    }

    fun retryFailedRunbookNodes() {
        // Reserve synchronously: two rapid taps before the coroutine starts would otherwise
        // dispatch the same failed rows twice.
        if (_runbookExecution.value.isRunning) return
        _runbookExecution.update { it.copy(isRunning = true) }
        runbookJob = viewModelScope.launch { executeRunbook(retryFailuresOnly = true) }
    }

    fun dismissRunbookExecution() {
        runbookJob?.cancel()
        _runbookExecution.value = RunbookExecutionState()
    }

    fun deleteSnippet(id: String) {
        viewModelScope.launch {
            try {
                repository.deleteSnippet(id)
                _message.value = "Runbook deleted"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                _message.value = "Could not delete runbook: ${err.message ?: "unknown error"}"
            }
        }
    }

    /**
     * Saves (or clears) a runbook's schedule (Phase 4). Confirmation-requiring snippets are
     * rejected with the validator's explanation — they cannot run unattended. Saving a
     * schedule also clears the previous run's streak bookkeeping: the failure-streak lives
     * in `lastRunStatus`, and a (re)scheduled runbook starts with a clean slate.
     */
    fun saveSchedule(snippet: Snippet, specRaw: String?, targets: List<String>) {
        val spec = parseScheduleSpec(specRaw)
        val validation = validateSnippetSchedule(snippet, spec)
        if (validation is ScheduleValidation.Invalid) {
            _message.value = validation.reason
            return
        }
        viewModelScope.launch {
            repository.upsertSnippet(
                snippet.copy(
                    scheduleSpec = specRaw,
                    scheduleTargets = targets,
                    lastRunEpochMs = null,
                    lastRunStatus = null,
                ),
            )
            _message.value = when (spec) {
                null -> "Schedule cleared for '${snippet.name}'"
                else -> "Scheduled '${snippet.name}' ($specRaw)"
            }
        }
    }

    fun addAlertRule(name: String, metric: AlertMetric, thresholdRaw: String) {
        val error = alertThresholdError(metric, thresholdRaw)
        if (error != null) {
            _message.value = error
            return
        }
        val threshold = thresholdRaw.trim().toFloat() // validated above; never a fallback value
        val idAttempt = ruleIdAttempt++
        viewModelScope.launch {
            try {
                repository.upsertAlertRule(
                    AlertRule(
                        id = nextEntityId(
                            "rule",
                            repository.alertRules.first().mapTo(mutableSetOf()) { it.id },
                            idAttempt,
                        ),
                        name = name.ifBlank { "${metric.name.replace('_', ' ')} ≥ $threshold" },
                        metric = metric,
                        threshold = threshold,
                        enabled = true,
                    ),
                )
                _message.value = "Alert rule saved"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                _message.value = "Could not save alert rule: ${err.message ?: "unknown error"}"
            }
        }
    }

    fun toggleAlertRule(rule: AlertRule) {
        viewModelScope.launch {
            try {
                repository.upsertAlertRule(rule.copy(enabled = !rule.enabled))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                _message.value = "Could not update alert rule: ${err.message ?: "unknown error"}"
            }
        }
    }

    fun deleteAlertRule(id: String) {
        viewModelScope.launch {
            try {
                repository.deleteAlertRule(id)
                _message.value = "Alert rule deleted"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                _message.value = "Could not delete alert rule: ${err.message ?: "unknown error"}"
            }
        }
    }

    suspend fun exportEncryptedBackup(passphrase: String): String {
        return repository.exportEncryptedBackup(passphrase, currentTimeEpochMs())
    }

    /** Decrypts and validates only. No write occurs until [applyBackupRestore]. */
    fun previewBackupRestore(bundleJson: String, passphrase: String) {
        clearBackupPreview()
        viewModelScope.launch {
            _backupBusy.value = true
            try {
                val plan = repository.previewEncryptedBackupRestore(bundleJson, passphrase)
                restorePlan = plan
                _backupPreview.value = plan.preview
                _message.value = "Backup decrypted and validated. Review the restore summary before applying."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                restorePlan = null
                _backupPreview.value = null
                _message.value = "Restore preview failed: ${err.message ?: "malformed or unreadable backup"}"
            } finally {
                _backupBusy.value = false
            }
        }
    }

    /** Called only by the explicit confirmation button after [previewBackupRestore]. */
    fun applyBackupRestore() {
        val plan = restorePlan
        if (plan == null || _backupBusy.value) {
            _message.value = if (plan == null) "Preview a valid backup before restoring" else null
            return
        }
        viewModelScope.launch {
            _backupBusy.value = true
            try {
                repository.applyEncryptedBackupRestore(plan)
                val preview = plan.preview
                restorePlan = null
                _backupPreview.value = null
                _message.value = buildString {
                    append("Backup restored: ${preview.counts.total} record(s) merged/upserted")
                    append(" (${preview.conflicts.total} matching ID(s) replaced). ")
                    append("Preferences replaced. Metric samples and audit history were excluded; ")
                    append("${preview.omittedPrivateKeys} private key(s) omitted.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                // Always discard the plan after an apply failure so the user must review a
                // fresh preview; validation failures occur before writes and preference-write
                // failures roll the Room transaction back.
                restorePlan = null
                _backupPreview.value = null
                _message.value = "Restore failed: ${err.message ?: "unknown error"}"
            } finally {
                _backupBusy.value = false
            }
        }
    }

    fun clearBackupPreview() {
        if (!_backupBusy.value) {
            restorePlan = null
            _backupPreview.value = null
        }
    }

    fun setMessage(msg: String?) { _message.value = msg }

    /** Obsidian flips the app to dark so the selection takes effect immediately. */
    fun setThemeVariant(v: ThemeVariant) = updatePreferences { it.selectingThemeVariant(v) }
    fun setSeedColor(argb: Long) = updatePreferences { it.copy(seedColorArgb = argb) }
    fun setDensity(d: DensityMode) = updatePreferences { it.copy(densityMode = d) }
    fun setConfirmationLevel(c: ConfirmationLevel) = updatePreferences { it.copy(destructiveConfirmation = c) }
    fun setTempUnit(u: TemperatureUnit) = updatePreferences { it.copy(temperatureUnit = u) }
    fun setStorageUnit(u: StorageUnit) = updatePreferences { it.copy(storageUnit = u) }
    fun setTerminalPreset(p: TerminalThemePreset) = updatePreferences {
        it.copy(terminalAppearance = it.terminalAppearance.copy(themePreset = p))
    }

    /** Default poll interval applied to newly onboarded nodes. */
    fun setGlobalPollInterval(sec: Int) = updatePreferences {
        it.copy(globalPollIntervalSec = sec.coerceIn(MIN_POLL_INTERVAL_SEC, MAX_POLL_INTERVAL_SEC))
    }

    /** Audit entries older than this are pruned automatically (and via the Audit screen). */
    fun setAuditRetentionDays(days: Int) = updatePreferences {
        it.copy(auditRetentionDays = days.coerceAtLeast(1))
    }

    /** termlib 0.3.15 caps its scrollback buffer at 1000 lines; clamp here. */
    fun setTerminalScrollback(lines: Int) = updatePreferences {
        it.copy(terminalAppearance = it.terminalAppearance.copy(scrollbackLines = lines.coerceIn(MIN_SCROLLBACK_LINES, MAX_SCROLLBACK_LINES)))
    }

    fun setTerminalCursor(shape: TerminalCursorShape) = updatePreferences {
        it.copy(terminalAppearance = it.terminalAppearance.copy(cursorShape = shape))
    }

    /** Phase 7: attach (or create) a tmux session when an interactive shell opens. */
    fun setTmuxAutoAttach(enabled: Boolean) = updatePreferences {
        it.copy(tmuxAutoAttach = enabled)
    }

    /** Terminal command history is memory-only; recording is controlled by the existing manager. */
    fun setRecordTerminalCommands(enabled: Boolean) = updatePreferences {
        it.copy(recordTerminalCommands = enabled)
    }

    companion object {
        const val MIN_POLL_INTERVAL_SEC: Int = 2
        const val MAX_POLL_INTERVAL_SEC: Int = 300
        const val MIN_SCROLLBACK_LINES: Int = 200
        const val MAX_SCROLLBACK_LINES: Int = 1000
    }
}
