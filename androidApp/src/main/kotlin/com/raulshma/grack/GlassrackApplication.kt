package com.raulshma.grack

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.raulshma.grack.di.initGlassrackKoin
import com.raulshma.grack.core.database.AuditRetentionCoordinator
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.AppUpdatesBridge
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.notify.AlertNotificationCoordinator
import com.raulshma.grack.updates.KairnAppRuntime
import com.raulshma.grack.notify.AndroidAlertNotifier
import com.raulshma.grack.polling.PollingPauseCoordinator
import com.raulshma.grack.widget.WidgetContainerCache
import com.raulshma.grack.widget.grackAndroidModule
import com.raulshma.grack.worker.TelemetryRefreshWorker
import com.raulshma.grack.worker.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import org.koin.android.ext.koin.androidContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class GlassrackApplication : Application(), KoinComponent {
    private val coordinatorScope: CoroutineScope by inject()

    private val controller: HomelabController by inject()
    private val repository: GlassrackRepository by inject()
    private val workScheduler: WorkScheduler by inject()
    private val appUpdates: KairnAppRuntime by inject()

    override fun onCreate() {
        super.onCreate()
        initGlassrackKoin {
            androidContext(this@GlassrackApplication)
            modules(grackAndroidModule)
        }
        bindAppUpdates()
        createNotificationChannels()
        // Placeholder until the preferences flow immediately supplies the current constraints.
        scheduleBackgroundPolling(pauseOnMetered = false, globalPollIntervalSec = 900)
        startAlertNotifications()
        startPollingHygiene()
        startAuditRetentionPruning()
        startScheduledRuns()
    }

    /**
     * Exposes the Android-only update runtime to shared Settings and starts the automatic
     * startup check. iOS leaves the bridge unbound and hides the entry point.
     */
    private fun bindAppUpdates() {
        AppUpdatesBridge.versionName = appUpdates.versionName
        AppUpdatesBridge.versionCode = appUpdates.versionCode
        AppUpdatesBridge.actionHandler = appUpdates::handle
        appUpdates.start()
    }

    private fun startAlertNotifications() {
        AlertNotificationCoordinator(
            scope = coordinatorScope,
            controller = controller,
            notifier = AndroidAlertNotifier(this),
        ).start()
    }

    /** Pauses/resumes the controller poll loops and keeps the worker constraint in sync. */
    private fun startPollingHygiene() {
        PollingPauseCoordinator(
            context = this,
            controller = controller,
            preferences = repository.preferences,
            scope = coordinatorScope,
            onBackgroundPolicyChanged = ::scheduleBackgroundPolling,
        ).start()
    }

    /** Nightly (and at startup) prune of audit entries past the retention window. */
    private fun startAuditRetentionPruning() {
        AuditRetentionCoordinator(
            scope = coordinatorScope,
            preferences = repository.preferences,
            prune = repository::pruneAuditLogs,
        ).start()
    }

    /** Phase 4: reconcile WorkManager schedules from the snippets and servers flows. */
    private fun startScheduledRuns() {
        workScheduler.start()
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALERTS,
                "Homelab Threshold Alerts",
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SSH_SERVICE,
                "Active SSH Terminal Sessions",
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SCHEDULED,
                "Scheduled Runs",
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    /**
     * The periodic worker owns background telemetry. When `pausePollingOnMetered` is set it
     * must not run on metered networks, so the constraint tightens to UNMETERED.
     * UPDATE swaps the specification without cancelling the current cycle.
     */
    private fun scheduleBackgroundPolling(pauseOnMetered: Boolean, globalPollIntervalSec: Int) {
        TelemetryRefreshWorker.schedulePeriodic(this, pauseOnMetered, globalPollIntervalSec)
    }

    companion object {
        const val CHANNEL_ALERTS = "glassrack_alerts"
        const val CHANNEL_SSH_SERVICE = "glassrack_ssh_fg"
        const val CHANNEL_SCHEDULED = "glassrack_scheduled"
        const val WORK_TELEMETRY_POLL = "glassrack_telemetry_poll"
    }
}
