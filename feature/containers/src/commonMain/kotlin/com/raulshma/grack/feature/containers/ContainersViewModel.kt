package com.raulshma.grack.feature.containers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.ComposeStack
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.ContainerImageInfo
import com.raulshma.grack.core.model.ContainerInfo
import com.raulshma.grack.core.model.NodeUpdateReport
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.isDestructiveComposeVerb
import com.raulshma.grack.core.model.requiresConfirmation
import com.raulshma.grack.core.model.withUpdateFlags
import com.raulshma.grack.core.security.BiometricGate
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.TelemetryParsers
import com.raulshma.grack.core.ssh.binaryName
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

enum class ContainerFilter {
    ALL,
    RUNNING,
    STOPPED,
    STACKS_ONLY,
}

/** A consumed confirmation owns its originating server and audit metadata, never the UI's current server. */
data class PendingActionConfirmation(
    val server: Server,
    val category: AuditCategory,
    val actionTitle: String,
    val command: String,
    val dialogTitle: String,
    val dialogDescription: String,
    internal val execute: suspend () -> Unit,
)

data class ContainersUiState(
    val isLoading: Boolean = false,
    val stacks: List<ComposeStack> = emptyList(),
    val standalone: List<ContainerInfo> = emptyList(),
    val images: List<ContainerImageInfo> = emptyList(),
    val searchQuery: String = "",
    val filter: ContainerFilter = ContainerFilter.ALL,
    val activeTransitionIds: Set<String> = emptySet(),
    val logsContainer: ContainerInfo? = null,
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

private interface ContainerBiometrics {
    fun canAuthenticate(): Boolean
    suspend fun authenticate(title: String, subtitle: String): Boolean
}

class ContainersViewModel private constructor(
    private val controller: HomelabController,
    private val repository: GlassrackRepository,
    private val biometrics: ContainerBiometrics,
) : ViewModel() {

    constructor(
        controller: HomelabController,
        repository: GlassrackRepository,
        biometricGate: BiometricGate,
    ) : this(controller, repository, object : ContainerBiometrics {
        override fun canAuthenticate(): Boolean = biometricGate.canAuthenticate()
        override suspend fun authenticate(title: String, subtitle: String): Boolean =
            biometricGate.authenticate(title, subtitle)
    })

    internal constructor(
        controller: HomelabController,
        repository: GlassrackRepository,
        canAuthenticate: () -> Boolean,
        authenticate: suspend (String, String) -> Boolean,
    ) : this(controller, repository, object : ContainerBiometrics {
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
    private var biometricJob: Job? = null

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

    fun requestContainerAction(server: Server, container: ContainerInfo, action: ContainerAction) {
        val command = containerActionCommand(container, action)
        requestConfirmation(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.CONTAINER,
                actionTitle = "Container ${action.label}: ${container.name}",
                command = command,
                dialogTitle = "${action.label} ${container.name}?",
                dialogDescription = "This will execute '${action.label}' on container '${container.name}' " +
                    "(${container.image}) on ${server.name}.",
                execute = { executeContainerAction(server, container, action) },
            ),
            destructive = action.isDestructive || container.isCritical,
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
                feedback = cancelledOperationFeedback(pendingActionDescription(state.pendingConfirmation.actionTitle)),
            )
        }.pendingConfirmation ?: return
        recordPendingBlocked(pending, "Destructive confirmation dismissed")
    }

    /** Called when the pane leaves composition so a visible confirmation is not left silently pending. */
    fun cancelPendingActions() {
        val pending = _uiState.getAndUpdate { state ->
            if (state.pendingConfirmation == null) state else state.copy(
                pendingConfirmation = null,
                feedback = cancelledOperationFeedback(pendingActionDescription(state.pendingConfirmation.actionTitle)),
            )
        }.pendingConfirmation
        pending?.let { recordPendingBlocked(it, "Confirmation screen closed before approval") }
        biometricJob?.takeIf { it.isActive }?.cancel()
    }

    fun performComposeStackVerb(server: Server, stack: ComposeStack, verb: String) {
        requestConfirmation(
            PendingActionConfirmation(
                server = server,
                category = AuditCategory.CONTAINER,
                actionTitle = "Compose $verb: ${stack.projectName}",
                command = composeStackCommand(server, stack, verb),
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
        requestConfirmation(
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
        requestConfirmation(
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
        requestConfirmation(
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
                withContext(NonCancellable) {
                    recordBlocked(request, "Biometric confirmation cancelled")
                }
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

    private suspend fun executeContainerAction(server: Server, container: ContainerInfo, action: ContainerAction) {
        _uiState.update { it.copy(activeTransitionIds = it.activeTransitionIds + container.id) }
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
            _uiState.update { it.copy(activeTransitionIds = it.activeTransitionIds - container.id) }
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
                logsText = if (state.logsContainer?.id == container.id && state.logsText.isNotBlank()) {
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
                    if (state.logsContainer?.id != container.id) state else state.copy(
                        logsText = logs.ifBlank { "(no log output)" },
                        logsFeedback = null,
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _uiState.update { state ->
                    if (state.logsContainer?.id != container.id) state else state.copy(
                        logsText = state.logsText.takeUnless {
                            it.isBlank() || it.startsWith("Loading logs for ")
                        } ?: "(logs unavailable)",
                        logsFeedback = error.toOperationFeedback("load logs for ${container.name}", onRetry = { openLogs(server, container) }),
                    )
                }
            } finally {
                if (logsLoadJob === currentJob) {
                    logsLoadJob = null
                    _uiState.update { state ->
                        if (state.logsContainer?.id == container.id) state.copy(isLoadingLogs = false) else state
                    }
                }
            }
        }
        logsLoadJob = job
        job.start()
    }

    /** Toggles the untimed `logs -f` follow stream for the open logs sheet. */
    fun toggleFollowLogs(server: Server, container: ContainerInfo) {
        if (_uiState.value.logsContainer?.id != container.id) return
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
                if (state.logsContainer?.id == container.id) state.copy(isFollowingLogs = true) else state
            }
            try {
                val result = controller.followContainerLogs(server, container) { chunk ->
                    _uiState.update { state ->
                        if (state.logsContainer?.id != container.id) return@update state
                        val combined = state.logsText + chunk
                        state.copy(
                            logsText = if (combined.length > MAX_FOLLOW_BUFFER_CHARS) {
                                combined.takeLast(MAX_FOLLOW_BUFFER_CHARS)
                            } else combined,
                        )
                    }
                }
                if (result.exitCode != 0) {
                    _uiState.update { state ->
                        if (state.logsContainer?.id != container.id) state else state.copy(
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
                    if (state.logsContainer?.id != container.id) state else state.copy(
                        logsFeedback = error.toOperationFeedback("follow logs for ${container.name}"),
                    )
                }
            } finally {
                val stillCurrent = followJob === currentJob
                if (stillCurrent) followJob = null
                if (stillCurrent) {
                    _uiState.update { state ->
                        if (state.logsContainer?.id == container.id) state.copy(isFollowingLogs = false) else state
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
        biometricJob?.cancel()
        super.onCleared()
    }

    private fun containerActionCommand(container: ContainerInfo, action: ContainerAction): String {
        val bin = container.runtime.binaryName
        return when (action) {
            ContainerAction.START -> "$bin start ${container.name}"
            ContainerAction.STOP -> "$bin stop ${container.name}"
            ContainerAction.RESTART -> "$bin restart ${container.name}"
            ContainerAction.PAUSE -> "$bin pause ${container.name}"
            ContainerAction.UNPAUSE -> "$bin unpause ${container.name}"
            ContainerAction.KILL -> "$bin kill ${container.name}"
            ContainerAction.REMOVE -> "$bin rm -f ${container.name}"
            ContainerAction.PULL_RECREATE -> if (!container.composeWorkingDir.isNullOrBlank() && !container.composeService.isNullOrBlank()) {
                "cd '${container.composeWorkingDir}' && $bin compose pull '${container.composeService}' && $bin compose up -d '${container.composeService}'"
            } else {
                "$bin pull '${container.image}'"
            }
        }
    }

    private fun composeStackCommand(server: Server, stack: ComposeStack, verb: String): String {
        val bin = controller.containerRuntimeFor(server).binaryName
        val files = stack.configFiles?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)
            .orEmpty().joinToString(" ") { "-f ${shellQuote(it)}" }
        val cdPrefix = if (!stack.workingDir.isNullOrBlank()) "cd '${stack.workingDir}' && " else ""
        val base = buildString {
            append("$bin compose")
            if (stack.workingDir.isNullOrBlank()) append(" -p ").append(shellQuote(stack.projectName))
            if (files.isNotEmpty()) append(" ").append(files)
        }
        return if (verb.trim().equals("update", ignoreCase = true)) {
            "$cdPrefix$base pull && $base up -d"
        } else {
            "$cdPrefix$base $verb"
        }
    }

    private fun pruneCommand(server: Server) = "${controller.containerRuntimeFor(server).binaryName} system prune -f"
    private fun pruneTitle(server: Server) = "${controller.containerRuntimeFor(server).binaryName.replaceFirstChar { it.uppercase() }} System Prune"

    private fun pendingActionDescription(title: String) = title

    private companion object {
        const val MAX_FOLLOW_BUFFER_CHARS: Int = 400_000
    }
}
