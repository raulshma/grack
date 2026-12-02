package com.raulshma.grack.feature.files

import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.database.GlassrackDatabase
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.database.PreferencesStore
import com.raulshma.grack.core.designsystem.GlassrackTheme
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.security.SecureVault
import com.raulshma.grack.core.ssh.FileTransferProgress
import com.raulshma.grack.core.ssh.HomelabController
import com.raulshma.grack.core.ssh.SshExecResult
import com.raulshma.grack.core.ssh.SshPlatformCapabilities
import com.raulshma.grack.core.ssh.SshSessionClient
import com.raulshma.grack.core.ssh.SshShellSession
import com.raulshma.grack.core.ssh.TransferSink
import com.raulshma.grack.core.ssh.TransferSource
import com.raulshma.grack.feature.actiongate.ActionGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], qualifiers = "w392dp-h851dp-xxhdpi")
class FilesUiLayoutTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private class FakeFilesSshClient(
        private val entriesByPath: Map<String, List<RemoteFileEntry>>,
    ) : SshSessionClient {
        constructor(entries: List<RemoteFileEntry>) : this(mapOf("/" to entries))
        override val capabilities = SshPlatformCapabilities(
            liveSsh = true,
            interactiveShell = true,
            sftp = true,
            portForwarding = true,
        )

        override suspend fun execute(
            server: Server,
            allServers: List<Server>,
            command: String,
            timeoutMs: Long,
            stdinText: String?,
        ): SshExecResult = SshExecResult(0, "4096\t/srv/app", "", 1L)

        override suspend fun executeStreaming(
            server: Server,
            allServers: List<Server>,
            command: String,
            timeoutMs: Long?,
            stdinText: String?,
            onChunk: suspend (String) -> Unit,
        ): SshExecResult = SshExecResult(0, "", "", 1L)

        override suspend fun deployPublicKey(server: Server, allServers: List<Server>, publicKeyOpenSsh: String): SshExecResult =
            SshExecResult(0, "", "", 0L)

        override suspend fun testConnection(
            server: Server,
            allServers: List<Server>,
            trustFingerprintOnFirstConnect: Boolean,
            transientPassword: String?,
        ): Result<HostKeyChallenge?> = Result.success(null)

        override suspend fun openShell(server: Server, allServers: List<Server>, cols: Int, rows: Int): SshShellSession =
            throw UnsupportedOperationException("not used")

        override suspend fun listFiles(server: Server, allServers: List<Server>, remotePath: String, timeoutMs: Long): List<RemoteFileEntry> =
            entriesByPath[remotePath] ?: emptyList()

        override suspend fun readFileText(server: Server, allServers: List<Server>, remotePath: String, timeoutMs: Long): String = ""

        override suspend fun writeFileTextWithBackup(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            newContent: String,
            timeoutMs: Long,
        ): Boolean = true

        override suspend fun uploadFileText(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            content: String,
            timeoutMs: Long,
        ) = Unit

        override suspend fun createRemoteDirectory(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            timeoutMs: Long,
        ) = Unit

        override suspend fun deleteRemoteTree(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            timeoutMs: Long,
        ) = Unit

        override suspend fun moveRemoteFileWithBackup(
            server: Server,
            allServers: List<Server>,
            fromPath: String,
            toPath: String,
            timeoutMs: Long,
        ): Boolean = true

        override suspend fun downloadFile(
            server: Server,
            allServers: List<Server>,
            remotePath: String,
            destination: TransferSink,
            timeoutMs: Long?,
            onProgress: suspend (FileTransferProgress) -> Unit,
        ): Long = 0L

        override suspend fun uploadFile(
            server: Server,
            allServers: List<Server>,
            localSource: TransferSource,
            remotePath: String,
            totalBytes: Long,
            timeoutMs: Long?,
            onProgress: suspend (FileTransferProgress) -> Unit,
        ): Long = 0L

        override suspend fun openLocalPortForward(
            tunnelId: String,
            server: Server,
            allServers: List<Server>,
            localPort: Int,
            remoteHost: String,
            remotePort: Int,
        ): Int = localPort

        override suspend fun closePortForward(tunnelId: String) = Unit

        override suspend fun disconnect(serverId: String) = Unit

        override suspend fun disconnectIdle(maxIdleMs: Long) = Unit
    }

    @Test
    fun compactToolbarAndFullWidthSearchPreserveActionsAndReachFilesAboveFold() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dataStoreScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-files-ui-${UUID.randomUUID()}.preferences_pb")
            .absolutePath
            .toPath()
        val vault = SecureVault(context)
        val repository = GlassrackRepository(
            db = db,
            vault = vault,
            preferencesStore = PreferencesStore(
                PreferenceDataStoreFactory.createWithPath(
                    scope = dataStoreScope,
                    produceFile = { prefsPath },
                ),
            ),
        )
        val server = Server(id = "srv-1", name = "Docker-Test-Node", primaryHost = "192.168.1.201")
        runBlocking { repository.upsertServer(server) }

        val entries = listOf(
            RemoteFileEntry("app", "/app", isDirectory = true, sizeBytes = 0L, permissions = "drwxr-xr-x", modifiedEpochSec = 1_000L),
            RemoteFileEntry("docker-compose.yml", "/docker-compose.yml", isDirectory = false, sizeBytes = 2_048L, permissions = "-rw-r--r--", modifiedEpochSec = 1_000L),
        )
        val controller = HomelabController(
            repository,
            FakeFilesSshClient(entries),
            Dispatchers.Main + SupervisorJob(),
        )
        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = FilesViewModel(
                    repository = repository,
                    controller = controller,
                    vault = vault,
                    biometrics = object : ActionGate.BiometricAdapter {
                        override fun canAuthenticate(): Boolean = false
                        override suspend fun authenticate(title: String, subtitle: String): Boolean = false
                    },
                    transferStreams = null,
                    ioDispatcher = Dispatchers.Main,
                ) as T
            },
        )[FilesViewModel::class.java]

        try {
            var exited = false
            composeTestRule.setContent {
                GlassrackTheme(UserPreferences()) {
                    FilesScreen(
                        selectedServerId = server.id,
                        onSelectServer = {},
                        onBack = { exited = true },
                        viewModel = viewModel,
                    )
                }
            }
            composeTestRule.waitForIdle()

            // Compact top header (with Back button) and sticky footer flank the file list.
            composeTestRule.onNodeWithTag("files-back-button").assertIsDisplayed()
            composeTestRule.onNodeWithText("Docker-Test-Node").assertIsDisplayed()
            composeTestRule.onNodeWithContentDescription("Refresh").assertIsDisplayed()
            composeTestRule.onNodeWithTag("remote-path-reveal").assertIsDisplayed()
            composeTestRule.onNodeWithTag("files-sticky-footer").assertIsDisplayed()
            composeTestRule.onNodeWithTag("transfer-receipts-button").assertIsDisplayed()

            val uploadTop = composeTestRule.onNodeWithText("Upload").getBoundsInRoot().top
            val folderTop = composeTestRule.onNodeWithText("New Folder").getBoundsInRoot().top
            val sortTop = composeTestRule.onNodeWithText("Sort · Name").getBoundsInRoot().top
            val hiddenTop = composeTestRule.onNodeWithText("Hidden off").getBoundsInRoot().top
            val receiptsTop = composeTestRule.onNodeWithText("Receipts").getBoundsInRoot().top
            assertTrue(abs(uploadTop.value - folderTop.value) < 4f, "Upload and New Folder should sit on one footer row")
            assertTrue(abs(folderTop.value - sortTop.value) < 4f, "New Folder and Sort should sit on one footer row")
            assertTrue(abs(sortTop.value - hiddenTop.value) < 4f, "Sort and Hidden should sit on one footer row")
            assertTrue(abs(hiddenTop.value - receiptsTop.value) < 4f, "Hidden and Receipts should sit on one footer row")

            // Search spans full explorer width and compact top chrome lifts first entries above 220dp.
            val searchWidth = composeTestRule.onNodeWithContentDescription("Search this folder").getBoundsInRoot().let {
                it.right - it.left
            }
            assertTrue(searchWidth > 280.dp, "Search field should span full explorer width, was $searchWidth")

            composeTestRule.onNodeWithText("app").assertIsDisplayed()
            composeTestRule.onNodeWithText("docker-compose.yml").assertIsDisplayed()
            val firstEntryTop = composeTestRule.onNodeWithText("app").getBoundsInRoot().top
            val footerTop = composeTestRule.onNodeWithTag("files-sticky-footer").getBoundsInRoot().top
            assertTrue(firstEntryTop < 220.dp, "First directory entry should appear above 220dp, was $firstEntryTop")
            assertTrue(footerTop > firstEntryTop, "Sticky footer should sit below file rows")

            // Path reveal expands the inline absolute path editor.
            composeTestRule.onNodeWithTag("remote-path-reveal").performClick()
            composeTestRule.onNodeWithTag("remote-path-input").assertIsDisplayed()

            // Header Back exits Files immediately in one click.
            assertFalse(exited)
            composeTestRule.onNodeWithTag("files-back-button").performClick()
            assertTrue(exited, "Header Back button should leave Files immediately")
        } finally {
            controller.stop()
            store.clear()
            dataStoreScope.cancel()
            db.close()
        }
    }

    @Test
    fun deviceBackRewindsBrowsedPathsBeforeRequiringDoubleBackToExit() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dataStoreScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-files-back-${UUID.randomUUID()}.preferences_pb")
            .absolutePath
            .toPath()
        val vault = SecureVault(context)
        val repository = GlassrackRepository(
            db = db,
            vault = vault,
            preferencesStore = PreferencesStore(
                PreferenceDataStoreFactory.createWithPath(
                    scope = dataStoreScope,
                    produceFile = { prefsPath },
                ),
            ),
        )
        val server = Server(id = "srv-1", name = "Docker-Test-Node", primaryHost = "192.168.1.201")
        runBlocking { repository.upsertServer(server) }

        val entriesByPath = mapOf(
            "/" to listOf(
                RemoteFileEntry("app", "/app", isDirectory = true, sizeBytes = 0L, permissions = "drwxr-xr-x", modifiedEpochSec = 1_000L),
            ),
            "/app" to listOf(
                RemoteFileEntry("config", "/app/config", isDirectory = true, sizeBytes = 0L, permissions = "drwxr-xr-x", modifiedEpochSec = 1_000L),
            ),
            "/app/config" to listOf(
                RemoteFileEntry("app.env", "/app/config/app.env", isDirectory = false, sizeBytes = 128L, permissions = "-rw-------", modifiedEpochSec = 1_000L),
            ),
        )
        val controller = HomelabController(
            repository,
            FakeFilesSshClient(entriesByPath),
            Dispatchers.Main + SupervisorJob(),
        )
        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = FilesViewModel(
                    repository = repository,
                    controller = controller,
                    vault = vault,
                    biometrics = object : ActionGate.BiometricAdapter {
                        override fun canAuthenticate(): Boolean = false
                        override suspend fun authenticate(title: String, subtitle: String): Boolean = false
                    },
                    transferStreams = null,
                    ioDispatcher = Dispatchers.Main,
                ) as T
            },
        )[FilesViewModel::class.java]

        try {
            var exited = false
            var backDispatcher: OnBackPressedDispatcher? = null
            composeTestRule.setContent {
                backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                GlassrackTheme(UserPreferences()) {
                    FilesScreen(
                        selectedServerId = server.id,
                        onSelectServer = {},
                        onBack = { exited = true },
                        viewModel = viewModel,
                    )
                }
            }
            composeTestRule.waitForIdle()

            // Browse deeper twice: / -> /app -> /app/config
            composeTestRule.onNodeWithText("app").performClick()
            composeTestRule.waitForIdle()
            assertEquals("/app", viewModel.filesState(server.id).currentPath)

            composeTestRule.onNodeWithText("config").performClick()
            composeTestRule.waitForIdle()
            assertEquals("/app/config", viewModel.filesState(server.id).currentPath)

            // Device back walks back through visited paths without exiting Files.
            composeTestRule.runOnIdle { backDispatcher?.onBackPressed() }
            composeTestRule.waitForIdle()
            assertEquals("/app", viewModel.filesState(server.id).currentPath)
            assertFalse(exited)

            composeTestRule.runOnIdle { backDispatcher?.onBackPressed() }
            composeTestRule.waitForIdle()
            assertEquals("/", viewModel.filesState(server.id).currentPath)
            assertFalse(exited)

            // At starting path (/): first Back arms double-back hint; second Back exits Files.
            composeTestRule.runOnIdle { backDispatcher?.onBackPressed() }
            composeTestRule.waitForIdle()
            assertFalse(exited)
            composeTestRule.onNodeWithTag("files-double-back-hint").assertIsDisplayed()

            composeTestRule.runOnIdle { backDispatcher?.onBackPressed() }
            composeTestRule.waitForIdle()
            assertTrue(exited, "Second Back at the starting path should exit Files")
        } finally {
            controller.stop()
            store.clear()
            dataStoreScope.cancel()
            db.close()
        }
    }

    @Test
    fun pathAndSearchStayStickyOnScrollAndDirectorySelectionShowsCleanSelectionBar() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, GlassrackDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val dataStoreScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val prefsPath = File(System.getProperty("java.io.tmpdir"))
            .resolve("grack-files-sticky-${UUID.randomUUID()}.preferences_pb")
            .absolutePath
            .toPath()
        val vault = SecureVault(context)
        val repository = GlassrackRepository(
            db = db,
            vault = vault,
            preferencesStore = PreferencesStore(
                PreferenceDataStoreFactory.createWithPath(
                    scope = dataStoreScope,
                    produceFile = { prefsPath },
                ),
            ),
        )
        val server = Server(id = "srv-1", name = "Docker-Test-Node", primaryHost = "192.168.1.201")
        runBlocking { repository.upsertServer(server) }

        val entries = listOf(
            RemoteFileEntry("app", "/app", isDirectory = true, sizeBytes = 0L, permissions = "drwxr-xr-x", modifiedEpochSec = 1_000L),
        ) + (1..25).map { idx ->
            RemoteFileEntry(
                name = "file-${idx.toString().padStart(2, '0')}.log",
                fullPath = "/file-${idx.toString().padStart(2, '0')}.log",
                isDirectory = false,
                sizeBytes = 512L,
                permissions = "-rw-r--r--",
                modifiedEpochSec = 1_000L,
            )
        }
        val controller = HomelabController(
            repository,
            FakeFilesSshClient(entries),
            Dispatchers.Main + SupervisorJob(),
        )
        val store = ViewModelStore()
        val viewModel = ViewModelProvider(
            store,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = FilesViewModel(
                    repository = repository,
                    controller = controller,
                    vault = vault,
                    biometrics = object : ActionGate.BiometricAdapter {
                        override fun canAuthenticate(): Boolean = false
                        override suspend fun authenticate(title: String, subtitle: String): Boolean = false
                    },
                    transferStreams = null,
                    ioDispatcher = Dispatchers.Main,
                ) as T
            },
        )[FilesViewModel::class.java]

        try {
            composeTestRule.setContent {
                GlassrackTheme(UserPreferences()) {
                    FilesScreen(
                        selectedServerId = server.id,
                        onSelectServer = {},
                        onBack = {},
                        viewModel = viewModel,
                    )
                }
            }
            composeTestRule.waitForIdle()
            composeTestRule.waitUntil(5_000) {
                composeTestRule.onAllNodesWithTag("remote-path-reveal").fetchSemanticsNodes().isNotEmpty() &&
                    composeTestRule.onAllNodesWithContentDescription("Search this folder").fetchSemanticsNodes().isNotEmpty()
            }

            val pathTopBefore = composeTestRule.onNodeWithTag("remote-path-reveal").getBoundsInRoot().top
            val searchTopBefore = composeTestRule.onNodeWithContentDescription("Search this folder").getBoundsInRoot().top

            composeTestRule.onNodeWithTag(FilesPullToRefreshTag).performTouchInput { swipeUp() }
            composeTestRule.waitForIdle()

            val pathTopAfter = composeTestRule.onNodeWithTag("remote-path-reveal").getBoundsInRoot().top
            val searchTopAfter = composeTestRule.onNodeWithContentDescription("Search this folder").getBoundsInRoot().top
            assertEquals(pathTopBefore, pathTopAfter, "Path bar should stay sticky while scrolling")
            assertEquals(searchTopBefore, searchTopAfter, "Search bar should stay sticky while scrolling")

            // Scroll back to reveal the folder row, then select the directory for node copy.
            composeTestRule.onNodeWithTag(FilesPullToRefreshTag).performTouchInput { swipeDown() }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithContentDescription("Actions for app").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Select for node copy").assertIsDisplayed().performClick()
            composeTestRule.waitForIdle()

            // Redesigned selection bar shows the item summary above a single-line Copy to node pill.
            composeTestRule.onNodeWithTag("files-selection-bar").assertIsDisplayed()
            composeTestRule.onNodeWithText("1 selected · app").assertIsDisplayed()
            val copyBounds = composeTestRule.onNodeWithTag("files-copy-to-node-button").assertIsDisplayed().getBoundsInRoot()
            val copyHeight = copyBounds.bottom - copyBounds.top
            assertTrue(copyHeight <= 44.dp, "Copy to node button should remain a compact single-line pill, was $copyHeight")
        } finally {
            controller.stop()
            store.clear()
            dataStoreScope.cancel()
            db.close()
        }
    }
}
