package com.raulshma.grack.widget

import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.ssh.ContainerStateCache
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.feature.actiongate.GateDecision
import com.raulshma.grack.feature.actiongate.decideGate
import com.raulshma.grack.feature.servers.WidgetPendingContainerAction
import kotlinx.coroutines.flow.first

/** A widget tap after the Android adapter has turned loose Glance parameters into domain data. */
internal sealed interface WidgetAction {
    data class Poll(val kind: WidgetKind, val target: WidgetTarget) : WidgetAction
    data class ToggleContainer(
        val target: WidgetTarget,
        val containerName: String,
        val actionName: String,
    ) : WidgetAction
    data class SendWol(val target: WidgetTarget) : WidgetAction
}

internal enum class WidgetActionStatus { DONE, BLOCKED, STAGED }

internal data class WidgetActionResult(
    val status: WidgetActionStatus,
    val title: String,
    val success: Boolean = true,
    val detail: String = "",
    val staged: WidgetPendingContainerAction? = null,
    val missingTarget: Boolean = false,
)

/**
 * The one place widget gating, refusals and execution live. Glance callbacks are thin adapters:
 * they parse string parameters, resolve the target and render the returned outcome. Everything
 * that can refuse an action writes exactly one BLOCKED entry here, with the real reason.
 */
internal class WidgetActionRunner(
    private val repository: GlassrackRepository,
    private val controller: HomelabController,
    private val containerCache: ContainerStateCache?,
) {
    suspend fun perform(action: WidgetAction): WidgetActionResult = when (action) {
        is WidgetAction.Poll -> poll(action)
        is WidgetAction.ToggleContainer -> toggleContainer(action)
        is WidgetAction.SendWol -> sendWol(action)
    }

    private suspend fun poll(action: WidgetAction.Poll): WidgetActionResult {
        val target = action.target
        if (target.needsConfiguration || target.isMissing) {
            return WidgetActionResult(
                WidgetActionStatus.BLOCKED,
                title = action.kind.name,
                success = false,
                missingTarget = true,
            )
        }
        return WidgetActionResult(
            WidgetActionStatus.DONE,
            title = action.kind.name,
            detail = target.server?.name.orEmpty(),
        )
    }

    private suspend fun toggleContainer(action: WidgetAction.ToggleContainer): WidgetActionResult {
        val target = action.target
        val server = target.server
        val parsed = runCatching { ContainerAction.valueOf(action.actionName) }.getOrNull()
        val actionTitle = "Container ${parsed?.label ?: action.actionName}: ${action.containerName} (widget)"

        if (server == null) {
            val reason = if (target.needsConfiguration) "Widget has no selected node" else "Selected node no longer exists"
            controller.recordBlockedAction(
                server = null,
                category = AuditCategory.CONTAINER,
                actionTitle = actionTitle,
                command = "${action.actionName.lowercase()} ${action.containerName}",
                reason = reason,
                triggerSource = TriggerSource.WIDGET,
            )
            return WidgetActionResult(
                WidgetActionStatus.BLOCKED, title = "Container widget", success = false,
                detail = reason, missingTarget = true,
            )
        }
        if (parsed == null) {
            controller.recordBlockedAction(
                server, AuditCategory.CONTAINER, actionTitle,
                "${action.actionName} ${action.containerName}",
                "Unsupported widget action", TriggerSource.WIDGET,
            )
            return WidgetActionResult(
                WidgetActionStatus.BLOCKED, title = "Widget action blocked", success = false,
                detail = "Unsupported action: ${action.actionName}",
            )
        }

        // Re-read immediately before execution: Safe Mode and the confirmation policy can
        // change while a widget stays on screen.
        val prefs = repository.preferences.first()
        when (decideGate(prefs, parsed.isDestructive)) {
            GateDecision.SAFE_MODE -> {
                controller.recordBlockedAction(
                    server, AuditCategory.CONTAINER, actionTitle,
                    "${parsed.name.lowercase()} ${action.containerName}",
                    "Safe Read-Only Mode is active", TriggerSource.WIDGET,
                )
                return WidgetActionResult(
                    WidgetActionStatus.BLOCKED, title = "Widget action blocked", success = false,
                    detail = "Safe Read-Only Mode is active",
                )
            }
            GateDecision.CONFIRM_DIALOG, GateDecision.BIOMETRIC ->
                return WidgetActionResult(
                    WidgetActionStatus.STAGED, title = actionTitle,
                    staged = WidgetPendingContainerAction(server.id, action.containerName, parsed),
                )
            GateDecision.EXECUTE -> Unit
        }
        val container = containerCache?.containersFor(server.id)
            ?.firstOrNull { it.name == action.containerName }
        if (container == null) {
            controller.recordBlockedAction(
                server, AuditCategory.CONTAINER, actionTitle,
                "${parsed.name.lowercase()} ${action.containerName}",
                "Container is no longer present in the cached target state", TriggerSource.WIDGET,
            )
            return WidgetActionResult(
                WidgetActionStatus.BLOCKED, title = "Widget action blocked", success = false,
                detail = "${action.containerName} is no longer cached",
            )
        }
        val result = controller.performContainerAction(server, container, parsed, TriggerSource.WIDGET)
        return WidgetActionResult(
            WidgetActionStatus.DONE,
            title = "Container ${parsed.label}",
            success = result.exitCode == 0,
            detail = "${container.name}: " + if (result.exitCode == 0) "completed" else "failed (exit ${result.exitCode})",
        )
    }

    private suspend fun sendWol(action: WidgetAction.SendWol): WidgetActionResult {
        val server = action.target.server
        if (server == null) {
            val reason = if (action.target.needsConfiguration) "Widget has no selected node" else "Selected node no longer exists"
            controller.recordBlockedAction(
                null, AuditCategory.POWER, "Widget Wake-on-LAN", "wol", reason, TriggerSource.WIDGET,
            )
            return WidgetActionResult(
                WidgetActionStatus.BLOCKED, title = "Quick Strip", success = false,
                detail = reason, missingTarget = true,
            )
        }
        if (decideGate(repository.preferences.first(), destructive = true) == GateDecision.SAFE_MODE) {
            controller.recordBlockedAction(
                server, AuditCategory.POWER, "Widget Wake-on-LAN", "wol ${server.macAddress}",
                "Safe Read-Only Mode is active", TriggerSource.WIDGET,
            )
            return WidgetActionResult(
                WidgetActionStatus.BLOCKED, title = "Wake blocked", success = false,
                detail = "Safe Read-Only Mode is active",
            )
        }
        val result = controller.sendWakeOnLan(server, TriggerSource.WIDGET)
        return WidgetActionResult(
            WidgetActionStatus.DONE,
            title = "Wake ${server.name.substringBefore('.')}",
            success = result.isSuccess,
            detail = result.exceptionOrNull()?.message ?: "Magic packet sent",
        )
    }
}
