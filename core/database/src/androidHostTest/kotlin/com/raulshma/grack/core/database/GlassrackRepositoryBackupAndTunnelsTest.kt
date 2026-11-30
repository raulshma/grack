package com.raulshma.grack.core.database

import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.raulshma.grack.core.model.AlertMetric
import com.raulshma.grack.core.model.AlertRule
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.EncryptedBackupBundle
import com.raulshma.grack.core.model.GlassrackBackupPayload
import com.raulshma.grack.core.model.PortForwardTunnel
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.Snippet
import com.raulshma.grack.core.model.SshKeyAlgorithm
import com.raulshma.grack.core.model.SshKeyRecord
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.security.SecureVault
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import okio.Path.Companion.toPath
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Repository-level tests over an in-memory Room database: tunnels cascade on server delete
 * and the backup payload round-trips (tunnels + ssh key metadata survive an export/import
 * into a fresh database). Hermetic: no sockets, no real vault secrets (servers carry no
 * credentialVaultId), backup crypto is passphrase-based JCE.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class GlassrackRepositoryBackupAndTunnelsTest {

    private data class RepositoryHandle(
        val repository: GlassrackRepository,
        private val database: GlassrackDatabase,
        private val dataStoreScope: CoroutineScope,
    ) {
        fun close() {
            dataStoreScope.cancel()
            database.close()
        }
    }

    private fun repository(scope: TestScope): RepositoryHandle {
        val queryContext = scope.coroutineContext.minusKey(Job)
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-repo-test-${UUID.randomUUID()}.preferences_pb")
            .absolutePath
            .toPath()
        val database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            GlassrackDatabase::class.java,
        ).setQueryCoroutineContext(queryContext).build()
        // DataStore file IO must not run on the virtual-time dispatcher: backup apply holds a
        // real-thread Room transaction while writing preferences, which would deadlock.
        val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        return RepositoryHandle(
            repository = GlassrackRepository(
                db = database,
                vault = SecureVault(ApplicationProvider.getApplicationContext()),
                preferencesStore = PreferencesStore(
                    PreferenceDataStoreFactory.createWithPath(
                        scope = dataStoreScope,
                        produceFile = { prefsPath },
                    ),
                ),
            ),
            database = database,
            dataStoreScope = dataStoreScope,
        )
    }

    private inline fun withRepositories(
        scope: TestScope,
        count: Int = 1,
        block: (List<GlassrackRepository>) -> Unit,
    ) {
        val handles = List(count) { repository(scope) }
        try {
            block(handles.map { it.repository })
        } finally {
            handles.asReversed().forEach { it.close() }
        }
    }

    private val server = Server(id = "srv-1", name = "node-a", primaryHost = "10.0.0.5")

    private fun tunnel(id: String, serverId: String = server.id) = PortForwardTunnel(
        id = id,
        serverId = serverId,
        label = "Forward $id",
        localPort = 8096,
        remoteHost = "127.0.0.1",
        remotePort = 8096,
    )

    private val keyRecord = SshKeyRecord(
        id = "key-1",
        alias = "lab-ed25519",
        algorithm = SshKeyAlgorithm.ED25519,
        publicKeyOpenSsh = "ssh-ed25519 AAAA",
        fingerprintSha256 = "SHA256:abc",
        privateKeyVaultRef = "key_lab",
        hasPassphrase = false,
        createdAtEpochMs = 1L,
    )

    @Test
    fun deleteServerAlsoRemovesTheNodesTunnels() = runTest {
        withRepositories(this) { repos ->
            val repo = repos.single()
            repo.upsertServer(server)
            repo.upsertServer(Server(id = "srv-2", name = "node-b", primaryHost = "10.0.0.6"))
            repo.upsertTunnel(tunnel("tun-1"))
            repo.upsertTunnel(tunnel("tun-2"))
            repo.upsertTunnel(tunnel("tun-other", serverId = "srv-2"))

            assertEquals(3, repo.tunnels.first().size)

            repo.deleteServer(server.id)

            val remaining = repo.tunnels.first()
            assertEquals(listOf("tun-other"), remaining.map { it.id })
            assertEquals(listOf("srv-2"), remaining.map { it.serverId }.distinct())
        }
    }

    @Test
    fun deleteServerWithoutTunnelsIsANoOpForTheTunnelTable() = runTest {
        withRepositories(this) { repos ->
            val repo = repos.single()
            repo.upsertServer(server)
            repo.deleteServer(server.id)
            assertTrue(repo.tunnels.first().isEmpty())
        }
    }

    @Test
    fun backupV2RoundTripCarriesTunnelsAndSshKeyMetadataIntoAFreshDatabase() = runTest {
        withRepositories(this, count = 2) { (source, target) ->
            source.upsertServer(server)
            source.upsertTunnel(tunnel("tun-1"))
            source.upsertTunnel(tunnel("tun-2", serverId = server.id).copy(localPort = 8123))
            source.saveSshKey(
                record = keyRecord,
                privateKeyPem = "not-a-real-key", // stored in the device vault, never in the backup
                passphrase = null,
            )

            val bundleJson = source.exportEncryptedBackup(passphrase = "correct horse", nowEpochMs = 42L)
            val plan = target.previewEncryptedBackupRestore(bundleJson, passphrase = "correct horse")
            assertEquals(2, plan.preview.payloadVersion)
            assertEquals(1, plan.preview.counts.servers)
            assertEquals(2, plan.preview.counts.tunnels)
            assertEquals(1, plan.preview.counts.sshKeyMetadata)
            assertEquals(1, plan.preview.omittedPrivateKeys)
            assertEquals(0, plan.preview.conflicts.total)
            assertTrue(plan.preview.excludedMetricSamples)
            assertTrue(plan.preview.excludedAuditHistory)
            // Preview is read-only, including preferences.
            assertTrue(target.getServersOnce().isEmpty())
            assertTrue(target.tunnels.first().isEmpty())
            assertEquals(UserPreferences(), target.preferences.first())

            target.applyEncryptedBackupRestore(plan)

            val restoredTunnels = target.tunnels.first().sortedBy { it.id }
            assertEquals(2, restoredTunnels.size)
            assertTrue(restoredTunnels.all { it.serverId == server.id })
            assertEquals(8123, restoredTunnels.first { it.id == "tun-2" }.localPort)

            val restoredKeys = target.sshKeys.first()
            assertEquals(listOf(keyRecord.id), restoredKeys.map { it.id })
            assertEquals(keyRecord.fingerprintSha256, restoredKeys.single().fingerprintSha256)

            assertEquals(listOf(server.id), target.getServersOnce().map { it.id })
        }
    }

    @Test
    fun wrongPassphraseFailsPreviewWithoutTouchingTheTargetDatabase() = runTest {
        withRepositories(this, count = 2) { (source, target) ->
            source.upsertServer(server)
            source.upsertTunnel(tunnel("tun-1"))
            val bundleJson = source.exportEncryptedBackup(passphrase = "correct horse", nowEpochMs = 42L)

            val failure = assertFailsWith<BackupValidationException> {
                target.previewEncryptedBackupRestore(bundleJson, passphrase = "wrong")
            }
            assertTrue(failure.message.orEmpty().contains("decrypt", ignoreCase = true))
            assertTrue(target.getServersOnce().isEmpty())
            assertTrue(target.tunnels.first().isEmpty())
            assertEquals(UserPreferences(), target.preferences.first())
        }
    }

    @Test
    fun previewReportsConflictsAndApplyMergesWhileReplacingPreferences() = runTest {
        withRepositories(this, count = 2) { (source, target) ->
            source.upsertServer(server)
            source.upsertSnippet(
                Snippet(id = "snip-1", name = "uptime", commandTemplate = "uptime", requiresConfirmation = true),
            )
            source.upsertAlertRule(
                AlertRule(id = "rule-1", name = "CPU", metric = AlertMetric.CPU_PCT, threshold = 90f),
            )
            source.updatePreferences {
                it.copy(recordTerminalCommands = false, auditRetentionDays = 30, globalPollIntervalSec = 11)
            }
            val bundle = source.exportEncryptedBackup("passphrase", nowEpochMs = 42L)

            target.upsertServer(server.copy(name = "old-name", primaryHost = "10.0.0.99"))
            target.upsertServer(Server(id = "keep-me", name = "local-only", primaryHost = "10.0.0.8"))
            target.upsertSnippet(Snippet(id = "local-snip", name = "local", commandTemplate = "true"))
            target.updatePreferences { it.copy(recordTerminalCommands = true, auditRetentionDays = 365) }
            target.recordAudit(
                timestampEpochMs = 1L,
                serverId = server.id,
                serverNameSnapshot = server.name,
                category = AuditCategory.CONFIG,
                actionTitle = "Keep local audit",
                rawCommand = "config",
                triggerSource = TriggerSource.UI,
                outcome = AuditOutcome.SUCCESS,
                exitCode = 0,
                durationMs = 1L,
                outputSnippet = "",
            )

            val plan = target.previewEncryptedBackupRestore(bundle, "passphrase")
            assertEquals(1, plan.preview.conflicts.servers)
            assertEquals(0, plan.preview.conflicts.snippets)
            assertTrue(plan.preview.preferencesChanged)
            // A restored key-auth node with no key metadata needs repair, but the preview
            // still applies; secrets are never exposed here.
            assertEquals(listOf(server.id), plan.preview.repairRequiredServerIds)
            assertEquals(0, plan.preview.omittedPasswordServerCount)
            assertEquals("old-name", target.getServerById(server.id)?.name)
            assertTrue(target.preferences.first().recordTerminalCommands)

            target.applyEncryptedBackupRestore(plan)

            val servers = target.getServersOnce().associateBy { it.id }
            assertEquals(setOf(server.id, "keep-me"), servers.keys)
            assertEquals(server.name, servers.getValue(server.id).name)
            assertEquals(server.primaryHost, servers.getValue(server.id).primaryHost)
            assertEquals(setOf("snip-1", "local-snip"), target.snippets.first().map { it.id }.toSet())
            val preferences = target.preferences.first()
            assertFalse(preferences.recordTerminalCommands)
            assertEquals(30, preferences.auditRetentionDays)
            assertEquals(11, preferences.globalPollIntervalSec)
            assertTrue(target.auditEntries.first().any { it.actionTitle == "Keep local audit" })
        }
    }

    @Test
    fun malformedPayloadFailsPreviewBeforeAnyWriteAndCannotUseAStalePlan() = runTest {
        withRepositories(this) { repos ->
            val target = repos.single()
            target.upsertServer(Server(id = "existing", name = "local", primaryHost = "10.0.0.1"))
            val malformed = GlassrackBackupPayload(
                version = 2,
                exportedAtEpochMs = 42L,
                servers = listOf(server, server), // duplicate IDs would be an ambiguous upsert
                dashboards = emptyList(),
                tiles = emptyList(),
                snippets = emptyList(),
                alertRules = emptyList(),
                preferences = UserPreferences(recordTerminalCommands = false),
                sshKeyMetadata = emptyList(),
            )
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val bundle = SecureVault(context).encryptBackup(
                kotlinx.serialization.json.Json.encodeToString(malformed),
                "passphrase",
            )
            val encoded = kotlinx.serialization.json.Json.encodeToString<EncryptedBackupBundle>(bundle)

            val failure = assertFailsWith<BackupValidationException> {
                target.previewEncryptedBackupRestore(encoded, "passphrase")
            }
            assertTrue(failure.message.orEmpty().contains("duplicate", ignoreCase = true))
            assertEquals(listOf("existing"), target.getServersOnce().map { it.id })
            assertTrue(target.preferences.first().recordTerminalCommands)
        }
    }

    @Test
    fun preferencesChangedAfterPreviewRequireANewPreview() = runTest {
        withRepositories(this) { repos ->
            val target = repos.single()
            val bundle = target.exportEncryptedBackup("passphrase", nowEpochMs = 42L)
            val plan = target.previewEncryptedBackupRestore(bundle, "passphrase")
            target.updatePreferences { it.copy(recordTerminalCommands = false) }

            assertFailsWith<BackupValidationException> { target.applyEncryptedBackupRestore(plan) }
            assertFalse(target.preferences.first().recordTerminalCommands)
        }
    }

    @Test
    fun matchingIdAppearingAfterPreviewRequiresANewPreview() = runTest {
        withRepositories(this, count = 2) { (source, target) ->
            source.upsertServer(server)
            val bundle = source.exportEncryptedBackup("passphrase", nowEpochMs = 42L)
            val plan = target.previewEncryptedBackupRestore(bundle, "passphrase")
            assertEquals(0, plan.preview.conflicts.total)
            target.upsertServer(server.copy(name = "new local row"))

            assertFailsWith<BackupValidationException> { target.applyEncryptedBackupRestore(plan) }
            assertEquals("new local row", target.getServerById(server.id)?.name)
        }
    }

    @Test
    fun malformedEnvelopeIsRejectedWithoutWrites() = runTest {
        withRepositories(this) { repos ->
            val target = repos.single()
            assertFailsWith<BackupValidationException> { target.previewEncryptedBackupRestore("not json", "passphrase") }
            assertTrue(target.getServersOnce().isEmpty())
            assertEquals(UserPreferences(), target.preferences.first())
        }
    }
}
