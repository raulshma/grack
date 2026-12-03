package com.raulshma.grack.core.database

import com.raulshma.grack.core.model.ActiveJob
import com.raulshma.grack.core.model.AlertMetric
import com.raulshma.grack.core.model.AlertRule
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.AuditChainVerification
import com.raulshma.grack.core.model.AuditEntry
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.AuthType
import com.raulshma.grack.core.model.CredentialReadinessInput
import com.raulshma.grack.core.model.deriveCredentialReadiness
import com.raulshma.grack.core.model.requiresRepair
import com.raulshma.grack.core.model.MAX_PINNED_NODES
import com.raulshma.grack.core.model.MAX_SAVED_INVENTORY_VIEWS
import com.raulshma.grack.core.model.MAX_SCHEDULE_INTERVAL_MIN
import com.raulshma.grack.core.model.MIN_SCHEDULE_INTERVAL_MIN
import com.raulshma.grack.core.model.TERMINAL_FONT_MAX_SP
import com.raulshma.grack.core.model.TERMINAL_FONT_MIN_SP
import com.raulshma.grack.core.model.CustomProbeDefinition
import com.raulshma.grack.core.model.DashboardProfile
import com.raulshma.grack.core.model.DashboardTile
import com.raulshma.grack.core.model.EncryptedBackupBundle
import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.GlassrackBackupPayload
import com.raulshma.grack.core.model.JobPhase
import com.raulshma.grack.core.model.MetricKind
import com.raulshma.grack.core.model.MetricSnapshot
import com.raulshma.grack.core.model.NodeUpdateConfig
import com.raulshma.grack.core.model.OsCapabilities
import com.raulshma.grack.core.model.PortForwardTunnel
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.Snippet
import com.raulshma.grack.core.model.SshKeyAlgorithm
import com.raulshma.grack.core.model.SshKeyRecord
import com.raulshma.grack.core.model.SudoAuth
import com.raulshma.grack.core.model.TileType
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.UpdateBatchAction
import com.raulshma.grack.core.model.UpdateBatchScheduleCadence
import com.raulshma.grack.core.model.UpdateLogEntry
import com.raulshma.grack.core.model.UpdateLogKind
import com.raulshma.grack.core.model.UpdateLogStatus
import com.raulshma.grack.core.model.UpdatePolicy
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.model.parseScheduleSpec
import com.raulshma.grack.core.model.sudoSecretVaultId
import com.raulshma.grack.core.security.CommandSanitizer
import com.raulshma.grack.core.security.SecureVault
import androidx.room3.withWriteTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** Counts and ID conflicts for one restore preview. Existing rows not in the bundle are retained. */
data class BackupRestoreCounts(
    val servers: Int = 0,
    val dashboards: Int = 0,
    val tiles: Int = 0,
    val snippets: Int = 0,
    val alertRules: Int = 0,
    val sshKeyMetadata: Int = 0,
    val tunnels: Int = 0,
) {
    val total: Int
        get() = servers + dashboards + tiles + snippets + alertRules + sshKeyMetadata + tunnels
}

data class BackupRestoreConflictCounts(
    val servers: Int = 0,
    val dashboards: Int = 0,
    val tiles: Int = 0,
    val snippets: Int = 0,
    val alertRules: Int = 0,
    val sshKeyMetadata: Int = 0,
    val tunnels: Int = 0,
) {
    val total: Int
        get() = servers + dashboards + tiles + snippets + alertRules + sshKeyMetadata + tunnels
}

/**
 * A fully decrypted and validated, memory-only restore plan. Applying it never reparses input or
 * silently repairs invalid values. The payload is deliberately not exposed to UI callers.
 */
class BackupRestorePlan internal constructor(
    val preview: BackupRestorePreview,
    internal val payload: GlassrackBackupPayload,
    internal val preferencesAtPreview: UserPreferences,
)

data class BackupRestorePreview(
    val payloadVersion: Int,
    val exportedAtEpochMs: Long,
    val counts: BackupRestoreCounts,
    val conflicts: BackupRestoreConflictCounts,
    val preferencesChanged: Boolean,
    val excludedMetricSamples: Boolean = true,
    val excludedAuditHistory: Boolean = true,
    val omittedPrivateKeys: Int,
    /** Nodes that need a credential repair after the merge; ids only, never secrets. */
    val repairRequiredServerIds: List<String> = emptyList(),
    /** Nodes whose login password was omitted from the backup by design. */
    val omittedPasswordServerCount: Int = 0,
)

/** A package was readable but unsafe to apply. No database or preference writes have occurred. */
class BackupValidationException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

/**
 * Structured description of the on-screen audit view, used for scope-limited ledger exports
 * and (via [matches]) for the live timeline itself, so what is displayed and what is exported
 * can never diverge. Every present criterion combines with AND: text search across action
 * title, node name, sanitized command, category and trigger source; a category match; a
 * trigger-source match; and a cutoff ([notBeforeEpochMs], entries at or after it). The audit
 * screen's chip row sets exactly one of category/triggerSource today, but the filter itself
 * is fully compositional — neither criterion is dropped when both are present. An optional
 * [outcome] narrows to one real result (e.g. only BLOCKED refusals) without altering the
 * ledger; the audit screen's outcome pills set it. [rangeLabel] is purely descriptive for
 * [describe].
 */
data class AuditExportFilter(
    val searchQuery: String = "",
    val category: AuditCategory? = null,
    val triggerSource: TriggerSource? = null,
    val outcome: AuditOutcome? = null,
    val notBeforeEpochMs: Long? = null,
    val rangeLabel: String? = null,
) {
    fun matches(entry: AuditEntry): Boolean {
        val q = searchQuery.trim().lowercase()
        val categoryMatch = category == null || entry.category == category
        val sourceMatch = triggerSource == null || entry.triggerSource == triggerSource
        val outcomeMatch = outcome == null || entry.outcome == outcome
        val textMatch = q.isEmpty() ||
            entry.actionTitle.lowercase().contains(q) ||
            entry.serverNameSnapshot.lowercase().contains(q) ||
            entry.commandSanitized.lowercase().contains(q) ||
            entry.category.name.lowercase().contains(q) ||
            entry.triggerSource.name.lowercase().contains(q)
        val timeMatch = notBeforeEpochMs == null || entry.timestampEpochMs >= notBeforeEpochMs
        return categoryMatch && sourceMatch && outcomeMatch && textMatch && timeMatch
    }

    /** Plain-language scope for export headers; states exactly what was applied. */
    fun describe(): String = buildList {
        if (searchQuery.isNotBlank()) add("search \"${searchQuery.trim()}\"")
        if (category != null) add("category ${category.name}")
        if (triggerSource != null) add("source ${triggerSource.name}")
        if (outcome != null) add("outcome ${outcome.name}")
        if (notBeforeEpochMs != null) {
            val since = Formatters.formatTimestamp(notBeforeEpochMs)
            add(
                if (rangeLabel.isNullOrBlank()) "events since $since" else "${rangeLabel.trim()} (since $since)",
            )
        }
    }.takeIf { it.isNotEmpty() }?.joinToString("; ") ?: "entire ledger (no filters)"
}

/** Result of applying an [AuditExportFilter] to the ledger. */
private data class AuditExportSelection(
    val inScope: List<AuditEntry>,
    val scanned: Int,
)

/**
 * Thrown by the scope-limited exporters when no ledger entry matches the requested scope.
 * An empty export would read as "nothing happened" during incident review, so it is never
 * written; callers surface the refusal to the admin instead.
 */
class EmptyAuditExportException(message: String) : IllegalStateException(message)

