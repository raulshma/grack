package com.raulshma.grack.core.ssh

import co.touchlab.kermit.Logger
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.AlertMetric
import com.raulshma.grack.core.model.AlertRule
import com.raulshma.grack.core.model.AppAlert
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.BatchNodeOutcome
import com.raulshma.grack.core.model.BatchUpdateRunSummary
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.ContainerImageInfo
import com.raulshma.grack.core.model.ContainerInfo
import com.raulshma.grack.core.model.ContainerRuntime
import com.raulshma.grack.core.model.ContainerUpdateEntry
import com.raulshma.grack.core.model.ContainerUpdateStatus
import com.raulshma.grack.core.model.CronEntry
import com.raulshma.grack.core.model.DistroFamily
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.JobPhase
import com.raulshma.grack.core.model.MaintenanceReceipt
import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.model.NetworkInterfaceInfo
import com.raulshma.grack.core.model.NetworkPortInfo
import com.raulshma.grack.core.model.NodeUpdateConfig
import com.raulshma.grack.core.model.NodeUpdateReport
import com.raulshma.grack.core.model.OsPackageUpdate
import com.raulshma.grack.core.model.OsScanStatus
import com.raulshma.grack.core.model.OsUpdateSection
import com.raulshma.grack.core.model.ProcessInfo
import com.raulshma.grack.core.model.ProcessSignal
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.ServerHealth
import com.raulshma.grack.core.model.ServerRuntimeState
import com.raulshma.grack.core.model.SudoAuth
import com.raulshma.grack.core.model.SystemdUnit
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.UpdateBatchAction
import com.raulshma.grack.core.model.UpdateLogKind
import com.raulshma.grack.core.model.UpdateLogStatus
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.model.distroFamilyForDistroId
import com.raulshma.grack.core.model.nodeUpdateConfig
import com.raulshma.grack.core.model.resolveBatchTargets
import com.raulshma.grack.core.model.sudoSecretVaultId
import com.raulshma.grack.core.security.CommandSanitizer
import com.raulshma.grack.core.security.SecureVault
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random

/** The engine binary to invoke for this runtime (podman / docker); used by UI and audit previews too. */
val ContainerRuntime.binaryName: String
    get() = when (this) {
        ContainerRuntime.PODMAN -> "podman"
        else -> "docker"
    }

