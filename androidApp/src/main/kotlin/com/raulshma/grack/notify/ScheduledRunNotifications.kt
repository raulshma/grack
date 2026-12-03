package com.raulshma.grack.notify

import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.raulshma.grack.GlassrackApplication
import com.raulshma.grack.MainActivity
import com.raulshma.grack.core.model.BatchUpdateRunSummary
import com.raulshma.grack.core.ssh.AutoUpdateRunSummary

/**
 * Posts the AUTO update summary notification after an unattended run did something worth
 * reporting (applied updates, or an enabled apply failed) — mirroring the
 * [AndroidAlertNotifier] patterns: permission-checked, deep-linked into the audit ledger
 * filtered by the node, silent when there is nothing to report.
 */
object AutoUpdateNotifier {

    /** Notification ids live in a dedicated range so they never collide with alert ids. */
    private const val ID_PREFIX = "grack-auto-update-"

    fun notificationId(serverId: String): Int = (ID_PREFIX + serverId).hashCode()

    /**
     * Posts when the run applied something or failed; "no updates were pending" stays
     * silent — unattended runs that did nothing must not nag.
     */
    fun postIfNeeded(context: Context, summary: AutoUpdateRunSummary) {
        if (!summary.appliedAnything && !summary.failedAnything) return
        post(context, summary)
    }

    fun postBatchIfNeeded(context: Context, summary: BatchUpdateRunSummary) {
        if (!canPost(context)) return
        val title = if (summary.hasFailures) {
            "GRack batch updates issues · ${summary.batchName}"
        } else {
            "GRack batch updates · ${summary.batchName}"
        }
        val text = summary.toHeadline()
        val builder = NotificationCompat.Builder(context, GlassrackApplication.CHANNEL_SCHEDULED)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(deepLinkToAudit(context, summary.batchId, summary.batchName))
        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId("batch-${summary.batchId}"), builder.build())
        }
    }

    private fun canPost(context: Context): Boolean = SurfaceNotifications.canPost(context)

    private fun deepLinkToAudit(context: Context, serverId: String, serverName: String): PendingIntent =
        NotificationIntents.pendingIntent(
            context,
            serverId.hashCode(),
            NotificationIntents.main(
                context = context,
                destination = MainActivity.DEST_AUDIT,
                serverId = serverId,
                query = serverName,
            ),
        )

    private fun post(context: Context, summary: AutoUpdateRunSummary) {
        if (!canPost(context)) return
        val title = if (summary.failedAnything) {
            "GRack auto-update issues · ${summary.serverName}"
        } else {
            "GRack auto-update · ${summary.serverName}"
        }
        val text = summary.toNotificationText()
        val builder = NotificationCompat.Builder(context, GlassrackApplication.CHANNEL_SCHEDULED)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(deepLinkToAudit(context, summary.serverId, summary.serverName))
        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId(summary.serverId), builder.build())
        }
    }
}
