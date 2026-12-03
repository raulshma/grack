package com.raulshma.grack.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import co.touchlab.kermit.Logger
import com.raulshma.grack.GlassrackApplication
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.DesiredSchedule
import com.raulshma.grack.core.model.SCHEDULE_STATUS_BLOCKED_CONFIRMATION
import com.raulshma.grack.core.model.SCHEDULE_STATUS_SUCCEEDED
import com.raulshma.grack.core.model.ScheduleReconcile
import com.raulshma.grack.core.model.ScheduleSpec
import com.raulshma.grack.core.model.ScheduledWorkKind
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.desiredSchedules
import com.raulshma.grack.core.model.parseScheduleSpec
import com.raulshma.grack.core.model.reconcileSchedules
import com.raulshma.grack.core.model.scheduleIsStopped
import com.raulshma.grack.core.model.scheduleStatusLabel
import com.raulshma.grack.core.model.serializeScheduleSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

data class StoppedSnippetSchedule(
    val snippetId: String,
    val name: String,
    val status: String,
    val resumable: Boolean,
    val reason: String,
)

data class FailedSchedule(
    val workName: String,
    val kind: ScheduledWorkKind,
    val refId: String,
    val label: String,
)

data class AndroidScheduleHealth(
    val stopped: List<StoppedSnippetSchedule> = emptyList(),
    val failed: List<FailedSchedule> = emptyList(),
    val activeCount: Int = 0,
) {
    val needsAttention: Boolean get() = stopped.isNotEmpty() || failed.isNotEmpty()
    val canResume: Boolean get() = stopped.any { it.resumable } || failed.isNotEmpty()
    val summary: String
        get() = buildList {
            if (stopped.isNotEmpty()) add("${stopped.size} schedule(s) paused")
            if (failed.isNotEmpty()) add("${failed.size} worker(s) exhausted")
        }.joinToString(" · ")
}

data class BackgroundRefreshHealth(
    val state: WorkInfo.State = WorkInfo.State.ENQUEUED,
    val outcome: TelemetryRefreshOutcome? = null,
    val summary: String = "Background refresh is scheduled",
    val updatedAtEpochMs: Long? = null,
) {
    val needsAttention: Boolean
        get() = outcome in listOf(
            TelemetryRefreshOutcome.PARTIAL_FAILURE,
            TelemetryRefreshOutcome.RETRYABLE_ALL_NODE_FAILURE,
            TelemetryRefreshOutcome.TERMINAL_ALL_NODE_FAILURE,
        ) || state in listOf(WorkInfo.State.FAILED, WorkInfo.State.CANCELLED)

    val canRetry: Boolean
        get() = needsAttention
}