class HomelabController(
    private val repository: GlassrackRepository,
    private val sshClient: SshSessionClient,
    backgroundDispatcher: CoroutineContext = Dispatchers.Default,
    /**
     * Pause gate for the continuous polling loops. The app closes it while backgrounded or
     * (per preference) on metered networks; one-shot calls such as [pollServerOnce] from the
     * WorkManager worker intentionally bypass it.
     */
    val pollingGate: PollingGate = PollingGate(),
    /** Records successful container fetches so widgets never need SSH to render. */
    private val containerStateCache: ContainerStateCache? = null,
    /** Injectable clock for deterministic freshness tests; production uses the real clock. */
    private val clock: () -> Long = { currentTimeEpochMs() },
) {
    val platformCapabilities get() = sshClient.capabilities

    private val scope = CoroutineScope(SupervisorJob() + backgroundDispatcher)
    private val sampleCache = TelemetrySampleCache()

    private val controllerJob: Job = scope.coroutineContext[Job]!!

    private val _runtimeStates = MutableStateFlow<Map<String, ServerRuntimeState>>(emptyMap())
    val runtimeStates: StateFlow<Map<String, ServerRuntimeState>> = _runtimeStates.asStateFlow()

    /**
     * Controller-owned clock. Freshness is derived from this ticking value so age labels move
     * without navigation or a manual refresh; tests advance it through virtual time.
     */
    private val _nowEpochMs = MutableStateFlow(clock())
    val nowEpochMs: StateFlow<Long> = _nowEpochMs.asStateFlow()

    /** The single freshness truth for Overview, inventory and node details. */
    val nodeFreshness: StateFlow<Map<String, NodeFreshnessState>> = combine(
        runtimeStates,
        pollingGate.pausedReasons,
        nowEpochMs,
    ) { states, paused, now ->
        states.mapValues { (id, state) ->
            resolveNodeFreshness(
                FreshnessInput(
                    lastSampleEpochMs = state.lastSeenEpochMs ?: state.latestMetric?.timestampEpochMs,
                    health = state.health,
                    lastError = state.lastError,
                    pausedReasons = paused,
                    pollIntervalSec = state.server.pollIntervalSec,
                ),
                now,
            )
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private val _activeAlerts = MutableStateFlow<List<AppAlert>>(emptyList())
    val activeAlerts: StateFlow<List<AppAlert>> = _activeAlerts.asStateFlow()

    private val _activeTunnels = MutableStateFlow<Set<String>>(emptySet())
    val activeTunnels: StateFlow<Set<String>> = _activeTunnels.asStateFlow()

    private val pollingJobs = mutableMapOf<String, Job>()
    private var latestServers: List<Server> = emptyList()
    private var latestRules: List<AlertRule> = emptyList()

    /** Consecutive failed polls per server; drives SERVER_OFFLINE alerts (item: offline alerts). */
    private val consecutiveFailures = MutableStateFlow<Map<String, Int>>(emptyMap())

    /**
     * `serverId|username` -> epoch ms until which a successful `sudo -n true` probe stays
     * trusted. Keyed by the login user as well as the node: sudo rights belong to a user, and
     * a node re-pointed from a passwordless account to a normal one must not inherit the trust.
     */
    private val passwordlessSudoUntilMs = mutableMapOf<String, Long>()
    private val sudoProbeMutex = Mutex()

    /** One apply mutex per server id (Phase 3B): update applies to a node never interleave. */
    private val applyMutexes = mutableMapOf<String, Mutex>()

    /** kotlinx.serialization Json for the persisted NodeUpdateReport (`updateReportJson`). */
    private val reportJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    init {
        scope.launch {
            repository.ensureSeeded()
        }
        scope.launch {
            repository.servers.collect { servers ->
                latestServers = servers
                syncRuntimeMap(servers)
                restartPollers(servers)
            }
        }
        scope.launch {
            repository.recentMetricsByServer.collect { historyMap ->
                _runtimeStates.update { current ->
                    current.mapValues { (id, state) ->
                        val history = historyMap[id].orEmpty()
                        val cachedSample = state.latestMetric ?: history.lastOrNull()
                        state.copy(
                            latestMetric = cachedSample,
                            history = history.toImmutableList(),
                            // A cold start with a persisted sample is CACHED, never OFFLINE:
                            // health stays UNKNOWN until a real poll attempt fails.
                            lastSeenEpochMs = state.lastSeenEpochMs ?: cachedSample?.timestampEpochMs,
                        )
                    }
                }
            }
        }
        scope.launch {
            repository.alertRules.collect { rules ->
                latestRules = rules
            }
        }
        scope.launch {
            while (isActive) {
                delay(IDLE_PRUNE_INTERVAL_MS)
                runCatching { sshClient.disconnectIdle(IDLE_PRUNE_MAX_IDLE_MS) }
                    .onFailure { Logger.w(it) { "Idle session prune failed" } }
            }
        }
        scope.launch {
            while (isActive) {
                _nowEpochMs.value = clock()
                delay(FRESHNESS_TICK_MS)
            }
        }
    }

    /**
     * Targeted reconnect: clear the stale failure state, then make one real attempt. A pending
     * host-key challenge is deliberately left intact — it needs an explicit trust decision,
     * not a silent reconnect.
     */
    suspend fun reconnectServer(server: Server) {
        _runtimeStates.update { map ->
            val cur = map[server.id] ?: ServerRuntimeState(server)
            map + (server.id to cur.copy(
                server = server,
                health = ServerHealth.CONNECTING,
                lastError = null,
            ))
        }
        pollServerOnce(server)
    }

    private fun syncRuntimeMap(servers: List<Server>) {
        _runtimeStates.update { existing ->
            servers.associate { server ->
                val prev = existing[server.id]
                server.id to (prev?.copy(server = server) ?: ServerRuntimeState(server = server))
            }
        }
    }

    private fun restartPollers(servers: List<Server>) {
        val activeIds = servers.map { it.id }.toSet()
        pollingJobs.keys.filter { it !in activeIds }.forEach { removed ->
            pollingJobs.remove(removed)?.cancel()
        }
        servers.forEach { server ->
            if (pollingJobs[server.id]?.isActive != true) {
                pollingJobs[server.id] = scope.launch {
                    while (isActive) {
                        // Polling hygiene: suspend while a pause reason (backgrounded,
                        // metered) is active instead of polling every few seconds forever.
                        pollingGate.awaitOpen()
                        val currentServer = latestServers.firstOrNull { it.id == server.id } ?: break
                        pollServerOnce(currentServer)
                        delay(currentServer.pollIntervalSec.coerceAtLeast(2) * 1000L)
                    }
                }
            }
        }
    }

    suspend fun pollServerOnce(server: Server) {
        _runtimeStates.update { map ->
            val cur = map[server.id] ?: ServerRuntimeState(server)
            if (cur.health == ServerHealth.UNKNOWN) {
                map + (server.id to cur.copy(health = ServerHealth.CONNECTING))
            } else map
        }

        try {
            var activeServer = server
            val caps = activeServer.capabilities
            if (caps.distro.isBlank() || caps.probeVersion < TelemetryParsers.CAPABILITIES_PROBE_VERSION) {
                val capResult = sshClient.execute(activeServer, latestServers, TelemetryProbes.detectCapabilitiesScript(), 10_000L)
                if (capResult.exitCode == 0 && capResult.stdout.isNotBlank()) {
                    val freshCaps = TelemetryParsers.parseCapabilities(capResult.stdout)
                    activeServer = activeServer.copy(capabilities = freshCaps)
                    repository.upsertServer(activeServer)
                }
            }
            val start = currentTimeEpochMs()
            val probeCmd = TelemetryProbes.buildCompositeProbe(activeServer.capabilities, activeServer.customProbes)
            val execResult = sshClient.execute(activeServer, latestServers, probeCmd, 12_000L)
            val latency = (currentTimeEpochMs() - start).toInt().coerceAtLeast(1)
            val snapshot = TelemetryParsers.parseCompositeSnapshot(
                serverId = activeServer.id,
                timestampMs = currentTimeEpochMs(),
                latencyMs = latency,
                activeEndpoint = activeServer.primaryHost,
                output = execResult.stdout,
                cache = sampleCache,
                customProbes = activeServer.customProbes,
            )
            repository.recordMetricSnapshot(snapshot)
            updateSuccessState(activeServer, snapshot)
            consecutiveFailures.update { it - server.id }
            evaluateAlerts(activeServer, snapshot)
        } catch (challengeEx: HostKeyChallengeException) {
            recordPollFailure(server, challengeEx.message ?: "Host key rejected")
            _runtimeStates.update { map ->
                val cur = map[server.id] ?: ServerRuntimeState(server)
                map + (server.id to cur.copy(
                    health = ServerHealth.WARNING,
                    lastError = challengeEx.message,
                    pendingHostKeyChallenge = challengeEx.challenge,
                ))
            }
        } catch (t: Throwable) {
            Logger.w(t) { "Poll failed for ${server.name}" }
            recordPollFailure(server, t.message ?: "Connection failed")
            _runtimeStates.update { map ->
                val cur = map[server.id] ?: ServerRuntimeState(server)
                map + (server.id to cur.copy(
                    health = ServerHealth.OFFLINE,
                    lastError = t.message ?: "Connection failed",
                ))
            }
        }
    }

    /** Counts a failed poll and raises SERVER_OFFLINE rules once failures reach the threshold. */
    private fun recordPollFailure(server: Server, error: String) {
        val failures = (consecutiveFailures.value[server.id] ?: 0) + 1
        consecutiveFailures.update { it + (server.id to failures) }
        if (failures < OFFLINE_ALERT_FAILURE_THRESHOLD) return
        val offlineAlerts = latestRules
            .filter {
                it.enabled && it.metric == AlertMetric.SERVER_OFFLINE &&
                    (it.serverId == null || it.serverId == server.id)
            }
            .map { rule ->
                AppAlert(
                    id = "${rule.id}-${server.id}",
                    ruleId = rule.id,
                    serverId = server.id,
                    serverName = server.name,
                    message = "${rule.name}: unreachable ($failures consecutive failed polls, last error: $error)",
                    timestampEpochMs = currentTimeEpochMs(),
                    severity = ServerHealth.OFFLINE,
                )
            }
        if (offlineAlerts.isEmpty()) return
        _activeAlerts.update { existing ->
            val withoutServer = existing.filterNot { it.serverId == server.id }
            (withoutServer + offlineAlerts).takeLast(20)
        }
    }

    private fun updateSuccessState(server: Server, snapshot: MetricSnapshot) {
        val health = when {
            snapshot.rpiStats?.underVoltageDetected == true || snapshot.rpiStats?.currentlyThrottled == true -> ServerHealth.WARNING
            (snapshot.tempC ?: 0f) > 80f || snapshot.cpuPct > 92f -> ServerHealth.WARNING
            else -> ServerHealth.ONLINE
        }
        _runtimeStates.update { map ->
            val cur = map[server.id] ?: ServerRuntimeState(server)
            val newHistory = (cur.history + snapshot).takeLast(40).toImmutableList()
            map + (server.id to cur.copy(
                server = server,
                health = health,
                latestMetric = snapshot,
                history = newHistory,
                lastSeenEpochMs = snapshot.timestampEpochMs,
                lastError = null,
                pendingHostKeyChallenge = null,
            ))
        }
        // A fresh sample may close the health half of a pending maintenance window. Never
        // infer it from a cleared reboot flag alone.
        scope.launch {
            runCatching {
                repository.getServerById(server.id)?.let { observeMaintenanceAfterSample(it) }
            }
        }
    }

    /** Persistence failures are surfaced, never hidden behind a claimed verification. */
    private val _maintenanceErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val maintenanceErrors: StateFlow<Map<String, String>> = _maintenanceErrors.asStateFlow()

    private suspend fun persistMaintenance(server: Server, receipt: MaintenanceReceipt?) {
        val report = NodeUpdateReport.fromJson(server.updateReportJson)
            ?.copy(maintenance = receipt)
            ?: NodeUpdateReport(scannedAtEpochMs = currentTimeEpochMs(), maintenance = receipt)
        try {
            repository.updateUpdateReport(server.id, reportJson.encodeToString(report))
            _maintenanceErrors.update { it - server.id }
        } catch (err: Exception) {
            _maintenanceErrors.update { it + (server.id to "Could not persist maintenance: ${err.message}") }
        }
    }

    suspend fun startPostUpdateMaintenance(server: Server, auditId: String? = null) {
        persistMaintenance(server, beginMaintenance(currentTimeEpochMs(), auditId))
    }

    /** Advance maintenance from a *fresh successful* sample; partial scans never erase it. */
    suspend fun observeMaintenanceAfterSample(server: Server) {
        val current = repository.getServerById(server.id) ?: server
        val report = NodeUpdateReport.fromJson(current.updateReportJson) ?: return
        val receipt = report.maintenance ?: return
        val state = _runtimeStates.value[server.id]
        val advanced = advanceMaintenanceAfterSample(
            receipt = receipt,
            freshSampleEpochMs = state?.lastSeenEpochMs,
            health = state?.health ?: ServerHealth.UNKNOWN,
            nowEpochMs = currentTimeEpochMs(),
        )
        if (advanced != receipt) persistMaintenance(server, advanced)
    }

    suspend fun completeMaintenanceRescan(server: Server) {
        val current = repository.getServerById(server.id) ?: server
        val report = NodeUpdateReport.fromJson(current.updateReportJson) ?: return
        val receipt = report.maintenance ?: return
        val completed = completeMaintenanceRescan(receipt, report, currentTimeEpochMs())
        if (completed != receipt) persistMaintenance(server, completed)
    }

    suspend fun failMaintenance(server: Server, reason: String) {
        val current = repository.getServerById(server.id) ?: server
        val receipt = NodeUpdateReport.fromJson(current.updateReportJson)?.maintenance ?: return
        persistMaintenance(current, failMaintenance(receipt, reason))
    }

    suspend fun dismissMaintenance(server: Server) {
        val current = repository.getServerById(server.id) ?: server
        val receipt = NodeUpdateReport.fromJson(current.updateReportJson)?.maintenance ?: return
        persistMaintenance(current, dismissMaintenance(receipt))
    }

    private fun evaluateAlerts(server: Server, snapshot: MetricSnapshot) {
        val triggered = mutableListOf<AppAlert>()
        latestRules.filter { it.enabled && (it.serverId == null || it.serverId == server.id) }.forEach { rule ->
            val value = when (rule.metric) {
                AlertMetric.CPU_PCT -> snapshot.cpuPct
                AlertMetric.RAM_PCT -> snapshot.memPct
                AlertMetric.DISK_PCT -> snapshot.disks.maxOfOrNull { it.usedPercent.toFloat() } ?: 0f
                AlertMetric.TEMP_C -> snapshot.tempC ?: 0f
                AlertMetric.SERVER_OFFLINE -> 0f
            }
            if (value >= rule.threshold) {
                triggered += AppAlert(
                    id = "${rule.id}-${server.id}",
                    ruleId = rule.id,
                    serverId = server.id,
                    serverName = server.name,
                    message = "${rule.name}: ${value.toInt()} (threshold ${rule.threshold.toInt()})",
                    timestampEpochMs = snapshot.timestampEpochMs,
                )
            }
        }
        _activeAlerts.update { existing ->
            val filtered = existing.filterNot { it.serverId == server.id }
            (filtered + triggered).takeLast(20)
        }
    }

    suspend fun testServerConnection(
        server: Server,
        trustFirst: Boolean,
        transientPassword: String? = null,
    ): Result<HostKeyChallenge?> {
        return sshClient.testConnection(server, latestServers, trustFingerprintOnFirstConnect = trustFirst, transientPassword = transientPassword)
    }

    suspend fun acceptHostKeyChallenge(challenge: HostKeyChallenge) {
        repository.updateHostFingerprint(challenge.serverId, challenge.fingerprintSha256)
        _runtimeStates.update { map ->
            val cur = map[challenge.serverId] ?: return@update map
            map + (challenge.serverId to cur.copy(pendingHostKeyChallenge = null, lastError = null))
        }
        latestServers.firstOrNull { it.id == challenge.serverId }?.let { pollServerOnce(it) }
    }

    /**
     * Known-hosts manager (Phase 8): forgets the node's trusted host-key fingerprint, so
     * the next connect re-runs the TOFU verification and re-raises the challenge dialog.
     * Security-relevant credential reset, audited as CONFIG with the real outcome.
     */
    suspend fun forgetHostKey(server: Server): Result<Unit> {
        val started = currentTimeEpochMs()
        return runCatching {
            repository.clearHostKeyFingerprint(server.id)
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = "Forgot Host Key: ${server.name}",
                rawCommand = "grack forget-host-key ${server.primaryHost}",
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.SUCCESS,
                exitCode = 0,
                durationMs = currentTimeEpochMs() - started,
                outputSnippet = "Trusted fingerprint cleared; the next connect re-raises the verification challenge.",
            )
            Unit
        }.onFailure { t ->
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = "Forgot Host Key: ${server.name}",
                rawCommand = "grack forget-host-key ${server.primaryHost}",
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.FAILED,
                exitCode = -1,
                durationMs = currentTimeEpochMs() - started,
                outputSnippet = t.message.orEmpty(),
            )
        }
    }

    /**
     * Runs [command] with honest job/audit bookkeeping (SUCCESS / FAILED / TIMEOUT / CANCELLED).
     *
     * [timeoutMs] is nullable: `null` means untimed and only makes sense with
     * [streaming] — long-lived streams such as `logs -f` end when the caller cancels,
     * which still records a CANCELLED audit and closes the job — never left RUNNING.
     * Non-streaming calls with a null timeout fall back to [DEFAULT_ACTION_TIMEOUT_MS].
     *
     * [onStreamChunk], when set (streaming only), receives every streamed chunk in addition
     * to the job's live output — the follow-logs UI renders from it.
     */
    suspend fun executeAuditedAction(
        server: Server,
        category: AuditCategory,
        actionTitle: String,
        command: String,
        triggerSource: TriggerSource = TriggerSource.UI,
        streaming: Boolean = false,
        timeoutMs: Long? = DEFAULT_ACTION_TIMEOUT_MS,
        stdinText: String? = null,
        onStreamChunk: (suspend (String) -> Unit)? = null,
    ): SshExecResult = executeAuditedOperation(
        server, category, actionTitle, command, triggerSource, streaming, timeoutMs, stdinText, onStreamChunk,
    ).exec

    /**
     * The deep audited-operation seam. It returns a typed [OperationReceipt] describing the
     * command actually dispatched, the privilege mode, the **surface** (never the value) a
     * credential used, the real outcome/duration and the ledger entry id. The legacy
     * [executeAuditedAction] and every public adapter unwrap [OperationReceipt.exec], so
     * feature modules keep their `SshExecResult` signatures.
     */
    suspend fun executeAuditedOperation(
        server: Server,
        category: AuditCategory,
        actionTitle: String,
        command: String,
        triggerSource: TriggerSource = TriggerSource.UI,
        streaming: Boolean = false,
        timeoutMs: Long? = DEFAULT_ACTION_TIMEOUT_MS,
        stdinText: String? = null,
        onStreamChunk: (suspend (String) -> Unit)? = null,
        privilegeMode: PrivilegeMode = PrivilegeMode.NOT_RESOLVED,
    ): OperationReceipt {
        val started = currentTimeEpochMs()
        val jobId = repository.startJob(server.id, server.name, actionTitle, command, started)
        val surface = credentialSurfaceOf(stdinText)
        val calls = mutableListOf<OperationCall>()
        return try {
            val result = if (streaming) {
                // Recorded at the dispatch point, before the transport can throw: even a
                // TIMEOUT/FAILED receipt says exactly which command was sent.
                calls += OperationCall(command, timeoutMs, surface)
                sshClient.executeStreaming(server, latestServers, command, timeoutMs, stdinText) { chunk ->
                    repository.appendJobOutput(jobId, chunk, currentTimeEpochMs() - started)
                    onStreamChunk?.invoke(chunk)
                }
            } else {
                val budget = timeoutMs ?: DEFAULT_ACTION_TIMEOUT_MS
                calls += OperationCall(command, budget, surface)
                sshClient.execute(server, latestServers, command, budget, stdinText)
            }
            val outcome = if (result.exitCode == 0) AuditOutcome.SUCCESS else AuditOutcome.FAILED
            repository.finishJob(
                jobId = jobId,
                phase = if (result.exitCode == 0) JobPhase.SUCCEEDED else JobPhase.FAILED,
                exitCode = result.exitCode,
                durationMs = result.durationMs,
                outputTail = result.stdout.ifBlank { result.stderr },
            )
            val audit = repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = category,
                actionTitle = actionTitle,
                rawCommand = command,
                triggerSource = triggerSource,
                outcome = outcome,
                exitCode = result.exitCode,
                durationMs = result.durationMs,
                outputSnippet = result.stdout.ifBlank { result.stderr },
            )
            OperationReceipt(command, privilegeMode, surface, outcome, result, audit.id, calls)
        } catch (timeoutEx: TimeoutCancellationException) {
            val auditId = recordUnfinishedAction(server, category, actionTitle, command, triggerSource, jobId, started, AuditOutcome.TIMEOUT, timeoutEx.message)
            val elapsed = currentTimeEpochMs() - started
            OperationReceipt(
                command, privilegeMode, surface, AuditOutcome.TIMEOUT,
                SshExecResult(-1, "", "Timed out after ${timeoutMs}ms: ${timeoutEx.message ?: actionTitle}", elapsed),
                auditId, calls,
            )
        } catch (cancelled: CancellationException) {
            recordUnfinishedAction(server, category, actionTitle, command, triggerSource, jobId, started, AuditOutcome.CANCELLED, cancelled.message)
            throw cancelled
        } catch (t: Throwable) {
            val elapsed = currentTimeEpochMs() - started
            repository.finishJob(jobId, JobPhase.FAILED, -1, elapsed, t.message)
            val audit = repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = category,
                actionTitle = actionTitle,
                rawCommand = command,
                triggerSource = triggerSource,
                outcome = AuditOutcome.FAILED,
                exitCode = -1,
                durationMs = elapsed,
                outputSnippet = t.message.orEmpty(),
            )
            OperationReceipt(
                command, privilegeMode, surface, AuditOutcome.FAILED,
                SshExecResult(-1, "", t.message ?: "Execution failed", elapsed),
                audit.id, calls,
            )
        }
    }

    private suspend fun recordUnfinishedAction(
        server: Server,
        category: AuditCategory,
        actionTitle: String,
        command: String,
        triggerSource: TriggerSource,
        jobId: String,
        startedEpochMs: Long,
        outcome: AuditOutcome,
        reason: String?,
    ): String? {
        // NonCancellable: on a cancelled action the calling scope is already cancelled, and
        // without this the audit/job bookkeeping would itself be aborted by cancellation.
        return withContext(NonCancellable) {
            val elapsed = currentTimeEpochMs() - startedEpochMs
            val phase = when (outcome) {
                AuditOutcome.TIMEOUT -> JobPhase.FAILED
                AuditOutcome.CANCELLED -> JobPhase.CANCELLED
                else -> JobPhase.FAILED
            }
            repository.finishJob(jobId, phase, -1, elapsed, reason)
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = category,
                actionTitle = actionTitle,
                rawCommand = command,
                triggerSource = triggerSource,
                outcome = outcome,
                exitCode = -1,
                durationMs = elapsed,
                outputSnippet = reason.orEmpty(),
            ).id
        }
    }

    suspend fun recordBlockedAction(
        server: Server?,
        category: AuditCategory,
        actionTitle: String,
        command: String,
        reason: String,
        triggerSource: TriggerSource = TriggerSource.UI,
    ) {
        recordBlockedOperation(server, category, actionTitle, command, reason, triggerSource)
    }

    /** The receipt form of [recordBlockedAction]: still one honest BLOCKED entry, no dispatch. */
    private suspend fun recordBlockedOperation(
        server: Server?,
        category: AuditCategory,
        actionTitle: String,
        command: String,
        reason: String,
        triggerSource: TriggerSource = TriggerSource.UI,
    ): OperationReceipt {
        val audit = repository.recordAudit(
            timestampEpochMs = currentTimeEpochMs(),
            serverId = server?.id,
            serverNameSnapshot = server?.name ?: "Cluster",
            category = category,
            actionTitle = actionTitle,
            rawCommand = command,
            triggerSource = triggerSource,
            outcome = AuditOutcome.BLOCKED,
            exitCode = null,
            durationMs = 0L,
            outputSnippet = reason,
        )
        return OperationReceipt.refused(command, AuditOutcome.BLOCKED, reason, audit.id)
    }

    /**
     * Runs a command that may need root, resolving the privilege mode fresh on every call
     * (Phase 2, request #1). The caller supplies the intent: [command], [category],
     * [actionTitle] — this function never rewrites or filters verbs.
     *
     * Resolution order:
     * 1. Root login (`capabilities.isRoot`): run [command] as-is.
     * 2. Passwordless sudo (`sudo -n true` succeeded, cached [SUDO_PROBE_TTL_MS] per server):
     *    `sudo -n bash -c '<quoted>'`.
     * 3. A sudo credential is available ([SudoAuth.SEPARATE_PASSWORD] reads vault id
     *    `srv_sudo_<serverId>`, [SudoAuth.LOGIN_PASSWORD] reads the login credential vault id
     *    at use time): `sudo -S -p '' bash -c '<quoted>'` with the password delivered on
     *    stdin, then EOF — sudo would otherwise wait up to 5 minutes for more input.
     * 4. Otherwise today's fallback: `sudo -n bash -c '<quoted>' || bash -c '<quoted>'`.
     *
     * SECURITY: the sudo password exists only in [com.raulshma.grack.core.ssh.SshSessionClient.execute]'s
     * `stdinText` (sent then EOF, never a PTY). It is never part of the command string, the
     * job preview, the audit entry, the streamed output or any log line; `sudo -p ''`
     * suppresses the prompt so it cannot echo back either.
     */
    suspend fun executePrivileged(
        server: Server,
        command: String,
        category: AuditCategory,
        actionTitle: String,
        vault: SecureVault,
        triggerSource: TriggerSource = TriggerSource.UI,
        timeoutMs: Long = DEFAULT_ACTION_TIMEOUT_MS,
        streaming: Boolean = false,
    ): SshExecResult = executePrivilegedOperation(
        server, command, category, actionTitle, vault, triggerSource, timeoutMs, streaming,
    ).exec

    /**
     * The privileged form of [executeAuditedOperation]: the receipt reports the resolved
     * command (sudo wrapping included), the chosen privilege mode and the credential surface —
     * never the password. [executePrivileged] unwraps [OperationReceipt.exec].
     */
    suspend fun executePrivilegedOperation(
        server: Server,
        command: String,
        category: AuditCategory,
        actionTitle: String,
        vault: SecureVault,
        triggerSource: TriggerSource = TriggerSource.UI,
        timeoutMs: Long = DEFAULT_ACTION_TIMEOUT_MS,
        streaming: Boolean = false,
        onStreamChunk: (suspend (String) -> Unit)? = null,
    ): OperationReceipt {
        val resolved = resolvePrivilegedCommand(server, command, vault)
        return executeAuditedOperation(
            server = server,
            category = category,
            actionTitle = actionTitle,
            command = resolved.command,
            triggerSource = triggerSource,
            streaming = streaming,
            timeoutMs = timeoutMs,
            stdinText = resolved.stdinText,
            onStreamChunk = onStreamChunk,
            privilegeMode = resolved.mode,
        )
    }

    /** A privileged command resolved to exactly what the transport receives; the password rides only [stdinText]. */
    private data class PrivilegedCommand(
        val command: String,
        val stdinText: String?,
        val mode: PrivilegeMode,
    )

    /**
     * The resolution order of [executePrivileged], shared by every privileged path — audited
     * actions and the update scan's index refresh alike — so they all escalate identically
     * and a new privileged caller cannot invent its own sudo wording.
     */
    private suspend fun resolvePrivilegedCommand(server: Server, command: String, vault: SecureVault): PrivilegedCommand =
        when (val mode = resolvePrivilegeMode(server, vault)) {
            PrivilegeMode.NOT_RESOLVED, PrivilegeMode.ROOT -> PrivilegedCommand(command, null, mode)
            PrivilegeMode.PASSWORDLESS_SUDO ->
                PrivilegedCommand("sudo -n bash -c ${shellQuote(command)}", null, mode)
            PrivilegeMode.SUDO_WITH_CREDENTIAL -> {
                val sudoPassword = sudoPasswordFor(server, vault)
                if (sudoPassword.isNullOrEmpty()) {
                    // The credential vanished between resolution and use; fail safe to the fallback.
                    PrivilegedCommand(unprivilegedFallbackCommand(command), null, PrivilegeMode.UNPRIVILEGED_FALLBACK)
                } else {
                    PrivilegedCommand("sudo -S -p '' bash -c ${shellQuote(command)}", "$sudoPassword\n", mode)
                }
            }
            PrivilegeMode.UNPRIVILEGED_FALLBACK ->
                PrivilegedCommand(unprivilegedFallbackCommand(command), null, mode)
        }

    /** Resolution order of [executePrivileged]; see its KDoc. */
    private suspend fun resolvePrivilegeMode(server: Server, vault: SecureVault): PrivilegeMode {
        if (server.capabilities.isRoot) return PrivilegeMode.ROOT
        if (hasFreshPasswordlessSudo(server)) return PrivilegeMode.PASSWORDLESS_SUDO
        if (!sudoPasswordFor(server, vault).isNullOrEmpty()) return PrivilegeMode.SUDO_WITH_CREDENTIAL
        return PrivilegeMode.UNPRIVILEGED_FALLBACK
    }

    /** Probes `sudo -n true` (no password, no prompt) and caches success for [SUDO_PROBE_TTL_MS]. */
    private suspend fun hasFreshPasswordlessSudo(server: Server): Boolean {
        val now = currentTimeEpochMs()
        val cacheKey = "${server.id}|${server.username}"
        sudoProbeMutex.withLock {
            val until = passwordlessSudoUntilMs[cacheKey]
            if (until != null && now < until) return true
        }
        val probe = runCatching {
            sshClient.execute(server, latestServers, SUDO_PROBE_COMMAND, SUDO_PROBE_TIMEOUT_MS)
        }.getOrNull()
        val passwordless = probe != null && probe.exitCode == 0
        sudoProbeMutex.withLock {
            if (passwordless) {
                passwordlessSudoUntilMs[cacheKey] = currentTimeEpochMs() + SUDO_PROBE_TTL_MS
            } else {
                passwordlessSudoUntilMs.remove(cacheKey)
            }
        }
        return passwordless
    }

    /**
     * Reads the sudo credential for [server] from the vault, or null when none is usable.
     * The returned string must never be embedded in a command, preview, audit entry or log.
     */
    private suspend fun sudoPasswordFor(server: Server, vault: SecureVault): String? {
        val vaultId = when (server.sudoAuth) {
            SudoAuth.SEPARATE_PASSWORD -> sudoSecretVaultId(server.id)
            SudoAuth.LOGIN_PASSWORD -> server.credentialVaultId
            SudoAuth.NONE -> null
        } ?: return null
        return runCatching { vault.getSecret(vaultId) }
            .onFailure { Logger.w(it) { "Sudo credential lookup failed for ${server.name}" } }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    private fun unprivilegedFallbackCommand(command: String): String =
        "sudo -n bash -c ${shellQuote(command)} || bash -c ${shellQuote(command)}"

    suspend fun fetchContainers(server: Server): List<ContainerInfo> = fetchContainersImpl(server, null)

    private suspend fun fetchContainersImpl(
        server: Server,
        collectCalls: MutableList<OperationCall>?,
    ): List<ContainerInfo> {
        val usePodman = !server.capabilities.hasDocker && server.capabilities.hasPodman
        val runtime = if (usePodman) ContainerRuntime.PODMAN else ContainerRuntime.DOCKER
        val script = TelemetryProbes.dockerContainersScript(usePodman)
        collectCalls?.add(OperationCall(script, 15_000L, CredentialSurface.NONE))
        val res = sshClient.execute(server, latestServers, script, 15_000L)
        if (res.exitCode != 0) throw SshCommandException(res)
        val containers = TelemetryParsers.parseContainers(res.stdout, runtime)
        runCatching { containerStateCache?.recordContainers(server.id, containers, currentTimeEpochMs()) }
            .onFailure { Logger.w(it) { "Widget container cache update failed" } }
        return containers
    }

    /** The container engine binary to drive for [server]: podman only when docker is absent. */
    fun containerRuntimeFor(server: Server): ContainerRuntime = CommandResolver.runtimeFor(server)

    suspend fun performContainerAction(
        server: Server,
        container: ContainerInfo,
        action: ContainerAction,
        triggerSource: TriggerSource = TriggerSource.UI,
    ): SshExecResult = performContainerActionOperation(server, container, action, triggerSource).exec

    /** [performContainerAction] with its typed receipt: the command came from [CommandResolver]. */
    suspend fun performContainerActionOperation(
        server: Server,
        container: ContainerInfo,
        action: ContainerAction,
        triggerSource: TriggerSource = TriggerSource.UI,
        onStreamChunk: (suspend (String) -> Unit)? = null,
    ): OperationReceipt {
        val resolved = CommandResolver.resolve(server, OperationIntent.Container(container, action))
        val receipt = executeAuditedOperation(
            server = server,
            category = resolved.category,
            actionTitle = resolved.title,
            command = resolved.command,
            triggerSource = triggerSource,
            streaming = true,
            timeoutMs = CONTAINER_ACTION_TIMEOUT_MS,
            onStreamChunk = onStreamChunk,
        )
        pollServerOnce(server)
        return receipt
    }

    /**
     * The single compose-stack execution path: one place that picks the runtime's compose
     * binary, honours the stack's working directory and `config_files` label, times updates
     * generously and records the audit entry. Every caller (UI verbs, Phase 3B stack Update,
     * Phase 4 AUTO updates) goes through this.
     *
     * [verb] is a plain compose verb (`ps`, `down`, `pull`, ...) or the pseudo-verb
     * `update`, which expands to `pull && compose up -d` (recreate updated services).
     * [configFiles], when set, comes from the stack's `config_files` compose label and is
     * expanded into `-f <file>` arguments on both halves of the update chain.
     * [timeoutMs] overrides the per-verb default (15 min for pull/up/update, 2 min otherwise).
     */
    suspend fun performComposeStackAction(
        server: Server,
        projectName: String,
        workingDir: String?,
        verb: String,
        triggerSource: TriggerSource = TriggerSource.UI,
        timeoutMs: Long? = null,
        configFiles: String? = null,
    ): SshExecResult = performComposeStackActionOperation(
        server, projectName, workingDir, verb, triggerSource, timeoutMs, configFiles,
    ).exec

    /** [performComposeStackAction] with its typed receipt (one resolved command, one call). */
    suspend fun performComposeStackActionOperation(
        server: Server,
        projectName: String,
        workingDir: String?,
        verb: String,
        triggerSource: TriggerSource = TriggerSource.UI,
        timeoutMs: Long? = null,
        configFiles: String? = null,
        onStreamChunk: (suspend (String) -> Unit)? = null,
    ): OperationReceipt {
        val resolved = CommandResolver.resolve(
            server,
            OperationIntent.Compose(projectName, workingDir, configFiles, verb),
        )
        val isUpdateVerb = verb.trim().equals("update", ignoreCase = true)
        val isStackUpdate = isUpdateVerb ||
            verb.trim().startsWith("pull") ||
            verb.trim().startsWith("up")
        val receipt = executeAuditedOperation(
            server = server,
            category = resolved.category,
            actionTitle = resolved.title,
            command = resolved.command,
            triggerSource = triggerSource,
            streaming = true,
            timeoutMs = timeoutMs ?: if (isStackUpdate) COMPOSE_UPDATE_TIMEOUT_MS else COMPOSE_ACTION_TIMEOUT_MS,
            onStreamChunk = onStreamChunk,
        )
        pollServerOnce(server)
        return receipt
    }

    /** Fetches container logs via the container's own runtime binary, not a hardcoded docker. */
    suspend fun fetchContainerLogs(server: Server, container: ContainerInfo, tail: Int = 200): String {
        val cmd = "${container.runtime.binaryName} logs --tail $tail '${container.name}' 2>&1"
        val res = sshClient.execute(server, latestServers, cmd, 15_000L)
        if (res.exitCode != 0) throw SshCommandException(res)
        return res.stdout.ifBlank { res.stderr }
    }

    /**
     * Follows a container's live logs on `<runtime> logs -f --tail $tail --timestamps`,
     * streaming every chunk to [onChunk]. The stream is untimed (a follow only ends when
     * the caller cancels) but routed through [executeAuditedAction], so cancelling it
     * records a CANCELLED audit and closes its job — no RUNNING job and no leaked channel.
     */
    suspend fun followContainerLogs(
        server: Server,
        container: ContainerInfo,
        tail: Int = FOLLOW_LOGS_TAIL,
        onChunk: suspend (String) -> Unit,
    ): SshExecResult = followContainerLogsOperation(server, container, tail, onChunk).exec

    /** [followContainerLogs] with its typed receipt; the null budget of a follow is preserved. */
    suspend fun followContainerLogsOperation(
        server: Server,
        container: ContainerInfo,
        tail: Int = FOLLOW_LOGS_TAIL,
        onChunk: suspend (String) -> Unit,
    ): OperationReceipt {
        val cmd = "${container.runtime.binaryName} logs -f --tail $tail --timestamps '${container.name}' 2>&1"
        return executeAuditedOperation(
            server = server,
            category = AuditCategory.CONTAINER,
            actionTitle = "Follow logs: ${container.name}",
            command = cmd,
            streaming = true,
            timeoutMs = null, // untimed: `logs -f` runs until the caller cancels it
            onStreamChunk = onChunk,
        )
    }

    /** Lists the node's images via the runtime detected for [server] (docker unless podman-only). */
    suspend fun fetchImages(server: Server): List<ContainerImageInfo> = fetchImagesImpl(server, null)

    private suspend fun fetchImagesImpl(
        server: Server,
        collectCalls: MutableList<OperationCall>?,
    ): List<ContainerImageInfo> {
        val usePodman = !server.capabilities.hasDocker && server.capabilities.hasPodman
        val script = TelemetryProbes.dockerImagesScript(usePodman)
        collectCalls?.add(OperationCall(script, 15_000L, CredentialSurface.NONE))
        val res = sshClient.execute(server, latestServers, script, 15_000L)
        if (res.exitCode != 0) throw SshCommandException(res)
        return TelemetryParsers.parseImages(res.stdout)
    }

    // ------------------------------------------------------------------
    // Phase 3B — update scan and manual apply
    // ------------------------------------------------------------------

    /** The OS half of a node scan while it runs: what was found, what was sent, what went wrong. */
    private class OsScanRun(val family: DistroFamily) {
        var section: OsUpdateSection =
            OsUpdateSection(family = family, status = OsScanStatus.FAILED, detail = "Scan did not run")
        var refresh: IndexRefreshResult = IndexRefreshResult(refreshed = false)
        /** True when the refresh or the listing ran out of its own budget (not caller cancellation). */
        var timedOut = false
        /** Commands the transport received, for the scan's single audit entry. */
        val commands = mutableListOf<String>()
        /** The same dispatches as typed call records, with budgets and credential surfaces, in order. */
        val calls = mutableListOf<OperationCall>()
        /** The privilege path the scan resolved; reported on its receipt. */
        var privilegeMode: PrivilegeMode = PrivilegeMode.NOT_RESOLVED
        /** Whether the container registry pass ran, for the audit snippet. */
        var hadDocker = false
        /** Optional live log id + parent batch sink for complete scan logs. */
        var logId: String? = null
        var logSink: ((String) -> Unit)? = null

        fun logLine(repository: GlassrackRepository, line: String) {
            val text = if (line.endsWith('\n')) line else "$line\n"
            logId?.let { repository.appendUpdateLog(it, text) }
            logSink?.invoke(text)
        }

        fun logExecOutput(repository: GlassrackRepository, res: SshExecResult) {
            val out = buildString {
                if (res.stdout.isNotBlank()) appendLine(res.stdout.trimEnd())
                if (res.stderr.isNotBlank()) {
                    appendLine("[stderr]")
                    appendLine(res.stderr.trimEnd())
                }
                appendLine("-> exit ${res.exitCode} (${res.durationMs} ms)")
            }
            if (out.isNotEmpty()) {
                logId?.let { repository.appendUpdateLog(it, out) }
                logSink?.invoke(out)
            }
        }
    }

    /**
     * One node's OS update check: the package-index refresh — apt and apk need root for it,
     * so it goes over the node's privilege path (root login, passwordless sudo or the stored
     * sudo credential) — followed by the read-only listing ([UpdateProbes.updateListScript]).
     *
     * A refresh that cannot run is never discarded: the listing is demoted to
     * [OsScanStatus.STALE] with the reason in its detail, instead of passing an old index off
     * as "up to date". Connection errors and timeouts end in a FAILED section rather than an
     * exception, so one unreachable node cannot sink a cluster-wide scan; cancellation of the
     * caller propagates. Fills [run]; not audited here — it is one half of [scanNodeUpdates],
     * which writes the scan's single entry.
     */
    private suspend fun runOsScan(
        server: Server,
        vault: SecureVault,
        run: OsScanRun,
        nodeConfig: NodeUpdateConfig,
    ) {
        if (!nodeConfig.includeOsUpdates) {
            run.section = OsUpdateSection(
                family = run.family,
                status = OsScanStatus.DISABLED,
                detail = "OS updates disabled in node configuration",
            )
            run.logLine(repository, "[OS] Disabled in node configuration — skipped.")
            return
        }
        run.logLine(repository, "[OS] Refreshing package index...")
        run.refresh = refreshPackageIndex(server, run.family, vault, run)
        run.logLine(repository, "[OS] Listing upgradable packages...")
        run.section = listUpgradable(server, run.family, run)
        if (run.section.status == OsScanStatus.OK && !run.refresh.refreshed) {
            val listed = run.section.packages.size
            run.section = run.section.copy(
                status = OsScanStatus.STALE,
                detail = "Package index ${if (run.refresh.partial) "only partly" else "not"} refreshed — ${run.refresh.reason}. " +
                    if (listed == 0) {
                        "Nothing is listed, but that only reflects the old index — the node may still have updates"
                    } else {
                        "The $listed listed come from the old index: a lower bound, not the full count"
                    },
            )
        }
        val excludedCount = run.section.packages.count { it.packageName in nodeConfig.excludedOsPackages }
        if (excludedCount > 0) {
            run.logLine(repository, "[OS] Found ${run.section.packages.size} package(s) ($excludedCount excluded by node config).")
        } else {
            run.logLine(repository, "[OS] Status: ${run.section.status.name} (${run.section.packages.size} pending).")
        }
    }

    /**
     * Refreshes the package index for the families whose refresh needs root (apt: `apt-get
     * update` exits 100 unprivileged; apk: `apk update` exits 99). dnf and `checkupdates`
     * refresh into a per-user cache and need nothing here. When there is no privilege path
     * the refresh is not attempted at all — running it unprivileged can only fail — and the
     * reason names what to change on the node.
     *
     * Exit 0 is not the whole story for apt: a repository it cannot reach or trust is a
     * warning to `apt-get update`, which still exits 0 — so the output is read as well
     * ([UpdateParsers.indexRefreshGap]) and a partly refreshed index is reported as such.
     */
    private suspend fun refreshPackageIndex(
        server: Server,
        family: DistroFamily,
        vault: SecureVault,
        run: OsScanRun,
    ): IndexRefreshResult {
        val command = UpdateProbes.indexRefreshCommand(family)
        if (command.isBlank()) {
            run.logLine(repository, "[OS] No separate privileged refresh needed for $family.")
            return IndexRefreshResult(refreshed = true)
        }
        if (repository.preferences.first().safeReadOnlyMode) {
            // The refresh rewrites the node's package index; read-only mode keeps scans strictly read-only.
            run.logLine(repository, "[OS] Refresh blocked: Safe Read-Only Mode is active.")
            return IndexRefreshResult(
                refreshed = false,
                reason = "Safe Read-Only Mode blocks the index refresh",
                blocked = true,
            )
        }
        val resolved = resolvePrivilegedCommand(server, command, vault)
        run.privilegeMode = resolved.mode
        if (resolved.mode == PrivilegeMode.UNPRIVILEGED_FALLBACK) {
            val reason = noPrivilegePathReason(server)
            run.logLine(repository, "[OS] Refresh skipped: $reason")
            return IndexRefreshResult(refreshed = false, reason = reason)
        }
        run.commands += resolved.command
        run.calls += OperationCall(resolved.command, INDEX_REFRESH_TIMEOUT_MS, credentialSurfaceOf(resolved.stdinText))
        run.logLine(repository, "$ ${resolved.command}")
        return try {
            val res = sshClient.execute(server, latestServers, resolved.command, INDEX_REFRESH_TIMEOUT_MS, resolved.stdinText)
            run.logExecOutput(repository, res)
            if (res.exitCode == 0) {
                val gap = UpdateParsers.indexRefreshGap(res.stdout, res.stderr)
                IndexRefreshResult(
                    refreshed = gap == null,
                    partial = gap != null,
                    via = privilegePathLabel(resolved.mode),
                    command = resolved.command,
                    reason = gap.orEmpty(),
                )
            } else {
                // What the node printed, in plain words — a rejected sudo password must not hide behind "exit 1".
                IndexRefreshResult(
                    refreshed = false,
                    command = resolved.command,
                    reason = UpdateParsers.explainPrivilegedFailure(res, server.username),
                )
            }
        } catch (timeout: TimeoutCancellationException) {
            run.timedOut = true
            run.logLine(repository, "[OS] Index refresh timed out after ${INDEX_REFRESH_TIMEOUT_MS / 1000}s.")
            IndexRefreshResult(refreshed = false, command = resolved.command, reason = "the refresh timed out")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Logger.w(t) { "Package index refresh failed for ${server.name}" }
            run.logLine(repository, "[OS] Index refresh error: ${t.message ?: "refresh failed"}")
            IndexRefreshResult(refreshed = false, command = resolved.command, reason = t.message ?: "refresh failed")
        }
    }

    private suspend fun listUpgradable(server: Server, family: DistroFamily, run: OsScanRun): OsUpdateSection {
        val listScript = UpdateProbes.updateListScript(server.capabilities)
        run.commands += UpdateProbes.indexListSummary(family)
        run.calls += OperationCall(listScript, OS_UPDATE_SCAN_TIMEOUT_MS, CredentialSurface.NONE)
        run.logLine(repository, "$ ${UpdateProbes.indexListSummary(family)}")
        return try {
            val res = sshClient.execute(server, latestServers, listScript, OS_UPDATE_SCAN_TIMEOUT_MS)
            run.logExecOutput(repository, res)
            if (res.exitCode != 0 || !res.stdout.contains("===OSUPD===")) {
                OsUpdateSection(family, OsScanStatus.FAILED, detail = res.stderr.ifBlank { "exit ${res.exitCode}" }.take(200))
            } else {
                UpdateParsers.parseOsUpdateSection(res.stdout, family)
            }
        } catch (timeout: TimeoutCancellationException) {
            run.timedOut = true
            run.logLine(repository, "[OS] Listing timed out after ${OS_UPDATE_SCAN_TIMEOUT_MS / 1000}s.")
            OsUpdateSection(family, OsScanStatus.FAILED, detail = "Listing timed out after ${OS_UPDATE_SCAN_TIMEOUT_MS / 1000}s")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Logger.w(t) { "OS update scan failed for ${server.name}" }
            run.logLine(repository, "[OS] Listing error: ${t.message ?: "Scan failed"}")
            OsUpdateSection(family, OsScanStatus.FAILED, detail = t.message ?: "Scan failed")
        }
    }

    private fun privilegePathLabel(mode: PrivilegeMode): String = when (mode) {
        PrivilegeMode.NOT_RESOLVED -> "no privilege path was needed"
        PrivilegeMode.ROOT -> "root login"
        PrivilegeMode.PASSWORDLESS_SUDO -> "passwordless sudo"
        PrivilegeMode.SUDO_WITH_CREDENTIAL -> "stored sudo password"
        PrivilegeMode.UNPRIVILEGED_FALLBACK -> "no privilege path"
    }

    private fun noPrivilegePathReason(server: Server): String =
        "'${server.username}' is neither root nor allowed passwordless sudo, and no sudo password is stored " +
            "for this node — set one under Edit node → Privilege Escalation"

    /**
     * Full node scan, audited once. The OS half (refresh + listing) is persisted and handed to
     * [onOsScanned] before the container registry pass starts, so a node with many containers
     * shows its package count within seconds instead of after every registry probe; the
     * finished report — per-container verdicts included — is persisted into
     * `servers.updateReportJson` and returned.
     *
     * Exactly one audit entry per scan, whatever happens: SUCCESS when the OS listing ran on a
     * fresh index, FAILED when it did not or ran against an index that could not be refreshed
     * (STALE), BLOCKED when Safe Read-Only Mode refused the refresh, TIMEOUT when a step
     * outlived its own budget, CANCELLED when the caller went away first. TIMEOUT and
     * CANCELLED are written under `NonCancellable` so cancellation cannot skip them; a
     * container pass that fails does not fail the scan — its outcome is stated in the entry's
     * snippet and in the report. Cancellation propagates after its entry is written.
     */
    suspend fun scanNodeUpdates(
        server: Server,
        vault: SecureVault,
        triggerSource: TriggerSource = TriggerSource.UI,
        onOsScanned: (suspend (NodeUpdateReport) -> Unit)? = null,
    ): NodeUpdateReport = scanNodeUpdatesOperation(server, vault, triggerSource, onOsScanned).report

    /**
     * [scanNodeUpdates] with the typed receipt of every command it dispatched. The single
     * ledger entry's id and real duration are on the receipt; the report stays the return
     * value of the legacy method so external callers keep compiling unchanged.
     */
    suspend fun scanNodeUpdatesOperation(
        server: Server,
        vault: SecureVault,
        triggerSource: TriggerSource = TriggerSource.UI,
        onOsScanned: (suspend (NodeUpdateReport) -> Unit)? = null,
        batchId: String? = null,
        logSink: ((String) -> Unit)? = null,
    ): NodeUpdateOperationResult {
        val started = currentTimeEpochMs()
        val nodeConfig = runCatching { repository.preferences.first().nodeUpdateConfig(server.id) }
            .getOrDefault(NodeUpdateConfig())
        val logId = repository.startUpdateLog(
            kind = UpdateLogKind.SCAN,
            triggerSource = triggerSource,
            serverId = server.id,
            serverName = server.name,
            title = "Update scan: ${server.name}",
            batchId = batchId,
            startedEpochMs = started,
            initialText = "=== Update Scan: ${server.name} (${server.primaryHost}) ===\n",
        )
        val run = OsScanRun(distroFamilyForDistroId(server.capabilities.distroId)).apply {
            this.logId = logId
            this.logSink = logSink
        }
        val report = try {
            scanBothHalves(server, vault, run, nodeConfig, onOsScanned)
        } catch (cancelled: CancellationException) {
            // Leaving the screen cancels an in-flight scan; the ledger and log still get their entries.
            val elapsed = currentTimeEpochMs() - started
            withContext(NonCancellable) {
                run.logLine(repository, "[SCAN] Cancelled after ${elapsed} ms.")
                recordScanAudit(server, run, triggerSource, null, elapsed)
                repository.finishUpdateLog(
                    logId = logId,
                    status = UpdateLogStatus.CANCELLED,
                    summary = scanAuditSnippet(run, null),
                    exitCode = -1,
                    durationMs = elapsed,
                )
            }
            throw cancelled
        }
        val durationMs = currentTimeEpochMs() - started
        val outcome = scanOutcome(run, report)
        val snippet = scanAuditSnippet(run, report)
        run.logLine(repository, "=== Scan finished (${outcome.name}, ${durationMs} ms): $snippet ===")
        val auditId = withContext(NonCancellable) {
            val id = recordScanAudit(server, run, triggerSource, report, durationMs)
            val logStatus = when (outcome) {
                AuditOutcome.SUCCESS -> UpdateLogStatus.SUCCEEDED
                AuditOutcome.BLOCKED -> UpdateLogStatus.BLOCKED
                AuditOutcome.TIMEOUT -> UpdateLogStatus.TIMEOUT
                AuditOutcome.CANCELLED -> UpdateLogStatus.CANCELLED
                AuditOutcome.FAILED -> UpdateLogStatus.FAILED
            }
            repository.finishUpdateLog(
                logId = logId,
                status = logStatus,
                summary = snippet,
                exitCode = if (outcome == AuditOutcome.SUCCESS) 0 else -1,
                durationMs = durationMs,
            )
            id
        }
        return NodeUpdateOperationResult(
            report = report,
            receipt = OperationReceipt(
                command = run.calls.joinToString("; ") { it.command }.ifBlank { "(no command was sent)" },
                privilegeMode = run.privilegeMode,
                credentialSurface = run.calls.firstOrNull { it.deliversCredential }?.stdinTextSurface ?: CredentialSurface.NONE,
                outcome = outcome,
                exec = SshExecResult(
                    if (outcome == AuditOutcome.SUCCESS) 0 else -1,
                    "",
                    "",
                    durationMs,
                ),
                auditId = auditId,
                calls = run.calls.toList(),
            ),
        )
    }

    /** Both halves of [scanNodeUpdates] in order; throws only on caller cancellation. */
    private suspend fun scanBothHalves(
        server: Server,
        vault: SecureVault,
        run: OsScanRun,
        nodeConfig: NodeUpdateConfig,
        onOsScanned: (suspend (NodeUpdateReport) -> Unit)?,
    ): NodeUpdateReport {
        runOsScan(server, vault, run, nodeConfig)

        val previous = NodeUpdateReport.fromJson(server.updateReportJson)
        val partial = NodeUpdateReport(
            scannedAtEpochMs = currentTimeEpochMs(),
            os = run.section,
            // Container verdicts and the reboot flag carry over until this scan's own registry pass replaces them.
            containers = if (nodeConfig.includeContainerUpdates) previous?.containers.orEmpty() else emptyList(),
            rebootRecommended = previous?.rebootRecommended ?: false,
        )
        persistUpdateReport(server.id, partial)
        onOsScanned?.invoke(partial)

        run.hadDocker = server.capabilities.hasDocker
        val containerScan = when {
            !nodeConfig.includeContainerUpdates -> {
                run.logLine(repository, "[Containers] Disabled in node configuration — skipped.")
                null
            }
            run.hadDocker -> {
                run.logLine(repository, "[Containers] Checking containers and registry digests...")
                containerPass(server, partial, run, run.calls)
            }
            else -> {
                run.logLine(repository, "[Containers] Docker not detected on this node — skipped.")
                null
            }
        }
        val report = partial.copy(
            containers = containerScan?.entries.orEmpty(),
            containerScanDetail = containerScan?.let { containerScanDetail(it, partial.containers.isNotEmpty()) }.orEmpty(),
        )
        persistUpdateReport(server.id, report)

        val buildxProbed = containerScan?.probedRefCount ?: 0
        val bin = containerRuntimeFor(server).binaryName
        if (buildxProbed > 0) {
            run.commands += "$bin buildx imagetools inspect ×$buildxProbed image${if (buildxProbed == 1) "" else "s"}"
        }
        val fallbackProbed = containerScan?.fallbackRefCount ?: 0
        if (fallbackProbed > 0) {
            run.commands += "$bin manifest inspect -v ×$fallbackProbed image${if (fallbackProbed == 1) "" else "s"}"
        }
        return report
    }

    /**
     * The container half of a scan. Node-side trouble never throws here: it degrades to a
     * result that keeps the previous verdicts and says why they are not fresh. Caller
     * cancellation propagates.
     */
    private suspend fun containerPass(
        server: Server,
        partial: NodeUpdateReport,
        run: OsScanRun,
        collectCalls: MutableList<OperationCall>,
    ): ContainerUpdateScanResult {
        val result = try {
            scanContainerUpdatesImpl(server, collectCalls) { msg -> run.logLine(repository, msg) }
        } catch (timeout: TimeoutCancellationException) {
            // The container listing itself ran out of its budget.
            run.timedOut = true
            run.logLine(repository, "[Containers] Container check timed out.")
            ContainerUpdateScanResult(partial.containers, emptyList(), detail = "the container check timed out", keptPreviousVerdicts = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Logger.w(t) { "Container update scan failed for ${server.name}" }
            run.logLine(repository, "[Containers] Container check failed: ${t.message ?: "no error detail"}")
            ContainerUpdateScanResult(
                partial.containers,
                emptyList(),
                detail = "the container check failed (${t.message ?: "no error detail"})",
                keptPreviousVerdicts = true,
            )
        }
        if (result.timedOut) run.timedOut = true
        return result
    }

    /** The report's `containerScanDetail`: what is incomplete about the container half, or "" when nothing is. */
    private fun containerScanDetail(result: ContainerUpdateScanResult, hasPreviousVerdicts: Boolean): String {
        val detail = result.detail ?: return ""
        return if (result.keptPreviousVerdicts && hasPreviousVerdicts) "$detail — showing the previous scan's verdicts" else detail
    }

    private suspend fun persistUpdateReport(serverId: String, report: NodeUpdateReport) {
        runCatching { repository.updateUpdateReport(serverId, reportJson.encodeToString(report)) }
            .onFailure { Logger.w(it) { "Update report persistence failed for ${serverId}" } }
    }

    /**
     * The scan's one ledger entry. With [report] == null the caller went away first (CANCELLED);
     * a step that outlived its own budget still yields a report, recorded as TIMEOUT.
     */
    private suspend fun recordScanAudit(
        server: Server,
        run: OsScanRun,
        triggerSource: TriggerSource,
        report: NodeUpdateReport?,
        durationMs: Long,
    ): String? {
        val outcome = scanOutcome(run, report)
        return repository.recordAudit(
            timestampEpochMs = currentTimeEpochMs(),
            serverId = server.id,
            serverNameSnapshot = server.name,
            category = AuditCategory.SYSTEM,
            actionTitle = "Scan for updates",
            rawCommand = run.commands.joinToString("; ").ifBlank { "(no command was sent)" },
            triggerSource = triggerSource,
            outcome = outcome,
            exitCode = if (outcome == AuditOutcome.SUCCESS) 0 else -1,
            durationMs = durationMs,
            outputSnippet = scanAuditSnippet(run, report),
        ).id
    }

    /** The scan's single honest outcome, shared by its ledger entry and its receipt. */
    private fun scanOutcome(run: OsScanRun, report: NodeUpdateReport?): AuditOutcome {
        val os = report?.os ?: run.section
        return when {
            report == null -> AuditOutcome.CANCELLED
            run.timedOut -> AuditOutcome.TIMEOUT
            run.refresh.blocked -> AuditOutcome.BLOCKED
            os.status == OsScanStatus.FAILED || os.status == OsScanStatus.STALE -> AuditOutcome.FAILED
            else -> AuditOutcome.SUCCESS
        }
    }

    private fun scanAuditSnippet(run: OsScanRun, report: NodeUpdateReport?): String {
        if (report == null) {
            val why = run.section.detail.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            return "Cancelled before the scan completed$why."
        }
        val os = report.os ?: return "No OS section was produced."
        val count = os.packages.size
        val osLine = when (os.status) {
            OsScanStatus.OK -> {
                val tally = if (count == 0) "0 pending (up to date)" else "$count pending"
                val via = run.refresh.via.takeIf { it.isNotBlank() }?.let { "; index refreshed via $it" }.orEmpty()
                "${managerLabel(os.family)}: $tally$via"
            }
            OsScanStatus.STALE -> "${managerLabel(os.family)}: $count pending from a STALE index — ${run.refresh.reason}"
            OsScanStatus.UNSUPPORTED -> "${managerLabel(os.family)}: unsupported (${os.detail})"
            OsScanStatus.FAILED -> "${managerLabel(os.family)}: scan failed (${os.detail})"
            OsScanStatus.DISABLED -> "${managerLabel(os.family)}: disabled in node configuration"
        }
        val containerLine = if (!run.hadDocker) {
            "containers: none (no docker on this node)"
        } else if (report.containers.isEmpty()) {
            "containers: nothing to check"
        } else {
            val tally = report.containerTally
            val parts = buildList {
                if (tally.withUpdates > 0) add("${tally.withUpdates} with updates")
                if (tally.upToDate > 0) add("${tally.upToDate} up to date")
                if (tally.pinnedOrLocal > 0) add("${tally.pinnedOrLocal} pinned or local")
                if (tally.undetermined > 0) add("${tally.undetermined} undetermined")
            }
            val incomplete = report.containerScanDetail.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty()
            "containers: ${parts.joinToString(", ")} of ${report.containers.size}$incomplete"
        }
        return "$osLine. $containerLine."
    }

    private fun managerLabel(family: DistroFamily): String = when (family) {
        DistroFamily.DEBIAN -> "apt"
        DistroFamily.RHEL -> "dnf"
        DistroFamily.ARCH -> "pacman"
        DistroFamily.ALPINE -> "apk"
        DistroFamily.UNSUPPORTED -> "OS"
    }

    /**
     * Store-aware container update scan (docker only; Podman verdicts stay UNKNOWN — its
     * per-arch digest semantics would make comparisons guesses). Per image:
     * digest-pinned -> PINNED, no RepoDigests -> LOCAL, buildx index-digest comparison,
     * classic-store fallback via `manifest inspect -v`, everything else UNKNOWN.
     * Returned containers carry [ContainerInfo.updateAvailable] from the verdicts.
     *
     * The registry is asked in one round trip per wave, not once per image: all distinct
     * references are probed concurrently on the node ([UpdateProbes.containerDigestBatchScript]).
     * Sequential per-image probes took well over a minute on a node with ~20 images, and
     * "Scan now" looked like it did nothing.
     */
    suspend fun scanContainerUpdates(server: Server): ContainerUpdateScanResult =
        scanContainerUpdatesImpl(server, null)

    /**
     * [scanContainerUpdates] with the ordered call records (ps, images, registry batches) on
     * a typed receipt. This read path writes no ledger entry of its own — the enclosing
     * [scanNodeUpdatesOperation] owns the one audit entry for a full node scan.
     */
    suspend fun scanContainerUpdatesOperation(server: Server): ContainerUpdateOperationResult {
        val calls = mutableListOf<OperationCall>()
        val started = currentTimeEpochMs()
        val result = scanContainerUpdatesImpl(server, calls)
        val outcome = when {
            result.timedOut -> AuditOutcome.TIMEOUT
            result.detail != null -> AuditOutcome.FAILED
            else -> AuditOutcome.SUCCESS
        }
        return ContainerUpdateOperationResult(
            result = result,
            receipt = OperationReceipt(
                command = calls.joinToString("; ") { it.command }.ifBlank { "(no command was sent)" },
                privilegeMode = PrivilegeMode.NOT_RESOLVED,
                credentialSurface = CredentialSurface.NONE,
                outcome = outcome,
                exec = SshExecResult(
                    if (outcome == AuditOutcome.SUCCESS) 0 else -1,
                    "", "", currentTimeEpochMs() - started,
                ),
                auditId = null,
                calls = calls.toList(),
            ),
        )
    }

    private suspend fun scanContainerUpdatesImpl(
        server: Server,
        collectCalls: MutableList<OperationCall>?,
        logLine: ((String) -> Unit)? = null,
    ): ContainerUpdateScanResult {
        val containers = fetchContainersImpl(server, collectCalls)
        logLine?.invoke("[Containers] Discovered ${containers.size} container(s).")
        if (containers.isEmpty()) return ContainerUpdateScanResult(emptyList(), containers)
        if (containerRuntimeFor(server) == ContainerRuntime.PODMAN) {
            // Podman: registry digest comparison is not stable (per-arch manifests, no index
            // digest exposure); UNKNOWN until dedicated support lands (backlog).
            logLine?.invoke("[Containers] $PODMAN_UNSUPPORTED_DETAIL")
            return ContainerUpdateScanResult(
                containers.map { it.toUnknownUpdateEntry() },
                containers,
                detail = PODMAN_UNSUPPORTED_DETAIL,
            )
        }
        val bin = ContainerRuntime.DOCKER.binaryName
        val images = runCatching { fetchImagesForUpdateScan(server, collectCalls) }
            .onFailure {
                Logger.w(it) { "Image listing failed during update scan" }
                logLine?.invoke("[Containers] Image listing failed: ${it.message}")
            }
            .getOrDefault(emptyList())
        logLine?.invoke("[Containers] Loaded ${images.size} local image(s).")
        val imageByRef = images.associateBy { normalizedImageRef(it.repository, it.tag) }

        // Only images with a registry identity are probed, each distinct reference once: a
        // bare `nginx` and `nginx:latest` are the same registry request.
        val refsToProbe = containers.mapNotNull { container ->
            val image = imageByRef[normalizedImageRef(container.image)]
            if (container.image.contains('@') || image == null || image.digest.isBlank()) {
                null
            } else {
                normalizedImageRef(container.image)
            }
        }.distinct()

        var batchFailure: String? = null
        var registryTimedOut = false
        fun batchFailed(reason: String, timedOut: Boolean) {
            batchFailure = batchFailure ?: reason
            registryTimedOut = registryTimedOut || timedOut
            logLine?.invoke("[Containers] Registry batch failure: $reason")
        }
        val buildxOutput = if (refsToProbe.isEmpty()) {
            logLine?.invoke("[Containers] No registry-tracked image references to probe.")
            null
        } else {
            logLine?.invoke("[Containers] Probing ${refsToProbe.size} image reference(s) via buildx...")
            runRegistryBatch(
                server,
                UpdateProbes.containerDigestBatchScript(bin, refsToProbe),
                registryBatchTimeoutMs(refsToProbe.size),
                { reason, timedOut -> batchFailed(reason, timedOut) },
                collectCalls,
            )?.also { out -> if (out.isNotBlank()) logLine?.invoke(out.trimEnd()) }
        }
        val driver = UpdateParsers.parseStoreDriver(buildxOutput)
        val buildxAvailable = UpdateParsers.parseBuildxAvailable(buildxOutput)
        val buildxProbes = UpdateParsers.parseContainerDigestBatch(buildxOutput, refsToProbe, driver)

        // buildx absent or refused: ask the registry the older way, but only where the answer
        // means something (classic store, where image ids are still config digests).
        val classicStore = driver.isNotBlank() && driver != UpdateProbes.CONTAINERD_STORE_DRIVER
        val fallbackRefs = if (classicStore) {
            refsToProbe.filter { !buildxProbes.getValue(it).buildxAnswered }
        } else {
            emptyList()
        }
        val fallbackOutput = if (fallbackRefs.isEmpty()) {
            null
        } else {
            logLine?.invoke("[Containers] Probing ${fallbackRefs.size} fallback reference(s) via manifest inspect -v...")
            runRegistryBatch(
                server,
                UpdateProbes.containerManifestBatchScript(bin, fallbackRefs),
                registryBatchTimeoutMs(fallbackRefs.size),
                { reason, timedOut -> batchFailed(reason, timedOut) },
                collectCalls,
            )?.also { out -> if (out.isNotBlank()) logLine?.invoke(out.trimEnd()) }
        }
        val fallbackProbes = UpdateParsers.parseContainerManifestBatch(fallbackOutput, fallbackRefs, driver)
        val probes = buildxProbes.mapValues { (ref, probe) ->
            fallbackProbes[ref]?.let { probe.copy(manifestDigests = it.manifestDigests, manifestExit = it.manifestExit) } ?: probe
        }

        val entries = containers.map { container ->
            val ref = container.image
            when {
                // Digest-pinned references never float: there is nothing to update.
                ref.contains('@') -> ContainerUpdateEntry(
                    containerName = container.name,
                    image = ref,
                    composeProject = container.composeProject,
                    composeWorkingDir = container.composeWorkingDir,
                    composeConfigFiles = container.composeConfigFiles,
                    status = ContainerUpdateStatus.PINNED,
                    localRepoDigest = ref.substringAfter('@'),
                )
                else -> {
                    val image = imageByRef[normalizedImageRef(ref)]
                    when {
                        image == null -> container.toUnknownUpdateEntry().copy(
                            localRepoDigest = "",
                        )
                        image.digest.isBlank() -> ContainerUpdateEntry(
                            containerName = container.name,
                            image = ref,
                            composeProject = container.composeProject,
                            composeWorkingDir = container.composeWorkingDir,
                            composeConfigFiles = container.composeConfigFiles,
                            status = ContainerUpdateStatus.LOCAL,
                        )
                        else -> {
                            val decision = UpdateParsers.decideContainerUpdate(
                                image.digest,
                                image.id,
                                probes.getValue(normalizedImageRef(ref)),
                            )
                            ContainerUpdateEntry(
                                containerName = container.name,
                                image = ref,
                                composeProject = container.composeProject,
                                composeWorkingDir = container.composeWorkingDir,
                                composeConfigFiles = container.composeConfigFiles,
                                status = decision.status,
                                localRepoDigest = image.digest,
                                remoteDigest = decision.remoteDigest,
                            )
                        }
                    }
                }
            }
        }
        val updateNames = entries.filter { it.status == ContainerUpdateStatus.UPDATE_AVAILABLE }
            .map { it.containerName }
            .toSet()
        return ContainerUpdateScanResult(
            entries = entries,
            containers = containers.map { it.copy(updateAvailable = it.name in updateNames) },
            detail = batchFailure ?: incompleteLookupDetail(probes.values, buildxAvailable),
            probedRefCount = refsToProbe.size,
            fallbackRefCount = fallbackRefs.size,
            timedOut = registryTimedOut,
        )
    }

    /** Full image ids for the update scan ([UpdateProbes.updateScanImagesScript]); parsed like the Images tab's listing. */
    private suspend fun fetchImagesForUpdateScan(
        server: Server,
        collectCalls: MutableList<OperationCall>? = null,
    ): List<ContainerImageInfo> {
        val script = UpdateProbes.updateScanImagesScript(ContainerRuntime.DOCKER.binaryName)
        collectCalls?.add(OperationCall(script, 15_000L, CredentialSurface.NONE))
        val res = sshClient.execute(server, latestServers, script, 15_000L)
        if (res.exitCode != 0) throw SshCommandException(res)
        return TelemetryParsers.parseImages(res.stdout)
    }

    /**
     * Why some probed images stayed without an answer, for the report: a node without the
     * buildx plugin, or lookups the registry did not answer. Null when every lookup answered.
     */
    private fun incompleteLookupDetail(probes: Collection<ContainerDigestProbe>, buildxAvailable: Boolean?): String? {
        val unanswered = probes.count { !it.answered }
        if (unanswered == 0) return null
        if (buildxAvailable == false) {
            return "buildx is not installed on this node ($unanswered of ${probes.size} images undetermined)"
        }
        return UpdateParsers.describeFailedProbes(probes)
    }

    /**
     * One batched registry round trip. Null — with [onFailure] told why — when the transport
     * errored or the batch outlived its budget; the probes then stay "no record" and their
     * verdicts UNKNOWN. Caller cancellation propagates.
     */
    private suspend fun runRegistryBatch(
        server: Server,
        script: String,
        timeoutMs: Long,
        onFailure: (reason: String, timedOut: Boolean) -> Unit,
        collectCalls: MutableList<OperationCall>? = null,
    ): String? = try {
        collectCalls?.add(OperationCall(script, timeoutMs, CredentialSurface.NONE))
        sshClient.execute(server, latestServers, script, timeoutMs).stdout
    } catch (timeout: TimeoutCancellationException) {
        onFailure("registry probes timed out after ${timeoutMs / 1000}s", true)
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (t: Throwable) {
        Logger.w(t) { "Registry probe batch failed for ${server.name}" }
        onFailure(t.message ?: "registry probes failed", false)
        null
    }

    /**
     * Budget for a batched registry round trip: one per-probe timeout per wave plus headroom
     * for `docker buildx version` / `docker info`. The batch script runs
     * [UpdateProbes.CONTAINER_PROBE_PARALLELISM] probes at a time, each cut off at
     * [UpdateProbes.CONTAINER_PROBE_TIMEOUT_SEC], so its own worst case fits inside this.
     */
    private fun registryBatchTimeoutMs(refCount: Int): Long {
        val waves = (refCount + UpdateProbes.CONTAINER_PROBE_PARALLELISM - 1) / UpdateProbes.CONTAINER_PROBE_PARALLELISM
        return waves * UpdateProbes.CONTAINER_PROBE_TIMEOUT_SEC * 1000L + REGISTRY_BATCH_GRACE_MS
    }

    /**
     * Applies OS updates for [server]'s distro family through [executePrivileged] (root,
     * passwordless sudo or sudo credential — never a bare unprivileged upgrade), streamed,
     * with a 30-minute budget, under the per-server apply mutex and audited as
     * [AuditCategory.SYSTEM]. The apply command never contains a reboot or shutdown verb
     * (asserted in tests); afterwards a read-only probe decides whether the UI shows
     * "reboot recommended".
     */
    suspend fun applyOsUpdates(
        server: Server,
        vault: SecureVault,
        triggerSource: TriggerSource = TriggerSource.UI,
    ): OsApplyResult {
        val result = applyOsUpdatesOperation(server, vault, triggerSource)
        return OsApplyResult(result.receipt.exec, result.rebootRecommended, result.family)
    }

    /** [applyOsUpdates] with the typed receipt of the privileged apply command. */
    suspend fun applyOsUpdatesOperation(
        server: Server,
        vault: SecureVault,
        triggerSource: TriggerSource = TriggerSource.UI,
        excludedPackages: Set<String> = emptySet(),
        pendingPackages: List<OsPackageUpdate> = emptyList(),
        batchId: String? = null,
        logSink: ((String) -> Unit)? = null,
    ): OsApplyOperationResult {
        val family = distroFamilyForDistroId(server.capabilities.distroId)
        val intent = if (excludedPackages.isEmpty()) {
            OperationIntent.ApplyOsUpdates
        } else {
            OperationIntent.ApplyFilteredOsUpdates(excludedPackages, pendingPackages)
        }
        val resolved = CommandResolver.resolve(server, intent)
        val started = currentTimeEpochMs()
        if (resolved.command.isBlank()) {
            val reason = if (excludedPackages.isNotEmpty() && family != DistroFamily.UNSUPPORTED) {
                if (pendingPackages.isNotEmpty() && pendingPackages.all { it.packageName in excludedPackages }) {
                    "All pending OS packages are excluded for ${server.name}"
                } else {
                    "Filtered OS upgrade requires a fresh OS package list on ${server.name}"
                }
            } else {
                "Unsupported distro '${server.capabilities.distroId}' for OS updates"
            }
            val receipt = recordBlockedOperation(
                server = server,
                category = resolved.category,
                actionTitle = resolved.title,
                command = "",
                reason = reason,
                triggerSource = triggerSource,
            )
            val blockedLogId = repository.startUpdateLog(
                kind = UpdateLogKind.OS_APPLY,
                triggerSource = triggerSource,
                serverId = server.id,
                serverName = server.name,
                title = "OS updates: ${server.name}",
                batchId = batchId,
                startedEpochMs = started,
                initialText = "=== OS Updates: ${server.name} ===\nBlocked: $reason\n",
            )
            repository.finishUpdateLog(blockedLogId, UpdateLogStatus.BLOCKED, reason, null, 0L)
            logSink?.invoke("[OS] Blocked on ${server.name}: $reason\n")
            return OsApplyOperationResult(receipt, false, family)
        }
        val logId = repository.startUpdateLog(
            kind = UpdateLogKind.OS_APPLY,
            triggerSource = triggerSource,
            serverId = server.id,
            serverName = server.name,
            title = "OS updates: ${server.name}",
            batchId = batchId,
            startedEpochMs = started,
            initialText = "=== OS Updates: ${server.name} ===\n$ ${resolved.command}\n",
        )
        logSink?.invoke("=== OS Updates: ${server.name} ===\n$ ${resolved.command}\n")
        return try {
            withUpdateApplyLock(server.id) {
                val receipt = executePrivilegedOperation(
                    server = server,
                    command = resolved.command,
                    category = resolved.category,
                    actionTitle = resolved.title,
                    vault = vault,
                    triggerSource = triggerSource,
                    timeoutMs = OS_APPLY_TIMEOUT_MS,
                    streaming = true,
                    onStreamChunk = { chunk ->
                        repository.appendUpdateLog(logId, chunk, currentTimeEpochMs() - started)
                        logSink?.invoke(chunk)
                    },
                )
                val rebootRecommended = if (receipt.exitCode == 0) probeRebootRecommended(server) else false
                if (rebootRecommended) {
                    runCatching { persistMaintenance(server, beginMaintenance(currentTimeEpochMs(), receipt.auditId)) }
                }
                val durationMs = currentTimeEpochMs() - started
                val tailNote = buildString {
                    appendLine()
                    appendLine("-> exit ${receipt.exitCode} (${durationMs} ms)")
                    if (rebootRecommended) appendLine("-> Reboot recommended")
                }
                repository.appendUpdateLog(logId, tailNote, durationMs)
                logSink?.invoke(tailNote)
                val logStatus = when (receipt.outcome) {
                    AuditOutcome.SUCCESS -> UpdateLogStatus.SUCCEEDED
                    AuditOutcome.TIMEOUT -> UpdateLogStatus.TIMEOUT
                    AuditOutcome.CANCELLED -> UpdateLogStatus.CANCELLED
                    AuditOutcome.BLOCKED -> UpdateLogStatus.BLOCKED
                    AuditOutcome.FAILED -> UpdateLogStatus.FAILED
                }
                val summary = if (receipt.exitCode == 0) {
                    if (rebootRecommended) "OS updates applied · reboot recommended" else "OS updates applied"
                } else {
                    UpdateParsers.explainPrivilegedFailure(receipt.exec, server.username)
                }
                withContext(NonCancellable) {
                    repository.finishUpdateLog(logId, logStatus, summary, receipt.exitCode, durationMs)
                }
                OsApplyOperationResult(receipt, rebootRecommended, family)
            }
        } catch (cancelled: CancellationException) {
            val elapsed = currentTimeEpochMs() - started
            withContext(NonCancellable) {
                repository.appendUpdateLog(logId, "\nCancelled after ${elapsed} ms.\n", elapsed)
                repository.finishUpdateLog(logId, UpdateLogStatus.CANCELLED, "Cancelled", -1, elapsed)
            }
            throw cancelled
        }
    }

    /**
     * Read-only reboot-recommendation probe (Debian `/var/run/reboot-required`,
     * RHEL `needs-restarting -r`). Deliberately NOT routed through executePrivileged —
     * the marker file is world-readable and this is a question, not an action.
     */
    suspend fun probeRebootRecommended(server: Server): Boolean {
        val family = distroFamilyForDistroId(server.capabilities.distroId)
        if (family != DistroFamily.DEBIAN && family != DistroFamily.RHEL) return false
        return runCatching {
            val res = sshClient.execute(
                server,
                latestServers,
                UpdateProbes.rebootRecommendedScript(),
                REBOOT_CHECK_TIMEOUT_MS,
            )
            UpdateParsers.parseRebootRecommended(res.stdout, family)
        }.onFailure { Logger.w(it) { "Reboot recommendation probe failed for ${server.name}" } }
            .getOrDefault(false)
    }

    /**
     * Stack update from the Updates card (Phase 3A `update` pseudo-verb: `pull && compose up -d`,
     * honouring `config_files`), serialized with the per-server apply mutex.
     */
    suspend fun applyStackUpdate(
        server: Server,
        projectName: String,
        workingDir: String?,
        configFiles: String?,
        triggerSource: TriggerSource = TriggerSource.UI,
    ): SshExecResult = applyStackUpdateOperation(server, projectName, workingDir, configFiles, triggerSource).exec

    /** [applyStackUpdate] with its typed receipt, under the same per-server apply mutex. */
    suspend fun applyStackUpdateOperation(
        server: Server,
        projectName: String,
        workingDir: String?,
        configFiles: String?,
        triggerSource: TriggerSource = TriggerSource.UI,
        batchId: String? = null,
        logSink: ((String) -> Unit)? = null,
    ): OperationReceipt {
        val started = currentTimeEpochMs()
        val resolved = CommandResolver.resolve(
            server,
            OperationIntent.Compose(projectName, workingDir, configFiles, "update"),
        )
        val logId = repository.startUpdateLog(
            kind = UpdateLogKind.STACK_UPDATE,
            triggerSource = triggerSource,
            serverId = server.id,
            serverName = server.name,
            title = "Stack update: $projectName (${server.name})",
            batchId = batchId,
            startedEpochMs = started,
            initialText = "=== Stack Update: $projectName on ${server.name} ===\n$ ${resolved.command}\n",
        )
        logSink?.invoke("=== Stack Update: $projectName on ${server.name} ===\n$ ${resolved.command}\n")
        return try {
            withUpdateApplyLock(server.id) {
                val receipt = performComposeStackActionOperation(
                    server = server,
                    projectName = projectName,
                    workingDir = workingDir,
                    verb = "update",
                    triggerSource = triggerSource,
                    configFiles = configFiles,
                    onStreamChunk = { chunk ->
                        repository.appendUpdateLog(logId, chunk, currentTimeEpochMs() - started)
                        logSink?.invoke(chunk)
                    },
                )
                val durationMs = currentTimeEpochMs() - started
                val footer = "\n-> exit ${receipt.exitCode} (${durationMs} ms)\n"
                repository.appendUpdateLog(logId, footer, durationMs)
                logSink?.invoke(footer)
                val status = when (receipt.outcome) {
                    AuditOutcome.SUCCESS -> UpdateLogStatus.SUCCEEDED
                    AuditOutcome.TIMEOUT -> UpdateLogStatus.TIMEOUT
                    AuditOutcome.CANCELLED -> UpdateLogStatus.CANCELLED
                    AuditOutcome.BLOCKED -> UpdateLogStatus.BLOCKED
                    AuditOutcome.FAILED -> UpdateLogStatus.FAILED
                }
                val summary = if (receipt.exitCode == 0) {
                    "Stack $projectName updated"
                } else {
                    "Stack $projectName update failed (exit ${receipt.exitCode})"
                }
                withContext(NonCancellable) {
                    repository.finishUpdateLog(logId, status, summary, receipt.exitCode, durationMs)
                }
                receipt
            }
        } catch (cancelled: CancellationException) {
            val elapsed = currentTimeEpochMs() - started
            withContext(NonCancellable) {
                repository.appendUpdateLog(logId, "\nCancelled after ${elapsed} ms.\n", elapsed)
                repository.finishUpdateLog(logId, UpdateLogStatus.CANCELLED, "Cancelled", -1, elapsed)
            }
            throw cancelled
        }
    }

    /**
     * Pull-and-recreate for a standalone (or compose-service) container, serialized with the
     * per-server apply mutex. Compose-service containers go through `compose pull/up`;
     * standalone ones through `<runtime> pull '<image>'`.
     */
    suspend fun applyContainerPull(
        server: Server,
        container: ContainerInfo,
        triggerSource: TriggerSource = TriggerSource.UI,
    ): SshExecResult = applyContainerPullOperation(server, container, triggerSource).exec

    /** [applyContainerPull] with its typed receipt, under the same per-server apply mutex. */
    suspend fun applyContainerPullOperation(
        server: Server,
        container: ContainerInfo,
        triggerSource: TriggerSource = TriggerSource.UI,
        batchId: String? = null,
        logSink: ((String) -> Unit)? = null,
    ): OperationReceipt {
        val started = currentTimeEpochMs()
        val resolved = CommandResolver.resolve(server, OperationIntent.Container(container, ContainerAction.PULL_RECREATE))
        val logId = repository.startUpdateLog(
            kind = UpdateLogKind.CONTAINER_PULL,
            triggerSource = triggerSource,
            serverId = server.id,
            serverName = server.name,
            title = "Container pull: ${container.name} (${server.name})",
            batchId = batchId,
            startedEpochMs = started,
            initialText = "=== Container Pull: ${container.name} (${container.image}) on ${server.name} ===\n$ ${resolved.command}\n",
        )
        logSink?.invoke("=== Container Pull: ${container.name} on ${server.name} ===\n$ ${resolved.command}\n")
        return try {
            withUpdateApplyLock(server.id) {
                val receipt = performContainerActionOperation(
                    server = server,
                    container = container,
                    action = ContainerAction.PULL_RECREATE,
                    triggerSource = triggerSource,
                    onStreamChunk = { chunk ->
                        repository.appendUpdateLog(logId, chunk, currentTimeEpochMs() - started)
                        logSink?.invoke(chunk)
                    },
                )
                val durationMs = currentTimeEpochMs() - started
                val footer = "\n-> exit ${receipt.exitCode} (${durationMs} ms)\n"
                repository.appendUpdateLog(logId, footer, durationMs)
                logSink?.invoke(footer)
                val status = when (receipt.outcome) {
                    AuditOutcome.SUCCESS -> UpdateLogStatus.SUCCEEDED
                    AuditOutcome.TIMEOUT -> UpdateLogStatus.TIMEOUT
                    AuditOutcome.CANCELLED -> UpdateLogStatus.CANCELLED
                    AuditOutcome.BLOCKED -> UpdateLogStatus.BLOCKED
                    AuditOutcome.FAILED -> UpdateLogStatus.FAILED
                }
                val summary = if (receipt.exitCode == 0) {
                    "Container ${container.name} pulled"
                } else {
                    "Container ${container.name} pull failed (exit ${receipt.exitCode})"
                }
                withContext(NonCancellable) {
                    repository.finishUpdateLog(logId, status, summary, receipt.exitCode, durationMs)
                }
                receipt
            }
        } catch (cancelled: CancellationException) {
            val elapsed = currentTimeEpochMs() - started
            withContext(NonCancellable) {
                repository.appendUpdateLog(logId, "\nCancelled after ${elapsed} ms.\n", elapsed)
                repository.finishUpdateLog(logId, UpdateLogStatus.CANCELLED, "Cancelled", -1, elapsed)
            }
            throw cancelled
        }
    }

    /**
     * Executes a configured [UpdateBatchAction] across participating target nodes, recording a
     * parent [UpdateLogKind.BATCH_RUN] log alongside per-node scan/apply logs and updating
     * the batch action's last-run metadata.
     */
    suspend fun runUpdateBatchAction(
        action: UpdateBatchAction,
        vault: SecureVault,
        triggerSource: TriggerSource = TriggerSource.UI,
    ): BatchUpdateRunSummary {
        val started = currentTimeEpochMs()
        val servers = runCatching { repository.getServersOnce() }.getOrDefault(emptyList())
        val prefs = runCatching { repository.preferences.first() }.getOrDefault(com.raulshma.grack.core.model.UserPreferences())
        val targets = resolveBatchTargets(servers, prefs.nodeUpdateConfigs, action)
        val excludedByConfig = servers.filter { !prefs.nodeUpdateConfig(it.id).enabled }

        val logId = repository.startUpdateLog(
            kind = UpdateLogKind.BATCH_RUN,
            triggerSource = triggerSource,
            serverId = null,
            serverName = "${targets.size} target node(s)",
            title = "Batch: ${action.name}",
            batchId = action.id,
            startedEpochMs = started,
            initialText = buildString {
                appendLine("=== Update Batch: ${action.name} ===")
                appendLine("Steps: ${action.stepLabels().joinToString(" -> ").ifEmpty { "None" }}")
                appendLine("Targets: ${targets.joinToString { it.name }.ifBlank { "(none)" }}")
                if (excludedByConfig.isNotEmpty()) {
                    appendLine("Excluded (participation off): ${excludedByConfig.joinToString { it.name }}")
                }
            },
        )
        fun appendBatchLog(msg: String) {
            repository.appendUpdateLog(logId, msg, currentTimeEpochMs() - started)
        }

        if (targets.isEmpty()) {
            val summary = BatchUpdateRunSummary(
                batchId = action.id,
                batchName = action.name,
                logId = logId,
                targetCount = 0,
                succeededCount = 0,
                failedCount = 0,
                skippedCount = 0,
                blockedCount = 0,
            )
            val elapsed = currentTimeEpochMs() - started
            repository.finishUpdateLog(logId, UpdateLogStatus.SUCCEEDED, summary.toHeadline(), 0, elapsed)
            repository.recordBatchRunResult(action.id, currentTimeEpochMs(), UpdateLogStatus.SUCCEEDED.name, summary.toHeadline())
            return summary
        }

        if (action.hasMutatingSteps && prefs.safeReadOnlyMode) {
            targets.forEach { server ->
                recordBlockedAction(
                    server = server,
                    category = AuditCategory.SYSTEM,
                    actionTitle = "Batch: ${action.name}",
                    command = "",
                    reason = "Safe Read-Only Mode is active",
                    triggerSource = triggerSource,
                )
            }
            val summary = BatchUpdateRunSummary(
                batchId = action.id,
                batchName = action.name,
                logId = logId,
                targetCount = targets.size,
                succeededCount = 0,
                failedCount = 0,
                skippedCount = 0,
                blockedCount = targets.size,
                nodeOutcomes = targets.map {
                    BatchNodeOutcome(it.id, it.name, succeeded = false, skippedReason = "Safe Read-Only Mode")
                },
                failureMessage = "Blocked by Safe Read-Only Mode",
            )
            val elapsed = currentTimeEpochMs() - started
            appendBatchLog("\nBlocked: Safe Read-Only Mode is active.\n")
            repository.finishUpdateLog(logId, UpdateLogStatus.BLOCKED, summary.toHeadline(), -1, elapsed)
            repository.recordBatchRunResult(action.id, currentTimeEpochMs(), UpdateLogStatus.BLOCKED.name, summary.toHeadline())
            return summary
        }

        val semaphore = Semaphore(action.maxConcurrency.coerceIn(1, 8))
        val stopMutex = Mutex()
        var stopRemaining = false

        val outcomes = try {
            coroutineScope {
                targets.map { server ->
                    async {
                        semaphore.withPermit {
                            val stopped = stopMutex.withLock { stopRemaining }
                            if (stopped) {
                                appendBatchLog("\n[${server.name}] Skipped: batch stopped after prior failure.\n")
                                return@withPermit BatchNodeOutcome(
                                    server.id,
                                    server.name,
                                    succeeded = false,
                                    skippedReason = "Stopped after prior failure",
                                )
                            }
                            val outcome = executeBatchForNode(
                                server = server,
                                nodeConfig = prefs.nodeUpdateConfig(server.id),
                                action = action,
                                vault = vault,
                                triggerSource = triggerSource,
                                batchId = action.id,
                                logSink = ::appendBatchLog,
                            )
                            if (!outcome.succeeded && outcome.skippedReason == null && !action.continueOnError) {
                                stopMutex.withLock { stopRemaining = true }
                            }
                            outcome
                        }
                    }
                }.awaitAll()
            }
        } catch (cancelled: CancellationException) {
            val elapsed = currentTimeEpochMs() - started
            withContext(NonCancellable) {
                appendBatchLog("\nBatch cancelled after ${elapsed} ms.\n")
                repository.finishUpdateLog(logId, UpdateLogStatus.CANCELLED, "${action.name}: cancelled", -1, elapsed)
                repository.recordBatchRunResult(action.id, currentTimeEpochMs(), UpdateLogStatus.CANCELLED.name, "${action.name}: cancelled")
            }
            throw cancelled
        }

        val skipped = outcomes.count { it.skippedReason != null }
        val failed = outcomes.count { !it.succeeded && it.skippedReason == null }
        val succeeded = outcomes.count { it.succeeded }
        val summary = BatchUpdateRunSummary(
            batchId = action.id,
            batchName = action.name,
            logId = logId,
            targetCount = targets.size,
            succeededCount = succeeded,
            failedCount = failed,
            skippedCount = skipped,
            blockedCount = 0,
            nodeOutcomes = outcomes,
            failureMessage = outcomes.firstOrNull { !it.succeeded && it.skippedReason == null }?.detail,
        )
        val elapsed = currentTimeEpochMs() - started
        val logStatus = when {
            failed == 0 -> UpdateLogStatus.SUCCEEDED
            succeeded > 0 -> UpdateLogStatus.PARTIAL
            else -> UpdateLogStatus.FAILED
        }
        appendBatchLog("\n=== Batch Complete: ${summary.toHeadline()} (${elapsed} ms) ===\n")
        withContext(NonCancellable) {
            repository.finishUpdateLog(logId, logStatus, summary.toHeadline(), if (failed == 0) 0 else -1, elapsed)
            repository.recordBatchRunResult(action.id, currentTimeEpochMs(), logStatus.name, summary.toHeadline())
        }
        return summary
    }

    private suspend fun executeBatchForNode(
        server: Server,
        nodeConfig: NodeUpdateConfig,
        action: UpdateBatchAction,
        vault: SecureVault,
        triggerSource: TriggerSource,
        batchId: String,
        logSink: (String) -> Unit,
    ): BatchNodeOutcome {
        if (runtimeStates.value[server.id]?.health == ServerHealth.OFFLINE) {
            logSink("\n[${server.name}] Skipped: node is OFFLINE.\n")
            return BatchNodeOutcome(server.id, server.name, succeeded = false, skippedReason = "Offline")
        }
        return try {
            var report = if (action.scanBeforeApply) {
                scanNodeUpdatesOperation(
                    server = server,
                    vault = vault,
                    triggerSource = triggerSource,
                    batchId = batchId,
                    logSink = logSink,
                ).report
            } else {
                NodeUpdateReport.fromJson(server.updateReportJson) ?: scanNodeUpdatesOperation(
                    server = server,
                    vault = vault,
                    triggerSource = triggerSource,
                    batchId = batchId,
                    logSink = logSink,
                ).report
            }

            val errors = mutableListOf<String>()
            val applied = mutableListOf<String>()
            var anyApplyRan = false
            var anyContainerApplied = false

            if (action.applyOsUpdates) {
                if (!nodeConfig.includeOsUpdates) {
                    logSink("[${server.name}] OS updates skipped (disabled in node config).\n")
                } else {
                    val pendingPackages = report.os?.packages.orEmpty()
                    val eligibleOs = nodeConfig.eligibleOsPackages(pendingPackages)
                    if (eligibleOs.isNotEmpty()) {
                        anyApplyRan = true
                        val osRes = applyOsUpdatesOperation(
                            server = server,
                            vault = vault,
                            triggerSource = triggerSource,
                            excludedPackages = nodeConfig.excludedOsPackages,
                            pendingPackages = pendingPackages,
                            batchId = batchId,
                            logSink = logSink,
                        )
                        if (osRes.receipt.exitCode == 0) {
                            applied += "OS (${eligibleOs.size} pkg)"
                        } else {
                            errors += "OS apply exited ${osRes.receipt.exitCode}"
                        }
                    }
                }
            }

            if (action.applyComposeStacks || action.applyStandaloneContainers) {
                if (!nodeConfig.includeContainerUpdates) {
                    logSink("[${server.name}] Container updates skipped (disabled in node config).\n")
                } else {
                    val updatable = nodeConfig.eligibleContainers(report.containers)
                        .filter { it.status == ContainerUpdateStatus.UPDATE_AVAILABLE }
                    if (action.applyComposeStacks) {
                        val stacks = updatable.filter { !it.composeProject.isNullOrBlank() }.distinctBy { it.composeProject }
                        stacks.forEach { entry ->
                            val project = entry.composeProject ?: return@forEach
                            anyApplyRan = true
                            val res = applyStackUpdateOperation(
                                server = server,
                                projectName = project,
                                workingDir = entry.composeWorkingDir,
                                configFiles = entry.composeConfigFiles,
                                triggerSource = triggerSource,
                                batchId = batchId,
                                logSink = logSink,
                            )
                            if (res.exitCode == 0) {
                                anyContainerApplied = true
                                applied += "stack:$project"
                            } else {
                                errors += "stack $project (exit ${res.exitCode})"
                            }
                        }
                    }
                    if (action.applyStandaloneContainers) {
                        val standalone = updatable.filter { it.composeProject.isNullOrBlank() }
                        standalone.forEach { entry ->
                            anyApplyRan = true
                            val res = applyContainerPullOperation(
                                server = server,
                                container = ContainerInfo(
                                    id = entry.containerName,
                                    shortId = entry.containerName,
                                    name = entry.containerName,
                                    image = entry.image,
                                    runtime = containerRuntimeFor(server),
                                ),
                                triggerSource = triggerSource,
                                batchId = batchId,
                                logSink = logSink,
                            )
                            if (res.exitCode == 0) {
                                anyContainerApplied = true
                                applied += entry.containerName
                            } else {
                                errors += "${entry.containerName} (exit ${res.exitCode})"
                            }
                        }
                    }
                }
            }

            if ((action.pruneDanglingImages || nodeConfig.pruneImagesAfterUpdate) && anyContainerApplied && errors.isEmpty()) {
                val pruneStart = currentTimeEpochMs()
                val pruneLogId = repository.startUpdateLog(
                    kind = UpdateLogKind.IMAGE_PRUNE,
                    triggerSource = triggerSource,
                    serverId = server.id,
                    serverName = server.name,
                    title = "Prune dangling images: ${server.name}",
                    batchId = batchId,
                    startedEpochMs = pruneStart,
                    initialText = "=== Image Prune: ${server.name} ===\n",
                )
                val pruneRes = performDanglingImagePruneOperation(server, triggerSource)
                val pruneDuration = currentTimeEpochMs() - pruneStart
                val pruneOut = buildString {
                    if (pruneRes.exec.stdout.isNotBlank()) appendLine(pruneRes.exec.stdout.trimEnd())
                    if (pruneRes.exec.stderr.isNotBlank()) appendLine(pruneRes.exec.stderr.trimEnd())
                    appendLine("-> exit ${pruneRes.exitCode} (${pruneDuration} ms)")
                }
                repository.appendUpdateLog(pruneLogId, pruneOut, pruneDuration)
                logSink("[${server.name}] Image prune:\n$pruneOut")
                repository.finishUpdateLog(
                    logId = pruneLogId,
                    status = if (pruneRes.exitCode == 0) UpdateLogStatus.SUCCEEDED else UpdateLogStatus.FAILED,
                    summary = if (pruneRes.exitCode == 0) "Dangling images pruned" else "Image prune failed (exit ${pruneRes.exitCode})",
                    exitCode = pruneRes.exitCode,
                    durationMs = pruneDuration,
                )
                if (pruneRes.exitCode == 0) {
                    applied += "pruned"
                } else {
                    errors += "prune (exit ${pruneRes.exitCode})"
                }
            }

            if (action.rescanAfterApply && anyApplyRan) {
                report = scanNodeUpdatesOperation(
                    server = server,
                    vault = vault,
                    triggerSource = triggerSource,
                    batchId = batchId,
                    logSink = logSink,
                ).report
            }

            if (errors.isEmpty()) {
                BatchNodeOutcome(
                    serverId = server.id,
                    serverName = server.name,
                    succeeded = true,
                    detail = if (applied.isEmpty()) "Up to date" else "Updated: ${applied.joinToString()}",
                )
            } else {
                BatchNodeOutcome(
                    serverId = server.id,
                    serverName = server.name,
                    succeeded = false,
                    detail = errors.joinToString("; "),
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            Logger.w(t) { "Batch update failed on ${server.name}" }
            logSink("[${server.name}] Error: ${t.message ?: "unexpected failure"}\n")
            BatchNodeOutcome(
                serverId = server.id,
                serverName = server.name,
                succeeded = false,
                detail = t.message ?: "Batch update failed",
            )
        }
    }

    /**
     * Per-server apply mutex: two applies to one node can never interleave (an OS upgrade
     * racing a compose update would corrupt both). Phase 4 AUTO updates reuse this lock.
     */
    suspend fun <T> withUpdateApplyLock(serverId: String, block: suspend () -> T): T =
        applyMutexFor(serverId).withLock { block() }

    /**
     * Runs [block] in the controller's own scope and hands the caller its [Deferred]. A screen
     * that goes away while the work runs detaches from it — awaiting throws the caller's own
     * CancellationException — but the work itself keeps going to its end: an OS upgrade cut
     * off mid-`apt-get upgrade` would leave a node half-upgraded, so the scans and applies the
     * Updates card asks for outlive the ViewModel that asked. `stop()` remains the one off
     * switch, and every run still writes its own ledger entry.
     */
    fun <T> launchDetached(block: suspend () -> T): Deferred<T> = scope.async { block() }

    private fun applyMutexFor(serverId: String): Mutex =
        applyMutexes.getOrPut(serverId) { Mutex() }

    /** `nginx` -> `nginx:latest`; the tag is the part after the last `:` in the last path segment. */
    private fun normalizedImageRef(ref: String): String =
        if (ref.substringAfterLast('/').contains(':')) ref else "$ref:latest"

    /** Joins an images-listing row (`Repository`, `Tag`) into the same normalized ref space. */
    private fun normalizedImageRef(repository: String, tag: String): String {
        val repo = repository.trim()
        return if (tag.isBlank() || tag == "<none>") repo else "$repo:$tag"
    }

    private fun ContainerInfo.toUnknownUpdateEntry() = ContainerUpdateEntry(
        containerName = name,
        image = image,
        composeProject = composeProject,
        composeWorkingDir = composeWorkingDir,
        composeConfigFiles = composeConfigFiles,
        status = ContainerUpdateStatus.UNKNOWN,
    )

    /** Removes a single image (`<runtime> rmi <id>`); destructive and audited. */
    suspend fun performImageRemove(
        server: Server,
        image: ContainerImageInfo,
        triggerSource: TriggerSource = TriggerSource.UI,
    ): SshExecResult = performImageRemoveOperation(server, image, triggerSource).exec

    /** [performImageRemove] with its typed receipt. */
    suspend fun performImageRemoveOperation(
        server: Server,
        image: ContainerImageInfo,
        triggerSource: TriggerSource = TriggerSource.UI,
    ): OperationReceipt {
        val bin = containerRuntimeFor(server).binaryName
        return executeAuditedOperation(
            server = server,
            category = AuditCategory.CONTAINER,
            actionTitle = "Remove image: ${image.repoTag}",
            command = "$bin rmi ${shellQuote(image.id)}",
            triggerSource = triggerSource,
        )
    }

    /** Prunes dangling (untagged) images; destructive and audited. */
    suspend fun performDanglingImagePrune(
        server: Server,
        triggerSource: TriggerSource = TriggerSource.UI,
    ): SshExecResult = performDanglingImagePruneOperation(server, triggerSource).exec

    /** [performDanglingImagePrune] with its typed receipt. */
    suspend fun performDanglingImagePruneOperation(
        server: Server,
        triggerSource: TriggerSource = TriggerSource.UI,
    ): OperationReceipt {
        val bin = containerRuntimeFor(server).binaryName
        return executeAuditedOperation(
            server = server,
            category = AuditCategory.CONTAINER,
            actionTitle = "Prune dangling images",
            command = "$bin image prune -f",
            triggerSource = triggerSource,
        )
    }

    suspend fun fetchSystemdAndCron(server: Server): Pair<List<SystemdUnit>, List<CronEntry>> {
        val res = sshClient.execute(server, latestServers, TelemetryProbes.systemdUnitsScript(), 15_000L)
        if (res.exitCode != 0) throw SshCommandException(res)
        return TelemetryParsers.parseSystemdAndCron(res.stdout)
    }

    /**
     * systemd unit verb (start/stop/restart/...), routed through [executePrivileged] so it
     * honours root logins, passwordless sudo and stored sudo credentials. The verb comes
     * from the caller; the destructive ones are gated upstream by [com.raulshma.grack.core.model.requiresConfirmation].
     */
    suspend fun performSystemdAction(
        server: Server,
        unitName: String,
        verb: String,
        vault: SecureVault,
    ): SshExecResult = performSystemdActionOperation(server, unitName, verb, vault).exec

    /** [performSystemdAction] with its typed receipt. */
    suspend fun performSystemdActionOperation(
        server: Server,
        unitName: String,
        verb: String,
        vault: SecureVault,
    ): OperationReceipt = executePrivilegedOperation(
        server = server,
        command = "systemctl $verb ${shellQuote(unitName)}",
        category = AuditCategory.SERVICE,
        actionTitle = "Service $verb: $unitName",
        vault = vault,
    )

    suspend fun fetchProcesses(server: Server): List<ProcessInfo> {
        val res = sshClient.execute(server, latestServers, TelemetryProbes.processesScript(), 10_000L)
        if (res.exitCode != 0) throw SshCommandException(res)
        return TelemetryParsers.parseProcesses(res.stdout)
    }

    /** Signals a process (pid parsed as Int from the remote ps output); foreign-PID signals need root. */
    suspend fun sendProcessSignal(
        server: Server,
        process: ProcessInfo,
        signal: ProcessSignal,
        vault: SecureVault,
    ): SshExecResult = sendProcessSignalOperation(server, process, signal, vault).exec

    /** [sendProcessSignal] with its typed receipt. */
    suspend fun sendProcessSignalOperation(
        server: Server,
        process: ProcessInfo,
        signal: ProcessSignal,
        vault: SecureVault,
    ): OperationReceipt = executePrivilegedOperation(
        server = server,
        command = "kill -${signal.code} ${process.pid}",
        category = AuditCategory.PROCESS,
        actionTitle = "Signal ${signal.signalName} PID ${process.pid}",
        vault = vault,
    )

    suspend fun fetchNetworkDetails(server: Server): Pair<List<NetworkInterfaceInfo>, List<NetworkPortInfo>> {
        val res = sshClient.execute(server, latestServers, TelemetryProbes.networkDetailScript(), 10_000L)
        if (res.exitCode != 0) throw SshCommandException(res)
        return TelemetryParsers.parseNetworkDetails(res.stdout)
    }

    suspend fun listFiles(server: Server, remotePath: String): List<RemoteFileEntry> {
        return sshClient.listFiles(server, latestServers, remotePath)
    }

    /**
     * Read-only recursive size probe for a Files row. One shell execution, no stdin and no
     * audit entry: it never changes the node. A non-zero exit or unparseable output is thrown
     * so the caller can show `—` instead of inventing a size.
     */
    suspend fun remoteFolderSize(server: Server, remotePath: String): RemoteFolderSize {
        val result = sshClient.execute(
            server = server,
            allServers = latestServers,
            command = remoteFolderSizeCommand(remotePath),
            timeoutMs = FOLDER_SIZE_PROBE_TIMEOUT_MS,
        )
        if (result.exitCode != 0) throw SshCommandException(result)
        return parseRemoteFolderSize(result.stdout)
            ?: throw IllegalArgumentException("Folder size probe returned no usable size")
    }

    suspend fun readFileText(server: Server, remotePath: String): String {
        return sshClient.readFileText(server, latestServers, remotePath)
    }

    /**
     * Saves [newContent] to [remotePath] with a `.bak` snapshot of the previous content.
     * Enforces Safe Read-Only Mode, records the real duration and outcome (a failed or
     * timed-out save is audited as such), and rethrows so callers can surface the failure.
     * The transport aborts without writing when the `.bak` snapshot itself fails.
     *
     * When the SFTP write is refused with permission denied and [vault] is supplied, the
     * save retries through [privilegedSave] (temp upload + `cp -p` backup + `install` that
     * preserves mode/owner/group). Without a vault the permission failure is recorded and
     * rethrown unchanged.
     */
    suspend fun saveFileWithBackup(server: Server, remotePath: String, newContent: String, vault: SecureVault? = null) {
        if (repository.preferences.first().safeReadOnlyMode) {
            val reason = "Blocked: Safe Read-Only Mode is active"
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = "Save SFTP File: $remotePath",
                rawCommand = "sftp put $remotePath (backup: $remotePath.bak)",
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.BLOCKED,
                exitCode = null,
                durationMs = 0L,
                outputSnippet = reason,
            )
            throw IllegalStateException(reason)
        }
        val started = currentTimeEpochMs()
        try {
            val backupCreated = sshClient.writeFileTextWithBackup(server, latestServers, remotePath, newContent)
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = "Saved SFTP File: $remotePath",
                rawCommand = "sftp put $remotePath (backup: $remotePath.bak)",
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.SUCCESS,
                exitCode = 0,
                durationMs = currentTimeEpochMs() - started,
                outputSnippet = if (backupCreated) {
                    "Updated ${newContent.length} bytes with .bak snapshot."
                } else {
                    "Updated ${newContent.length} bytes (new file, no prior content to back up)."
                },
            )
        } catch (denied: FilePermissionDeniedException) {
            if (vault == null) {
                recordFileSaveFailure(server, remotePath, started, AuditOutcome.FAILED, denied.message)
                throw denied
            }
            privilegedSave(server, remotePath, newContent, vault, started, denied)
            return
        } catch (timeoutEx: TimeoutCancellationException) {
            recordFileSaveFailure(server, remotePath, started, AuditOutcome.TIMEOUT, timeoutEx.message)
            throw timeoutEx
        } catch (cancelled: CancellationException) {
            recordFileSaveFailure(server, remotePath, started, AuditOutcome.CANCELLED, cancelled.message)
            throw cancelled
        } catch (t: Throwable) {
            recordFileSaveFailure(server, remotePath, started, AuditOutcome.FAILED, t.message)
            throw t
        }
    }

    /**
     * Permission-denied save retry: upload the payload to a `/tmp` staging path, then run
     * `cp -p <path> <path>.bak && install -m <mode> -o <owner> -g <group> <tmp> <path> &&
     * rm -f <tmp>` through [executePrivileged]. `cp -p` preserves the original mode, owner
     * and group on the backup, and the `&&` chain keeps the Phase 1B `.bak` semantics — a
     * failed backup aborts before anything is replaced. The audit ledger entry is the one
     * [executePrivileged] writes (real command, real outcome); only the pre-command abort
     * below records separately.
     */
    private suspend fun privilegedSave(
        server: Server,
        remotePath: String,
        newContent: String,
        vault: SecureVault,
        startedEpochMs: Long,
        cause: FilePermissionDeniedException,
    ) {
        val tempPath = "/tmp/grack-save-${randomHex(8)}.tmp"
        val stat = runCatching {
            sshClient.execute(
                server,
                latestServers,
                "stat -c '%a %U %G' -- ${shellQuote(remotePath)}",
                FILE_STAT_TIMEOUT_MS,
            )
        }.getOrNull()
        val attrs = stat?.stdout?.trim()
            ?.split(WHITESPACE_REGEX)
            ?.takeIf { it.size == 3 && it[0].matches(FILE_MODE_REGEX) }
        if (attrs == null) {
            val reason = "Privileged save aborted: could not stat $remotePath " +
                "(${stat?.stderr?.ifBlank { null } ?: cause.message})"
            recordFileSaveFailure(server, remotePath, startedEpochMs, AuditOutcome.FAILED, reason)
            throw IllegalStateException(reason, cause)
        }
        val (mode, owner, group) = attrs
        sshClient.uploadFileText(server, latestServers, tempPath, newContent)
        val installCommand = "cp -p ${shellQuote(remotePath)} ${shellQuote("$remotePath.bak")} && " +
            "install -m ${shellQuote(mode)} -o ${shellQuote(owner)} -g ${shellQuote(group)} " +
            "${shellQuote(tempPath)} ${shellQuote(remotePath)} && rm -f ${shellQuote(tempPath)}"
        val result = executePrivileged(
            server = server,
            command = installCommand,
            category = AuditCategory.CONFIG,
            actionTitle = "Saved SFTP File: $remotePath",
            vault = vault,
        )
        if (result.exitCode != 0) {
            runCatching { sshClient.execute(server, latestServers, "rm -f ${shellQuote(tempPath)}", FILE_STAT_TIMEOUT_MS) }
            throw IllegalStateException(
                "Privileged install failed for $remotePath (exit ${result.exitCode}): " +
                    result.stderr.ifBlank { result.stdout }.ifBlank { "no output" },
            )
        }
    }

    private suspend fun recordFileSaveFailure(
        server: Server,
        remotePath: String,
        startedEpochMs: Long,
        outcome: AuditOutcome,
        reason: String?,
    ) {
        // NonCancellable: the calling scope may already be cancelled; the audit entry must
        // still be written (same reasoning as recordUnfinishedAction).
        withContext(NonCancellable) {
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = "Save SFTP File: $remotePath",
                rawCommand = "sftp put $remotePath (backup: $remotePath.bak)",
                triggerSource = TriggerSource.UI,
                outcome = outcome,
                exitCode = -1,
                durationMs = currentTimeEpochMs() - startedEpochMs,
                outputSnippet = reason.orEmpty(),
            )
        }
    }

    /**
     * Streams [remotePath] from the node into [destination] (Phase 6 binary transfers,
     * memory-bounded on the transport). Audited like the text save under
     * [AuditCategory.CONFIG] with the real duration and outcome; cancellation records
     * CANCELLED under NonCancellable and rethrows. Downloads are reads: Safe Read-Only
     * Mode does not apply to them. Progress reports land in [onProgress] when supplied.
     */
    suspend fun downloadFile(
        server: Server,
        remotePath: String,
        destination: TransferSink,
        timeoutMs: Long? = DEFAULT_TRANSFER_TIMEOUT_MS,
        onAudit: (suspend (FileTransferAuditReceipt) -> Unit)? = null,
        onProgress: (suspend (FileTransferProgress) -> Unit)? = null,
    ): Long {
        val started = currentTimeEpochMs()
        try {
            val bytes = sshClient.downloadFile(server, latestServers, remotePath, destination, timeoutMs) { progress ->
                onProgress?.invoke(progress)
            }
            val audit = repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = "Downloaded File: $remotePath",
                rawCommand = "sftp get $remotePath",
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.SUCCESS,
                exitCode = 0,
                durationMs = currentTimeEpochMs() - started,
                outputSnippet = "Transferred $bytes bytes to the local device.",
            )
            publishFileTransferAudit(FileTransferAuditReceipt(bytes, AuditOutcome.SUCCESS, audit.durationMs, audit.id), onAudit)
            return bytes
        } catch (timeoutEx: TimeoutCancellationException) {
            publishFileTransferAudit(
                recordFileTransferFailure(server, remotePath, "sftp get $remotePath", started, AuditOutcome.TIMEOUT, timeoutEx.message),
                onAudit,
            )
            throw timeoutEx
        } catch (cancelled: CancellationException) {
            publishFileTransferAudit(
                recordFileTransferFailure(server, remotePath, "sftp get $remotePath", started, AuditOutcome.CANCELLED, cancelled.message),
                onAudit,
            )
            throw cancelled
        } catch (t: Throwable) {
            publishFileTransferAudit(
                recordFileTransferFailure(server, remotePath, "sftp get $remotePath", started, AuditOutcome.FAILED, t.message),
                onAudit,
            )
            throw t
        }
    }

    /**
     * Streams a local [localSource] up to [remotePath]; the transport captures
     * `<remotePath>.bak` first when the remote file already exists (a failed backup aborts
     * the upload). Blocked under Safe Read-Only Mode, and — unlike the text save — a
     * permission failure is recorded as a plain FAILED entry with no privileged-save
     * escalation: that path exists only for the text editor's small config files.
     */
    suspend fun uploadFile(
        server: Server,
        localSource: TransferSource,
        remotePath: String,
        totalBytes: Long = -1L,
        timeoutMs: Long? = DEFAULT_TRANSFER_TIMEOUT_MS,
        onAudit: (suspend (FileTransferAuditReceipt) -> Unit)? = null,
        onProgress: (suspend (FileTransferProgress) -> Unit)? = null,
    ): Long {
        if (repository.preferences.first().safeReadOnlyMode) {
            val reason = "Blocked: Safe Read-Only Mode is active"
            val audit = repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = "Uploaded File: $remotePath",
                rawCommand = "sftp put $remotePath",
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.BLOCKED,
                exitCode = null,
                durationMs = 0L,
                outputSnippet = reason,
            )
            publishFileTransferAudit(FileTransferAuditReceipt(0L, AuditOutcome.BLOCKED, audit.durationMs, audit.id, reason), onAudit)
            throw IllegalStateException(reason)
        }
        val started = currentTimeEpochMs()
        try {
            val bytes = sshClient.uploadFile(server, latestServers, localSource, remotePath, totalBytes, timeoutMs) { progress ->
                onProgress?.invoke(progress)
            }
            val audit = repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = "Uploaded File: $remotePath",
                rawCommand = "sftp put $remotePath",
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.SUCCESS,
                exitCode = 0,
                durationMs = currentTimeEpochMs() - started,
                outputSnippet = "Uploaded $bytes bytes from the local device.",
            )
            publishFileTransferAudit(FileTransferAuditReceipt(bytes, AuditOutcome.SUCCESS, audit.durationMs, audit.id), onAudit)
            return bytes
        } catch (timeoutEx: TimeoutCancellationException) {
            publishFileTransferAudit(
                recordFileTransferFailure(server, remotePath, "sftp put $remotePath", started, AuditOutcome.TIMEOUT, timeoutEx.message),
                onAudit,
            )
            throw timeoutEx
        } catch (cancelled: CancellationException) {
            publishFileTransferAudit(
                recordFileTransferFailure(server, remotePath, "sftp put $remotePath", started, AuditOutcome.CANCELLED, cancelled.message),
                onAudit,
            )
            throw cancelled
        } catch (t: Throwable) {
            publishFileTransferAudit(
                recordFileTransferFailure(server, remotePath, "sftp put $remotePath", started, AuditOutcome.FAILED, t.message),
                onAudit,
            )
            throw t
        }
    }

    /**
     * One audited node-to-node copy. Both legs use the transport directly (no per-leg
     * download/upload audit), so this is exactly one operation receipt for the user intent.
     * The target is written to a temp path and atomically renamed into place, preserving the
     * previous target at `<targetPath>.bak`; a failed or cancelled copy removes the temp file.
     */
    suspend fun copyFileBetweenNodes(
        source: Server,
        target: Server,
        sourcePath: String,
        targetPath: String,
        timeoutMs: Long? = DEFAULT_TRANSFER_TIMEOUT_MS,
        onAudit: (suspend (FileTransferAuditReceipt) -> Unit)? = null,
        onProgress: (suspend (FileTransferProgress) -> Unit)? = null,
    ): Long {
        val actionTitle = "Copied File: $sourcePath -> ${target.name}:$targetPath"
        val rawCommand = "sftp node-copy $sourcePath -> ${target.name}:$targetPath"
        val started = currentTimeEpochMs()
        if (repository.preferences.first().safeReadOnlyMode) {
            val reason = "Blocked: Safe Read-Only Mode is active"
            val audit = repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = source.id,
                serverNameSnapshot = source.name,
                category = AuditCategory.CONFIG,
                actionTitle = actionTitle,
                rawCommand = rawCommand,
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.BLOCKED,
                exitCode = null,
                durationMs = 0L,
                outputSnippet = reason,
            )
            publishFileTransferAudit(FileTransferAuditReceipt(0L, AuditOutcome.BLOCKED, audit.durationMs, audit.id, reason), onAudit)
            throw IllegalStateException(reason)
        }

        // Jump hosts are resolved from the full node list, so both endpoints must be present.
        val allServers = (latestServers + listOf(source, target)).distinctBy { it.id }
        val tempPath = "$targetPath.glassrack-part-${currentTimeEpochMs()}-${kotlin.random.Random.nextInt(10000, 99999)}"

        suspend fun fail(outcome: AuditOutcome, reason: String?): FileTransferAuditReceipt {
            return withContext(NonCancellable) {
                runCatching { sshClient.deleteRemoteFile(target, allServers, tempPath) }
                val audit = repository.recordAudit(
                    timestampEpochMs = currentTimeEpochMs(),
                    serverId = source.id,
                    serverNameSnapshot = source.name,
                    category = AuditCategory.CONFIG,
                    actionTitle = actionTitle,
                    rawCommand = rawCommand,
                    triggerSource = TriggerSource.UI,
                    outcome = outcome,
                    exitCode = -1,
                    durationMs = currentTimeEpochMs() - started,
                    outputSnippet = reason.orEmpty(),
                )
                FileTransferAuditReceipt(0L, outcome, audit.durationMs, audit.id, reason)
            }
        }

        try {
            val bytes = sshClient.copyBetweenServers(
                source,
                target,
                allServers,
                sourcePath,
                tempPath,
                timeoutMs,
            ) { progress -> onProgress?.invoke(progress) }
            val backupCreated = sshClient.moveRemoteFileWithBackup(target, allServers, tempPath, targetPath)
            val audit = repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = source.id,
                serverNameSnapshot = source.name,
                category = AuditCategory.CONFIG,
                actionTitle = actionTitle,
                rawCommand = rawCommand,
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.SUCCESS,
                exitCode = 0,
                durationMs = currentTimeEpochMs() - started,
                outputSnippet = if (backupCreated) {
                    "Copied $bytes bytes to ${target.name}:$targetPath (previous target kept at $targetPath.bak)."
                } else {
                    "Copied $bytes bytes to ${target.name}:$targetPath."
                },
            )
            publishFileTransferAudit(FileTransferAuditReceipt(bytes, AuditOutcome.SUCCESS, audit.durationMs, audit.id), onAudit)
            return bytes
        } catch (timeoutEx: TimeoutCancellationException) {
            publishFileTransferAudit(fail(AuditOutcome.TIMEOUT, timeoutEx.message), onAudit)
            throw timeoutEx
        } catch (cancelled: CancellationException) {
            publishFileTransferAudit(fail(AuditOutcome.CANCELLED, cancelled.message), onAudit)
            throw cancelled
        } catch (t: Throwable) {
            publishFileTransferAudit(fail(AuditOutcome.FAILED, t.message), onAudit)
            throw t
        }
    }

    private suspend fun recordFileTransferFailure(
        server: Server,
        remotePath: String,
        rawCommand: String,
        startedEpochMs: Long,
        outcome: AuditOutcome,
        reason: String?,
    ): FileTransferAuditReceipt {
        // NonCancellable: the calling scope may already be cancelled; the audit entry must
        // still be written (same reasoning as recordFileSaveFailure).
        return withContext(NonCancellable) {
            val audit = repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = if (rawCommand.startsWith("sftp get")) {
                    "Downloaded File: $remotePath"
                } else {
                    "Uploaded File: $remotePath"
                },
                rawCommand = rawCommand,
                triggerSource = TriggerSource.UI,
                outcome = outcome,
                exitCode = -1,
                durationMs = currentTimeEpochMs() - startedEpochMs,
                outputSnippet = reason.orEmpty(),
            )
            FileTransferAuditReceipt(0L, outcome, audit.durationMs, audit.id, reason)
        }
    }

    private suspend fun publishFileTransferAudit(
        receipt: FileTransferAuditReceipt,
        onAudit: (suspend (FileTransferAuditReceipt) -> Unit)?,
    ) {
        if (onAudit == null) return
        // A UI observer must never turn a completed operation into a second failed audit.
        withContext(NonCancellable) {
            runCatching { onAudit(receipt) }
        }
    }

    // ------------------------------------------------------------------
    // Remote file management (Files screen: New folder / Delete / Rename / Move).
    // One audited operation per path, mirroring the per-file receipts of copyFileBetweenNodes.
    // ------------------------------------------------------------------

    /**
     * Creates [remotePath] (and any missing parents) on the node. Mutating but not
     * destructive — nothing is removed — so it runs without the confirmation gate and is
     * blocked by Safe Read-Only Mode with a BLOCKED ledger entry. The audit's raw command
     * is [createRemoteDirectoryCommand], the exact text the transport executes.
     */
    suspend fun createRemoteDirectory(server: Server, remotePath: String) {
        val command = createRemoteDirectoryCommand(remotePath)
        val actionTitle = "Created Folder: $remotePath"
        val started = currentTimeEpochMs()
        if (repository.preferences.first().safeReadOnlyMode) {
            recordFileManageBlock(server, actionTitle, command, "Blocked: Safe Read-Only Mode is active")
            throw IllegalStateException("Blocked: Safe Read-Only Mode is active")
        }
        try {
            sshClient.createRemoteDirectory(server, latestServers, remotePath)
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = actionTitle,
                rawCommand = command,
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.SUCCESS,
                exitCode = 0,
                durationMs = currentTimeEpochMs() - started,
                outputSnippet = "Created $remotePath (already-existing directories are left untouched).",
            )
        } catch (timeoutEx: TimeoutCancellationException) {
            recordFileManageFailure(server, actionTitle, command, started, AuditOutcome.TIMEOUT, timeoutEx.message)
            throw timeoutEx
        } catch (cancelled: CancellationException) {
            recordFileManageFailure(server, actionTitle, command, started, AuditOutcome.CANCELLED, cancelled.message)
            throw cancelled
        } catch (t: Throwable) {
            recordFileManageFailure(server, actionTitle, command, started, AuditOutcome.FAILED, t.message)
            throw t
        }
    }

    /**
     * Deletes [remotePath] (a file, or a directory tree) from the node. Destructive: the
     * caller gates the intent through the confirmation flow and this path records one
     * honest ledger entry for it — BLOCKED under Safe Read-Only Mode, otherwise the real
     * outcome with the real duration.
     */
    suspend fun deleteRemotePath(server: Server, remotePath: String) {
        val command = "sftp rm $remotePath"
        val actionTitle = "Deleted: $remotePath"
        val started = currentTimeEpochMs()
        if (repository.preferences.first().safeReadOnlyMode) {
            recordFileManageBlock(server, actionTitle, command, "Blocked: Safe Read-Only Mode is active")
            throw IllegalStateException("Blocked: Safe Read-Only Mode is active")
        }
        try {
            // The tree variant, not deleteRemoteFile: the Files screen's Delete must remove
            // directories, while deleteRemoteFile stays the copy cleanup's file-only contract.
            sshClient.deleteRemoteTree(server, latestServers, remotePath)
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = actionTitle,
                rawCommand = command,
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.SUCCESS,
                exitCode = 0,
                durationMs = currentTimeEpochMs() - started,
                outputSnippet = "Removed $remotePath from the node.",
            )
        } catch (timeoutEx: TimeoutCancellationException) {
            recordFileManageFailure(server, actionTitle, command, started, AuditOutcome.TIMEOUT, timeoutEx.message)
            throw timeoutEx
        } catch (cancelled: CancellationException) {
            recordFileManageFailure(server, actionTitle, command, started, AuditOutcome.CANCELLED, cancelled.message)
            throw cancelled
        } catch (t: Throwable) {
            recordFileManageFailure(server, actionTitle, command, started, AuditOutcome.FAILED, t.message)
            throw t
        }
    }

    /**
     * Moves/renames [fromPath] onto [toPath] on the node, preserving a previous target at
     * `<toPath>.bak`. Destructive: confirmation-gated by the caller, one honest ledger
     * entry per move with the real outcome and duration.
     */
    suspend fun moveRemotePath(server: Server, fromPath: String, toPath: String) {
        val command = "sftp rename $fromPath -> $toPath"
        val actionTitle = "Moved: $fromPath -> $toPath"
        val started = currentTimeEpochMs()
        if (repository.preferences.first().safeReadOnlyMode) {
            recordFileManageBlock(server, actionTitle, command, "Blocked: Safe Read-Only Mode is active")
            throw IllegalStateException("Blocked: Safe Read-Only Mode is active")
        }
        try {
            val backupCreated = sshClient.moveRemoteFileWithBackup(server, latestServers, fromPath, toPath)
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = actionTitle,
                rawCommand = command,
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.SUCCESS,
                exitCode = 0,
                durationMs = currentTimeEpochMs() - started,
                outputSnippet = if (backupCreated) {
                    "Moved $fromPath to $toPath (previous target kept at $toPath.bak)."
                } else {
                    "Moved $fromPath to $toPath (no previous target to back up)."
                },
            )
        } catch (timeoutEx: TimeoutCancellationException) {
            recordFileManageFailure(server, actionTitle, command, started, AuditOutcome.TIMEOUT, timeoutEx.message)
            throw timeoutEx
        } catch (cancelled: CancellationException) {
            recordFileManageFailure(server, actionTitle, command, started, AuditOutcome.CANCELLED, cancelled.message)
            throw cancelled
        } catch (t: Throwable) {
            recordFileManageFailure(server, actionTitle, command, started, AuditOutcome.FAILED, t.message)
            throw t
        }
    }

    /** The refused-path ledger entry for the three file-management operations above. */
    private suspend fun recordFileManageBlock(
        server: Server,
        actionTitle: String,
        rawCommand: String,
        reason: String,
    ) {
        repository.recordAudit(
            timestampEpochMs = currentTimeEpochMs(),
            serverId = server.id,
            serverNameSnapshot = server.name,
            category = AuditCategory.CONFIG,
            actionTitle = actionTitle,
            rawCommand = rawCommand,
            triggerSource = TriggerSource.UI,
            outcome = AuditOutcome.BLOCKED,
            exitCode = null,
            durationMs = 0L,
            outputSnippet = reason,
        )
    }

    private suspend fun recordFileManageFailure(
        server: Server,
        actionTitle: String,
        rawCommand: String,
        startedEpochMs: Long,
        outcome: AuditOutcome,
        reason: String?,
    ) {
        // NonCancellable: the calling scope may already be cancelled; the audit entry must
        // still be written (same reasoning as recordFileSaveFailure).
        withContext(NonCancellable) {
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = actionTitle,
                rawCommand = rawCommand,
                triggerSource = TriggerSource.UI,
                outcome = outcome,
                exitCode = -1,
                durationMs = currentTimeEpochMs() - startedEpochMs,
                outputSnippet = reason.orEmpty(),
            )
        }
    }

    /**
     * Appends a public key to the node's `~/.ssh/authorized_keys`, audited as CONFIG with
     * the honest command (built by [deployPublicKeyCommand], the exact text the transport
     * runs), the real outcome and the real duration — the save-audit honesty standard.
     */
    suspend fun deployPublicKey(server: Server, publicKey: String): SshExecResult {
        val command = deployPublicKeyCommand(publicKey)
        val started = currentTimeEpochMs()
        return try {
            val result = sshClient.deployPublicKey(server, latestServers, publicKey)
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = "Deploy Public Key",
                rawCommand = command,
                triggerSource = TriggerSource.UI,
                outcome = if (result.exitCode == 0) AuditOutcome.SUCCESS else AuditOutcome.FAILED,
                exitCode = result.exitCode,
                durationMs = result.durationMs,
                outputSnippet = result.stdout.ifBlank { result.stderr },
            )
            result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            val elapsed = currentTimeEpochMs() - started
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = "Deploy Public Key",
                rawCommand = command,
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.FAILED,
                exitCode = -1,
                durationMs = elapsed,
                outputSnippet = t.message.orEmpty(),
            )
            SshExecResult(-1, "", t.message ?: "Key deploy failed", elapsed)
        }
    }

    suspend fun sendWakeOnLan(server: Server, triggerSource: TriggerSource = TriggerSource.UI): Result<Unit> {
        if (server.macAddress.isBlank()) {
            val reason = "No MAC address configured for ${server.name}"
            recordBlockedAction(
                server = server,
                category = AuditCategory.POWER,
                actionTitle = "Wake-on-LAN Magic Packet",
                command = "wol",
                reason = reason,
                triggerSource = triggerSource,
            )
            return Result.failure(IllegalStateException(reason))
        }
        val relayId = server.wolRelayServerId
        val relayServer = relayId?.let { id -> latestServers.firstOrNull { it.id == id } }
        if (relayServer != null) {
            val mac = server.macAddress.replace(":", "").replace("-", "")
            val cmd = "wakeonlan ${server.macAddress} || etherwake ${server.macAddress} || python3 -c \"import socket; m=bytes.fromhex('$mac'); s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM); s.setsockopt(socket.SOL_SOCKET,socket.SO_BROADCAST,1); s.sendto(b'\\xff'*6+m*16,('255.255.255.255',9))\""
            val result = executeAuditedAction(relayServer, AuditCategory.POWER, "Relay WoL -> ${server.name}", cmd, triggerSource)
            return if (result.exitCode == 0) Result.success(Unit) else Result.failure(SshCommandException(result))
        }

        val started = currentTimeEpochMs()
        return try {
            WakeOnLanSender.sendDirectMagicPacket(server.macAddress)
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.POWER,
                actionTitle = "Wake-on-LAN Magic Packet",
                rawCommand = "wol ${server.macAddress}",
                triggerSource = triggerSource,
                outcome = AuditOutcome.SUCCESS,
                exitCode = 0,
                durationMs = currentTimeEpochMs() - started,
                outputSnippet = "Broadcast UDP magic packet to ${server.macAddress}",
            )
            Result.success(Unit)
        } catch (timeout: TimeoutCancellationException) {
            recordDirectWakeOutcome(server, triggerSource, started, AuditOutcome.TIMEOUT, timeout.message)
            throw timeout
        } catch (cancelled: CancellationException) {
            recordDirectWakeOutcome(server, triggerSource, started, AuditOutcome.CANCELLED, cancelled.message)
            throw cancelled
        } catch (t: Throwable) {
            recordDirectWakeOutcome(server, triggerSource, started, AuditOutcome.FAILED, t.message)
            Result.failure(t)
        }
    }

    private suspend fun recordDirectWakeOutcome(
        server: Server,
        triggerSource: TriggerSource,
        startedEpochMs: Long,
        outcome: AuditOutcome,
        reason: String?,
    ) {
        withContext(NonCancellable) {
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.POWER,
                actionTitle = "Wake-on-LAN Magic Packet",
                rawCommand = "wol ${server.macAddress}",
                triggerSource = triggerSource,
                outcome = outcome,
                exitCode = if (outcome == AuditOutcome.SUCCESS) 0 else -1,
                durationMs = currentTimeEpochMs() - startedEpochMs,
                outputSnippet = reason.orEmpty(),
            )
        }
    }

    /**
     * Opens or closes a local port-forward, audited both ways (Phase 8: tunnel close was
     * never recorded). Both audits carry the real outcome and the real duration; a failed
     * open or close records FAILED instead of silently skipping the ledger.
     */
    suspend fun toggleTunnel(tunnelId: String, server: Server, localPort: Int, remoteHost: String, remotePort: Int): Result<Boolean> {
        val isOpen = _activeTunnels.value.contains(tunnelId)
        val started = currentTimeEpochMs()
        val forwardPreview = "ssh -L $localPort:$remoteHost:$remotePort ${server.username}@${server.primaryHost}"
        return runCatching {
            if (isOpen) {
                try {
                    sshClient.closePortForward(tunnelId)
                    _activeTunnels.update { it - tunnelId }
                    repository.recordAudit(
                        timestampEpochMs = currentTimeEpochMs(),
                        serverId = server.id,
                        serverNameSnapshot = server.name,
                        category = AuditCategory.SSH,
                        actionTitle = "Closed SSH Tunnel :$localPort -> $remoteHost:$remotePort",
                        rawCommand = "$forwardPreview (close)",
                        triggerSource = TriggerSource.UI,
                        outcome = AuditOutcome.SUCCESS,
                        exitCode = 0,
                        durationMs = currentTimeEpochMs() - started,
                    )
                    false
                } catch (t: Throwable) {
                    repository.recordAudit(
                        timestampEpochMs = currentTimeEpochMs(),
                        serverId = server.id,
                        serverNameSnapshot = server.name,
                        category = AuditCategory.SSH,
                        actionTitle = "Closed SSH Tunnel :$localPort -> $remoteHost:$remotePort",
                        rawCommand = "$forwardPreview (close)",
                        triggerSource = TriggerSource.UI,
                        outcome = AuditOutcome.FAILED,
                        exitCode = -1,
                        durationMs = currentTimeEpochMs() - started,
                        outputSnippet = t.message.orEmpty(),
                    )
                    throw t
                }
            } else {
                try {
                    sshClient.openLocalPortForward(tunnelId, server, latestServers, localPort, remoteHost, remotePort)
                    _activeTunnels.update { it + tunnelId }
                    repository.recordAudit(
                        timestampEpochMs = currentTimeEpochMs(),
                        serverId = server.id,
                        serverNameSnapshot = server.name,
                        category = AuditCategory.SSH,
                        actionTitle = "Opened SSH Tunnel :$localPort -> $remoteHost:$remotePort",
                        rawCommand = forwardPreview,
                        triggerSource = TriggerSource.UI,
                        outcome = AuditOutcome.SUCCESS,
                        exitCode = 0,
                        durationMs = currentTimeEpochMs() - started,
                    )
                    true
                } catch (t: Throwable) {
                    repository.recordAudit(
                        timestampEpochMs = currentTimeEpochMs(),
                        serverId = server.id,
                        serverNameSnapshot = server.name,
                        category = AuditCategory.SSH,
                        actionTitle = "Opened SSH Tunnel :$localPort -> $remoteHost:$remotePort",
                        rawCommand = forwardPreview,
                        triggerSource = TriggerSource.UI,
                        outcome = AuditOutcome.FAILED,
                        exitCode = -1,
                        durationMs = currentTimeEpochMs() - started,
                        outputSnippet = t.message.orEmpty(),
                    )
                    throw t
                }
            }
        }
    }

    suspend fun openInteractiveShell(server: Server, cols: Int = 80, rows: Int = 24): SshShellSession {
        val started = currentTimeEpochMs()
        val command = "ssh ${server.username}@${server.primaryHost} -p ${server.port}"
        return try {
            sshClient.openShell(server, latestServers, cols, rows).also {
                repository.recordAudit(
                    timestampEpochMs = currentTimeEpochMs(),
                    serverId = server.id,
                    serverNameSnapshot = server.name,
                    category = AuditCategory.SSH,
                    actionTitle = "Opened Interactive SSH Session",
                    rawCommand = command,
                    triggerSource = TriggerSource.TERMINAL,
                    outcome = AuditOutcome.SUCCESS,
                    exitCode = 0,
                    durationMs = currentTimeEpochMs() - started,
                )
            }
        } catch (timeout: TimeoutCancellationException) {
            recordShellOpenOutcome(server, command, started, AuditOutcome.TIMEOUT, timeout.message)
            throw timeout
        } catch (cancelled: CancellationException) {
            recordShellOpenOutcome(server, command, started, AuditOutcome.CANCELLED, cancelled.message)
            throw cancelled
        } catch (t: Throwable) {
            recordShellOpenOutcome(server, command, started, AuditOutcome.FAILED, t.message)
            throw t
        }
    }

    private suspend fun recordShellOpenOutcome(
        server: Server,
        command: String,
        startedEpochMs: Long,
        outcome: AuditOutcome,
        reason: String?,
    ) {
        withContext(NonCancellable) {
            repository.recordAudit(
                timestampEpochMs = currentTimeEpochMs(),
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.SSH,
                actionTitle = "Opened Interactive SSH Session",
                rawCommand = command,
                triggerSource = TriggerSource.TERMINAL,
                outcome = outcome,
                exitCode = -1,
                durationMs = currentTimeEpochMs() - startedEpochMs,
                outputSnippet = reason.orEmpty(),
            )
        }
    }

    /** Reboot / shutdown, routed through [executePrivileged] so stored sudo credentials work. */
    suspend fun rebootOrShutdown(server: Server, reboot: Boolean, vault: SecureVault): SshExecResult =
        rebootOrShutdownOperation(server, reboot, vault).exec

    /** [rebootOrShutdown] with its typed receipt. */
    suspend fun rebootOrShutdownOperation(server: Server, reboot: Boolean, vault: SecureVault): OperationReceipt {
        val command = if (reboot) "reboot" else "shutdown -h now"
        return executePrivilegedOperation(
            server = server,
            command = command,
            category = AuditCategory.POWER,
            actionTitle = if (reboot) "System Reboot" else "System Shutdown",
            vault = vault,
        )
    }

    /**
     * Last [tail] journal lines for a systemd unit. journalctl often requires root or the
     * adm group, so the read goes through [executePrivileged] like every other privileged verb.
     */
    suspend fun fetchJournalLogs(server: Server, unitName: String, vault: SecureVault, tail: Int = 80): String {
        val res = executePrivileged(
            server = server,
            command = "journalctl -u ${shellQuote(unitName)} -n $tail --no-pager",
            category = AuditCategory.SERVICE,
            actionTitle = "Inspect journalctl $unitName",
            vault = vault,
        )
        if (res.exitCode != 0) throw SshCommandException(res)
        return res.stdout.ifBlank { res.stderr }
    }

    /** Cancels the controller's background loops (pollers, idle pruning) at teardown. */
    fun stop() {
        controllerJob.cancel()
    }

    private fun randomHex(byteCount: Int): String =
        Random.nextBytes(byteCount).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    companion object {
        /** Default budget for audited actions. */
        const val DEFAULT_ACTION_TIMEOUT_MS: Long = 120_000L

        /** Container verbs are streamed and can take a couple of minutes on slow nodes. */
        const val CONTAINER_ACTION_TIMEOUT_MS: Long = 120_000L

        /** Regular compose verbs (ps, stop, restart, down...). */
        const val COMPOSE_ACTION_TIMEOUT_MS: Long = 120_000L

        /** Compose pull/up download images; give them 15 minutes. */
        const val COMPOSE_UPDATE_TIMEOUT_MS: Long = 15 * 60_000L

        /** OS update-check probe budget (an `apt-get update` on a slow mirror can take a while). */
        const val OS_UPDATE_SCAN_TIMEOUT_MS: Long = 120_000L

        /** Budget for the privileged package-index refresh that precedes an apt/apk listing. */
        const val INDEX_REFRESH_TIMEOUT_MS: Long = 180_000L

        /** [ContainerUpdateScanResult.detail] for Podman nodes, whose registry comparison has no stable digest to compare. */
        const val PODMAN_UNSUPPORTED_DETAIL: String = "Podman is not supported for container update checks yet"

        /** OS update applies are streamed and get a 30-minute budget (Phase 3B). */
        const val OS_APPLY_TIMEOUT_MS: Long = 30 * 60_000L

        /** Headroom on top of the per-wave probe budget of a batched registry round trip. */
        const val REGISTRY_BATCH_GRACE_MS: Long = 20_000L

        /** Post-apply reboot-recommendation probe budget. */
        const val REBOOT_CHECK_TIMEOUT_MS: Long = 15_000L

        /** Tail length of the `logs -f` follow stream. */
        const val FOLLOW_LOGS_TAIL: Int = 200

        /** How often idle pooled sessions are pruned. */
        const val IDLE_PRUNE_INTERVAL_MS: Long = 15 * 60_000L

        /** Freshness re-evaluated once a second so age labels advance without navigation. */
        const val FRESHNESS_TICK_MS: Long = 1_000L

        /** A pooled session idle longer than this is disconnected (unless a tunnel or shell keeps it alive). */
        const val IDLE_PRUNE_MAX_IDLE_MS: Long = 15 * 60_000L

        /** SERVER_OFFLINE rules fire after this many consecutive failed polls. */
        const val OFFLINE_ALERT_FAILURE_THRESHOLD: Int = 3

        /** Passwordless-sudo probe command: no password is read, no prompt is printed. */
        const val SUDO_PROBE_COMMAND: String = "sudo -n true"

        /** Budget for the `sudo -n true` probe. */
        const val SUDO_PROBE_TIMEOUT_MS: Long = 5_000L

        /** A successful passwordless-sudo probe stays trusted for 10 minutes per server. */
        const val SUDO_PROBE_TTL_MS: Long = 10 * 60_000L

        /** Budget for the `stat` probe and the temp-file cleanup of the privileged save. */
        const val FILE_STAT_TIMEOUT_MS: Long = 5_000L

        private val WHITESPACE_REGEX = Regex("\\s+")

        /** `stat -c %a` output: 1-4 octal digits. */
        private val FILE_MODE_REGEX = Regex("[0-7]{1,4}")
    }
}
