package com.raulshma.grack.feature.containers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.ComposeStack
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.ContainerImageInfo
import com.raulshma.grack.core.model.ContainerInfo
import com.raulshma.grack.core.model.NodeUpdateReport
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.isDestructiveComposeVerb
import com.raulshma.grack.core.model.withUpdateFlags
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.feature.actiongate.ActionGate
import com.raulshma.grack.feature.actiongate.GateEffect
import com.raulshma.grack.feature.actiongate.OperationFeedback
import com.raulshma.grack.feature.actiongate.OperationOutcome
import com.raulshma.grack.feature.actiongate.PendingActionConfirmation
import com.raulshma.grack.feature.actiongate.cancelledOperationFeedback
import com.raulshma.grack.feature.actiongate.clearsStagedConfirmation
import com.raulshma.grack.feature.actiongate.toOperationFeedback
import com.raulshma.grack.feature.actiongate.withRefreshFailure
import com.raulshma.grack.core.ssh.CommandResolver
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.OperationIntent
import com.raulshma.grack.core.ssh.TelemetryParsers
import com.raulshma.grack.core.ssh.binaryName
import com.raulshma.grack.core.ssh.shellQuote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ContainerFilter {
    ALL,
    RUNNING,
    STOPPED,
    STACKS_ONLY,
}

data class ContainersUiState(
    val isLoading: Boolean = false,
    val stacks: List<ComposeStack> = emptyList(),
    val standalone: List<ContainerInfo> = emptyList(),
    val images: List<ContainerImageInfo> = emptyList(),
    val searchQuery: String = "",
    val filter: ContainerFilter = ContainerFilter.ALL,
    val sort: ContainerSortOption = ContainerSortOption.NAME,
    val activeTransitionIds: Set<String> = emptySet(),
    /** Counts behind [activeTransitionIds]; overlapping actions never clear each other's spinner. */
    val transitionCounts: Map<String, Int> = emptyMap(),
    val logsContainer: ContainerInfo? = null,
    /** Container ids repeat across nodes; the log sheet is scoped to one node as well. */
    val logsServerId: String? = null,
    val logsText: String = "",
    val isLoadingLogs: Boolean = false,
    val logsFeedback: OperationFeedback? = null,
    val isFollowingLogs: Boolean = false,
    val logsRegexEnabled: Boolean = false,
    val logsWrapLines: Boolean = true,
    val inspectContainer: ContainerInfo? = null,
    val pendingConfirmation: PendingActionConfirmation? = null,
    val isAuthenticating: Boolean = false,
    val feedback: OperationFeedback? = null,
)

