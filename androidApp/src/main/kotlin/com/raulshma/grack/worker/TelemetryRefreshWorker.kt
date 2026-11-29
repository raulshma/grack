package com.raulshma.grack.worker

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import co.touchlab.kermit.Logger
import com.raulshma.grack.GlassrackApplication
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.notify.SurfaceNotifications
import com.raulshma.grack.widget.ActionStripWidget
import com.raulshma.grack.widget.ClusterPulseWidget
import com.raulshma.grack.widget.ContainerControlWidget
import com.raulshma.grack.widget.ServerTelemetryWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

/**
 * Background telemetry owns network polling; widget Refresh only re-renders cache. Poll targets
 * may be one configured node or the whole cluster. Every completed attempt refreshes cached
 * widgets, including partial/all-node failures, and publishes a typed WorkManager summary.
 */
class TelemetryRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    private val repository: GlassrackRepository by inject()
    private val controller: HomelabController by inject()

    override suspend fun doWork(): Result {
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        val requestedServerId = inputData.getString(KEY_SERVER_ID)
        val startedEpochMs = currentTimeEpochMs()
        var classification: TelemetryRefreshClassification? = null
        try {
            val results = try {
                val allServers = repository.getServersOnce()
                val servers = requestedServerId?.let { id -> allServers.filter { it.id == id } } ?: allServers
                if (requestedServerId != null && servers.isEmpty()) {
                    listOf(NodeRefreshResult(requestedServerId, false, terminal = true, detail = "Selected node no longer exists"))
                } else {
                    servers.map { server ->
                        try {
                            controller.pollServerOnce(server)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            Logger.w(failure) { "Background poll crashed for ${server.name}" }
                        }
                        TelemetryRefreshClassifier.nodeResult(
                            serverId = server.id,
                            after = controller.runtimeStates.value[server.id],
                            startedEpochMs = startedEpochMs,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Logger.w(failure) { "Background refresh setup failed" }
                listOf(NodeRefreshResult(requestedServerId ?: "cluster", false, detail = failure.message ?: "Refresh setup failed"))
            }
            val classified = TelemetryRefreshClassifier.classify(results, runAttemptCount + 1, MAX_ATTEMPTS)
            classification = classified
            val output = workDataOf(
                KEY_OUTCOME to classified.outcome.name,
                KEY_SUMMARY to classified.summary,
                KEY_SUCCEEDED to classified.succeeded,
                KEY_FAILED to classified.failed,
                KEY_TERMINAL to classified.terminal,
                KEY_UPDATED_AT to currentTimeEpochMs(),
            )

            // Progress is retained with the WorkInfo even when retry/failure cannot carry outputData.
            try {
                setProgress(output)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Logger.w(failure) { "Could not publish refresh progress" }
            }

            return when {
                classified.shouldRetry -> Result.retry()
                classified.outcome == TelemetryRefreshOutcome.TERMINAL_ALL_NODE_FAILURE && !manual -> {
                    // A deleted/manual target must not cancel the cluster's periodic work.
                    runCatching { WorkManager.getInstance(applicationContext).cancelUniqueWork(GlassrackApplication.WORK_TELEMETRY_POLL) }
                    Result.failure()
                }
                else -> if (classified.outcome == TelemetryRefreshOutcome.TERMINAL_ALL_NODE_FAILURE) Result.failure() else Result.success(output)
            }
        } finally {
            // NonCancellable makes the final cache render reliable even when retry/failure/cancellation
            // ends the worker. Each widget update is isolated so one broken surface cannot skip the rest.
            withContext(NonCancellable) {
                try {
                    refreshAllWidgets(applicationContext)
                } finally {
                    classification?.let { publishFeedback(manual, it, requestedServerId) }
                }
            }
        }
    }

    private fun publishFeedback(manual: Boolean, classification: TelemetryRefreshClassification, serverId: String?) {
        val shouldNotify = manual || classification.outcome != TelemetryRefreshOutcome.COMPLETE
        if (!shouldNotify) return
        SurfaceNotifications.post(
            context = applicationContext,
            notificationId = ("telemetry-refresh-$serverId-${classification.outcome.name}").hashCode(),
            title = if (manual) "Widget poll" else "Background refresh",
            text = classification.summary,
            destination = if (manual) {
                serverId?.let { com.raulshma.grack.MainActivity.DEST_SERVER }
            } else {
                com.raulshma.grack.MainActivity.DEST_SETTINGS
            },
            serverId = serverId,
            action = if (!manual && classification.outcome == TelemetryRefreshOutcome.TERMINAL_ALL_NODE_FAILURE) {
                com.raulshma.grack.MainActivity.ACTION_RETRY_BACKGROUND_REFRESH
            } else {
                null
            },
        )
        // One outcome surface is enough: SurfaceNotifications posts a notification or hands the
        // same text to MainActivity for Snackbar feedback when notifications are unavailable.
    }

    companion object {
        const val KEY_MANUAL = "widget_manual_poll"
        const val KEY_SERVER_ID = "widget_server_id"
        const val KEY_OUTCOME = "refresh_outcome"
        const val KEY_SUMMARY = "refresh_summary"
        const val KEY_SUCCEEDED = "refresh_succeeded"
        const val KEY_FAILED = "refresh_failed"
        const val KEY_TERMINAL = "refresh_terminal"
        const val KEY_UPDATED_AT = "refresh_updated_at"
        const val MAX_ATTEMPTS = 3
        const val WORK_WIDGET_POLL = "glassrack_widget_poll"

        fun enqueueManualPoll(context: Context, serverId: String? = null) {
            val request = OneTimeWorkRequestBuilder<TelemetryRefreshWorker>()
                .setConstraints(constraints(pauseOnMetered = false))
                .setInputData(
                    workDataOf(
                        KEY_MANUAL to true,
                        KEY_SERVER_ID to serverId,
                    ),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_WIDGET_POLL, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        /** Preference edits call this immediately; WorkManager's periodic floor remains 15 minutes. */
        fun schedulePeriodic(context: Context, pauseOnMetered: Boolean, globalPollIntervalSec: Int) {
            val request = PeriodicWorkRequestBuilder<TelemetryRefreshWorker>(
                backgroundIntervalMinutes(globalPollIntervalSec).toLong(),
                TimeUnit.MINUTES,
            ).setConstraints(constraints(pauseOnMetered)).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                GlassrackApplication.WORK_TELEMETRY_POLL,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        fun backgroundIntervalMinutes(globalPollIntervalSec: Int): Int =
            ((globalPollIntervalSec.coerceAtLeast(1) + 59) / 60).coerceAtLeast(15)

        private fun constraints(pauseOnMetered: Boolean): Constraints = Constraints.Builder()
            .setRequiredNetworkType(if (pauseOnMetered) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

        suspend fun refreshAllWidgets(context: Context): Boolean {
            var allUpdated = true
            suspend fun update(name: String, block: suspend () -> Unit) {
                try {
                    block()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    allUpdated = false
                    Logger.w(failure) { "Could not update $name widget" }
                }
            }
            update("cluster") { ClusterPulseWidget().updateAll(context) }
            update("node telemetry") { ServerTelemetryWidget().updateAll(context) }
            update("container control") { ContainerControlWidget().updateAll(context) }
            update("action strip") { ActionStripWidget().updateAll(context) }
            return allUpdated
        }
    }
}
