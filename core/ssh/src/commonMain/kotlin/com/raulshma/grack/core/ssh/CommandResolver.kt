package com.raulshma.grack.core.ssh

import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.ContainerAction
import com.raulshma.grack.core.model.ContainerInfo
import com.raulshma.grack.core.model.ContainerRuntime
import com.raulshma.grack.core.model.OsPackageUpdate
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.distroFamilyForDistroId

/**
 * The one **ResolvedCommand** for an **Operation intent**: confirmation previews, BLOCKED
 * ledger entries and execution all cross this interface, so a refusal can no longer name a
 * command that would never run.
 *
 * The command is deliberately unprivileged. Privilege wrapping happens behind the
 * audited-operation seam; the mode is reported separately on the **Operation receipt**.
 */
data class ResolvedCommand(
    val command: String,
    val title: String,
    val category: AuditCategory,
)

/** A request to change a **Node**, before it is gated or executed. */
sealed interface OperationIntent {
    data class Container(val container: ContainerInfo, val action: ContainerAction) : OperationIntent
    data class Compose(
        val projectName: String,
        val workingDir: String?,
        val configFiles: String?,
        val verb: String,
    ) : OperationIntent
    data object ApplyOsUpdates : OperationIntent
    data class ApplyFilteredOsUpdates(
        val excludedPackages: Set<String>,
        val pendingPackages: List<OsPackageUpdate>,
    ) : OperationIntent
    data class PullImage(val container: ContainerInfo) : OperationIntent
}

object CommandResolver {
    /** The container engine a **Node** actually has, rather than a hardcoded docker. */
    fun runtimeFor(server: Server): ContainerRuntime =
        if (!server.capabilities.hasDocker && server.capabilities.hasPodman) {
            ContainerRuntime.PODMAN
        } else {
            ContainerRuntime.DOCKER
        }

    fun resolve(server: Server, intent: OperationIntent): ResolvedCommand = when (intent) {
        is OperationIntent.Container -> {
            val container = intent.container
            val bin = container.runtime.binaryName
            val cmd = when (intent.action) {
                ContainerAction.START -> "$bin start ${container.name}"
                ContainerAction.STOP -> "$bin stop ${container.name}"
                ContainerAction.RESTART -> "$bin restart ${container.name}"
                ContainerAction.PAUSE -> "$bin pause ${container.name}"
                ContainerAction.UNPAUSE -> "$bin unpause ${container.name}"
                ContainerAction.KILL -> "$bin kill ${container.name}"
                ContainerAction.REMOVE -> "$bin rm -f ${container.name}"
                ContainerAction.PULL_RECREATE -> {
                    val dir = container.composeWorkingDir
                    val svc = container.composeService
                    if (!dir.isNullOrBlank() && !svc.isNullOrBlank()) {
                        "cd '$dir' && $bin compose pull '$svc' && $bin compose up -d '$svc'"
                    } else {
                        "$bin pull '${container.image}'"
                    }
                }
            }
            ResolvedCommand(
                command = cmd,
                title = "Container ${intent.action.label}: ${container.name}",
                category = AuditCategory.CONTAINER,
            )
        }

        is OperationIntent.Compose -> {
            val composeBin = runtimeFor(server).binaryName
            val fileArgs = intent.configFiles
                ?.split(',')
                .orEmpty()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" ") { "-f ${shellQuote(it)}" }
            val cdPrefix = if (!intent.workingDir.isNullOrBlank()) "cd '${intent.workingDir}' && " else ""
            val base = buildString {
                append(composeBin)
                append(" compose")
                if (intent.workingDir.isNullOrBlank()) append(" -p ").append(shellQuote(intent.projectName))
                if (fileArgs.isNotEmpty()) append(" ").append(fileArgs)
            }
            val cmd = if (intent.verb.trim().equals("update", ignoreCase = true)) {
                "$cdPrefix$base pull && $base up -d"
            } else {
                "$cdPrefix$base ${intent.verb}"
            }
            ResolvedCommand(
                command = cmd,
                title = "Compose ${intent.verb}: ${intent.projectName}",
                category = AuditCategory.CONTAINER,
            )
        }

        OperationIntent.ApplyOsUpdates -> ResolvedCommand(
            command = UpdateProbes.osUpdateApplyCommand(distroFamilyForDistroId(server.capabilities.distroId)),
            title = "Apply OS updates",
            category = AuditCategory.SYSTEM,
        )

        is OperationIntent.ApplyFilteredOsUpdates -> ResolvedCommand(
            command = UpdateProbes.osUpdateApplyCommand(
                distroFamilyForDistroId(server.capabilities.distroId),
                excludedPackages = intent.excludedPackages,
                pendingPackages = intent.pendingPackages,
            ),
            title = "Apply OS updates",
            category = AuditCategory.SYSTEM,
        )

        is OperationIntent.PullImage -> ResolvedCommand(
            command = "${runtimeFor(server).binaryName} pull '${intent.container.image}'",
            title = "Container pull: ${intent.container.name}",
            category = AuditCategory.CONTAINER,
        )
    }
}