class ContainersViewModel private constructor(
    private val controller: HomelabController,
    private val repository: GlassrackRepository,
    private val biometrics: ActionGate.BiometricAdapter,
) : ViewModel() {

    constructor(
        controller: HomelabController,
        repository: GlassrackRepository,
        biometricGate: BiometricGate,
    ) : this(controller, repository, object : ActionGate.BiometricAdapter {
        override fun canAuthenticate(): Boolean = biometricGate.canAuthenticate()
        override suspend fun authenticate(title: String, subtitle: String): Boolean =
            biometricGate.authenticate(title, subtitle)
    })

    internal constructor(
        controller: HomelabController,
        repository: GlassrackRepository,
        canAuthenticate: () -> Boolean,
        authenticate: suspend (String, String) -> Boolean,
    ) : this(controller, repository, object : ActionGate.BiometricAdapter {
        override fun canAuthenticate(): Boolean = canAuthenticate()
        override suspend fun authenticate(title: String, subtitle: String): Boolean =
            authenticate(title, subtitle)
    })

    val preferences: StateFlow<UserPreferences> = repository.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    private val _uiState = MutableStateFlow(ContainersUiState())
    val uiState: StateFlow<ContainersUiState> = _uiState.asStateFlow()

    private var followJob: Job? = null
    private var logsLoadJob: Job? = null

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

    fun loadContainers(server: Server) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                val imageFailure = refreshContainerSnapshot(server)
                _uiState.update { state ->
                    state.copy(
                        isLoading = false,
                        feedback = imageFailure?.copy(
                            message = imageFailure.message + if (state.images.isEmpty()) {
                                "\nNo last-known images are available."
                            } else {
                                "\nShowing last-known images until a refresh succeeds."
                            },
                            refreshFailed = true,
                        ),
                    )
                }
            } catch (cancel: CancellationException) {
                _uiState.update { it.copy(isLoading = false) }
                throw cancel
            } catch (error: Throwable) {
                val hasLastGood = _uiState.value.stacks.isNotEmpty() || _uiState.value.standalone.isNotEmpty()
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        feedback = error.toOperationFeedback("refresh containers on ${server.name}", onRetry = { loadContainers(server) })
                            .let { failure ->
                                failure.copy(
                                    message = failure.message + if (hasLastGood) {
                                        "\nShowing last-known containers until a refresh succeeds."
                                    } else {
                                        "\nNo last-known containers are available."
                                    },
                                    refreshFailed = true,
                                )
                            },
                    )
                }
            }
        }
    }

    /** Updates lists without replacing the action banner; returns a secondary image-list failure, if any. */
    private suspend fun refreshContainerSnapshot(server: Server): OperationFeedback? {
        val report = NodeUpdateReport.fromJson(server.updateReportJson)
        val all = controller.fetchContainers(server).withUpdateFlags(report)
        val (stacks, standalone) = TelemetryParsers.groupComposeStacks(all)
        var images = _uiState.value.images
        val imageFailure = try {
            images = controller.fetchImages(server)
            null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            Logger.w(error) { "Image listing failed" }
            error.toOperationFeedback("refresh images on ${server.name}", onRetry = { loadContainers(server) })
        }
        _uiState.update {
            it.copy(stacks = stacks, standalone = standalone, images = images)
        }
        return imageFailure
    }

    fun setSearch(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setFilter(filter: ContainerFilter) {
        _uiState.update { it.copy(filter = filter) }
    }

    fun setSort(sort: ContainerSortOption) {
        _uiState.update { it.copy(sort = sort) }
    }

    fun requestContainerAction(server: Server, container: ContainerInfo, action: ContainerAction) {
        val resolved = CommandResolver.resolve(server, OperationIntent.Container(container, action))
        gate.submit(
            PendingActionConfirmation(
                server = server,
                category = resolved.category,
                actionTitle = resolved.title,
                command = resolved.command,
                dialogTitle = "${action.label} ${container.name}?",
                dialogDescription = "This will execute '${action.label}' on container '${container.name}' " +
                    "(${container.image}) on ${server.name}.",
                execute = { executeContainerAction(server, container, action) },
            ),
            destructive = action.isDestructive || container.isCritical,
        )
    }

    fun confirmPendingConfirmation() = gate.confirm()

    fun dismissPendingConfirmation() = gate.dismiss()

    /** Called when the pane leaves composition so a visible confirmation is not left silently pending. */
    fun cancelPendingActions() = gate.cancel()

    fun performComposeStackVerb(server: Server, stack: ComposeStack, verb: String) {
        gate.submit(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.CONTAINER,
                actionTitle = "Compose $verb: ${stack.projectName}",
                command = CommandResolver.resolve(
                    server,
                    OperationIntent.Compose(stack.projectName, stack.workingDir, stack.configFiles, verb),
                ).command,
                dialogTitle = "Compose $verb on ${stack.projectName}?",
                dialogDescription = "Runs '$verb' for the '${stack.projectName}' stack on ${server.name}. " +
                    "'down' stops and removes the stack's containers.",
                execute = { executeStackVerb(server, stack, verb) },
            ),
            destructive = isDestructiveComposeVerb(verb),
        )
    }

    fun pruneUnused(server: Server) {
        val bin = controller.containerRuntimeFor(server).binaryName
        gate.submit(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.CONTAINER,
                actionTitle = "${bin.replaceFirstChar { it.uppercase() }} System Prune",
                command = "$bin system prune -f",
                dialogTitle = "Prune unused resources?",
                dialogDescription = "Removes stopped containers, dangling images and unused networks on ${server.name}. " +
                    "Volumes are kept, but pruned data cannot be recovered.",
                execute = { executePrune(server) },
            ),
            destructive = true,
        )
    }

    fun requestImageRemove(server: Server, image: ContainerImageInfo) {
        gate.submit(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.CONTAINER,
                actionTitle = "Remove image: ${image.repoTag}",
                command = "${controller.containerRuntimeFor(server).binaryName} rmi ${shellQuote(image.id)}",
                dialogTitle = "Remove image ${image.repoTag}?",
                dialogDescription = "Deletes '${image.repoTag}' (${image.id.take(12)}) from ${server.name}. " +
                    "Containers still using this image must be removed first; deleted image layers cannot be recovered.",
                execute = { executeImageRemove(server, image) },
            ),
            destructive = true,
        )
    }

    fun requestDanglingImagePrune(server: Server) {
        val bin = controller.containerRuntimeFor(server).binaryName
        gate.submit(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.CONTAINER,
                actionTitle = "Prune dangling images",
                command = "$bin image prune -f",
                dialogTitle = "Prune dangling images?",
                dialogDescription = "Removes all untagged (<none>) images on ${server.name}. " +
                    "Dangling layers left behind by rebuilds cannot be recovered.",
                execute = { executeDanglingImagePrune(server) },
            ),
            destructive = true,
        )
    }

    private fun applyGateEffect(effect: GateEffect) {
        when (effect) {
            is GateEffect.Stage -> _uiState.update {
                it.copy(pendingConfirmation = effect.request, feedback = null)
            }
            is GateEffect.Execute -> {
                _uiState.update { it.copy(pendingConfirmation = null) }
                viewModelScope.launch { effect.request.execute() }
            }
            is GateEffect.Blocked -> _uiState.update { state ->
                state.copy(
                    pendingConfirmation = if (effect.clearsStagedConfirmation) null else state.pendingConfirmation,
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
            is GateEffect.BusyRefusal -> _uiState.update { state ->
                state.copy(
                    // A refusal of a *second* intent must leave the staged first dialog up.
                    pendingConfirmation = if (effect.clearsStagedConfirmation) null else state.pendingConfirmation,
                    feedback = OperationFeedback(
                        OperationOutcome.BLOCKED,
                        "Blocked: ${effect.request.actionTitle}. ${effect.reason}.",
                    ),
                )
            }
            is GateEffect.Cancelled -> _uiState.update { state ->
                state.copy(
                    pendingConfirmation = if (effect.clearsStagedConfirmation) null else state.pendingConfirmation,
                    feedback = cancelledOperationFeedback(
                        if (effect.reason == "Biometric confirmation cancelled") {
                            "biometric confirmation for ${effect.request.actionTitle}"
                        } else {
                            effect.request.actionTitle
                        },
                    ),
                )
            }
            is GateEffect.Authenticating -> _uiState.update {
                it.copy(isAuthenticating = effect.active, feedback = if (effect.active) null else it.feedback)
            }
        }
    }

    private suspend fun executeContainerAction(server: Server, container: ContainerInfo, action: ContainerAction) {
        _uiState.update { state ->
            val counts = beginContainerTransition(state.transitionCounts, container.id)
            state.copy(transitionCounts = counts, activeTransitionIds = counts.keys)
        }
        try {
            val result = controller.performContainerAction(server, container, action)
            val outcome = result.toOperationFeedback(
                successMessage = "Completed: ${action.label} on container ${container.name}.",
                actionDescription = "${action.label.lowercase()} container ${container.name}",
            )
            val refreshFailure = if (result.exitCode == 0) {
                try {
                    refreshContainerSnapshot(server)
                } catch (_: CancellationException) {
                    cancelledOperationFeedback("refresh containers on ${server.name}")
                } catch (error: Throwable) {
                    error.toOperationFeedback("refresh containers on ${server.name}", onRetry = { loadContainers(server) })
                }
            } else {
                null
            }
            _uiState.update { state ->
                state.copy(
                    feedback = refreshFailure?.let { outcome.withRefreshFailure(it, state.stacks.isNotEmpty() || state.standalone.isNotEmpty()) }
                        ?: outcome,
                )
            }
        } catch (cancel: CancellationException) {
            _uiState.update { it.copy(feedback = cancelledOperationFeedback("${action.label} on ${container.name}")) }
            throw cancel
        } catch (error: Throwable) {
            _uiState.update {
                it.copy(feedback = error.toOperationFeedback("${action.label.lowercase()} container ${container.name}"))
            }
        } finally {
            _uiState.update { state ->
                val counts = endContainerTransition(state.transitionCounts, container.id)
                state.copy(transitionCounts = counts, activeTransitionIds = counts.keys)
            }
        }
    }

    private suspend fun executeStackVerb(server: Server, stack: ComposeStack, verb: String) {
        _uiState.update { it.copy(isLoading = true) }
        try {
            val result = controller.performComposeStackAction(
                server = server,
                projectName = stack.projectName,
                workingDir = stack.workingDir,
                verb = verb,
                configFiles = stack.configFiles,
            )
            val outcome = result.toOperationFeedback(
                successMessage = "Completed: Compose $verb on ${stack.projectName}.",
                actionDescription = "run Compose $verb on ${stack.projectName}",
            )
            val refreshFailure = if (result.exitCode == 0) {
                try {
                    refreshContainerSnapshot(server)
                } catch (_: CancellationException) {
                    cancelledOperationFeedback("refresh containers on ${server.name}")
                } catch (error: Throwable) {
                    error.toOperationFeedback("refresh containers on ${server.name}", onRetry = { loadContainers(server) })
                }
            } else null
            _uiState.update { state ->
                state.copy(
                    feedback = refreshFailure?.let {
                        outcome.withRefreshFailure(it, state.stacks.isNotEmpty() || state.standalone.isNotEmpty())
                    } ?: outcome,
                )
            }
        } catch (cancel: CancellationException) {
            _uiState.update { it.copy(feedback = cancelledOperationFeedback("Compose $verb on ${stack.projectName}")) }
            throw cancel
        } catch (error: Throwable) {
            _uiState.update { it.copy(feedback = error.toOperationFeedback("run Compose $verb on ${stack.projectName}")) }
        } finally {
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    private suspend fun executePrune(server: Server) {
        _uiState.update { it.copy(isLoading = true) }
        try {
            val result = controller.executeAuditedAction(
                server = server,
                category = AuditCategory.CONTAINER,
                actionTitle = pruneTitle(server),
                command = pruneCommand(server),
            )
            val outcome = result.toOperationFeedback("Completed: unused container resources pruned.", "prune unused container resources")
            val refreshFailure = if (result.exitCode == 0) {
                try {
                    refreshContainerSnapshot(server)
                } catch (_: CancellationException) {
                    cancelledOperationFeedback("refresh containers on ${server.name}")
                } catch (error: Throwable) {
                    error.toOperationFeedback("refresh containers on ${server.name}", onRetry = { loadContainers(server) })
                }
            } else null
            _uiState.update { state ->
                state.copy(
                    feedback = refreshFailure?.let { outcome.withRefreshFailure(it, state.stacks.isNotEmpty() || state.standalone.isNotEmpty()) }
                        ?: outcome,
                )
            }
        } catch (cancel: CancellationException) {
            _uiState.update { it.copy(feedback = cancelledOperationFeedback("prune unused container resources")) }
            throw cancel
        } catch (error: Throwable) {
            _uiState.update { it.copy(feedback = error.toOperationFeedback("prune unused container resources")) }
        } finally {
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    private suspend fun executeImageRemove(server: Server, image: ContainerImageInfo) {
        try {
            val result = controller.performImageRemove(server, image)
            val outcome = result.toOperationFeedback("Completed: removed image ${image.repoTag}.", "remove image ${image.repoTag}")
            val refreshFailure = if (result.exitCode == 0) refreshImagesAfterMutation(server) else null
            _uiState.update { state ->
                state.copy(feedback = refreshFailure?.let { outcome.withRefreshFailure(it, state.images.isNotEmpty()) } ?: outcome)
            }
        } catch (cancel: CancellationException) {
            _uiState.update { it.copy(feedback = cancelledOperationFeedback("remove image ${image.repoTag}")) }
            throw cancel
        } catch (error: Throwable) {
            _uiState.update { it.copy(feedback = error.toOperationFeedback("remove image ${image.repoTag}")) }
        }
    }

    private suspend fun executeDanglingImagePrune(server: Server) {
        try {
            val result = controller.performDanglingImagePrune(server)
            val outcome = result.toOperationFeedback("Completed: dangling images pruned.", "prune dangling images")
            val refreshFailure = if (result.exitCode == 0) refreshImagesAfterMutation(server) else null
            _uiState.update { state ->
                state.copy(feedback = refreshFailure?.let { outcome.withRefreshFailure(it, state.images.isNotEmpty()) } ?: outcome)
            }
        } catch (cancel: CancellationException) {
            _uiState.update { it.copy(feedback = cancelledOperationFeedback("prune dangling images")) }
            throw cancel
        } catch (error: Throwable) {
            _uiState.update { it.copy(feedback = error.toOperationFeedback("prune dangling images")) }
        }
    }

    private suspend fun refreshImagesAfterMutation(server: Server): OperationFeedback? = try {
        val images = controller.fetchImages(server)
        _uiState.update { it.copy(images = images) }
        null
    } catch (_: CancellationException) {
        cancelledOperationFeedback("refresh images on ${server.name}")
    } catch (error: Throwable) {
        error.toOperationFeedback("refresh images on ${server.name}", onRetry = { loadContainers(server) })
    }

    fun openLogs(server: Server, container: ContainerInfo) {
        stopLogJobs()
        _uiState.update { state ->
            state.copy(
                logsContainer = container,
                logsServerId = server.id,
                logsText = if (state.logsServerId == server.id && state.logsServerId == server.id && state.logsContainer?.id == container.id &&
                    state.logsText.isNotBlank() &&
                    !isContainerLogsPlaceholder(state.logsText) &&
                    !state.logsText.startsWith("Loading logs for ")
                ) {
                    state.logsText
                } else {
                    "Loading logs for ${container.name}..."
                },
                isLoadingLogs = true,
                logsFeedback = null,
                isFollowingLogs = false,
            )
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                val logs = controller.fetchContainerLogs(server, container)
                _uiState.update { state ->
                    if (state.logsServerId != server.id || state.logsContainer?.id != container.id) state else state.copy(
                        logsText = logs.ifBlank { "(no log output)" },
                        logsFeedback = null,
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _uiState.update { state ->
                    if (state.logsServerId != server.id || state.logsContainer?.id != container.id) state else state.copy(
                        logsText = state.logsText.takeUnless {
                            it.isBlank() || it.startsWith("Loading logs for ") || isContainerLogsPlaceholder(it)
                        } ?: "(logs unavailable)",
                        logsFeedback = error.toOperationFeedback("load logs for ${container.name}", onRetry = { openLogs(server, container) }),
                    )
                }
            } finally {
                if (logsLoadJob === currentJob) {
                    logsLoadJob = null
                    _uiState.update { state ->
                        if (state.logsServerId == server.id && state.logsContainer?.id == container.id) state.copy(isLoadingLogs = false) else state
                    }
                }
            }
        }
        logsLoadJob = job
        job.start()
    }

    /** Toggles the untimed `logs -f` follow stream for the open logs sheet. */
    fun toggleFollowLogs(server: Server, container: ContainerInfo) {
        if (_uiState.value.logsServerId != server.id || _uiState.value.logsContainer?.id != container.id) return
        val current = followJob
        if (current?.isActive == true) {
            current.cancel()
            _uiState.update { it.copy(isFollowingLogs = false) }
            return
        }
        _uiState.update { it.copy(logsFeedback = null) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            _uiState.update { state ->
                if (state.logsServerId == server.id && state.logsContainer?.id == container.id) state.copy(isFollowingLogs = true) else state
            }
            try {
                val result = controller.followContainerLogs(server, container) { chunk ->
                    _uiState.update { state ->
                        if (state.logsServerId != server.id || state.logsContainer?.id != container.id) return@update state
                        state.copy(
                            logsText = appendLogChunk(state.logsText, chunk, MAX_FOLLOW_BUFFER_CHARS),
                        )
                    }
                }
                if (result.exitCode != 0) {
                    _uiState.update { state ->
                        if (state.logsServerId != server.id || state.logsContainer?.id != container.id) state else state.copy(
                            logsFeedback = result.toOperationFeedback(
                                successMessage = "Completed: log follow for ${container.name}.",
                                actionDescription = "follow logs for ${container.name}",
                            ),
                        )
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _uiState.update { state ->
                    if (state.logsServerId != server.id || state.logsContainer?.id != container.id) state else state.copy(
                        logsFeedback = error.toOperationFeedback("follow logs for ${container.name}"),
                    )
                }
            } finally {
                val stillCurrent = followJob === currentJob
                if (stillCurrent) followJob = null
                if (stillCurrent) {
                    _uiState.update { state ->
                        if (state.logsServerId == server.id && state.logsContainer?.id == container.id) state.copy(isFollowingLogs = false) else state
                    }
                }
            }
        }
        followJob = job
        job.start()
    }

    private fun stopLogJobs() {
        followJob?.cancel()
        logsLoadJob?.cancel()
        followJob = null
        logsLoadJob = null
    }

    fun closeLogs() {
        stopLogJobs()
        _uiState.update { it.copy(logsContainer = null, logsText = "", isLoadingLogs = false, logsFeedback = null, isFollowingLogs = false) }
    }

    fun setLogsRegexEnabled(enabled: Boolean) {
        _uiState.update { it.copy(logsRegexEnabled = enabled) }
    }

    fun setLogsWrapLines(wrap: Boolean) {
        _uiState.update { it.copy(logsWrapLines = wrap) }
    }

    fun openInspect(container: ContainerInfo) {
        _uiState.update { it.copy(inspectContainer = container) }
    }

    fun closeInspect() {
        _uiState.update { it.copy(inspectContainer = null) }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(feedback = null) }
    }

    fun clearLogsFeedback() {
        _uiState.update { it.copy(logsFeedback = null) }
    }

    fun setFeedback(message: String) {
        _uiState.update { it.copy(feedback = OperationFeedback(OperationOutcome.SUCCESS, message)) }
    }

    override fun onCleared() {
        stopLogJobs()
        gate.dispose()
        super.onCleared()
    }

    private fun pruneCommand(server: Server) = "${controller.containerRuntimeFor(server).binaryName} system prune -f"
    private fun pruneTitle(server: Server) = "${controller.containerRuntimeFor(server).binaryName.replaceFirstChar { it.uppercase() }} System Prune"

    private companion object {
        const val MAX_FOLLOW_BUFFER_CHARS: Int = 400_000
    }
}
