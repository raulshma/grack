package com.raulshma.grack.feature.processes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.CronEntry
import com.raulshma.grack.core.model.ProcessInfo
import com.raulshma.grack.core.model.ProcessSignal
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.SystemdUnit
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.isDestructiveServiceVerb
import com.raulshma.grack.core.model.requiresConfirmation
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.UpdateParsers
import com.raulshma.grack.core.ssh.shellQuote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ProcessSort { CPU, MEMORY, PID, COMMAND }

data class PendingActionConfirmation(
    val server: Server,
    val category: AuditCategory,
    val actionTitle: String,
    val command: String,
    val dialogTitle: String,
    val dialogDescription: String,
    internal val execute: suspend () -> Unit,
)

data class ProcessesUiState(
    val isLoading: Boolean = false,
    val processes: List<ProcessInfo> = emptyList(),
    val units: List<SystemdUnit> = emptyList(),
    val crons: List<CronEntry> = emptyList(),
    val query: String = "",
    val sort: ProcessSort = ProcessSort.CPU,
    val pendingConfirmation: PendingActionConfirmation? = null,
    val isAuthenticating: Boolean = false,
    val journalUnit: SystemdUnit? = null,
    val journalLogs: String = "",
    val isJournalLoading: Boolean = false,
    val journalFeedback: OperationFeedback? = null,
    val feedback: OperationFeedback? = null,
)

private interface ProcessBiometrics {
    fun canAuthenticate(): Boolean
    suspend fun authenticate(title: String, subtitle: String): Boolean
}

