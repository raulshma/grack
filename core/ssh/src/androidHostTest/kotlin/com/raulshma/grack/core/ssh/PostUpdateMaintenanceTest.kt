package com.raulshma.grack.core.ssh

import com.raulshma.grack.core.model.MaintenanceState
import com.raulshma.grack.core.model.NodeUpdateReport
import com.raulshma.grack.core.model.ServerHealth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Durable recovery ordering: no false healthy state from a cleared reboot flag alone. */
class PostUpdateMaintenanceTest {

    private val report = NodeUpdateReport(scannedAtEpochMs = 1_000L)

    @Test
    fun clearedRebootFlagWithoutAFreshSampleCannotAdvance() {
        val receipt = beginMaintenance(requestedAtEpochMs = 10_000L)
        assertEquals(MaintenanceState.AWAITING_REBOOT, receipt.state)
        val unchanged = advanceMaintenanceAfterSample(receipt, null, ServerHealth.ONLINE, 20_000L)
        assertEquals(MaintenanceState.AWAITING_REBOOT, unchanged?.state)
        val stale = advanceMaintenanceAfterSample(receipt, 9_999L, ServerHealth.ONLINE, 20_000L)
        assertEquals(MaintenanceState.AWAITING_REBOOT, stale?.state)
    }

    @Test
    fun freshSampleThenSuccessfulRescanCompletesRecovery() {
        var receipt: com.raulshma.grack.core.model.MaintenanceReceipt? = beginMaintenance(10_000L)
        receipt = advanceMaintenanceAfterSample(receipt, 11_000L, ServerHealth.ONLINE, 11_500L)
        assertEquals(MaintenanceState.NODE_RETURNED, receipt?.state)
        receipt = advanceMaintenanceAfterSample(receipt, 12_000L, ServerHealth.WARNING, 12_500L)
        assertEquals(MaintenanceState.HEALTH_VERIFIED, receipt?.state)
        assertEquals(
            MaintenanceState.HEALTH_VERIFIED,
            completeMaintenanceRescan(receipt, null, 13_000L)?.state,
        )
        receipt = completeMaintenanceRescan(receipt, report, 13_000L)
        assertEquals(MaintenanceState.RESCAN_COMPLETE, receipt?.state)
        assertEquals(13_000L, receipt?.rescanAtEpochMs)
        assertTrue(!(receipt?.isPending ?: true))
    }

    @Test
    fun failureAndDismissAreHonestTerminalStates() {
        val failed = failMaintenance(beginMaintenance(1_000L), "persistence failed")
        assertEquals(MaintenanceState.MANUAL_RECOVERY, failed?.state)
        assertEquals("persistence failed", failed?.failure)
        assertEquals(MaintenanceState.DISMISSED, dismissMaintenance(beginMaintenance(1_000L))?.state)
    }

    @Test
    fun failedHealthSampleKeepsMaintenancePending() {
        val receipt = beginMaintenance(10_000L)
        val result = advanceMaintenanceAfterSample(receipt, 11_000L, ServerHealth.OFFLINE, 12_000L)
        assertEquals(MaintenanceState.AWAITING_REBOOT, result?.state)
    }
}