/**
 * Reconciles desired schedules and exposes Android-only health derived from repository rows and
 * WorkInfo. No new table/columns: failure streaks remain in Snippet.lastRunStatus and worker
 * summaries remain in WorkManager progress/output. The same coordinator/reconcile APIs own Resume.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkScheduler(
    private val context: Context,
    private val scope: CoroutineScope,
    private val repository: GlassrackRepository,
) {
    private val tracked = mutableMapOf<String, String>()
    private val desired = MutableStateFlow<List<DesiredSchedule>>(emptyList())
    private val _scheduleHealth = MutableStateFlow(AndroidScheduleHealth())
    val scheduleHealth: StateFlow<AndroidScheduleHealth> = _scheduleHealth.asStateFlow()
    private val _refreshHealth = MutableStateFlow(BackgroundRefreshHealth())
    val refreshHealth: StateFlow<BackgroundRefreshHealth> = _refreshHealth.asStateFlow()
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            combine(repository.snippets, repository.servers, repository.preferences) { snippets, servers, prefs ->
                desiredSchedules(snippets, servers, prefs)
            }.collect { schedules ->
                desired.value = schedules
                runCatching { reconcile(schedules) }
                    .onFailure { Logger.w(it) { "Schedule reconcile failed" } }
            }
        }
        scope.launch {
            desired.flatMapLatest { schedules ->
                if (schedules.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    WorkManager.getInstance(context).getWorkInfosFlow(
                        WorkQuery.fromUniqueWorkNames(schedules.map { it.workName }),
                    )
                }
            }.combine(
                combine(repository.snippets, repository.preferences) { snippets, prefs -> snippets to prefs },
            ) { infos, (snippets, prefs) ->
                deriveScheduleHealth(desired.value, infos, snippets, repository.getServersOnce(), prefs)
            }.collect { _scheduleHealth.value = it }
        }
        scope.launch {
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWorkFlow(GlassrackApplication.WORK_TELEMETRY_POLL)
                .map(::deriveRefreshHealth)
                .collect { _refreshHealth.value = it }
        }
    }

    private suspend fun reconcile(schedules: List<DesiredSchedule>, force: Boolean = false) {
        val actions = reconcileSchedules(if (force) emptyMap() else tracked.toMap(), schedules)
        if (actions.isEmpty()) return
        val workManager = WorkManager.getInstance(context)
        actions.forEach { action ->
            when (action) {
                is ScheduleReconcile.Upsert -> {
                    ScheduledWorks.enqueue(workManager, action.desired)
                    tracked[action.desired.workName] = serializeScheduleSpec(action.desired.spec)
                }
                is ScheduleReconcile.Remove -> {
                    ScheduledWorks.cancel(workManager, action.workName)
                    tracked.remove(action.workName)
                }
            }
        }
        Logger.i { "Schedules reconciled: ${actions.size} change(s)" }
    }

    /** Notification/Settings recovery: reset stopped streaks and re-arm exhausted desired work. */
    suspend fun resumeRecovery() {
        val snippets = repository.snippets.first()
        snippets.filter { scheduleIsStopped(it.lastRunStatus) && !it.requiresConfirmation }.forEach { snippet ->
            repository.updateSnippetLastRun(snippet.id, null, null)
        }
        val schedules = combine(repository.snippets, repository.servers, repository.preferences) { rows, servers, prefs ->
            desiredSchedules(rows, servers, prefs)
        }.first()
        desired.value = schedules
        reconcile(schedules, force = true)
    }

    suspend fun resumeSnippet(snippetId: String): Boolean {
        val snippet = repository.getSnippetById(snippetId) ?: return false
        if (snippet.requiresConfirmation || !scheduleIsStopped(snippet.lastRunStatus)) return false
        repository.updateSnippetLastRun(snippet.id, null, null)
        val schedules = combine(repository.snippets, repository.servers, repository.preferences) { rows, servers, prefs ->
            desiredSchedules(rows, servers, prefs)
        }.first()
        desired.value = schedules
        reconcile(schedules, force = true)
        return true
    }

    private fun deriveScheduleHealth(
        schedules: List<DesiredSchedule>,
        infos: List<WorkInfo>,
        snippets: List<com.raulshma.grack.core.model.Snippet>,
        servers: List<com.raulshma.grack.core.model.Server>,
        prefs: UserPreferences = UserPreferences(),
    ): AndroidScheduleHealth {
        val stopped = snippets.filter { parseScheduleSpec(it.scheduleSpec) != null }.mapNotNull { snippet ->
            when {
                snippet.requiresConfirmation || snippet.lastRunStatus == SCHEDULE_STATUS_BLOCKED_CONFIRMATION -> {
                    StoppedSnippetSchedule(
                        snippet.id,
                        snippet.name,
                        snippet.lastRunStatus ?: "BLOCKED_CONFIRMATION",
                        resumable = false,
                        reason = "Requires confirmation; unattended scheduling is not allowed",
                    )
                }
                scheduleIsStopped(snippet.lastRunStatus) -> {
                    StoppedSnippetSchedule(
                        snippet.id,
                        snippet.name,
                        scheduleStatusLabel(snippet.lastRunStatus) ?: "FAILED",
                        resumable = true,
                        reason = "Consecutive scheduled failures reached the stop threshold",
                    )
                }
                else -> null
            }
        }
        val failed = infos.filter { it.state in listOf(WorkInfo.State.FAILED, WorkInfo.State.CANCELLED) }.mapNotNull { info ->
            val schedule = schedules.firstOrNull { info.matches(it.workName) }
                ?: return@mapNotNull null
            val label = when (schedule.kind) {
                ScheduledWorkKind.SNIPPET -> snippets.firstOrNull { it.id == schedule.refId }?.name ?: schedule.refId
                ScheduledWorkKind.AUTO_UPDATE -> servers.firstOrNull { it.id == schedule.refId }?.name ?: schedule.refId
                ScheduledWorkKind.UPDATE_BATCH -> prefs.updateBatchActions.firstOrNull { it.id == schedule.refId }?.name ?: schedule.refId
            }
            FailedSchedule(schedule.workName, schedule.kind, schedule.refId, label)
        }
        val active = schedules.count { schedule ->
            infos.any { info ->
                info.matches(schedule.workName) &&
                    info.state in listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED)
            }
        }
        return AndroidScheduleHealth(stopped, failed, active)
    }

    private fun WorkInfo.matches(workName: String): Boolean =
        tags.contains(workName) || progress.getString(ScheduledWorks.KEY_WORK_NAME) == workName

    private fun deriveRefreshHealth(infos: List<WorkInfo>): BackgroundRefreshHealth {
        val info = infos.maxByOrNull { work ->
            (work.outputData.getLong(TelemetryRefreshWorker.KEY_UPDATED_AT, 0L).takeIf { it > 0L }
                ?: work.progress.getLong(TelemetryRefreshWorker.KEY_UPDATED_AT, 0L))
        } ?: return BackgroundRefreshHealth()
        val data = if (info.outputData.keyValueMap.containsKey(TelemetryRefreshWorker.KEY_OUTCOME)) {
            info.outputData
        } else {
            info.progress
        }
        return BackgroundRefreshHealth(
            state = info.state,
            outcome = data.getString(TelemetryRefreshWorker.KEY_OUTCOME)?.let { raw ->
                runCatching { TelemetryRefreshOutcome.valueOf(raw) }.getOrNull()
            },
            summary = data.getString(TelemetryRefreshWorker.KEY_SUMMARY) ?: when (info.state) {
                WorkInfo.State.RUNNING -> "Background refresh is running"
                WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> "Background refresh is waiting for network/battery"
                WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> "Background refresh stopped"
                WorkInfo.State.SUCCEEDED -> "Background refresh completed"
            },
            updatedAtEpochMs = data.getLong(TelemetryRefreshWorker.KEY_UPDATED_AT, 0L).takeIf { it > 0L },
        )
    }
}