class ProcessesViewModel private constructor(
    private val controller: HomelabController,
    private val repository: GlassrackRepository,
    private val vault: SecureVault,
    private val biometrics: ProcessBiometrics,
) : ViewModel() {

    constructor(
        controller: HomelabController,
        repository: GlassrackRepository,
        biometricGate: BiometricGate,
        vault: SecureVault,
    ) : this(controller, repository, vault, object : ProcessBiometrics {
        override fun canAuthenticate(): Boolean = biometricGate.canAuthenticate()
        override suspend fun authenticate(title: String, subtitle: String): Boolean =
            biometricGate.authenticate(title, subtitle)
    })

    internal constructor(
        controller: HomelabController,
        repository: GlassrackRepository,
        vault: SecureVault,
        canAuthenticate: () -> Boolean,
        authenticate: suspend (String, String) -> Boolean,
    ) : this(controller, repository, vault, object : ProcessBiometrics {
        override fun canAuthenticate(): Boolean = canAuthenticate()
        override suspend fun authenticate(title: String, subtitle: String): Boolean =
            authenticate(title, subtitle)
    })

    val preferences: StateFlow<UserPreferences> = repository.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    private val _uiState = MutableStateFlow(ProcessesUiState())
    val uiState: StateFlow<ProcessesUiState> = _uiState.asStateFlow()

    private var journalJob: Job? = null
    private var biometricJob: Job? = null

    fun loadProcesses(server: Server) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val processes = controller.fetchProcesses(server)
                _uiState.update { it.copy(isLoading = false, processes = processes, feedback = null) }
            } catch (cancel: CancellationException) {
                _uiState.update { it.copy(isLoading = false) }
                throw cancel
            } catch (error: Throwable) {
                val hasLastGood = _uiState.value.processes.isNotEmpty()
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        feedback = error.toOperationFeedback("refresh processes on ${server.name}", onRetry = { loadProcesses(server) })
                            .let { failure ->
                                failure.copy(
                                    message = failure.message + if (hasLastGood) {
                                        "\nShowing last-known processes until a refresh succeeds."
                                    } else {
                                        "\nNo last-known processes are available."
                                    },
                                    refreshFailed = true,
                                )
                            },
                    )
                }
            }
        }
    }

    fun loadServicesAndCron(server: Server) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val (units, crons) = controller.fetchSystemdAndCron(server)
                _uiState.update { it.copy(isLoading = false, units = units, crons = crons, feedback = null) }
            } catch (cancel: CancellationException) {
                _uiState.update { it.copy(isLoading = false) }
                throw cancel
            } catch (error: Throwable) {
                val hasLastGood = _uiState.value.units.isNotEmpty() || _uiState.value.crons.isNotEmpty()
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        feedback = error.toOperationFeedback("refresh services and cron jobs on ${server.name}", onRetry = { loadServicesAndCron(server) })
                            .let { failure ->
                                failure.copy(
                                    message = failure.message + if (hasLastGood) {
                                        "\nShowing last-known services and cron jobs until a refresh succeeds."
                                    } else {
                                        "\nNo last-known services or cron jobs are available."
                                    },
                                    refreshFailed = true,
                                )
                            },
                    )
                }
            }
        }
    }

    fun setQuery(q: String) = _uiState.update { it.copy(query = q) }
    fun setSort(sort: ProcessSort) = _uiState.update { it.copy(sort = sort) }

    fun requestSignal(server: Server, proc: ProcessInfo, signal: ProcessSignal) {
        requestConfirmation(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.PROCESS,
                actionTitle = "Signal ${signal.signalName} PID ${proc.pid}",
                command = "kill -${signal.code} ${proc.pid}",
                dialogTitle = "Send ${signal.signalName} to PID ${proc.pid}?",
                dialogDescription = "Command: ${proc.command}\nThis action may terminate or suspend the running process.",
                execute = { executeSignal(server, proc, signal) },
            ),
            destructive = signal.isDestructive || proc.pid <= 10,
        )
    }

    fun performServiceVerb(server: Server, unit: SystemdUnit, verb: String) {
        requestConfirmation(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.SERVICE,
                actionTitle = "Service $verb: ${unit.name}",
                command = "systemctl $verb ${shellQuote(unit.name)}",
                dialogTitle = "${verb.replaceFirstChar { it.uppercase() }} ${unit.name}?",
                dialogDescription = "Runs 'systemctl $verb ${unit.name}' on ${server.name}. " +
                    "Stopping or restarting a unit interrupts its service until it comes back.",
                execute = { executeServiceVerb(server, unit, verb) },
            ),
            destructive = isDestructiveServiceVerb(verb),
        )
    }

    fun confirmPendingConfirmation() {
        val pending = _uiState.getAndUpdate { state ->
            if (state.pendingConfirmation == null) state else state.copy(pendingConfirmation = null)
        }.pendingConfirmation ?: return
        executeConfirmed(pending)
    }

    fun dismissPendingConfirmation() {
        val pending = _uiState.getAndUpdate { state ->
            if (state.pendingConfirmation == null) state else state.copy(
                pendingConfirmation = null,
                feedback = cancelledOperationFeedback("confirmation for ${state.pendingConfirmation.actionTitle}"),
            )
        }.pendingConfirmation ?: return
        recordPendingBlocked(pending, "Destructive confirmation dismissed")
    }

    fun cancelPendingActions() {
        val pending = _uiState.getAndUpdate { state ->
            if (state.pendingConfirmation == null) state else state.copy(
                pendingConfirmation = null,
                feedback = cancelledOperationFeedback("confirmation for ${state.pendingConfirmation.actionTitle}"),
            )
        }.pendingConfirmation
        pending?.let { recordPendingBlocked(it, "Confirmation screen closed before approval") }
        biometricJob?.takeIf { it.isActive }?.cancel()
    }

    private fun requestConfirmation(request: PendingActionConfirmation, destructive: Boolean) {
        val prefs = preferences.value
        if (prefs.safeReadOnlyMode) {
            blockConfirmation(request, "Safe Read-Only Mode is active")
            return
        }
        if (_uiState.value.pendingConfirmation != null || biometricJob?.isActive == true) return
        if (!requiresConfirmation(actionIsDestructive = destructive, prefs = prefs)) {
            executeConfirmed(request)
            return
        }
        if (prefs.destructiveConfirmation == ConfirmationLevel.BIOMETRIC) {
            authenticateConfirmation(request)
        } else {
            _uiState.update { it.copy(pendingConfirmation = request) }
        }
    }

    private fun authenticateConfirmation(request: PendingActionConfirmation) {
        val available = try {
            biometrics.canAuthenticate()
        } catch (_: Throwable) {
            false
        }
        if (!available) {
            blockConfirmation(request, "Biometric confirmation is unavailable on this device")
            return
        }
        _uiState.update { it.copy(isAuthenticating = true, feedback = null) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                val approved = biometrics.authenticate(request.actionTitle, "Confirm operation on ${request.server.name}")
                if (approved) {
                    executeConfirmed(request)
                } else {
                    blockConfirmation(request, "Biometric confirmation cancelled")
                }
            } catch (cancel: CancellationException) {
                withContext(NonCancellable) { recordBlocked(request, "Biometric confirmation cancelled") }
                _uiState.update {
                    it.copy(
                        isAuthenticating = false,
                        feedback = cancelledOperationFeedback("biometric confirmation for ${request.actionTitle}"),
                    )
                }
                throw cancel
            } catch (_: Throwable) {
                blockConfirmation(request, "Biometric confirmation failed")
            } finally {
                if (biometricJob === currentJob) biometricJob = null
                _uiState.update { it.copy(isAuthenticating = false) }
            }
        }
        biometricJob = job
        job.start()
    }

    private fun executeConfirmed(request: PendingActionConfirmation) {
        viewModelScope.launch {
            if (preferences.value.safeReadOnlyMode) {
                blockConfirmation(request, "Safe Read-Only Mode was enabled before execution")
                return@launch
            }
            request.execute()
        }
    }

    private fun blockConfirmation(request: PendingActionConfirmation, reason: String) {
        _uiState.update {
            it.copy(
                pendingConfirmation = null,
                feedback = if (reason.contains("cancelled", ignoreCase = true)) {
                    cancelledOperationFeedback("confirmation for ${request.actionTitle}")
                } else {
                    OperationFeedback(OperationOutcome.BLOCKED, "Blocked: ${request.actionTitle}. $reason.")
                },
            )
        }
        recordPendingBlocked(request, reason)
    }

    private fun recordPendingBlocked(request: PendingActionConfirmation, reason: String) {
        viewModelScope.launch {
            // A refusal is already a fact; clearing the screen must not drop its audit entry.
            withContext(NonCancellable) { recordBlocked(request, reason) }
        }
    }

    private suspend fun recordBlocked(request: PendingActionConfirmation, reason: String) {
        controller.recordBlockedAction(
            server = request.server,
            category = request.category,
            actionTitle = "Blocked ${request.actionTitle}",
            command = request.command,
            reason = reason,
        )
    }

    private suspend fun executeSignal(server: Server, proc: ProcessInfo, signal: ProcessSignal) {
        try {
            val result = controller.sendProcessSignal(server, proc, signal, vault)
            val outcome = result.toOperationFeedback(
                successMessage = "Completed: sent ${signal.signalName} to PID ${proc.pid}.",
                actionDescription = "send ${signal.signalName} to PID ${proc.pid}",
                failureDetail = UpdateParsers.explainPrivilegedFailure(result, server.username),
            )
            val refreshFailure = if (result.exitCode == 0) refreshProcessesAfterMutation(server) else null
            _uiState.update { state ->
                state.copy(feedback = refreshFailure?.let { outcome.withRefreshFailure(it, state.processes.isNotEmpty()) } ?: outcome)
            }
        } catch (cancel: CancellationException) {
            _uiState.update { it.copy(feedback = cancelledOperationFeedback("send ${signal.signalName} to PID ${proc.pid}")) }
            throw cancel
        } catch (error: Throwable) {
            _uiState.update { it.copy(feedback = error.toOperationFeedback("send ${signal.signalName} to PID ${proc.pid}")) }
        }
    }

    private suspend fun executeServiceVerb(server: Server, unit: SystemdUnit, verb: String) {
        try {
            val result = controller.performSystemdAction(server, unit.name, verb, vault)
            val outcome = result.toOperationFeedback(
                successMessage = "Completed: $verb on service ${unit.name}.",
                actionDescription = "run $verb on service ${unit.name}",
                failureDetail = UpdateParsers.explainPrivilegedFailure(result, server.username),
            )
            val refreshFailure = if (result.exitCode == 0) refreshServicesAfterMutation(server) else null
            _uiState.update { state ->
                state.copy(
                    feedback = refreshFailure?.let {
                        outcome.withRefreshFailure(it, state.units.isNotEmpty() || state.crons.isNotEmpty())
                    } ?: outcome,
                )
            }
        } catch (cancel: CancellationException) {
            _uiState.update { it.copy(feedback = cancelledOperationFeedback("run $verb on service ${unit.name}")) }
            throw cancel
        } catch (error: Throwable) {
            _uiState.update { it.copy(feedback = error.toOperationFeedback("run $verb on service ${unit.name}")) }
        }
    }

    private suspend fun refreshProcessesAfterMutation(server: Server): OperationFeedback? = try {
        val processes = controller.fetchProcesses(server)
        _uiState.update { it.copy(processes = processes) }
        null
    } catch (_: CancellationException) {
        cancelledOperationFeedback("refresh processes on ${server.name}")
    } catch (error: Throwable) {
        error.toOperationFeedback("refresh processes on ${server.name}", onRetry = { loadProcesses(server) })
    }

    private suspend fun refreshServicesAfterMutation(server: Server): OperationFeedback? = try {
        val (units, crons) = controller.fetchSystemdAndCron(server)
        _uiState.update { it.copy(units = units, crons = crons) }
        null
    } catch (_: CancellationException) {
        cancelledOperationFeedback("refresh services and cron jobs on ${server.name}")
    } catch (error: Throwable) {
        error.toOperationFeedback("refresh services and cron jobs on ${server.name}", onRetry = { loadServicesAndCron(server) })
    }

    fun openJournal(server: Server, unit: SystemdUnit) {
        journalJob?.cancel()
        journalJob = null
        _uiState.update { state ->
            state.copy(
                journalUnit = unit,
                journalLogs = if (state.journalUnit?.name == unit.name && state.journalLogs.isNotBlank()) {
                    state.journalLogs
                } else {
                    "Loading journalctl for ${unit.name}..."
                },
                isJournalLoading = true,
                journalFeedback = null,
            )
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                val logs = controller.fetchJournalLogs(server, unit.name, vault)
                _uiState.update { state ->
                    if (state.journalUnit?.name != unit.name) state else state.copy(
                        journalLogs = logs.ifBlank { "(no journal output)" },
                        journalFeedback = null,
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _uiState.update { state ->
                    if (state.journalUnit?.name != unit.name) state else state.copy(
                        journalLogs = state.journalLogs.takeUnless {
                            it.isBlank() || it.startsWith("Loading journalctl for ")
                        } ?: "(journal unavailable)",
                        journalFeedback = error.toOperationFeedback(
                            "load the journal for ${unit.name}",
                            onRetry = { openJournal(server, unit) },
                        ),
                    )
                }
            } finally {
                if (journalJob === currentJob) {
                    journalJob = null
                    _uiState.update { state ->
                        if (state.journalUnit?.name == unit.name) state.copy(isJournalLoading = false) else state
                    }
                }
            }
        }
        journalJob = job
        job.start()
    }

    fun closeJournal() {
        journalJob?.cancel()
        journalJob = null
        _uiState.update { it.copy(journalUnit = null, journalLogs = "", isJournalLoading = false, journalFeedback = null) }
    }

    fun clearMessage() = _uiState.update { it.copy(feedback = null) }
    fun clearJournalFeedback() = _uiState.update { it.copy(journalFeedback = null) }

    override fun onCleared() {
        journalJob?.cancel()
        biometricJob?.cancel()
        super.onCleared()
    }
}
