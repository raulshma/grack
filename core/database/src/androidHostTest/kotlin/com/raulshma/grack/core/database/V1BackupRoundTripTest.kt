package com.raulshma.grack.core.database

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.model.EncryptedBackupBundle
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.SudoAuth
import com.raulshma.grack.core.model.UpdatePolicy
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
import kotlinx.serialization.json.Json
import okio.Path.Companion.toPath
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A v1 (pre-tunnels, pre-schema-v2) backup payload must still import cleanly after the
 * database moved to version 2: restored rows land on the new columns' defaults, and a v2
 * export carries the new fields through a round trip unchanged (backup holds references
 * only — nothing to remap).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class V1BackupRoundTripTest {

    private val json = Json { ignoreUnknownKeys = true }

    private data class RepositoryHandle(
        val repository: GlassrackRepository,
        val vault: SecureVault,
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
            .resolve("grack-v1-backup-test-${UUID.randomUUID()}.preferences_pb")
            .absolutePath
            .toPath()
        val vault = SecureVault(ApplicationProvider.getApplicationContext())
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
                vault = vault,
                preferencesStore = PreferencesStore(
                    PreferenceDataStoreFactory.createWithPath(
                        scope = dataStoreScope,
                        produceFile = { prefsPath },
                    ),
                ),
            ),
            vault = vault,
            database = database,
            dataStoreScope = dataStoreScope,
        )
    }

    private inline fun withRepositories(
        scope: TestScope,
        count: Int = 1,
        block: (List<RepositoryHandle>) -> Unit,
    ) {
        val handles = List(count) { repository(scope) }
        try {
            block(handles)
        } finally {
            handles.asReversed().forEach { it.close() }
        }
    }

    /** Exactly what a Phase-1B-era (v1) export produced: no tunnels, no v2 server fields. */
    private fun v1PayloadJson(): String = """
        {
          "version": 1,
          "exportedAtEpochMs": 1700000000000,
          "servers": [
            {
              "id": "srv-v1",
              "name": "legacy-node",
              "groupTag": "Homelab",
              "tags": ["nas"],
              "primaryHost": "10.0.0.9",
              "port": 22,
              "username": "admin",
              "authType": "PASSWORD",
              "credentialVaultId": "srv_pw_srv-v1",
              "pollIntervalSec": 7,
              "notes": "imported from v1 backup"
            }
          ],
          "dashboards": [],
          "tiles": [],
          "snippets": [
            {
              "id": "snip-v1",
              "name": "Legacy snippet",
              "description": "",
              "commandTemplate": "uptime",
              "targetTags": ["nas"],
              "requiresConfirmation": true,
              "sortOrder": 3
            }
          ],
          "alertRules": [],
          "preferences": {},
          "sshKeyMetadata": []
        }
    """.trimIndent()

    @Test
    fun v1BackupStillImportsAndRestoredRowsLandOnV2Defaults() = runTest {
        withRepositories(this) { handles ->
            val (repo, vault) = handles.single()

            val bundle = vault.encryptBackup(v1PayloadJson(), passphrase = "legacy pass")
            val encoded = json.encodeToString<EncryptedBackupBundle>(bundle)
            val plan = repo.previewEncryptedBackupRestore(encoded, passphrase = "legacy pass")
            assertEquals(1, plan.preview.payloadVersion)
            assertEquals(0, plan.preview.counts.tunnels)
            assertTrue(repo.getServersOnce().isEmpty())
            repo.applyEncryptedBackupRestore(plan)

            val server = repo.getServersOnce().single()
            assertEquals("srv-v1", server.id)
            assertEquals("legacy-node", server.name)
            // v2 columns fall back to their documented defaults for v1 payloads.
            assertEquals(SudoAuth.NONE, server.sudoAuth)
            assertEquals(UpdatePolicy.MANUAL, server.updatePolicy)
            assertTrue(!server.updateOs)
            assertTrue(server.updateContainers)
            assertNull(server.updateReportJson)

            val snippet = repo.snippets.first().single()
            assertEquals("uptime", snippet.commandTemplate)
            assertEquals(listOf("nas"), snippet.targetTags)
            assertNull(snippet.scheduleSpec)
            assertNull(snippet.scheduleTargets)
            assertNull(snippet.lastRunEpochMs)
            assertNull(snippet.lastRunStatus)

            assertTrue(repo.tunnels.first().isEmpty(), "v1 payloads have no tunnels")
        }
    }

    @Test
    fun v2ExportCarriesSudoAndUpdateFieldsThroughARoundTrip() = runTest {
        withRepositories(this, count = 2) { (sourceHandle, targetHandle) ->
            val source = sourceHandle.repository
            source.upsertServer(
                Server(
                    id = "srv-v2",
                    name = "modern-node",
                    primaryHost = "10.0.0.10",
                    sudoAuth = SudoAuth.SEPARATE_PASSWORD,
                    updatePolicy = UpdatePolicy.AUTO,
                    updateOs = true,
                    updateContainers = false,
                    updateReportJson = "{\"osUpdates\":3}",
                ),
            )

            val bundleJson = source.exportEncryptedBackup(passphrase = "correct horse", nowEpochMs = 42L)
            val plan = targetHandle.repository.previewEncryptedBackupRestore(bundleJson, passphrase = "correct horse")
            targetHandle.repository.applyEncryptedBackupRestore(plan)

            val restored = targetHandle.repository.getServersOnce().single()
            assertEquals(SudoAuth.SEPARATE_PASSWORD, restored.sudoAuth)
            assertEquals(UpdatePolicy.AUTO, restored.updatePolicy)
            assertTrue(restored.updateOs)
            assertTrue(!restored.updateContainers)
            assertEquals("{\"osUpdates\":3}", restored.updateReportJson)
        }
    }
}
