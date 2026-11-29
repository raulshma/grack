package com.raulshma.grack.notify

import android.Manifest
import android.app.NotificationManager
import android.os.Build
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.raulshma.grack.GlassrackApplication
import com.raulshma.grack.MainActivity

/** Builds explicit, immutable notification deep links. Never relies on an implicit first node. */
object NotificationIntents {
    fun main(
        context: Context,
        destination: String?,
        serverId: String? = null,
        tabId: String? = null,
        serverIds: List<String> = emptyList(),
        tabIds: List<String> = emptyList(),
        query: String? = null,
        action: String? = null,
        feedback: String? = null,
    ): Intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        destination?.let { putExtra(MainActivity.EXTRA_DEST, it) }
        serverId?.let { putExtra(MainActivity.EXTRA_SERVER_ID, it) }
        tabId?.let { putExtra(MainActivity.EXTRA_TAB_ID, it) }
        if (serverIds.isNotEmpty()) putExtra(MainActivity.EXTRA_SERVER_IDS, serverIds.toTypedArray())
        if (tabIds.isNotEmpty()) putExtra(MainActivity.EXTRA_TAB_IDS, tabIds.toTypedArray())
        query?.let { putExtra(MainActivity.EXTRA_QUERY, it) }
        action?.let { putExtra(MainActivity.EXTRA_ACTION, it) }
        feedback?.let { putExtra(MainActivity.EXTRA_FEEDBACK, it) }
    }

    fun server(context: Context, serverId: String, feedback: String? = null): Intent =
        main(context, MainActivity.DEST_SERVER, serverId = serverId, feedback = feedback)

    fun terminal(
        context: Context,
        serverId: String?,
        tabId: String? = null,
        serverIds: List<String> = emptyList(),
        tabIds: List<String> = emptyList(),
        feedback: String? = null,
    ): Intent = main(
        context,
        MainActivity.DEST_TERMINAL,
        serverId = serverId,
        tabId = tabId,
        serverIds = serverIds,
        tabIds = tabIds,
        feedback = feedback,
    )

    fun pendingIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}

/** Notification feedback with an in-app fallback when POST_NOTIFICATIONS or the channel is off. */
object SurfaceNotifications {
    fun canPost(context: Context): Boolean {
        val runtimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: return false
        return runtimeGranted && manager.areNotificationsEnabled()
    }

    fun post(
        context: Context,
        notificationId: Int,
        title: String,
        text: String,
        destination: String? = null,
        serverId: String? = null,
        tabId: String? = null,
        serverIds: List<String> = emptyList(),
        tabIds: List<String> = emptyList(),
        action: String? = null,
        channel: String = GlassrackApplication.CHANNEL_SCHEDULED,
    ) {
        if (canPost(context)) {
            val intent = destination?.let {
                NotificationIntents.main(
                    context = context,
                    destination = it,
                    serverId = serverId,
                    tabId = tabId,
                    serverIds = serverIds,
                    tabIds = tabIds,
                    action = action,
                )
            }
            val builder = NotificationCompat.Builder(context, channel)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
            intent?.let { builder.setContentIntent(NotificationIntents.pendingIntent(context, notificationId, it)) }
            runCatching { NotificationManagerCompat.from(context).notify(notificationId, builder.build()) }
        } else {
            // Background activity starts are restricted on newer Android; when allowed, the
            // running app receives the same outcome instead of silently dropping it.
            runCatching {
                context.startActivity(
                    NotificationIntents.main(
                        context,
                        destination,
                        serverId = serverId,
                        tabId = tabId,
                        serverIds = serverIds,
                        tabIds = tabIds,
                        action = action,
                        feedback = "$title: $text",
                    ),
                )
            }
        }
    }
}
