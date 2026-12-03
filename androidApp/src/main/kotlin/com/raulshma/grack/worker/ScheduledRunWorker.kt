package com.raulshma.grack.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import co.touchlab.kermit.Logger
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.DesiredSchedule
import com.raulshma.grack.core.model.ScheduledWorkKind
import com.raulshma.grack.core.model.ScheduleSpec
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.model.nextAlignedRunDelayMs
import com.raulshma.grack.core.model.parseScheduleSpec
import com.raulshma.grack.core.model.scheduledAutoUpdateWorkName
import com.raulshma.grack.core.model.scheduledBatchUpdateWorkName
import com.raulshma.grack.core.model.scheduledSnippetWorkName
import com.raulshma.grack.core.model.toScheduleSpec
import com.raulshma.grack.core.ssh.AutoUpdateOutcome
import com.raulshma.grack.core.ssh.BatchUpdateOutcome
import com.raulshma.grack.core.ssh.ScheduledRunCoordinator
import com.raulshma.grack.notify.AutoUpdateNotifier
import com.raulshma.grack.notify.ScheduledRunNotifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * The Phase 4 scheduled-run worker (modelled on [TelemetryRefreshWorker]). Input data
 * carries `kind` (SNIPPET or AUTO_UPDATE) + `refId`; unique work exists per snippet or
 * per node (see [ScheduledWorks]). All logic lives in the KMP-testable
 * [ScheduledRunCoordinator]; this class maps its outcomes to WorkManager results, cancels
 * the unique work when a schedule must stop, re-arms "daily" one-time requests after each
 * run, and posts the AUTO update summary notification.
 */
class ScheduledRunWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    private val coordinator: ScheduledRunCoordinator by inject()
    private val repository: GlassrackRepository by inject()

    override suspend fun doWork(): Result {
        val kind = inputData.getString(ScheduledWorks.KEY_KIND)
        val refId = inputData.getString(ScheduledWorks.KEY_REF_ID) ?: return Result.failure()
        return when (kind) {
            ScheduledWorks.KIND_SNIPPET -> runSnippet(refId)
            ScheduledWorks.KIND_AUTO_UPDATE -> runAutoUpdate(refId)
            ScheduledWorks.KIND_UPDATE_BATCH -> runBatchUpdate(refId)
            else -> Result.failure()
        }
    }

    private suspend fun runSnippet(snippetId: String): Result {
        publishWorkName(scheduledSnippetWorkName(snippetId))
        val outcome = try {
            coordinator.runScheduledSnippet(snippetId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Logger.w(failure) { "Scheduled snippet run crashed" }
            null
        } ?: return retryOrFail(ScheduledWorks.KIND_SNIPPET, snippetId)

        if (outcome.stopSchedule) {
            ScheduledWorks.cancelSelf(applicationContext, scheduledSnippetWorkName(snippetId))
            if (!outcome.scheduleRemoved) {
                val label = repository.getSnippetById(snippetId)?.name ?: snippetId
                ScheduledRunNotifier.postScheduleStopped(
                    applicationContext,
                    snippetId,
                    label,
                    if (outcome.blockedConfirmation) "it requires confirmation" else "scheduled runs failed repeatedly",
                )
            }
            return Result.success()
        }
        reArmDaily(snippetId, ScheduledWorkKind.SNIPPET)
        return Result.success()
    }

    private suspend fun runAutoUpdate(serverId: String): Result {
        publishWorkName(scheduledAutoUpdateWorkName(serverId))
        val outcome = try {
            coordinator.runScheduledAutoUpdate(serverId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Logger.w(failure) { "Scheduled auto-update run crashed" }
            null
        } ?: return retryOrFail(ScheduledWorks.KIND_AUTO_UPDATE, serverId)

        when (outcome) {
            AutoUpdateOutcome.NotApplicable -> {
                ScheduledWorks.cancelSelf(applicationContext, scheduledAutoUpdateWorkName(serverId))
                return Result.success()
            }
            is AutoUpdateOutcome.Ran ->
                AutoUpdateNotifier.postIfNeeded(applicationContext, outcome.summary)
            AutoUpdateOutcome.SkippedOffline,
            AutoUpdateOutcome.BlockedSafeReadOnly,
            -> Unit
        }
        reArmDaily(serverId, ScheduledWorkKind.AUTO_UPDATE)
        return Result.success()
    }

    private suspend fun runBatchUpdate(batchId: String): Result {
        publishWorkName(scheduledBatchUpdateWorkName(batchId))
        val outcome = try {
            coordinator.runScheduledBatchUpdate(batchId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Logger.w(failure) { "Scheduled batch update run crashed" }
            null
        } ?: return retryOrFail(ScheduledWorks.KIND_UPDATE_BATCH, batchId)

        when (outcome) {
            BatchUpdateOutcome.NotApplicable -> {
                ScheduledWorks.cancelSelf(applicationContext, scheduledBatchUpdateWorkName(batchId))
                return Result.success()
            }
            is BatchUpdateOutcome.Ran ->
                AutoUpdateNotifier.postBatchIfNeeded(applicationContext, outcome.summary)
            is BatchUpdateOutcome.BlockedSafeReadOnly -> Unit
        }
        reArmDaily(batchId, ScheduledWorkKind.UPDATE_BATCH)
        return Result.success()
    }

    /**
     * "Daily" / aligned schedules are one-time requests re-armed after each run. The row is
     * re-read so a schedule cleared mid-run is not resurrected. Periodic schedules re-arm
     * themselves.
     */
    private suspend fun reArmDaily(refId: String, kind: ScheduledWorkKind) {
        try {
            val spec = when (kind) {
                ScheduledWorkKind.SNIPPET -> parseScheduleSpec(repository.getSnippetById(refId)?.scheduleSpec)
                ScheduledWorkKind.AUTO_UPDATE -> ScheduleSpec.Daily
                ScheduledWorkKind.UPDATE_BATCH -> repository.preferences.first()
                    .updateBatchActions
                    .firstOrNull { it.id == refId && it.enabled }
                    ?.schedule
                    ?.toScheduleSpec()
            }
            when (spec) {
                ScheduleSpec.Daily -> ScheduledWorks.enqueue(
                    WorkManager.getInstance(applicationContext),
                    DesiredSchedule(
                        workName = ScheduledWorks.workNameFor(kind, refId),
                        kind = kind,
                        refId = refId,
                        spec = spec,
                    ),
                    initialDelayMs = ScheduledWorks.DAILY_REARM_DELAY_MS,
                )
                is ScheduleSpec.AlignedDaily,
                is ScheduleSpec.Weekly,
                -> ScheduledWorks.enqueue(
                    WorkManager.getInstance(applicationContext),
                    DesiredSchedule(
                        workName = ScheduledWorks.workNameFor(kind, refId),
                        kind = kind,
                        refId = refId,
                        spec = spec,
                    ),
                    initialDelayMs = nextAlignedRunDelayMs(spec, currentTimeEpochMs()),
                )
                is ScheduleSpec.Interval,
                null,
                -> Unit
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Logger.w(failure) { "Daily schedule re-arm failed" }
        }
    }

    private suspend fun publishWorkName(workName: String) {
        try {
            setProgress(workDataOf(ScheduledWorks.KEY_WORK_NAME to workName))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Logger.w(failure) { "Could not publish schedule work identity" }
        }
    }

    /** Three worker-level crashes stop the retry loop; notification recovery re-arms desired work. */
    private suspend fun retryOrFail(kind: String, refId: String): Result {
        if (runAttemptCount < MAX_WORKER_ATTEMPTS) return Result.retry()
        val label = when (kind) {
            ScheduledWorks.KIND_SNIPPET -> repository.getSnippetById(refId)?.name ?: refId
            ScheduledWorks.KIND_AUTO_UPDATE -> repository.getServerById(refId)?.name ?: refId
            ScheduledWorks.KIND_UPDATE_BATCH -> repository.preferences.first()
                .updateBatchActions.firstOrNull { it.id == refId }?.name ?: refId
            else -> refId
        }
        ScheduledRunNotifier.postWorkerExhausted(applicationContext, kind, refId, label)
        return Result.failure()
    }

    companion object {
        const val MAX_WORKER_ATTEMPTS: Int = 3
    }
}
