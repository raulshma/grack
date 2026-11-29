package com.raulshma.grack.notify

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.raulshma.grack.GlassrackApplication
import com.raulshma.grack.MainActivity
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.ssh.AutoUpdateRunSummary

/** Schedule-health and worker-exhaustion feedback, routed back to Android recovery UI. */
object ScheduledRunNotifier {
    fun postWorkerExhausted(context: Context, kind: String, refId: String, label: String) {
        SurfaceNotifications.post(
            context = context,
            notificationId = ("scheduled-exhausted-$kind-$refId").hashCode(),
            title = "GRack schedule needs attention",
            text = "$label exhausted its retries and is paused. Open GRack to review and resume it.",
            destination = MainActivity.DEST_SETTINGS,
            action = MainActivity.ACTION_RESUME_SCHEDULES,
        )
    }

    fun postScheduleStopped(context: Context, snippetId: String, label: String, reason: String) {
        SurfaceNotifications.post(
            context = context,
            notificationId = ("scheduled-stopped-$snippetId").hashCode(),
            title = "GRack schedule paused",
            text = "$label: $reason. Open GRack to review and resume it.",
            destination = MainActivity.DEST_SETTINGS,
            action = MainActivity.ACTION_RESUME_SCHEDULES,
        )
    }
}

/** Widget refresh/poll/action outcomes use the same permission-aware feedback path. */
object WidgetNotifier {
    private const val ID_REFRESH = 7301
    private const val ID_POLL = 7302
    private const val ID_ACTION = 7303

    fun refreshed(context: Context) = SurfaceNotifications.post(
        context,
        ID_REFRESH,
        "Widget refreshed",
        "Showing the latest on-device cache. No network poll was started.",
    )

    fun pollStarted(context: Context, server: Server?) = SurfaceNotifications.post(
        context,
        ID_POLL,
        "Widget poll started",
        server?.let { "Refreshing telemetry for ${it.name}." } ?: "Refreshing telemetry for all nodes.",
        destination = server?.let { MainActivity.DEST_SERVER },
        serverId = server?.id,
    )

    fun actionOutcome(context: Context, server: Server?, title: String, succeeded: Boolean, detail: String) =
        SurfaceNotifications.post(
            context,
            ID_ACTION,
            title,
            detail,
            destination = server?.let { MainActivity.DEST_SERVER },
            serverId = server?.id,
        )

    fun missingTarget(context: Context, kindLabel: String) = SurfaceNotifications.post(
        context,
        ID_ACTION,
        "$kindLabel unavailable",
        "The selected node no longer exists. Reconfigure the widget to choose another node.",
    )
}