/**
 * What a scope-limited audit export wrote, together with the exact counts its headers state —
 * so export feedback can report what the file actually holds instead of a UI snapshot that
 * may have drifted by the time the write completes.
 */
data class AuditExportResult(
    val content: String,
    /** Ledger entries inside the filter scope: the payload's event count. */
    val inScopeEventCount: Int,
    /** Ledger entries the scope was applied to ("N of M events in scope"). */
    val scannedEventCount: Int,
)

/**
 * Hard row cap for one Node-metric-history query ([GlassrackRepository.metricsHistoryByServer]):
 * when more in-range samples exist, the newest ones win (the chart's left edge is the first to
 * slide off, never the live right edge). Covers the full 24 h `metric_samples` retention window
 * at poll cadences of ~35 s or slower; faster cadences keep the newest slice. Callers further
 * downsample before rendering.
 */
const val MetricHistoryQueryCap = 2500

class GlassrackRepository(
    private val db: GlassrackDatabase,
    private val vault: SecureVault,
    private val preferencesStore: PreferencesStore,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
    private val auditMutex = Mutex()
    private val hasher = AuditChainHasher(vault)

    private val _activeJobs = MutableStateFlow<List<ActiveJob>>(emptyList())
    val activeJobs: StateFlow<List<ActiveJob>> = _activeJobs.asStateFlow()

    /** In-flight update/scan logs streamed chunk-by-chunk before final Room persistence. */
    private val _liveUpdateLogs = MutableStateFlow<Map<String, UpdateLogEntry>>(emptyMap())

    /** Live + persisted complete logs for update scans, applies, and batch runs (newest first). */
    val updateLogs: Flow<List<UpdateLogEntry>> = combine(
        _liveUpdateLogs,
        db.updateLogDao().observeRecent(MAX_PERSISTED_UPDATE_LOGS),
    ) { live, persisted ->
        val merged = LinkedHashMap<String, UpdateLogEntry>()
        live.values.forEach { merged[it.id] = it }
        persisted.forEach { entity ->
            if (entity.id !in merged) merged[entity.id] = entity.toDomain()
        }
        merged.values.sortedByDescending { it.startedEpochMs }
    }

    val preferences: Flow<UserPreferences> = preferencesStore.preferences
    val preferencesReadIssue: StateFlow<PreferencesReadIssue?> = preferencesStore.readIssue

    /** Explicit recovery after the UI diagnoses unreadable preference JSON. */
    suspend fun recoverPreferencesWithDefaults() {
        preferencesStore.recoverWithDefaults()
    }

    val servers: Flow<List<Server>> = db.serverDao().observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val sshKeys: Flow<List<SshKeyRecord>> = db.sshKeyDao().observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val dashboards: Flow<List<DashboardProfile>> = db.dashboardDao().observeDashboards().map { list ->
        list.map { DashboardProfile(id = it.id, title = it.title, sortOrder = it.sortOrder) }
    }

    val dashboardTiles: Flow<List<DashboardTile>> = db.dashboardDao().observeAllTiles().map { list ->
        list.map { it.toDomain() }
    }

    val auditEntries: Flow<List<AuditEntry>> = db.auditDao().observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val snippets: Flow<List<Snippet>> = db.snippetDao().observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val alertRules: Flow<List<AlertRule>> = db.alertRuleDao().observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val tunnels: Flow<List<PortForwardTunnel>> = db.tunnelDao().observeAll().map { list ->
        list.map {
            PortForwardTunnel(
                id = it.id,
                serverId = it.serverId,
                label = it.label,
                localPort = it.localPort,
                remoteHost = it.remoteHost,
                remotePort = it.remotePort,
            )
        }
    }

    val recentMetricsByServer: Flow<Map<String, List<MetricSnapshot>>> =
        db.metricSampleDao().observeRecentSamples().map { entities ->
            entities
                .mapNotNull { entity ->
                    runCatching { json.decodeFromString<MetricSnapshot>(entity.payloadJson) }.getOrNull()
                }
                .groupBy { it.serverId }
                .mapValues { (_, items) -> items.sortedBy { it.timestampEpochMs }.takeLast(40) }
        }

    suspend fun ensureSeeded() {
        if (db.dashboardDao().getDashboardsOnce().isEmpty()) {
            db.dashboardDao().upsertDashboard(
                DashboardProfileEntity(
                    id = "dash-main",
                    title = "Main Rack",
                    sortOrder = 0,
                ),
            )
        }
    }

    suspend fun getServersOnce(): List<Server> = db.serverDao().getAllOnce().map { it.toDomain() }

    suspend fun getServerById(id: String): Server? = db.serverDao().getById(id)?.toDomain()

    suspend fun upsertServer(server: Server) {
        db.serverDao().upsert(server.toEntity())
    }

    suspend fun deleteServer(serverId: String) {
        val existing = db.serverDao().getById(serverId)
        if (existing?.credentialVaultId != null) {
            vault.deleteSecret(existing.credentialVaultId)
        }
        // Cascade: a dedicated sudo password must not outlive its node either.
        vault.deleteSecret(sudoSecretVaultId(serverId))
        // Cascade: the node's port-forward tunnels must not outlive it.
        db.tunnelDao().deleteForServer(serverId)
        db.serverDao().deleteById(serverId)
    }

    suspend fun updateHostFingerprint(serverId: String, fingerprintSha256: String) {
        val existing = db.serverDao().getById(serverId) ?: return
        db.serverDao().upsert(existing.copy(hostKeyFingerprint = fingerprintSha256))
    }

    /**
     * Known-hosts manager (Phase 8): clears the node's trusted fingerprint so the next
     * connect re-runs the TOFU host-key verification — the challenge dialog re-arms.
     * Like [updateHostFingerprint] this rewrites only the fingerprint column, never the
     * rest of the row. Missing nodes are a no-op.
     */
    suspend fun clearHostKeyFingerprint(serverId: String) {
        val existing = db.serverDao().getById(serverId) ?: return
        db.serverDao().upsert(existing.copy(hostKeyFingerprint = null))
    }

    /**
     * Persists (or clears) only the node's Phase-3B update report, without rewriting the
     * rest of the row — a scan that lands while capabilities were re-probed must not
     * clobber either column.
     */
    suspend fun updateUpdateReport(serverId: String, updateReportJson: String?) {
        val existing = db.serverDao().getById(serverId) ?: return
        db.serverDao().upsert(existing.copy(updateReportJson = updateReportJson))
    }

    suspend fun saveSshKey(record: SshKeyRecord, privateKeyPem: String, passphrase: String?) {
        vault.putSecret(record.privateKeyVaultRef, privateKeyPem)
        if (!passphrase.isNullOrEmpty()) {
            vault.putSecret("${record.privateKeyVaultRef}_pass", passphrase)
        }
        db.sshKeyDao().upsert(record.toEntity())
    }

    suspend fun deleteSshKey(keyId: String) {
        val existing = db.sshKeyDao().getById(keyId)
        if (existing != null) {
            vault.deleteSecret(existing.privateKeyVaultRef)
            vault.deleteSecret("${existing.privateKeyVaultRef}_pass")
        }
        db.sshKeyDao().deleteById(keyId)
    }

    suspend fun getSshKeyById(keyId: String): SshKeyRecord? = db.sshKeyDao().getById(keyId)?.toDomain()

    suspend fun upsertDashboard(profile: DashboardProfile) {
        db.dashboardDao().upsertDashboard(
            DashboardProfileEntity(profile.id, profile.title, profile.sortOrder),
        )
    }

    suspend fun deleteDashboard(dashboardId: String) {
        db.dashboardDao().deleteTilesForDashboard(dashboardId)
        db.dashboardDao().deleteDashboard(dashboardId)
    }

    suspend fun upsertTile(tile: DashboardTile) {
        db.dashboardDao().upsertTile(tile.toEntity())
    }

    suspend fun reorderTiles(tiles: List<DashboardTile>) {
        val reindexed = tiles.mapIndexed { idx, tile -> tile.copy(positionIndex = idx).toEntity() }
        db.dashboardDao().upsertTiles(reindexed)
    }

    suspend fun deleteTile(tileId: String) {
        db.dashboardDao().deleteTile(tileId)
    }

    suspend fun recordMetricSnapshot(snapshot: MetricSnapshot) {
        db.metricSampleDao().insert(
            MetricSampleEntity(
                serverId = snapshot.serverId,
                timestampEpochMs = snapshot.timestampEpochMs,
                cpuPct = snapshot.cpuPct,
                memUsedBytes = snapshot.memUsedBytes,
                memTotalBytes = snapshot.memTotalBytes,
                netRxBps = snapshot.netRxBps,
                netTxBps = snapshot.netTxBps,
                tempC = snapshot.tempC,
                load1m = snapshot.load1m,
                runningContainers = snapshot.runningContainers,
                totalContainers = snapshot.totalContainers,
                payloadJson = json.encodeToString(snapshot),
            ),
        )
        // Keep rolling 24h window
        val cutoff = snapshot.timestampEpochMs - 24L * 60L * 60L * 1000L
        db.metricSampleDao().pruneOlderThan(cutoff)
    }

    suspend fun getRecentMetrics(serverId: String, limit: Int = 40): List<MetricSnapshot> {
        return db.metricSampleDao().getRecentForServer(serverId, limit)
            .mapNotNull { runCatching { json.decodeFromString<MetricSnapshot>(it.payloadJson) }.getOrNull() }
            .sortedBy { it.timestampEpochMs }
    }

    /**
     * Live metric history for one Node: in-range samples ascending by timestamp, re-emitted
     * whenever a new sample lands, capped at [MetricHistoryQueryCap] newest rows. Maps straight
     * from the entity columns instead of decoding `payloadJson` — the pretty-printed payloads
     * are a few KB each, and this flow re-emits on every poll (5 s by default), so chart
     * refreshes stay cheap and allocation-light.
     */
    fun metricsHistoryByServer(serverId: String, sinceEpochMs: Long): Flow<List<MetricSnapshot>> =
        db.metricSampleDao().observeHistoryForServer(serverId, sinceEpochMs, MetricHistoryQueryCap)
            .map { entities -> entities.map { it.toMetricSnapshot() } }

    /** Column-derived reconstruction used when the pretty-printed payload is absent/corrupt. */
    private fun MetricSampleEntity.toMetricSnapshot(): MetricSnapshot = MetricSnapshot(
        serverId = serverId,
        timestampEpochMs = timestampEpochMs,
        cpuPct = cpuPct,
        memUsedBytes = memUsedBytes,
        memTotalBytes = memTotalBytes,
        netRxBps = netRxBps,
        netTxBps = netTxBps,
        tempC = tempC,
        load1m = load1m,
        runningContainers = runningContainers,
        totalContainers = totalContainers,
    )

    suspend fun recordAudit(
        timestampEpochMs: Long,
        serverId: String?,
        serverNameSnapshot: String,
        category: AuditCategory,
        actionTitle: String,
        rawCommand: String,
        triggerSource: TriggerSource,
        outcome: AuditOutcome,
        exitCode: Int? = null,
        durationMs: Long = 0L,
        outputSnippet: String = "",
    ): AuditEntry = auditMutex.withLock {
        val latest = db.auditDao().getLatest()
        val prevHash = latest?.entryHash ?: AuditChainHasher.GENESIS_HASH
        val id = generateId("aud")
        val sanitized = CommandSanitizer.sanitize(rawCommand)
        val cleanOutput = CommandSanitizer.sanitize(outputSnippet).take(1500)
        val draft = AuditEntry(
            id = id,
            timestampEpochMs = timestampEpochMs,
            serverId = serverId,
            serverNameSnapshot = serverNameSnapshot,
            category = category,
            actionTitle = actionTitle,
            commandSanitized = sanitized,
            triggerSource = triggerSource,
            outcome = outcome,
            exitCode = exitCode,
            durationMs = durationMs,
            outputSnippet = cleanOutput,
            prevHash = prevHash,
        )
        val entryHash = hasher.computeEntryHash(draft, prevHash)
        val finalized = draft.copy(entryHash = entryHash)
        db.auditDao().insert(finalized.toEntity())
        finalized
    }

    suspend fun verifyAuditChain(): AuditChainVerification {
        val chronological = db.auditDao().getAllChronological().map { it.toDomain() }
        return hasher.verifyChain(chronological)
    }

    /** Prunes audit entries older than [retentionDays] and re-anchors remaining chain links if any were removed. */
    suspend fun pruneAuditLogs(retentionDays: Int): Int = auditMutex.withLock {
        val safeDays = retentionDays.coerceAtLeast(1)
        val cutoff = currentTimeEpochMs() - safeDays.toLong() * 86_400_000L
        val before = db.auditDao().getAllChronological()
        db.auditDao().pruneOlderThan(cutoff)
        val remaining = db.auditDao().getAllChronological().map { it.toDomain() }
        val removedCount = (before.size - remaining.size).coerceAtLeast(0)
        if (removedCount > 0 && remaining.isNotEmpty()) {
            var prevHash = AuditChainHasher.GENESIS_HASH
            for (entry in remaining) {
                val newHash = hasher.computeEntryHash(entry, prevHash)
                if (entry.prevHash != prevHash || entry.entryHash != newHash) {
                    db.auditDao().updateHashes(entry.id, prevHash, newHash)
                }
                prevHash = newHash
            }
        }
        removedCount
    }

    suspend fun exportAuditAsJson(): String {
        val entries = db.auditDao().getAllChronological().map { it.toDomain() }
        return json.encodeToString(entries)
    }

    /**
     * Scope-limited JSON export. Same entry-array shape as the full-ledger export; the applied
     * scope is carried by the filename marker chosen by the caller ("…-filtered"). Refuses to
     * produce an empty file by throwing [EmptyAuditExportException].
     */
    suspend fun exportAuditAsJson(filter: AuditExportFilter): AuditExportResult {
        val selection = selectForExport(filter)
        return AuditExportResult(
            content = json.encodeToString(selection.inScope),
            inScopeEventCount = selection.inScope.size,
            scannedEventCount = selection.scanned,
        )
    }

    suspend fun exportAuditAsCsv(): String {
        val entries = db.auditDao().getAllChronological().map { it.toDomain() }
        return buildString {
            appendLine("id,timestampEpochMs,server,category,action,command,source,outcome,exitCode,durationMs,entryHash")
            entries.forEach { e ->
                appendLine(csvRow(e))
            }
        }
    }

    /**
     * Scope-limited CSV export: states the applied filter scope in a leading comment line so an
     * incident reviewer can tell a partial export from the full ledger. Refuses to produce an
     * empty file by throwing [EmptyAuditExportException].
     */
    suspend fun exportAuditAsCsv(filter: AuditExportFilter): AuditExportResult {
        val selection = selectForExport(filter)
        val content = buildString {
            appendLine(
                "# GRack audit ledger (filtered): ${filter.describe()}; " +
                    "${selection.inScope.size} of ${selection.scanned} events in scope.",
            )
            appendLine("id,timestampEpochMs,server,category,action,command,source,outcome,exitCode,durationMs,entryHash")
            selection.inScope.forEach { e ->
                appendLine(csvRow(e))
            }
        }
        return AuditExportResult(
            content = content,
            inScopeEventCount = selection.inScope.size,
            scannedEventCount = selection.scanned,
        )
    }

    suspend fun exportAuditAsMarkdown(): String {
        val entries = db.auditDao().getAllChronological().map { it.toDomain() }.reversed()
        return buildString {
            appendLine("# GRack Audit Ledger")
            appendLine()
            entries.forEach { e ->
                appendMarkdownEntry(e)
            }
        }
    }

    /**
     * Scope-limited Markdown export: states the applied filter scope in the document header so
     * a partial export can never be mistaken for the full ledger. Refuses to produce an empty
     * file by throwing [EmptyAuditExportException].
     */
    suspend fun exportAuditAsMarkdown(filter: AuditExportFilter): AuditExportResult {
        val selection = selectForExport(filter)
        val content = buildString {
            appendLine("# GRack Audit Ledger — Filtered View")
            appendLine()
            appendLine(
                "> Scope: ${filter.describe()}; ${selection.inScope.size} of ${selection.scanned} events in scope.",
            )
            appendLine()
            // Newest first, matching the full-ledger Markdown export.
            selection.inScope.asReversed().forEach { e ->
                appendMarkdownEntry(e)
            }
        }
        return AuditExportResult(
            content = content,
            inScopeEventCount = selection.inScope.size,
            scannedEventCount = selection.scanned,
        )
    }

    /** Applies the scope to the whole chronologically-ordered ledger; refuses an empty result. */
    private suspend fun selectForExport(filter: AuditExportFilter): AuditExportSelection {
        val all = db.auditDao().getAllChronological().map { it.toDomain() }
        val inScope = all.filter { filter.matches(it) }
        if (inScope.isEmpty()) {
            throw EmptyAuditExportException(
                "The filtered audit view is empty (${filter.describe()}); refusing to export an empty ledger.",
            )
        }
        return AuditExportSelection(inScope = inScope, scanned = all.size)
    }

    private fun csvRow(e: AuditEntry): String {
        fun csv(s: String): String = "\"${s.replace("\"", "\"\"")}\""
        return listOf(
            csv(e.id),
            e.timestampEpochMs.toString(),
            csv(e.serverNameSnapshot),
            e.category.name,
            csv(e.actionTitle),
            csv(e.commandSanitized),
            e.triggerSource.name,
            e.outcome.name,
            e.exitCode?.toString().orEmpty(),
            e.durationMs.toString(),
            csv(e.entryHash),
        ).joinToString(",")
    }

    private fun StringBuilder.appendMarkdownEntry(e: AuditEntry) {
        appendLine("- **${e.actionTitle}** (`${e.outcome.name}`) on `${e.serverNameSnapshot}` via `${e.triggerSource.name}`")
        appendLine("  - Command: `${e.commandSanitized}` | Exit: `${e.exitCode ?: "—"}` | Duration: `${e.durationMs}ms`")
        if (e.outputSnippet.isNotBlank()) {
            appendLine("  - Output: `${e.outputSnippet.replace("\n", " ")}`")
        }
    }

    suspend fun upsertSnippet(snippet: Snippet) {
        db.snippetDao().upsert(snippet.toEntity())
    }

    suspend fun getSnippetById(id: String): Snippet? = db.snippetDao().getById(id)?.toDomain()

    /**
     * Persists (or clears) only a snippet's last-scheduled-run columns, without rewriting
     * the rest of the row — a scheduled run landing while the user edits the snippet must
     * not clobber the command or schedule (mirrors [updateUpdateReport]).
     */
    suspend fun updateSnippetLastRun(id: String, lastRunEpochMs: Long?, lastRunStatus: String?) {
        val existing = db.snippetDao().getById(id) ?: return
        db.snippetDao().upsert(
            existing.copy(lastRunEpochMs = lastRunEpochMs, lastRunStatus = lastRunStatus),
        )
    }

    suspend fun deleteSnippet(id: String) {
        db.snippetDao().deleteById(id)
    }

    suspend fun upsertAlertRule(rule: AlertRule) {
        db.alertRuleDao().upsert(rule.toEntity())
    }

    suspend fun deleteAlertRule(id: String) {
        db.alertRuleDao().deleteById(id)
    }

    suspend fun upsertTunnel(tunnel: PortForwardTunnel) {
        db.tunnelDao().upsert(
            TunnelEntity(
                id = tunnel.id,
                serverId = tunnel.serverId,
                label = tunnel.label,
                localPort = tunnel.localPort,
                remoteHost = tunnel.remoteHost,
                remotePort = tunnel.remotePort,
            ),
        )
    }

    suspend fun deleteTunnel(id: String) {
        db.tunnelDao().deleteById(id)
    }

    suspend fun updatePreferences(transform: (UserPreferences) -> UserPreferences) {
        preferencesStore.update(transform)
    }

    suspend fun exportEncryptedBackup(passphrase: String, nowEpochMs: Long): String {
        val payload = GlassrackBackupPayload(
            exportedAtEpochMs = nowEpochMs,
            servers = db.serverDao().getAllOnce().map { it.toDomain() },
            dashboards = db.dashboardDao().getDashboardsOnce().map {
                DashboardProfile(it.id, it.title, it.sortOrder)
            },
            tiles = db.dashboardDao().getAllTilesOnce().map { it.toDomain() },
            snippets = db.snippetDao().getAllOnce().map { it.toDomain() },
            alertRules = db.alertRuleDao().getAllOnce().map { it.toDomain() },
            preferences = preferencesStore.current(),
            sshKeyMetadata = db.sshKeyDao().getAllOnce().map { it.toDomain() },
            tunnels = db.tunnelDao().getAllOnce().map { tunnel ->
                PortForwardTunnel(
                    id = tunnel.id,
                    serverId = tunnel.serverId,
                    label = tunnel.label,
                    localPort = tunnel.localPort,
                    remoteHost = tunnel.remoteHost,
                    remotePort = tunnel.remotePort,
                )
            },
        )
        val bundle = vault.encryptBackup(json.encodeToString(payload), passphrase)
        return json.encodeToString(bundle)
    }

    /**
     * Decrypts and validates a bundle without writing anything. The returned plan is the only
     * input accepted by [applyEncryptedBackupRestore], so UI must show its preview and obtain
     * explicit confirmation before apply. Unknown JSON keys remain tolerated for compatibility.
     */
    suspend fun previewEncryptedBackupRestore(bundleJson: String, passphrase: String): BackupRestorePlan {
        val bundle = try {
            json.decodeFromString<EncryptedBackupBundle>(bundleJson)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw BackupValidationException("Malformed backup envelope: expected an encrypted GRack bundle.")
        }
        if (bundle.formatVersion != 1) {
            throw BackupValidationException("Unsupported encrypted backup format ${bundle.formatVersion}.")
        }
        val plain = try {
            vault.decryptBackup(bundle, passphrase)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw BackupValidationException("Unable to decrypt backup. Check the passphrase and bundle integrity.")
        }
        val payload = try {
            json.decodeFromString<GlassrackBackupPayload>(plain)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw BackupValidationException("Malformed backup payload: required fields are missing or invalid.")
        }
        validateBackupPayload(payload)

        val currentServers = db.serverDao().getAllOnce()
        val currentDashboards = db.dashboardDao().getDashboardsOnce()
        val currentTiles = db.dashboardDao().getAllTilesOnce()
        val currentSnippets = db.snippetDao().getAllOnce()
        val currentRules = db.alertRuleDao().getAllOnce()
        val currentKeys = db.sshKeyDao().getAllOnce()
        val currentTunnels = db.tunnelDao().getAllOnce()
        validateBackupReferences(
            payload = payload,
            serverIds = currentServers.mapTo(mutableSetOf()) { it.id },
            dashboardIds = currentDashboards.mapTo(mutableSetOf()) { it.id },
            keyIds = currentKeys.mapTo(mutableSetOf()) { it.id },
        )
        val currentPreferences = preferencesStore.current()
        // Merge restore metadata with credentials already on this device. Only presence is
        // queried; no secret value is read, decoded or exposed in the preview.
        val repairedIds = mutableListOf<String>()
        payload.servers.forEach { server ->
            val key = payload.sshKeyMetadata.firstOrNull { it.id == server.sshKeyId }
            val keyRef = key?.privateKeyVaultRef
            val readiness = deriveCredentialReadiness(
                CredentialReadinessInput(
                    authType = server.authType,
                    sshKeyId = server.sshKeyId,
                    keyRecordPresent = server.sshKeyId == null || key != null,
                    privateKeyPresent = keyRef?.let { vault.containsSecret(it) } ?: true,
                    keyHasPassphrase = key?.hasPassphrase ?: false,
                    passphrasePresent = keyRef?.let { vault.containsSecret("${it}_pass") } ?: false,
                    loginPasswordPresent = server.credentialVaultId?.let { vault.containsSecret(it) } ?: false,
                    sudoAuth = server.sudoAuth,
                    sudoPasswordPresent = vault.containsSecret(sudoSecretVaultId(server.id)),
                ),
            )
            if (readiness.requiresRepair()) repairedIds += server.id
        }
        val omittedPasswords = payload.servers.count { it.authType == AuthType.PASSWORD }
        val conflicts = BackupRestoreConflictCounts(
            servers = payload.servers.count { item -> currentServers.any { it.id == item.id } },
            dashboards = payload.dashboards.count { item -> currentDashboards.any { it.id == item.id } },
            tiles = payload.tiles.count { item -> currentTiles.any { it.id == item.id } },
            snippets = payload.snippets.count { item -> currentSnippets.any { it.id == item.id } },
            alertRules = payload.alertRules.count { item -> currentRules.any { it.id == item.id } },
            sshKeyMetadata = payload.sshKeyMetadata.count { item -> currentKeys.any { it.id == item.id } },
            tunnels = payload.tunnels.count { item -> currentTunnels.any { it.id == item.id } },
        )
        val preview = BackupRestorePreview(
            payloadVersion = payload.version,
            exportedAtEpochMs = payload.exportedAtEpochMs,
            counts = BackupRestoreCounts(
                servers = payload.servers.size,
                dashboards = payload.dashboards.size,
                tiles = payload.tiles.size,
                snippets = payload.snippets.size,
                alertRules = payload.alertRules.size,
                sshKeyMetadata = payload.sshKeyMetadata.size,
                tunnels = payload.tunnels.size,
            ),
            conflicts = conflicts,
            preferencesChanged = payload.preferences != currentPreferences,
            excludedMetricSamples = true,
            excludedAuditHistory = true,
            omittedPrivateKeys = payload.sshKeyMetadata.size,
            repairRequiredServerIds = repairedIds,
            omittedPasswordServerCount = omittedPasswords,
        )
        return BackupRestorePlan(preview, payload, currentPreferences)
    }

    /**
     * Applies exactly the validated snapshot that the user previewed. All Room writes share one
     * transaction. DataStore cannot join that transaction, so preference replacement is attempted
     * last inside the Room block: a preference-write failure rolls the Room writes back too.
     */
    suspend fun applyEncryptedBackupRestore(plan: BackupRestorePlan) {
        validateBackupPayload(plan.payload)
        val currentPreferences = preferencesStore.current()
        if (currentPreferences != plan.preferencesAtPreview) {
            throw BackupValidationException("Preferences changed after the preview. Preview the backup again.")
        }
        db.withWriteTransaction {
            validateBackupReferences(
                payload = plan.payload,
                serverIds = db.serverDao().getAllOnce().mapTo(mutableSetOf()) { it.id },
                dashboardIds = db.dashboardDao().getDashboardsOnce().mapTo(mutableSetOf()) { it.id },
                keyIds = db.sshKeyDao().getAllOnce().mapTo(mutableSetOf()) { it.id },
            )
            val conflicts = currentConflictCounts(plan.payload)
            if (conflicts != plan.preview.conflicts) {
                throw BackupValidationException("Backed-up data changed after the preview. Preview the backup again.")
            }
            db.serverDao().upsertAll(plan.payload.servers.map { it.toEntity() })
            db.dashboardDao().upsertDashboards(
                plan.payload.dashboards.map { DashboardProfileEntity(it.id, it.title, it.sortOrder) },
            )
            db.dashboardDao().upsertTiles(plan.payload.tiles.map { it.toEntity() })
            db.snippetDao().upsertAll(plan.payload.snippets.map { it.toEntity() })
            db.alertRuleDao().upsertAll(plan.payload.alertRules.map { it.toEntity() })
            // v1 payloads have no tunnels; empty is the default, so both versions restore.
            db.tunnelDao().upsertAll(
                plan.payload.tunnels.map { tunnel ->
                    TunnelEntity(
                        id = tunnel.id,
                        serverId = tunnel.serverId,
                        label = tunnel.label,
                        localPort = tunnel.localPort,
                        remoteHost = tunnel.remoteHost,
                        remotePort = tunnel.remotePort,
                    )
                },
            )
            // Restore metadata/references only. Private keys and their passphrases never leave
            // the source vault and must be imported again on a fresh device.
            db.sshKeyDao().upsertAll(plan.payload.sshKeyMetadata.map { it.toEntity() })
            preferencesStore.update { current ->
                if (current != plan.preferencesAtPreview) {
                    throw BackupValidationException("Preferences changed after the preview. Preview the backup again.")
                }
                plan.payload.preferences
            }
        }
    }

    private suspend fun currentConflictCounts(payload: GlassrackBackupPayload): BackupRestoreConflictCounts {
        fun conflicts(incoming: List<String>, current: List<String>): Int =
            incoming.count { id -> id in current }
        return BackupRestoreConflictCounts(
            servers = conflicts(payload.servers.map { it.id }, db.serverDao().getAllOnce().map { it.id }),
            dashboards = conflicts(payload.dashboards.map { it.id }, db.dashboardDao().getDashboardsOnce().map { it.id }),
            tiles = conflicts(payload.tiles.map { it.id }, db.dashboardDao().getAllTilesOnce().map { it.id }),
            snippets = conflicts(payload.snippets.map { it.id }, db.snippetDao().getAllOnce().map { it.id }),
            alertRules = conflicts(payload.alertRules.map { it.id }, db.alertRuleDao().getAllOnce().map { it.id }),
            sshKeyMetadata = conflicts(payload.sshKeyMetadata.map { it.id }, db.sshKeyDao().getAllOnce().map { it.id }),
            tunnels = conflicts(payload.tunnels.map { it.id }, db.tunnelDao().getAllOnce().map { it.id }),
        )
    }

    private fun validateBackupPayload(payload: GlassrackBackupPayload) {
        if (payload.version !in 1..GlassrackBackupPayload.BACKUP_FORMAT_VERSION) {
            throw BackupValidationException("Unsupported backup payload version ${payload.version}.")
        }
        if (payload.exportedAtEpochMs < 0L) {
            throw BackupValidationException("Backup export timestamp is invalid.")
        }
        payload.servers.forEach { server ->
            if (server.id.isBlank() || server.name.isBlank() || server.primaryHost.isBlank() || server.username.isBlank()) {
                throw BackupValidationException("A server is missing its ID, name, host, or username.")
            }
            if (server.port !in 1..65535 || server.pollIntervalSec !in 1..86_400) {
                throw BackupValidationException("Server '${server.name}' has an invalid port or poll interval.")
            }
        }
        payload.dashboards.forEach { dashboard ->
            if (dashboard.id.isBlank() || dashboard.title.isBlank()) {
                throw BackupValidationException("A dashboard is missing its ID or title.")
            }
        }
        payload.tiles.forEach { tile ->
            if (tile.id.isBlank() || tile.dashboardId.isBlank() || tile.spanX <= 0 || tile.spanY <= 0) {
                throw BackupValidationException("A dashboard tile has an invalid ID, dashboard, or span.")
            }
        }
        payload.snippets.forEach { snippet ->
            if (snippet.id.isBlank() || snippet.name.isBlank() || snippet.commandTemplate.isBlank()) {
                throw BackupValidationException("A runbook is missing its ID, name, or command.")
            }
            val schedule = parseScheduleSpec(snippet.scheduleSpec)
            if (!snippet.scheduleSpec.isNullOrBlank() && schedule == null) {
                throw BackupValidationException("Runbook '${snippet.name}' has an invalid schedule.")
            }
            if (schedule != null && snippet.requiresConfirmation) {
                throw BackupValidationException(
                    "Runbook '${snippet.name}' requires confirmation and cannot run unattended on a schedule.",
                )
            }
        }
        payload.alertRules.forEach { rule ->
            if (rule.id.isBlank() || rule.name.isBlank() || !rule.threshold.isFinite()) {
                throw BackupValidationException("An alert rule has an invalid ID, name, or threshold.")
            }
            val validThreshold = when (rule.metric) {
                AlertMetric.CPU_PCT, AlertMetric.RAM_PCT, AlertMetric.DISK_PCT -> rule.threshold in 0f..100f
                AlertMetric.TEMP_C -> rule.threshold in -100f..200f
                AlertMetric.SERVER_OFFLINE -> rule.threshold in 1f..100f
            }
            if (!validThreshold) {
                throw BackupValidationException("Alert rule '${rule.name}' has an out-of-range threshold.")
            }
        }
        payload.sshKeyMetadata.forEach { key ->
            if (key.id.isBlank() || key.alias.isBlank() || key.publicKeyOpenSsh.isBlank() ||
                key.fingerprintSha256.isBlank() || key.privateKeyVaultRef.isBlank() || key.createdAtEpochMs < 0L
            ) {
                throw BackupValidationException("SSH key metadata is incomplete.")
            }
        }
        payload.tunnels.forEach { tunnel ->
            if (tunnel.id.isBlank() || tunnel.serverId.isBlank() || tunnel.label.isBlank() || tunnel.remoteHost.isBlank() ||
                tunnel.localPort !in 1..65535 || tunnel.remotePort !in 1..65535
            ) {
                throw BackupValidationException("A port-forward tunnel has invalid fields.")
            }
        }
        listOf(
            "servers" to payload.servers.map { it.id },
            "dashboards" to payload.dashboards.map { it.id },
            "tiles" to payload.tiles.map { it.id },
            "runbooks" to payload.snippets.map { it.id },
            "alert rules" to payload.alertRules.map { it.id },
            "SSH keys" to payload.sshKeyMetadata.map { it.id },
            "tunnels" to payload.tunnels.map { it.id },
        ).forEach { (label, ids) ->
            if (ids.distinct().size != ids.size) {
                throw BackupValidationException("Backup contains duplicate $label IDs.")
            }
        }
        val prefs = payload.preferences
        if (prefs.globalPollIntervalSec !in 1..86_400 || prefs.auditRetentionDays < 1 ||
            !prefs.terminalAppearance.fontSizeSp.isFinite() ||
            prefs.terminalAppearance.fontSizeSp !in TERMINAL_FONT_MIN_SP..TERMINAL_FONT_MAX_SP ||
            prefs.terminalAppearance.scrollbackLines !in 200..1000 ||
            prefs.savedInventoryViews.size > MAX_SAVED_INVENTORY_VIEWS ||
            prefs.savedInventoryViews.any { it.id.isBlank() || it.name.isBlank() || it.name.length > 80 } ||
            prefs.savedInventoryViews.distinctBy { it.id }.size != prefs.savedInventoryViews.size ||
            prefs.pinnedServerIds.size > MAX_PINNED_NODES ||
            prefs.pinnedServerIds.any { it.isBlank() } ||
            prefs.nodeUpdateConfigs.keys.any { it.isBlank() } ||
            prefs.updateBatchActions.any { batch ->
                val sched = batch.schedule
                batch.id.isBlank() || batch.name.isBlank() || batch.name.length > 80 ||
                    batch.maxConcurrency !in 1..8 ||
                    (sched != null && (
                        sched.intervalMinutes !in MIN_SCHEDULE_INTERVAL_MIN..MAX_SCHEDULE_INTERVAL_MIN ||
                            sched.hourOfDay !in 0..23 ||
                            sched.minuteOfHour !in 0..59 ||
                            sched.weekdayIso !in 1..7
                        ))
            } ||
            prefs.updateBatchActions.distinctBy { it.id }.size != prefs.updateBatchActions.size
        ) {
            throw BackupValidationException("Backup preferences contain out-of-range values.")
        }
    }

    private fun validateBackupReferences(
        payload: GlassrackBackupPayload,
        serverIds: Set<String>,
        dashboardIds: Set<String>,
        keyIds: Set<String>,
    ) {
        val validServerIds = serverIds + payload.servers.map { it.id }
        val validDashboardIds = dashboardIds + payload.dashboards.map { it.id }
        val validKeyIds = keyIds + payload.sshKeyMetadata.map { it.id }
        payload.servers.forEach { server ->
            listOfNotNull(server.jumpHostServerId, server.wolRelayServerId).forEach { reference ->
                if (reference.isNotBlank() && reference !in validServerIds) {
                    throw BackupValidationException("Server '${server.name}' references a missing node.")
                }
            }
            server.sshKeyId?.takeIf { it.isNotBlank() }?.let { reference ->
                if (reference !in validKeyIds) {
                    throw BackupValidationException("Server '${server.name}' references missing SSH key metadata.")
                }
            }
        }
        payload.tiles.forEach { tile ->
            if (tile.dashboardId !in validDashboardIds) {
                throw BackupValidationException("Tile '${tile.id}' references a missing dashboard.")
            }
            tile.serverId?.takeIf { it.isNotBlank() }?.let { reference ->
                if (reference !in validServerIds) {
                    throw BackupValidationException("Tile '${tile.id}' references a missing node.")
                }
            }
        }
        payload.alertRules.forEach { rule ->
            rule.serverId?.takeIf { it.isNotBlank() }?.let { reference ->
                if (reference !in validServerIds) {
                    throw BackupValidationException("Alert rule '${rule.name}' references a missing node.")
                }
            }
        }
        payload.tunnels.forEach { tunnel ->
            if (tunnel.serverId !in validServerIds) {
                throw BackupValidationException("Tunnel '${tunnel.label}' references a missing node.")
            }
        }
    }

    fun startJob(
        serverId: String,
        serverName: String,
        title: String,
        commandPreview: String,
        startedEpochMs: Long,
    ): String {
        val jobId = generateId("job")
        val job = ActiveJob(
            id = jobId,
            serverId = serverId,
            serverName = serverName,
            title = title,
            commandPreview = CommandSanitizer.sanitize(commandPreview),
            phase = JobPhase.RUNNING,
            startedEpochMs = startedEpochMs,
        )
        _activeJobs.update { current -> (listOf(job) + current).take(25) }
        return jobId
    }

    fun appendJobOutput(jobId: String, chunk: String, elapsedMs: Long) {
        val sanitized = CommandSanitizer.sanitize(chunk)
        _activeJobs.update { list ->
            list.map { job ->
                if (job.id == jobId) {
                    val combined = (job.liveOutput + sanitized).takeLast(6000)
                    job.copy(liveOutput = combined, elapsedMs = elapsedMs)
                } else {
                    job
                }
            }
        }
    }

    fun finishJob(jobId: String, phase: JobPhase, exitCode: Int?, durationMs: Long, outputTail: String? = null) {
        _activeJobs.update { list ->
            list.map { job ->
                if (job.id == jobId) {
                    job.copy(
                        phase = phase,
                        exitCode = exitCode,
                        elapsedMs = durationMs,
                        liveOutput = outputTail?.let { CommandSanitizer.sanitize(it) } ?: job.liveOutput,
                    )
                } else {
                    job
                }
            }
        }
    }

    fun clearCompletedJobs() {
        _activeJobs.update { list ->
            list.filter { it.phase == JobPhase.QUEUED || it.phase == JobPhase.CONNECTING || it.phase == JobPhase.RUNNING }
        }
    }

    // ------------------------------------------------------------------
    // Per-node update config, batch actions, and live/complete update logs
    // ------------------------------------------------------------------

    suspend fun updateNodeUpdateConfig(serverId: String, config: NodeUpdateConfig) {
        preferencesStore.update { current ->
            current.copy(nodeUpdateConfigs = current.nodeUpdateConfigs + (serverId to config))
        }
    }

    suspend fun upsertUpdateBatchAction(action: UpdateBatchAction) {
        val normalized = action.copy(
            id = action.id.ifBlank { generateId("ubatch") },
            name = action.name.trim().ifBlank { "Update Batch" }.take(80),
            maxConcurrency = action.maxConcurrency.coerceIn(1, 8),
        )
        preferencesStore.update { current ->
            val updated = current.updateBatchActions
                .filterNot { it.id == normalized.id } + normalized
            current.copy(updateBatchActions = updated)
        }
    }

    suspend fun deleteUpdateBatchAction(actionId: String) {
        preferencesStore.update { current ->
            current.copy(updateBatchActions = current.updateBatchActions.filterNot { it.id == actionId })
        }
    }

    suspend fun recordBatchRunResult(
        actionId: String,
        runEpochMs: Long,
        status: String,
        summary: String,
    ) {
        preferencesStore.update { current ->
            val updated = current.updateBatchActions.map { batch ->
                if (batch.id == actionId) {
                    batch.copy(
                        lastRunEpochMs = runEpochMs,
                        lastRunStatus = status,
                        lastRunSummary = summary,
                    )
                } else {
                    batch
                }
            }
            current.copy(updateBatchActions = updated)
        }
    }

    fun startUpdateLog(
        kind: UpdateLogKind,
        triggerSource: TriggerSource,
        serverId: String?,
        serverName: String,
        title: String,
        batchId: String? = null,
        startedEpochMs: Long = currentTimeEpochMs(),
        initialText: String = "",
    ): String {
        val logId = generateId("ulog")
        val entry = UpdateLogEntry(
            id = logId,
            kind = kind,
            status = UpdateLogStatus.RUNNING,
            triggerSource = triggerSource,
            serverId = serverId,
            serverName = serverName,
            title = title,
            batchId = batchId,
            startedEpochMs = startedEpochMs,
            logText = CommandSanitizer.sanitize(initialText).takeLast(MAX_UPDATE_LOG_CHARS),
        )
        _liveUpdateLogs.update { it + (logId to entry) }
        return logId
    }

    fun appendUpdateLog(logId: String, chunk: String, elapsedMs: Long? = null) {
        if (chunk.isEmpty()) return
        val sanitized = CommandSanitizer.sanitize(chunk)
        _liveUpdateLogs.update { current ->
            val existing = current[logId] ?: return@update current
            val combined = existing.logText + sanitized
            val trimmed = if (combined.length > MAX_UPDATE_LOG_CHARS) {
                "... (truncated earlier output)\n" + combined.takeLast(MAX_UPDATE_LOG_CHARS)
            } else {
                combined
            }
            current + (logId to existing.copy(
                logText = trimmed,
                durationMs = elapsedMs ?: existing.durationMs,
            ))
        }
    }

    suspend fun finishUpdateLog(
        logId: String,
        status: UpdateLogStatus,
        summary: String,
        exitCode: Int?,
        durationMs: Long,
        finishedEpochMs: Long = currentTimeEpochMs(),
    ) {
        val live = _liveUpdateLogs.value[logId] ?: return
        val completed = live.copy(
            status = status,
            summary = CommandSanitizer.sanitize(summary).take(500),
            exitCode = exitCode,
            durationMs = durationMs,
            finishedEpochMs = finishedEpochMs,
        )
        withContext(NonCancellable) {
            runCatching {
                db.updateLogDao().upsert(completed.toEntity())
                db.updateLogDao().trimToLatest(MAX_PERSISTED_UPDATE_LOGS)
            }
            _liveUpdateLogs.update { it - logId }
        }
    }

    suspend fun getUpdateLogById(logId: String): UpdateLogEntry? =
        _liveUpdateLogs.value[logId] ?: db.updateLogDao().getById(logId)?.toDomain()

    suspend fun clearCompletedUpdateLogs() {
        db.updateLogDao().deleteAll()
    }

    private fun generateId(prefix: String): String {
        val suffix = Random.nextBytes(6).joinToString("") { it.toUByte().toString(16).padStart(2, '0') }
        return "$prefix-$suffix"
    }

    private fun ServerEntity.toDomain(): Server = Server(
        id = id,
        name = name,
        groupTag = groupTag,
        tags = runCatching { json.decodeFromString<List<String>>(tagsJson) }.getOrDefault(emptyList()),
        accentColorHex = accentColorHex,
        primaryHost = primaryHost,
        fallbackHost = fallbackHost,
        port = port,
        username = username,
        authType = runCatching { AuthType.valueOf(authType) }.getOrDefault(AuthType.KEY),
        credentialVaultId = credentialVaultId,
        sshKeyId = sshKeyId,
        jumpHostServerId = jumpHostServerId,
        macAddress = macAddress,
        wolRelayServerId = wolRelayServerId,
        hostKeyFingerprint = hostKeyFingerprint,
        pollIntervalSec = pollIntervalSec,
        preferredWifiSsids = runCatching { json.decodeFromString<List<String>>(preferredWifiSsidsJson) }.getOrDefault(emptyList()),
        notes = notes,
        sortOrder = sortOrder,
        capabilities = runCatching { json.decodeFromString<OsCapabilities>(capabilitiesJson) }.getOrDefault(OsCapabilities()),
        customProbes = runCatching { json.decodeFromString<List<CustomProbeDefinition>>(customProbesJson) }.getOrDefault(emptyList()),
        sudoAuth = runCatching { SudoAuth.valueOf(sudoAuth) }.getOrDefault(SudoAuth.NONE),
        updatePolicy = runCatching { UpdatePolicy.valueOf(updatePolicy) }.getOrDefault(UpdatePolicy.MANUAL),
        updateOs = updateOs,
        updateContainers = updateContainers,
        updateReportJson = updateReportJson,
    )

    private fun Server.toEntity(): ServerEntity = ServerEntity(
        id = id,
        name = name,
        groupTag = groupTag,
        tagsJson = json.encodeToString(tags),
        accentColorHex = accentColorHex,
        primaryHost = primaryHost,
        fallbackHost = fallbackHost,
        port = port,
        username = username,
        authType = authType.name,
        credentialVaultId = credentialVaultId,
        sshKeyId = sshKeyId,
        jumpHostServerId = jumpHostServerId,
        macAddress = macAddress,
        wolRelayServerId = wolRelayServerId,
        hostKeyFingerprint = hostKeyFingerprint,
        pollIntervalSec = pollIntervalSec,
        preferredWifiSsidsJson = json.encodeToString(preferredWifiSsids),
        notes = notes,
        sortOrder = sortOrder,
        isSimulated = false,
        capabilitiesJson = json.encodeToString(capabilities),
        customProbesJson = json.encodeToString(customProbes),
        sudoAuth = sudoAuth.name,
        updatePolicy = updatePolicy.name,
        updateOs = updateOs,
        updateContainers = updateContainers,
        updateReportJson = updateReportJson,
    )

    private fun SshKeyEntity.toDomain(): SshKeyRecord = SshKeyRecord(
        id = id,
        alias = alias,
        algorithm = runCatching { SshKeyAlgorithm.valueOf(algorithm) }.getOrDefault(SshKeyAlgorithm.ED25519),
        publicKeyOpenSsh = publicKeyOpenSsh,
        fingerprintSha256 = fingerprintSha256,
        privateKeyVaultRef = privateKeyVaultRef,
        hasPassphrase = hasPassphrase,
        createdAtEpochMs = createdAtEpochMs,
    )

    private fun SshKeyRecord.toEntity(): SshKeyEntity = SshKeyEntity(
        id = id,
        alias = alias,
        algorithm = algorithm.name,
        publicKeyOpenSsh = publicKeyOpenSsh,
        fingerprintSha256 = fingerprintSha256,
        privateKeyVaultRef = privateKeyVaultRef,
        hasPassphrase = hasPassphrase,
        createdAtEpochMs = createdAtEpochMs,
    )

    private fun DashboardTileEntity.toDomain(): DashboardTile = DashboardTile(
        id = id,
        dashboardId = dashboardId,
        serverId = serverId,
        tileType = runCatching { TileType.valueOf(tileType) }.getOrDefault(TileType.SINGLE_METRIC),
        metricKind = runCatching { MetricKind.valueOf(metricKind) }.getOrDefault(MetricKind.CPU_PCT),
        titleOverride = titleOverride,
        containerName = containerName,
        customCommand = customCommand,
        spanX = spanX,
        spanY = spanY,
        positionIndex = positionIndex,
    )

    private fun DashboardTile.toEntity(): DashboardTileEntity = DashboardTileEntity(
        id = id,
        dashboardId = dashboardId,
        serverId = serverId,
        tileType = tileType.name,
        metricKind = metricKind.name,
        titleOverride = titleOverride,
        containerName = containerName,
        customCommand = customCommand,
        spanX = spanX,
        spanY = spanY,
        positionIndex = positionIndex,
    )

    private fun AuditEntryEntity.toDomain(): AuditEntry = AuditEntry(
        id = id,
        timestampEpochMs = timestampEpochMs,
        serverId = serverId,
        serverNameSnapshot = serverNameSnapshot,
        category = runCatching { AuditCategory.valueOf(category) }.getOrDefault(AuditCategory.SSH),
        actionTitle = actionTitle,
        commandSanitized = commandSanitized,
        triggerSource = runCatching { TriggerSource.valueOf(triggerSource) }.getOrDefault(TriggerSource.UI),
        outcome = runCatching { AuditOutcome.valueOf(outcome) }.getOrDefault(AuditOutcome.SUCCESS),
        exitCode = exitCode,
        durationMs = durationMs,
        outputSnippet = outputSnippet,
        prevHash = prevHash,
        entryHash = entryHash,
    )

    private fun AuditEntry.toEntity(): AuditEntryEntity = AuditEntryEntity(
        id = id,
        timestampEpochMs = timestampEpochMs,
        serverId = serverId,
        serverNameSnapshot = serverNameSnapshot,
        category = category.name,
        actionTitle = actionTitle,
        commandSanitized = commandSanitized,
        triggerSource = triggerSource.name,
        outcome = outcome.name,
        exitCode = exitCode,
        durationMs = durationMs,
        outputSnippet = outputSnippet,
        prevHash = prevHash,
        entryHash = entryHash,
    )

    private fun SnippetEntity.toDomain(): Snippet = Snippet(
        id = id,
        name = name,
        description = description,
        commandTemplate = commandTemplate,
        targetTags = runCatching { json.decodeFromString<List<String>>(targetTagsJson) }.getOrDefault(emptyList()),
        requiresConfirmation = requiresConfirmation,
        sortOrder = sortOrder,
        scheduleSpec = scheduleSpec,
        scheduleTargets = scheduleTargetsJson?.let { parsed ->
            runCatching { json.decodeFromString<List<String>>(parsed) }.getOrNull()
        },
        lastRunEpochMs = lastRunEpochMs,
        lastRunStatus = lastRunStatus,
    )

    private fun Snippet.toEntity(): SnippetEntity = SnippetEntity(
        id = id,
        name = name,
        description = description,
        commandTemplate = commandTemplate,
        targetTagsJson = json.encodeToString(targetTags),
        requiresConfirmation = requiresConfirmation,
        sortOrder = sortOrder,
        scheduleSpec = scheduleSpec,
        scheduleTargetsJson = scheduleTargets?.let { json.encodeToString(it) },
        lastRunEpochMs = lastRunEpochMs,
        lastRunStatus = lastRunStatus,
    )

    private fun AlertRuleEntity.toDomain(): AlertRule = AlertRule(
        id = id,
        name = name,
        serverId = serverId,
        metric = runCatching { AlertMetric.valueOf(metric) }.getOrDefault(AlertMetric.CPU_PCT),
        threshold = threshold,
        enabled = enabled,
    )

    private fun AlertRule.toEntity(): AlertRuleEntity = AlertRuleEntity(
        id = id,
        name = name,
        serverId = serverId,
        metric = metric.name,
        threshold = threshold,
        enabled = enabled,
    )

    private fun UpdateLogEntity.toDomain(): UpdateLogEntry = UpdateLogEntry(
        id = id,
        kind = runCatching { UpdateLogKind.valueOf(kind) }.getOrDefault(UpdateLogKind.SCAN),
        status = runCatching { UpdateLogStatus.valueOf(status) }.getOrDefault(UpdateLogStatus.FAILED),
        triggerSource = runCatching { TriggerSource.valueOf(triggerSource) }.getOrDefault(TriggerSource.UI),
        serverId = serverId,
        serverName = serverName,
        title = title,
        summary = summary,
        batchId = batchId,
        startedEpochMs = startedEpochMs,
        finishedEpochMs = finishedEpochMs,
        durationMs = durationMs,
        exitCode = exitCode,
        logText = logText,
    )

    private fun UpdateLogEntry.toEntity(): UpdateLogEntity = UpdateLogEntity(
        id = id,
        kind = kind.name,
        status = status.name,
        triggerSource = triggerSource.name,
        serverId = serverId,
        serverName = serverName,
        title = title,
        summary = summary,
        batchId = batchId,
        startedEpochMs = startedEpochMs,
        finishedEpochMs = finishedEpochMs,
        durationMs = durationMs,
        exitCode = exitCode,
        logText = logText,
    )

    companion object {
        const val MAX_UPDATE_LOG_CHARS: Int = 500_000
        const val MAX_PERSISTED_UPDATE_LOGS: Int = 100
    }
}
