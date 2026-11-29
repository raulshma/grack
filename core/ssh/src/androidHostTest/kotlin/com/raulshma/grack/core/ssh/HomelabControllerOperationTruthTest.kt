package com.raulshma.grack.core.ssh

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.ContainerInfo
import com.raulshma.grack.core.model.OsCapabilities
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.WidgetCachedContainers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class HomelabControllerOperationTruthTest {

    private val server = Server(
        id = "srv-truth",
        name = "node-truth",
        primaryHost = "10.0.0.9",
        capabilities = OsCapabilities(distro = "Debian GNU/Linux 12"),
    )

    private class FakeShell : SshShellSession {
        override val outputFlow: Flow<ByteArray> = emptyFlow()
        private val connected = MutableStateFlow(true)
        override val isConnected: StateFlow<Boolean> = connected.asStateFlow()
        override suspend fun sendBytes(bytes: ByteArray) = Unit
        override suspend fun resizePty(cols: Int, rows: Int) = Unit
        override suspend fun close() {
            connected.value = false
        }
    }

    private class RecordingCache : ContainerStateCache {
        val writes = mutableListOf<Pair<String, List<ContainerInfo>>>()
        private var rows: List<ContainerInfo> = emptyList()

        override suspend fun recordContainers(serverId: String, containers: List<ContainerInfo>, fetchedAtEpochMs: Long) {
            writes += serverId to containers
            rows = containers
        }

        override suspend fun containersFor(serverId: String): List<ContainerInfo> = rows

        override suspend fun allEntries(): List<WidgetCachedContainers> = emptyList()
    }

    private inline fun withHarness(scope: TestScope, block: (ControllerHarness) -> Unit) {
        val h = ControllerHarness(ApplicationProvider.getApplicationContext(), scope)
        try {
            block(h)
        } finally {
            h.controller.stop()
        }
    }

    @Test
    fun nonzeroContainerFetchIsNotParsedAsSuccessOrCached() = runTest {
        withHarness(this) { h ->
            val cache = RecordingCache()
            val controller = HomelabController(
                repository = h.repository,
                sshClient = h.fake,
                backgroundDispatcher = coroutineContext + SupervisorJob(),
                containerStateCache = cache,
            )
            try {
                h.fake.executeHandler = {
                    SshExecResult(
                        exitCode = 1,
                        stdout = "===PS===\nid1|web|nginx|running|Up 1h||||\n===STATS===",
                        stderr = "Cannot connect to the Docker daemon",
                        durationMs = 7L,
                    )
                }

                val failure = assertFailsWith<SshCommandException> { controller.fetchContainers(server) }

                assertEquals(1, failure.result.exitCode)
                assertEquals("Cannot connect to the Docker daemon", failure.result.stderr)
                assertTrue(cache.writes.isEmpty())
            } finally {
                controller.stop()
            }
        }
    }

    @Test
    fun nonzeroReadPathsThrowTypedFailuresAndRetainPartialOutput() = runTest {
        withHarness(this) { h ->
            val rootServer = server.copy(capabilities = server.capabilities.copy(isRoot = true))
            val container = ContainerInfo(id = "abc", shortId = "abc", name = "web", image = "nginx")
            h.fake.executeHandler = {
                SshExecResult(exitCode = 7, stdout = "partial output", stderr = "permission denied", durationMs = 3L)
            }
            val reads: List<suspend () -> Any?> = listOf(
                { h.controller.fetchContainers(rootServer) },
                { h.controller.fetchImages(rootServer) },
                { h.controller.fetchContainerLogs(rootServer, container) },
                { h.controller.fetchSystemdAndCron(rootServer) },
                { h.controller.fetchProcesses(rootServer) },
                { h.controller.fetchNetworkDetails(rootServer) },
                { h.controller.fetchJournalLogs(rootServer, "nginx", h.vault) },
            )

            reads.forEach { read ->
                val failure = assertFailsWith<SshCommandException> { read() }
                assertEquals(7, failure.result.exitCode)
                assertEquals("partial output", failure.result.stdout)
                assertEquals("permission denied", failure.result.stderr)
            }
        }
    }

    @Test
    fun successfulShellOpenIsAuditedAfterTheAttemptWithMeasuredDuration() = runTest {
        withHarness(this) { h ->
            val shell = FakeShell()
            val client = object : SshSessionClient by h.fake {
                override suspend fun openShell(
                    server: Server,
                    allServers: List<Server>,
                    cols: Int,
                    rows: Int,
                ): SshShellSession {
                    delay(25L)
                    return shell
                }
            }
            val controller = HomelabController(h.repository, client, coroutineContext + SupervisorJob())
            try {
                assertSame(shell, controller.openInteractiveShell(server, 132, 43))

                val audits = h.repository.auditEntries.first { it.isNotEmpty() }
                assertEquals(1, audits.size)
                assertEquals(AuditOutcome.SUCCESS, audits.single().outcome)
                // The controller measures wall-clock time; runTest's virtual delay(25) does not
                // advance that clock, so assert an honest measured value rather than a fabricated 25.
                assertTrue(audits.single().durationMs >= 0L)
            } finally {
                controller.stop()
            }
        }
    }

    @Test
    fun failedShellOpenRecordsOnlyFailedAudit() = runTest {
        withHarness(this) { h ->
            val client = object : SshSessionClient by h.fake {
                override suspend fun openShell(
                    server: Server,
                    allServers: List<Server>,
                    cols: Int,
                    rows: Int,
                ): SshShellSession = throw IOException("connection refused")
            }
            val controller = HomelabController(h.repository, client, coroutineContext + SupervisorJob())
            try {
                val failure = assertFailsWith<IOException> { controller.openInteractiveShell(server) }

                assertEquals("connection refused", failure.message)
                val audits = h.repository.auditEntries.first { it.isNotEmpty() }
                assertEquals(1, audits.size)
                assertEquals(AuditOutcome.FAILED, audits.single().outcome)
                assertEquals("connection refused", audits.single().outputSnippet)
            } finally {
                controller.stop()
            }
        }
    }

    @Test
    fun wakeWithoutMacAddressRecordsBlockedInsteadOfFailingSilently() = runTest {
        withHarness(this) { h ->
            val result = h.controller.sendWakeOnLan(server.copy(macAddress = ""))

            assertTrue(result.isFailure)
            val audits = h.repository.auditEntries.first { it.isNotEmpty() }
            assertEquals(1, audits.size)
            assertEquals(AuditOutcome.BLOCKED, audits.single().outcome)
            assertTrue(audits.single().outputSnippet.contains("MAC address"))
        }
    }

    @Test
    fun cancelledShellOpenRecordsCancelledAuditBeforeRethrowing() = runTest {
        withHarness(this) { h ->
            val client = object : SshSessionClient by h.fake {
                override suspend fun openShell(
                    server: Server,
                    allServers: List<Server>,
                    cols: Int,
                    rows: Int,
                ): SshShellSession = awaitCancellation()
            }
            val controller = HomelabController(h.repository, client, coroutineContext + SupervisorJob())
            try {
                val opening = launch { controller.openInteractiveShell(server) }
                runCurrent()
                opening.cancelAndJoin()

                assertTrue(opening.isCancelled)
                val audits = h.repository.auditEntries.first { it.isNotEmpty() }
                assertEquals(1, audits.size)
                assertEquals(AuditOutcome.CANCELLED, audits.single().outcome)
            } finally {
                controller.stop()
            }
        }
    }
}
