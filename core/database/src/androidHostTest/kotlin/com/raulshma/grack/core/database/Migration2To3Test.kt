package com.raulshma.grack.core.database

import androidx.room3.Room
import androidx.room3.migration.bundle.SchemaBundle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * MIGRATION_2_3 (schema v3) test: creates a v2 database from the exported 2.json bundle,
 * seeds a server row, migrates through Room with [MIGRATION_2_3], validates the schema,
 * and verifies that `update_logs` is usable and existing rows survived untouched.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class Migration2To3Test {

    @Test
    fun migration2To3CreatesUpdateLogsTableAndPreservesExistingData() = runTest {
        val dbPath = Files.createTempFile("grack-migration-2-3", ".db")
        dbPath.toFile().deleteOnExit()
        val v2 = schemaBundle(2).database

        val rawDb = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(
            dbPath.toAbsolutePath().toString(),
            null,
        )
        rawDb.use {
            v2.buildCreateQueries().forEach(rawDb::execSQL)
            rawDb.version = 2
            rawDb.execSQL(
                """
                INSERT INTO servers (
                    id, name, groupTag, tagsJson, accentColorHex, primaryHost, fallbackHost, port,
                    username, authType, credentialVaultId, sshKeyId, jumpHostServerId, macAddress,
                    wolRelayServerId, hostKeyFingerprint, pollIntervalSec, preferredWifiSsidsJson,
                    notes, sortOrder, isSimulated, capabilitiesJson, customProbesJson,
                    sudoAuth, updatePolicy, updateOs, updateContainers, updateReportJson
                ) VALUES (
                    'srv-1', 'node-a', 'Homelab', '[]', 2139062143, '10.0.0.5', '', 22,
                    'root', 'KEY', NULL, NULL, NULL, '',
                    NULL, NULL, 5, '[]',
                    '', 0, 0, '{}', '[]',
                    'NONE', 'MANUAL', 0, 1, NULL
                )
                """.trimIndent(),
            )
        }

        val db = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            GlassrackDatabase::class.java,
            dbPath.toAbsolutePath().toString(),
        )
            .setQueryCoroutineContext(testContext(this))
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
            .build()

        assertEquals("node-a", db.serverDao().getAllOnce().single().name)
        db.updateLogDao().upsert(
            UpdateLogEntity(
                id = "ulog-1",
                kind = "SCAN",
                status = "SUCCEEDED",
                triggerSource = "UI",
                serverId = "srv-1",
                serverName = "node-a",
                title = "Scan node-a",
                summary = "up to date",
                batchId = null,
                startedEpochMs = 1_000L,
                finishedEpochMs = 2_000L,
                durationMs = 1_000L,
                exitCode = 0,
                logText = "=== Update Scan ===\nListing...\n",
            ),
        )
        val logs = db.updateLogDao().observeRecent(10).first()
        assertEquals(1, logs.size)
        assertTrue(logs.single().logText.contains("Listing..."))
        db.close()
    }

    private fun schemaBundle(version: Int): SchemaBundle {
        val schemaDir = schemaDirectory()
        return SchemaBundle.deserialize(Files.newInputStream(schemaDir.resolve("$version.json")))
    }

    private fun schemaDirectory(): Path {
        var dir: Path? = Paths.get(System.getProperty("user.dir"))
        repeat(5) {
            val candidate = dir?.resolve(SCHEMA_SUBDIR)
            if (candidate != null && Files.exists(candidate.resolve("2.json"))) return candidate
            dir = dir?.parent
        }
        error("Schema directory not found from ${System.getProperty("user.dir")}")
    }

    private fun testContext(scope: TestScope) = scope.coroutineContext.minusKey(Job)

    private companion object {
        const val SCHEMA_SUBDIR = "schemas/com.raulshma.grack.core.database.GlassrackDatabase"
    }
}
