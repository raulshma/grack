package com.raulshma.grack.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.AppWidgetId
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.WidgetClusterSnapshot
import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.currentTimeEpochMs

/** Widgets whose target belongs to one app-widget instance. ClusterPulse deliberately is not one. */
enum class WidgetKind(val key: String) {
    SERVER_TELEMETRY("server_telemetry"),
    CONTAINER_CONTROL("container_control"),
    ACTION_STRIP("action_strip"),
    CLUSTER_PULSE("cluster_pulse"),
    ;

    val requiresNode: Boolean get() = this != CLUSTER_PULSE

    companion object {
        fun fromKey(key: String?): WidgetKind? = entries.firstOrNull { it.key == key }
    }
}

/**
 * Android-local per-instance configuration. No Room column or backup/schema change is needed:
 * launcher widget ids are ephemeral, and deleting a widget deletes its preference.
 */
class WidgetTargetStore(private val context: Context) {
    private val preferences get() = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun selectedServerId(kind: WidgetKind, glanceId: GlanceId): String? {
        if (!kind.requiresNode) return null
        val id = (glanceId as? AppWidgetId)?.appWidgetId ?: return null
        return preferences.getString(key(kind, id), null)?.takeIf { it.isNotBlank() }
    }

    fun select(kind: WidgetKind, glanceId: GlanceId, serverId: String) {
        val id = (glanceId as? AppWidgetId)?.appWidgetId ?: return
        check(kind.requiresNode)
        preferences.edit().putString(key(kind, id), serverId).apply()
    }

    fun clear(kind: WidgetKind, glanceId: GlanceId) {
        val id = (glanceId as? AppWidgetId)?.appWidgetId ?: return
        preferences.edit().remove(key(kind, id)).apply()
    }

    private fun key(kind: WidgetKind, appWidgetId: Int) = "${kind.key}_$appWidgetId"

    private companion object {
        const val PREFERENCES = "glassrack_widget_targets"
    }
}

data class WidgetTarget(
    val configuredServerId: String?,
    val server: Server?,
    val clusterWide: Boolean = false,
) {
    val needsConfiguration: Boolean get() = !clusterWide && configuredServerId == null
    val isMissing: Boolean get() = !clusterWide && configuredServerId != null && server == null
}

/** Pure target resolution, shared by rendering and action-time revalidation. */
object WidgetTargetResolver {
    fun resolve(
        kind: WidgetKind,
        configuredServerId: String?,
        servers: List<Server>,
    ): WidgetTarget = if (!kind.requiresNode) {
        WidgetTarget(configuredServerId = null, server = null, clusterWide = true)
    } else {
        WidgetTarget(
            configuredServerId = configuredServerId,
            server = configuredServerId?.let { id -> servers.firstOrNull { it.id == id } },
        )
    }

    fun resolve(
        kind: WidgetKind,
        configuredServerId: String?,
        snapshot: WidgetClusterSnapshot,
    ): WidgetTarget = resolve(kind, configuredServerId, snapshot.servers)

    fun wolTargets(servers: List<Server>): List<Server> = servers.filter { it.macAddress.isNotBlank() }
}

/** A retained sample is labelled stale instead of being rendered as an absent/zero reading. */
data class WidgetFreshness(
    val ageLabel: String?,
    val isStale: Boolean,
) {
    val statusLabel: String?
        get() = when {
            ageLabel == null -> "No cache"
            isStale -> "Stale · $ageLabel"
            else -> ageLabel
        }
}

object WidgetFreshnessResolver {
    fun resolve(
        timestampEpochMs: Long?,
        nowEpochMs: Long = currentTimeEpochMs(),
        pollIntervalSec: Int = 15 * 60,
    ): WidgetFreshness {
        if (timestampEpochMs == null || timestampEpochMs <= 0L) return WidgetFreshness(null, false)
        // A retained sample is stale once its own poll interval has elapsed; it is still shown
        // with an age label instead of being rendered as an absent or zero reading.
        val staleAfterMs = pollIntervalSec.coerceAtLeast(1) * 1_000L
        return WidgetFreshness(
            ageLabel = Formatters.formatWidgetAge(timestampEpochMs, nowEpochMs),
            isStale = nowEpochMs - timestampEpochMs >= staleAfterMs,
        )
    }
}
