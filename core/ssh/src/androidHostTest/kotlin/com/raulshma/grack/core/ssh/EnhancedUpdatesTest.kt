package com.raulshma.grack.core.ssh

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.BatchTargetMode
import com.raulshma.grack.core.model.DistroFamily
import com.raulshma.grack.core.model.NodeUpdateConfig
import com.raulshma.grack.core.model.OsCapabilities
import com.raulshma.grack.core.model.OsPackageUpdate
import com.raulshma.grack.core.model.OsScanStatus
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.UpdateBatchAction
import com.raulshma.grack.core.model.UpdateLogKind
import com.raulshma.grack.core.model.UpdateLogStatus
import com.raulshma.grack.core.model.UpdatePolicy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class EnhancedUpdatesTest {

    private val debA = Server(
        id = "srv-a",
        name = "deb-a",
        primaryHost = "10.0.0.10",
        tags = listOf("prod"),
        capabilities = OsCapabilities(
            distro = "Debian 12",
            distroId = "debian",
            isRoot = true,
            hasDocker = true,
            hasDockerCompose = true,
            probeVersion = TelemetryParsers.CAPABILITIES_PROBE_VERSION,
        ),
        updatePolicy = UpdatePolicy.AUTO,
        updateOs = true,
        updateContainers = true,
    )

    private val debB = debA.copy(id = "srv-b", name = "deb-b", primaryHost = "10.0.0.11", tags = listOf("staging"))

    private fun harness(scope: TestScope): ControllerHarness {
        val h = ControllerHarness(ApplicationProvider.getApplicationContext(), scope)
        h.controller.pollingGate.pause("enhanced-updates-test")
        return h
    }

    private fun enhancedTest(block: suspend (ControllerHarness) -> Unit) = runTest {
        val h = harness(this)
        try {
            block(h)
        } finally {
            h.controller.stop()
        }
    }

    @Test
    fun filteredOsApplyCommandsExcludePackagesAndNeverContainReboot() {
        val pending = listOf(OsPackageUpdate("curl"), OsPackageUpdate("openssl"), OsPackageUpdate("linux-image-amd64"))
        val excluded = setOf("linux-image-amd64")

        val debCmd = UpdateProbes.osUpdateApplyCommand(DistroFamily.DEBIAN, excluded, pending)
        assertTrue(debCmd.contains("install --only-upgrade"))
        assertTrue(debCmd.contains("curl"))
        assertTrue(debCmd.contains("openssl"))
        assertFalse(debCmd.contains("linux-image-amd64"))

        val rhelCmd = UpdateProbes.osUpdateApplyCommand(DistroFamily.RHEL, excluded, pending)
        assertTrue(rhelCmd.contains("dnf -y upgrade --exclude="))
        assertTrue(rhelCmd.contains("linux-image-amd64"))

        val archCmd = UpdateProbes.osUpdateApplyCommand(DistroFamily.ARCH, excluded, pending)
        assertTrue(archCmd.contains("pacman -Syu --noconfirm --ignore"))

        val apkCmd = UpdateProbes.osUpdateApplyCommand(DistroFamily.ALPINE, excluded, pending)
        assertTrue(apkCmd.contains("apk add --upgrade"))
        assertFalse(apkCmd.contains("linux-image-amd64"))

        listOf(debCmd, rhelCmd, archCmd, apkCmd).forEach { cmd ->
            assertFalse(cmd.contains("reboot"))
            assertFalse(cmd.contains("shutdown"))
        }

        // All packages excluded -> empty command
        val allExcluded = setOf("curl", "openssl", "linux-image-amd64")
        assertEquals("", UpdateProbes.osUpdateApplyCommand(DistroFamily.DEBIAN, allExcluded, pending))
    }

    @Test
    fun scanAndApplyRecordCompletePersistedAndLiveLogs() = enhancedTest { h ->
        h.repository.upsertServer(debA)
        h.fake.executeHandler = { req ->
            when {
                req.command.contains("===OSUPD===") -> SshExecResult(
                    0,
                    "===OSUPD===\nListing...\ncurl/bookworm 8.5.0-1 amd64 [upgradable from: 8.4.0-1]\n__APT_LIST_EXIT__=0\n",
                    "",
                    10L,
                )
                req.command.contains("===PS===") -> SshExecResult(0, "===PS===\n", "", 2L)
                req.command.contains("===REBOOTCHK===") -> SshExecResult(0, "===REBOOTCHK===\nREBOOT_REQUIRED=0\n__NR_EXIT__=skip\n", "", 1L)
                else -> SshExecResult(0, "ok", "", 1L)
            }
        }
        h.fake.streamChunkSource = { onChunk ->
            onChunk("Reading package lists...\n")
            onChunk("Setting up curl (8.5.0-1)...\n")
        }
        h.fake.streamHandler = { SshExecResult(0, "Reading package lists...\nSetting up curl (8.5.0-1)...\n", "", 50L) }

        val scanReport = h.controller.scanNodeUpdates(debA, h.vault, TriggerSource.UI)
        assertEquals(1, scanReport.osUpdateCount)

        h.controller.applyOsUpdatesOperation(debA, h.vault, TriggerSource.UI)

        val logs = h.repository.updateLogs.first { it.size >= 2 }
        val scanLog = logs.first { it.kind == UpdateLogKind.SCAN }
        assertEquals(UpdateLogStatus.SUCCEEDED, scanLog.status)
        assertTrue(scanLog.logText.contains("curl/bookworm 8.5.0-1"))

        val applyLog = logs.first { it.kind == UpdateLogKind.OS_APPLY }
        assertEquals(UpdateLogStatus.SUCCEEDED, applyLog.status)
        assertTrue(applyLog.logText.contains("Setting up curl (8.5.0-1)"))
    }

    @Test
    fun batchUpdateRespectsParticipationExclusionsAndWritesParentLog() = enhancedTest { h ->
        h.repository.upsertServer(debA)
        h.repository.upsertServer(debB)
        // Exclude debB from updates; exclude linux-image-amd64 on debA
        h.repository.updateNodeUpdateConfig(
            debA.id,
            NodeUpdateConfig(
                enabled = true,
                includeOsUpdates = true,
                includeContainerUpdates = true,
                excludedOsPackages = setOf("linux-image-amd64"),
                excludedContainers = setOf("db"),
            ),
        )
        h.repository.updateNodeUpdateConfig(debB.id, NodeUpdateConfig(enabled = false))

        h.fake.executeHandler = { req ->
            when {
                req.command.contains("===OSUPD===") -> SshExecResult(
                    0,
                    "===OSUPD===\nListing...\n" +
                        "curl/bookworm 8.5.0-1 amd64 [upgradable from: 8.4.0-1]\n" +
                        "linux-image-amd64/bookworm 6.1.2 amd64 [upgradable from: 6.1.1]\n" +
                        "__APT_LIST_EXIT__=0\n",
                    "",
                    5L,
                )
                req.command.contains("===PS===") -> SshExecResult(
                    0,
                    "===PS===\nc1|app|nginx:latest|running|Up 1h|||||\nc2|db|postgres:16|running|Up 1h|||||\n",
                    "",
                    5L,
                )
                req.command.contains("===IMAGES===") -> SshExecResult(
                    0,
                    "===IMAGES===\nsha256:aaa|nginx|latest|sha256:local1|100MB|1d ago\nsha256:bbb|postgres|16|sha256:local2|300MB|1d ago\n",
                    "",
                    5L,
                )
                req.command.contains("===BUILDX===") -> SshExecResult(
                    0,
                    "===BUILDX===\n__BUILDX__=ok\n" +
                        "__PROBE__|0|sha256:remote1|nginx:latest|\n" +
                        "__PROBE__|0|sha256:remote2|postgres:16|\n" +
                        "===DRIVER===\noverlay2\n",
                    "",
                    5L,
                )
                req.command.contains("===REBOOTCHK===") -> SshExecResult(0, "===REBOOTCHK===\nREBOOT_REQUIRED=0\n__NR_EXIT__=skip\n", "", 1L)
                else -> SshExecResult(0, "ok", "", 1L)
            }
        }
        h.fake.streamHandler = { SshExecResult(0, "ok", "", 5L) }

        val action = UpdateBatchAction(
            id = "batch-test",
            name = "Cluster Rollout",
            scanBeforeApply = true,
            applyOsUpdates = true,
            applyComposeStacks = true,
            applyStandaloneContainers = true,
            pruneDanglingImages = true,
            rescanAfterApply = false,
            targetMode = BatchTargetMode.ALL_PARTICIPATING,
        )

        val summary = h.controller.runUpdateBatchAction(action, h.vault, TriggerSource.UI)

        assertEquals(1, summary.targetCount)
        assertEquals(1, summary.succeededCount)
        assertEquals(0, summary.failedCount)

        // debB was excluded so zero SSH commands touched it
        assertTrue(h.fake.executeRequests.none { it.server.id == debB.id })
        assertTrue(h.fake.streamRequests.none { it.server.id == debB.id })

        // OS apply on debA upgraded only curl, never linux-image-amd64
        val osApply = h.fake.streamRequests.first { it.command.contains("apt-get") }
        assertTrue(osApply.command.contains("curl"))
        assertFalse(osApply.command.contains("linux-image-amd64"))

        // Container pull updated app (nginx), skipped excluded db (postgres)
        assertTrue(h.fake.streamRequests.any { it.command.contains("pull 'nginx:latest'") })
        assertTrue(h.fake.streamRequests.none { it.command.contains("postgres:16") })

        // Image prune ran after container update
        assertTrue(h.fake.executeRequests.any { it.command.contains("image prune -f") })

        val batchLog = h.repository.getUpdateLogById(summary.logId)!!
        assertEquals(UpdateLogKind.BATCH_RUN, batchLog.kind)
        assertEquals(UpdateLogStatus.SUCCEEDED, batchLog.status)
        assertTrue(batchLog.logText.contains("Excluded (participation off): deb-b"))
    }

    @Test
    fun scheduledBatchAndAutoRespectParticipationAndSafeReadOnlyMode() = enhancedTest { h ->
        h.repository.upsertServer(debA)
        h.repository.updateNodeUpdateConfig(debA.id, NodeUpdateConfig(enabled = false))

        val coordinator = ScheduledRunCoordinator(h.repository, h.controller, h.vault)
        // AUTO update skips node when participation is disabled
        assertEquals(AutoUpdateOutcome.NotApplicable, coordinator.runScheduledAutoUpdate(debA.id))

        // Re-enable participation and configure a scheduled batch under Safe Read-Only Mode
        h.repository.updateNodeUpdateConfig(debA.id, NodeUpdateConfig(enabled = true))
        h.repository.updatePreferences { it.copy(safeReadOnlyMode = true) }
        val batch = UpdateBatchAction(
            id = "sched-b1",
            name = "Scheduled Patch",
            enabled = true,
            applyOsUpdates = true,
            schedule = com.raulshma.grack.core.model.UpdateBatchSchedule(),
        )
        h.repository.upsertUpdateBatchAction(batch)

        val outcome = coordinator.runScheduledBatchUpdate(batch.id)
        assertTrue(outcome is BatchUpdateOutcome.BlockedSafeReadOnly)
        val audits = h.repository.auditEntries.first { it.isNotEmpty() }
        assertEquals(AuditOutcome.BLOCKED, audits.first().outcome)
        assertEquals(TriggerSource.SCHEDULED, audits.first().triggerSource)
    }

    @Test
    fun disabledOsUpdatesInNodeConfigSkipsOsScanCleanly() = enhancedTest { h ->
        h.repository.upsertServer(debA.copy(capabilities = debA.capabilities.copy(hasDocker = false)))
        h.repository.updateNodeUpdateConfig(debA.id, NodeUpdateConfig(enabled = true, includeOsUpdates = false))

        val report = h.controller.scanNodeUpdates(debA.copy(capabilities = debA.capabilities.copy(hasDocker = false)), h.vault)
        assertEquals(OsScanStatus.DISABLED, report.os?.status)
        assertTrue(h.fake.executeRequests.none { it.command.contains("===OSUPD===") })
    }
}
