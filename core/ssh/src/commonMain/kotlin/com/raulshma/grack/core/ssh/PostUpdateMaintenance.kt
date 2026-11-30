package com.raulshma.grack.core.ssh

import com.raulshma.grack.core.model.MaintenanceReceipt
import com.raulshma.grack.core.model.MaintenanceState
import com.raulshma.grack.core.model.NodeUpdateReport
import com.raulshma.grack.core.model.ServerHealth

/** Pure recovery transitions. A cleared reboot flag alone is never evidence of health. */
fun beginMaintenance(requestedAtEpochMs: Long, auditId: String? = null) = MaintenanceReceipt(
    requestedAtEpochMs = requestedAtEpochMs,
    state = MaintenanceState.AWAITING_REBOOT,
    auditId = auditId,
)

fun advanceMaintenanceAfterSample(
    receipt: MaintenanceReceipt?,
    freshSampleEpochMs: Long?,
    health: ServerHealth,
    nowEpochMs: Long,
): MaintenanceReceipt? {
    if (receipt == null) return null
    val fresh = freshSampleEpochMs != null &&
        freshSampleEpochMs > receipt.requestedAtEpochMs &&
        health != ServerHealth.OFFLINE &&
        health != ServerHealth.UNKNOWN
    return when (receipt.state) {
        MaintenanceState.AWAITING_REBOOT -> if (fresh) receipt.copy(
            state = MaintenanceState.NODE_RETURNED,
            rebootEvidenceAtEpochMs = nowEpochMs,
        ) else receipt
        MaintenanceState.NODE_RETURNED -> if (fresh) receipt.copy(state = MaintenanceState.HEALTH_VERIFIED) else receipt
        else -> receipt
    }
}

/** Rescan only closes maintenance after a fresh successful health sample was recorded. */
fun completeMaintenanceRescan(
    receipt: MaintenanceReceipt?,
    report: NodeUpdateReport?,
    nowEpochMs: Long,
): MaintenanceReceipt? {
    if (receipt?.state != MaintenanceState.HEALTH_VERIFIED || report == null) return receipt
    return receipt.copy(state = MaintenanceState.RESCAN_COMPLETE, rescanAtEpochMs = nowEpochMs)
}

fun failMaintenance(receipt: MaintenanceReceipt?, reason: String): MaintenanceReceipt? =
    receipt?.copy(state = MaintenanceState.MANUAL_RECOVERY, failure = reason)

fun dismissMaintenance(receipt: MaintenanceReceipt?): MaintenanceReceipt? =
    receipt?.copy(state = MaintenanceState.DISMISSED)

val MaintenanceReceipt?.isPending: Boolean
    get() = this != null && state in setOf(
        MaintenanceState.AWAITING_REBOOT,
        MaintenanceState.NODE_RETURNED,
        MaintenanceState.HEALTH_VERIFIED,
    )

fun MaintenanceReceipt?.statusLabel(): String = when (this?.state) {
    MaintenanceState.AWAITING_REBOOT -> "Awaiting reboot"
    MaintenanceState.NODE_RETURNED -> "Node returned — verifying health"
    MaintenanceState.HEALTH_VERIFIED -> "Health verified — rescan pending"
    MaintenanceState.RESCAN_COMPLETE -> "Recovery complete"
    MaintenanceState.MANUAL_RECOVERY -> "Manual recovery required: ${failure ?: "unknown reason"}"
    MaintenanceState.DISMISSED -> "Maintenance dismissed"
    null -> "No pending maintenance"
}
