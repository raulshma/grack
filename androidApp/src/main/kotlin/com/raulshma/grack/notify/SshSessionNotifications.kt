package com.raulshma.grack.notify

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.raulshma.grack.GlassrackApplication
import com.raulshma.grack.MainActivity
import com.raulshma.grack.core.terminal.SshSessionNotifier
import com.raulshma.grack.core.terminal.TerminalSessionManager
import com.raulshma.grack.service.SshForegroundService
import org.koin.core.context.GlobalContext

data class SshNotificationTarget(
    val serverId: String?,
    val tabId: String?,
    val serverName: String,
)

/** Android implementation of the terminal notifier plus ID-aware overloads for service timeout. */
class AndroidSshSessionNotifier(private val context: Context) : SshSessionNotifier {
    override fun updateSessionNotification(count: Int, nodeNames: List<String>) {
        val targets = targetsFor(nodeNames)
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, SshForegroundService::class.java)
                    .putExtra(SshForegroundService.EXTRA_COUNT, count)
                    .putExtra(SshForegroundService.EXTRA_NODE_NAMES, nodeNames.toTypedArray())
                    .putExtra(SshForegroundService.EXTRA_SERVER_IDS, targets.mapNotNull { it.serverId }.toTypedArray())
                    .putExtra(SshForegroundService.EXTRA_TAB_IDS, targets.mapNotNull { it.tabId }.toTypedArray()),
            )
        }.onFailure {
            // Foreground-service start restrictions must never crash the terminal path.
        }
    }

    override fun clearSessionNotification() {
        runCatching {
            context.startService(
                Intent(context, SshForegroundService::class.java).setAction(SshForegroundService.ACTION_STOP),
            )
        }
    }

    override fun notifySessionLost(serverName: String) {
        // The common contract currently carries only a name. Resolve the still-live manager tab so
        // production notifications carry stable IDs; the shared contract should carry them directly.
        val target = targetsFor(listOf(serverName)).firstOrNull()
            ?: SshNotificationTarget(null, null, serverName)
        notifySessionLost(target)
    }

    fun notifySessionLost(target: SshNotificationTarget) {
        post(
            notificationId = ("session-lost-${target.tabId ?: target.serverId ?: target.serverName}").hashCode(),
            title = "GRack · ${target.serverName.substringBefore('.')} disconnected",
            text = "All reconnect attempts failed. Open the affected SSH tab to reconnect.",
            target = target,
        )
    }

    override fun notifyServiceTimedOut(nodeNames: List<String>) {
        notifyServiceTimedOutTargets(targetsFor(nodeNames).ifEmpty { nodeNames.map { SshNotificationTarget(null, null, it) } })
    }

    fun notifyServiceTimedOutTargets(targets: List<SshNotificationTarget>) {
        post(
            notificationId = SERVICE_TIMED_OUT_ID,
            title = "GRack SSH service stopped",
            text = "The system stopped the SSH session service (${targets.size} session(s)). Reopen an affected SSH tab to reconnect.",
            targets = targets,
        )
    }

    private fun targetsFor(nodeNames: List<String>): List<SshNotificationTarget> = runCatching {
        val manager = GlobalContext.get().get<TerminalSessionManager>()
        manager.tabs.value
            .filter { tab -> tab.server.name in nodeNames || tab.title in nodeNames }
            .map { SshNotificationTarget(it.server.id, it.tabId, it.server.name) }
    }.getOrDefault(emptyList())

    private fun canPost(): Boolean = SurfaceNotifications.canPost(context)

    private fun post(
        notificationId: Int,
        title: String,
        text: String,
        target: SshNotificationTarget? = null,
        targets: List<SshNotificationTarget> = emptyList(),
    ) {
        if (!canPost()) return
        val affected = targets.ifEmpty { listOfNotNull(target) }
        val openIntent = PendingIntent.getActivity(
            context,
            notificationId,
            NotificationIntents.terminal(
                context = context,
                serverId = affected.singleOrNull()?.serverId,
                tabId = affected.singleOrNull()?.tabId,
                serverIds = affected.mapNotNull { it.serverId },
                tabIds = affected.mapNotNull { it.tabId },
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, GlassrackApplication.CHANNEL_SSH_SERVICE)
            .setSmallIcon(com.raulshma.grack.R.drawable.ic_tile_terminal)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openIntent)
        runCatching { NotificationManagerCompat.from(context).notify(notificationId, builder.build()) }
    }

    private companion object {
        val SERVICE_TIMED_OUT_ID: Int = "ssh-service-timed-out".hashCode()
    }
}
