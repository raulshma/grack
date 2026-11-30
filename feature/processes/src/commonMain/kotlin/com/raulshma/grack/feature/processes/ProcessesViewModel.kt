package com.raulshma.grack.feature.processes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.CronEntry
import com.raulshma.grack.core.model.ProcessInfo
import com.raulshma.grack.core.model.ProcessSignal
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.SystemdUnit
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.isDestructiveServiceVerb
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.feature.actiongate.ActionGate
import com.raulshma.grack.feature.actiongate.GateEffect
import com.raulshma.grack.feature.actiongate.OperationFeedback
import com.raulshma.grack.feature.actiongate.OperationOutcome
import com.raulshma.grack.feature.actiongate.PendingActionConfirmation
import com.raulshma.grack.feature.actiongate.cancelledOperationFeedback
import com.raulshma.grack.feature.actiongate.toOperationFeedback
import com.raulshma.grack.feature.actiongate.withRefreshFailure
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.UpdateParsers
import com.raulshma.grack.core.ssh.shellQuote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ProcessSort { CPU, MEMORY, PID, COMMAND }

data class ProcessesUiState(
    val isLoading: Boolean = false,
    val processes: List<ProcessInfo> = emptyList(),
    val units: List<SystemdUnit> = emptyList(),
    val crons: List<CronEntry> = emptyList(),
    val query: String = "",
    val sort: ProcessSort = ProcessSort.CPU,
    val sortDirection: ProcessSortDirection = ProcessSortDirection.DESCENDING,
    /** Service/cron pane state lives here so rotation does not lose the search. */
    val serviceQuery: String = "",
    val serviceFilter: ServiceStateFilter = ServiceStateFilter.ALL,
    val pendingConfirmation: PendingActionConfirmation? = null,
    val isAuthenticating: Boolean = false,
    val journalUnit: SystemdUnit? = null,
    /** Full node+unit key: the VM survives node switches, a unit name alone is not identity. */
    val journalTarget: JournalTarget? = null,
    val journalLogs: String = "",
    val isJournalLoading: Boolean = false,
    val journalFeedback: OperationFeedback? = null,
    val feedback: OperationFeedback? = null,
)

class ProcessesViewModel private constructor(
    private val controller: HomelabController,
    private val repository: GlassrackRepository,
    private val vault: SecureVault,
    private val biometrics: ActionGate.BiometricAdapter,
) : ViewModel() {

    constructor(
        controller: HomelabController,
        repository: GlassrackRepository,
        biometricGate: BiometricGate,
        vault: SecureVault,
    ) : this(controller, repository, vault, object : ActionGate.BiometricAdapter {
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
    ) : this(controller, repository, vault, object : ActionGate.BiometricAdapter {
        override fun canAuthenticate(): Boolean = canAuthenticate()
        override suspend fun authenticate(title: String, subtitle: String): Boolean =
            authenticate(title, subtitle)
    })

    val preferences: StateFlow<UserPreferences> = repository.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    private val _uiState = MutableStateFlow(ProcessesUiState())
    val uiState: StateFlow<ProcessesUiState> = _uiState.asStateFlow()

    private var journalJob: Job? = null

    private val gate = ActionGate(
        scope = viewModelScope,
        preferences = { preferences.value },
        biometrics = biometrics,
        onEffect = ::applyGateEffect,
        recordRefusal = { request, reason ->
            controller.recordBlockedAction(
                server = request.server,
                category = request.category,
                actionTitle = "Blocked ${request.actionTitle}",
                command = request.command,
                reason = reason,
            )
        },
    )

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
    fun setSortDirection(direction: ProcessSortDirection) = _uiState.update { it.copy(sortDirection = direction) }
    fun setServiceQuery(q: String) = _uiState.update { it.copy(serviceQuery = q) }
    fun setServiceFilter(filter: ServiceStateFilter) = _uiState.update { it.copy(serviceFilter = filter) }

    fun requestSignal(server: Server, proc: ProcessInfo, signal: ProcessSignal) {
        gate.submit(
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
        gate.submit(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.SERVICE,
                actionTitle = "Service $verb: ${unit.name}",
                command = "systemctl $verb ${shellQuote(unit.name)}",
                dialogTitle = "${verb.replaceFirstChar { it.uppercase() }} ${unit.name}?",
                // Show exactly the command that will be audited and executed; an unquoted
                // unit name here could promise a different command than the one sent.
                dialogDescription = "Runs 'systemctl $verb ${shellQuote(unit.name)}' on ${server.name}. " +
                    "Stopping or restarting a unit interrupts its service until it comes back.",
                execute = { executeServiceVerb(server, unit, verb) },
            ),
            destructive = isDestructiveServiceVerb(verb),
        )
    }

    fun confirmPendingConfirmation() = gate.confirm()

    fun dismissPendingConfirmation() = gate.dismiss()

    /** Called when the pane leaves composition so a visible confirmation is not left silently pending. */
    fun cancelPendingActions() = gate.cancel()

    private fun applyGateEffect(effect: GateEffect) {
        when (effect) {
            is GateEffect.Stage -> _uiState.update {
                it.copy(pendingConfirmation = effect.request, feedback = null)
            }
            is GateEffect.Execute -> {
                _uiState.update { it.copy(pendingConfirmation = null) }
                viewModelScope.launch { effect.request.execute() }
            }
            is GateEffect.Blocked -> _uiState.update {
                it.copy(
                    pendingConfirmation = null,
                    feedback = if (effect.reason.contains("cancelled", ignoreCase = true)) {
                        cancelledOperationFeedback("confirmation for ${effect.request.actionTitle}")
                    } else {
                        OperationFeedback(
                            OperationOutcome.BLOCKED,
                            "Blocked: ${effect.request.actionTitle}. ${effect.reason}.",
                        )
                    },
                )
            }
            is GateEffect.BusyRefusal -> _uiState.update {
                it.copy(
                    feedback = OperationFeedback(
                        OperationOutcome.BLOCKED,
                        "Blocked: ${effect.request.actionTitle}. ${effect.reason}.",
                    ),
                )
            }
            is GateEffect.Cancelled -> _uiState.update {
                it.copy(
                    pendingConfirmation = null,
                    feedback = cancelledOperationFeedback(
                        if (effect.reason == "Biometric confirmation cancelled") {
                            "biometric confirmation for ${effect.request.actionTitle}"
                        } else {
                            "confirmation for ${effect.request.actionTitle}"
                        },
                    ),
                )
            }
            is GateEffect.Authenticating -> _uiState.update {
                it.copy(isAuthenticating = effect.active, feedback = if (effect.active) null else it.feedback)
            }
        }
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
        _uiState.update { state ->
            val journal = refreshedJournalUnit(units, state.journalUnit)
            state.copy(
                units = units,
                crons = crons,
                journalUnit = journal,
                journalTarget = journal?.let { journalKey(server.id, it) },
            )
        }
        null
    } catch (_: CancellationException) {
        cancelledOperationFeedback("refresh services and cron jobs on ${server.name}")
    } catch (error: Throwable) {
        error.toOperationFeedback("refresh services and cron jobs on ${server.name}", onRetry = { loadServicesAndCron(server) })
    }

    fun openJournal(server: Server, unit: SystemdUnit) {
        journalJob?.cancel()
        journalJob = null
        val target = journalKey(server.id, unit)
        _uiState.update { state ->
            state.copy(
                journalUnit = unit,
                journalTarget = target,
                journalLogs = if (shouldReuseJournalLogs(state.journalTarget, target, state.journalLogs)) {
                    state.journalLogs
                } else {
                    journalLoadingMessage(unit.name)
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
                    if (state.journalTarget != target) state else state.copy(
                        journalLogs = logs.ifBlank { "(no journal output)" },
                        journalFeedback = null,
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _uiState.update { state ->
                    if (state.journalTarget != target) state else state.copy(
                        journalLogs = state.journalLogs.takeUnless {
                            it.isBlank() || isJournalLoadingPlaceholder(it)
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
                        if (state.journalTarget == target) state.copy(isJournalLoading = false) else state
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
        _uiState.update {
            it.copy(journalUnit = null, journalTarget = null, journalLogs = "", isJournalLoading = false, journalFeedback = null)
        }
    }

    fun clearMessage() = _uiState.update { it.copy(feedback = null) }
    fun clearJournalFeedback() = _uiState.update { it.copy(journalFeedback = null) }

    override fun onCleared() {
        journalJob?.cancel()
        gate.dispose()
        super.onCleared()
    }
}
