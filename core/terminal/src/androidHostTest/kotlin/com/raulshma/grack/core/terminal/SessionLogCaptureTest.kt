package com.raulshma.grack.core.terminal

import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.ssh.SshShellSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Phase F session log capture: bounded ring buffer, transcript hygiene (ANSI stripped,
 * UTF-8 chunk edges handled), capture lifecycle (opt-in, stop retains for export, tab
 * close releases), and the credential leak scan — the sudo password exists only on the
 * stdin delivery surface and never in the captured transcript, mirroring
 * [com.raulshma.grack.core.ssh.PrivilegedExecutionTest]'s contract for the capture path.
 * Hermetic: fake shells and handles, no sockets. Every test drains the manager in
 * `finally` (tests stop the loops they start).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionLogCaptureTest {

    // ------------------------------------------------------------- capture primitives

    @Test
    fun ringBufferEnforcesCapAndDropsOldest() = runTest {
        val buffer = SessionLogBuffer(maxChars = 50)
        buffer.append("A".repeat(30))
        buffer.append("B".repeat(30)) // pushes the first chunk partially out

        val snapshot = buffer.snapshot()
        assertTrue(snapshot.length <= 50, "cap exceeded: ${snapshot.length}")
        assertFalse(snapshot.startsWith("AAAA"), "oldest content must be dropped first")
        assertTrue(snapshot.endsWith("B".repeat(30)), "newest content survives")
    }

    @Test
    fun ringBufferSingleOversizedAppendKeepsOnlyTail() = runTest {
        val buffer = SessionLogBuffer(maxChars = 100)
        buffer.append("head-")
        buffer.append("X".repeat(500))

        val snapshot = buffer.snapshot()
        assertEquals(100, snapshot.length)
        assertFalse(snapshot.contains("head-"), "a `cat` of a huge file must not blow the cap")
        assertTrue(snapshot.endsWith("XX"))
    }

    @Test
    fun ringBufferClearEmptiesEverything() = runTest {
        val buffer = SessionLogBuffer(maxChars = 10)
        buffer.append("some output")
        buffer.clear()
        assertEquals("", buffer.snapshot())
    }

    @Test
    fun defaultCapacityIsTheDocumentedTwoMegabyteCharCap() {
        assertEquals(2_000_000, SessionLogBuffer.DEFAULT_MAX_CHARS)
    }

    @Test
    fun utf8ChunkDecoderCarriesSplitMultibyteSequences() {
        val decoder = Utf8ChunkDecoder()
        val text = "héllo wörld — ünïcode ✓"
        val bytes = text.encodeToByteArray()
        // Split at every byte boundary and reassemble through the decoder: no corruption.
        for (split in 1 until bytes.size) {
            val first = decoder.decode(bytes.copyOfRange(0, split))
            val second = decoder.decode(bytes.copyOfRange(split, bytes.size))
            assertEquals(text, first + second, "split at byte $split corrupted the text")
        }
    }

    @Test
    fun utf8ChunkDecoderConsumesInvalidBytesAndNeverWedges() {
        // A byte the validator can never accept must be consumed (one U+FFFD), or it would
        // sit at the carry head forever: every later chunk would pile up behind it and the
        // transcript would lose the rest of the session (binary / latin-1 `cat` output).
        val decoder = Utf8ChunkDecoder()
        val out = buildString {
            append(decoder.decode(byteArrayOf(0x63.toByte(), 0x61.toByte(), 0x66.toByte()))) // "caf"
            append(decoder.decode(byteArrayOf(0xE9.toByte()))) // latin-1 'é': invalid 3-byte lead here
            append(decoder.decode(byteArrayOf(0x41.toByte()))) // 'A' must still decode after it
            append(decoder.decode(byteArrayOf(0xFF.toByte()))) // invalid lead outright
            append(decoder.decode("é".encodeToByteArray())) // valid UTF-8 again
        }
        assertEquals("caf\uFFFDA\uFFFDé", out)
    }

    @Test
    fun utf8ChunkDecoderEmitsOneReplacementPerBrokenSequenceAndKeepsGoing() {
        val decoder = Utf8ChunkDecoder()
        // 0xE0 followed by a non-continuation byte: the lead can never complete, so it is
        // one U+FFFD and the 'A' after it decodes normally; a trailing lone continuation
        // byte is likewise one U+FFFD, never an endless carry.
        val out = decoder.decode(
            byteArrayOf(0xE0.toByte(), 0x41, 0x80.toByte(), 0x62.toByte()), // U+FFFD 'A' U+FFFD 'b'
        )
        assertEquals("\uFFFDA\uFFFDb", out)
    }

    @Test
    fun binaryOutputBeforeValidOutputStillReachesTheTranscript() = runTest {
        withHarness(this) { h ->
            val (tabId, shell) = h.openConnectedTab(this)
            h.manager.setSessionCapture(tabId, true)
            runCurrent()

            // `cat` of a binary file: raw bytes the UTF-8 validator rejects, then normal
            // prompt output — the capture must survive the invalid bytes and record the
            // text that follows (the old decoder wedged its carry on the first bad byte).
            shell.emitOutput(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)) // PNG-ish header
            shell.emitOutput("user@node:~$ echo done\r\n")
            runCurrent()

            val transcript = h.manager.sessionLogTranscript(tabId).orEmpty()
            assertTrue(transcript.contains("echo done"), "capture wedged on binary output: $transcript")
            assertTrue(transcript.contains("\uFFFD"), "invalid bytes must surface as replacement chars: $transcript")
        }
    }

    @Test
    fun transcriptSanitizerStripsAnsiAndKeepsText() {
        val raw = "\u001B[31muser@node\u001B[0m:\u001B[1;34m~\u001B[0m$ \u001B]0;title\u0007uptime\r\n" +
            " 14:00:01 up 9 days\u001B[K\r\n"
        assertEquals(
            "user@node:~$ uptime\n 14:00:01 up 9 days\n",
            SessionLogTranscript.sanitize(raw),
        )
    }

    @Test
    fun transcriptSanitizerHandlesUnterminatedSequencesAndControlChars() {
        // A trailing ESC / half-open CSI at a chunk edge must not swallow or crash.
        assertEquals("ok", SessionLogTranscript.sanitize("ok\u001B"))
        assertEquals("ok", SessionLogTranscript.sanitize("ok\u001B[31"))
        assertEquals("ok", SessionLogTranscript.sanitize("ok\u001B]0;unfinished"))
        // Escapes with intermediate bytes (charset selection) consume their final byte too.
        assertEquals("ok", SessionLogTranscript.sanitize("ok\u001B(B"))
        assertEquals("ok", SessionLogTranscript.sanitize("ok\u001B#8"))
        assertEquals("a\tb", SessionLogTranscript.sanitize("a\tb"))
        assertEquals("ab", SessionLogTranscript.sanitize("a\u0007b"))
    }

    // ------------------------------------------------------------- manager capture

    // ---------------------------------------------------------------- fakes

    private class FakeShellSession : SshShellSession {
        // The transport models PTY output as a hot shared flow (replay 4, extra 128);
        // capture taps it independently of the emulator's collection.
        private val _output = MutableSharedFlow<ByteArray>(replay = 4, extraBufferCapacity = 256)
        override val outputFlow: Flow<ByteArray> = _output.asSharedFlow()
        private val _connected = MutableStateFlow(true)
        override val isConnected: StateFlow<Boolean> = _connected.asStateFlow()
        var closed = false
            private set

        suspend fun emitOutput(text: String) {
            _output.emit(text.encodeToByteArray())
        }

        /** Raw byte chunks: invalid-UTF-8 output the transcript must survive. */
        suspend fun emitOutput(bytes: ByteArray) {
            _output.emit(bytes)
        }

        fun dropConnection() {
            _connected.value = false
        }

        override suspend fun sendBytes(bytes: ByteArray) = Unit

        override suspend fun resizePty(cols: Int, rows: Int) = Unit

        override suspend fun close() {
            _connected.value = false
            closed = true
        }
    }

    private class RecordingHandle(private val shell: SshShellSession) : TerminalTabHandle {
        override val controller: TerminalController
            get() = error("TerminalController is never rendered in tests")

        val sentTexts = mutableListOf<String>()
        val pastedTexts = mutableListOf<String>()
        var closed = false
            private set

        override fun sendText(text: String) {
            sentTexts += text
        }

        override fun sendExtraKey(key: ExtraKeyCode) = Unit

        override fun pasteText(text: String) {
            pastedTexts += text
        }

        override fun reattach(shell: SshShellSession) = Unit

        override fun reconcileDimensions(cols: Int, rows: Int) = Unit

        override fun close() {
            closed = true
        }
    }

    private class ScriptableOpener : TerminalShellOpener {
        val shells = mutableListOf<FakeShellSession>()
        var handler: suspend (Server) -> SshShellSession = { _ ->
            FakeShellSession().also { shells += it }
        }

        override suspend fun open(server: Server, cols: Int, rows: Int): SshShellSession = handler(server)
    }

    private class Harness(testScope: TestScope) {
        val preferences = MutableStateFlow(UserPreferences())
        val opener = ScriptableOpener()
        val handles = mutableListOf<RecordingHandle>()
        val server = Server(id = "srv-1", name = "node1.example.com", primaryHost = "10.0.0.1")

        val manager = TerminalSessionManager(
            shellOpener = opener,
            handleFactory = TerminalTabHandleFactory { shell, _ ->
                RecordingHandle(shell).also { handles += it }
            },
            preferences = preferences,
            notifier = null,
            backgroundDispatcher = testScope.coroutineContext + SupervisorJob(),
        )

        val activeTabId: String get() = manager.activeTabId.value!!
    }

    private inline fun withHarness(scope: TestScope, block: (Harness) -> Unit) {
        val h = Harness(scope)
        try {
            block(h)
        } finally {
            h.manager.shutdown()
            scope.testScheduler.runCurrent()
        }
    }

    private fun Harness.openConnectedTab(scope: TestScope): Pair<String, FakeShellSession> {
        manager.openSession(server)
        scope.testScheduler.runCurrent()
        val tab = manager.tabs.value.single()
        return tab.tabId to opener.shells.single()
    }

    @Test
    fun captureNeverEnabledLeavesNoTranscriptAndNoTabState() = runTest {
        withHarness(this) { h ->
            val (tabId, shell) = h.openConnectedTab(this)
            shell.emitOutput("prompt$ ls\n")
            runCurrent()

            assertNull(h.manager.sessionLogTranscript(tabId))
            assertFalse(h.manager.tabs.value.single().captureEnabled)
            assertFalse(h.manager.tabs.value.single().hasSessionLog)
        }
    }

    @Test
    fun enabledCaptureRecordsRenderedOutputUntilStopped() = runTest {
        withHarness(this) { h ->
            val (tabId, shell) = h.openConnectedTab(this)

            h.manager.setSessionCapture(tabId, enabled = true)
            runCurrent()
            shell.emitOutput("prompt$ \u001B[32mdf -h\u001B[0m\r\n")
            shell.emitOutput("Filesystem  Size  Used\n")
            runCurrent()

            assertEquals(
                "prompt$ df -h\nFilesystem  Size  Used\n",
                h.manager.sessionLogTranscript(tabId),
            )
            assertTrue(h.manager.tabs.value.single().captureEnabled)
            assertTrue(h.manager.tabs.value.single().hasSessionLog)

            h.manager.setSessionCapture(tabId, enabled = false)
            runCurrent()
            // Stop ends the recording but retains the transcript for export.
            shell.emitOutput("after stop\n")
            runCurrent()
            assertFalse(h.manager.tabs.value.single().captureEnabled)
            assertTrue(h.manager.tabs.value.single().hasSessionLog)
            assertEquals(
                "prompt$ df -h\nFilesystem  Size  Used\n",
                h.manager.sessionLogTranscript(tabId),
            )
        }
    }

    @Test
    fun reEnablingCaptureStartsAFreshSessionLog() = runTest {
        withHarness(this) { h ->
            val (tabId, shell) = h.openConnectedTab(this)

            h.manager.setSessionCapture(tabId, true)
            runCurrent()
            shell.emitOutput("first capture\n")
            runCurrent()
            h.manager.setSessionCapture(tabId, false)
            runCurrent()
            h.manager.setSessionCapture(tabId, true)
            runCurrent()
            shell.emitOutput("second capture\n")
            runCurrent()

            assertEquals("second capture\n", h.manager.sessionLogTranscript(tabId))
        }
    }

    @Test
    fun tabCloseStopsCaptureAndReleasesTheTranscript() = runTest {
        withHarness(this) { h ->
            val (tabId, shell) = h.openConnectedTab(this)

            h.manager.setSessionCapture(tabId, true)
            runCurrent()
            shell.emitOutput("precious output\n")
            runCurrent()
            assertEquals("precious output\n", h.manager.sessionLogTranscript(tabId))

            h.manager.disconnect(tabId)
            runCurrent()
            assertNull(h.manager.sessionLogTranscript(tabId), "the transcript is a per-session artifact")
            assertTrue(h.manager.tabs.value.isEmpty())
        }
    }

    @Test
    fun captureFollowsReconnectShellSwaps() = runTest {
        withHarness(this) { h ->
            val (tabId, oldShell) = h.openConnectedTab(this)

            h.manager.setSessionCapture(tabId, true)
            runCurrent()
            oldShell.emitOutput("before drop\n")
            runCurrent()

            h.opener.handler = { _ -> FakeShellSession().also { h.opener.shells += it } }
            oldShell.dropConnection()
            advanceTimeBy(10_000)
            runCurrent()

            val newShell = h.opener.shells.last()
            newShell.emitOutput("after reattach\n")
            runCurrent()

            assertEquals(
                "before drop\nafter reattach\n",
                h.manager.sessionLogTranscript(tabId),
                "the collector must follow the swapped shell",
            )
            assertEquals(TerminalConnectionState.CONNECTED, h.manager.tabs.value.single().state)
        }
    }

    /**
     * The leak scan (mirrors PrivilegedExecutionTest): the sudo password is delivered
     * through the terminal's stdin surface (`handle.sendText` → `shell.sendBytes`) exactly
     * once; sudo runs with TTY echo off, so the PTY output — and therefore the captured
     * transcript, the tab's state fields, and the review draft — never carry the secret.
     * The capture path taps output bytes only and has no other injection route.
     */
    @Test
    fun sudoPasswordNeverEntersTheSessionLogCapture() = runTest {
        val secret = "Sudo-Passw0rd!123"
        withHarness(this) { h ->
            val (tabId, shell) = h.openConnectedTab(this)

            h.manager.setSessionCapture(tabId, true)
            runCurrent()

            // The user's typing reaches the shell as stdin bytes only.
            h.manager.sendText(tabId, "sudo -S systemctl restart nginx\n")
            h.manager.sendText(tabId, "$secret\n")
            runCurrent()

            // The remote PTY echoes the command (normal transcript content) and prints
            // sudo's prompt — but with echo disabled the typed password itself never
            // comes back through the PTY.
            shell.emitOutput("user@node:~$ sudo -S systemctl restart nginx\r\n")
            shell.emitOutput("[sudo] password for user: ")
            shell.emitOutput("\r\n")
            runCurrent()

            // Delivery surface: stdin, exactly as the interactive path delivers it.
            assertTrue(h.handles.single().sentTexts.contains("$secret\n"), "the stdin surface must show the delivery")

            // Leak scan: every capture surface is secret-free. The capture path taps PTY
            // output only; the transcript, the tab's runtime fields and the review draft
            // must never carry the credential. (The memory-only per-server command
            // history predates this phase and records every newline-terminated input by
            // its own documented contract — it is not a capture surface.)
            val transcript = h.manager.sessionLogTranscript(tabId).orEmpty()
            assertTrue(transcript.contains("sudo -S systemctl restart nginx"), transcript)
            assertFalse(transcript.contains(secret), "transcript leaked the password: $transcript")
            assertFalse(transcript.contains("Sudo-Passw0rd"), transcript)
            h.manager.tabs.value.forEach { tab ->
                assertTrue(!tab.reviewCommand.contains(secret), tab.reviewCommand)
                assertTrue(!tab.title.contains(secret), tab.title)
            }
        }
    }

    @Test
    fun pastedSecretAtAnEchoingPromptIsHonestScreenContentNotAnInjection() = runTest {
        // Documents the boundary: what the PTY itself echoes back is legitimately on
        // screen (any terminal transcript records it); Glassrack's own credential paths
        // never inject into the emulator. Here the shell ECHOES the paste, so the
        // transcript contains it — but only because the remote echo put it there.
        withHarness(this) { h ->
            val (tabId, shell) = h.openConnectedTab(this)
            h.manager.setSessionCapture(tabId, true)
            runCurrent()
            shell.emitOutput("user@node:~$ ")
            runCurrent()

            h.manager.pasteText(tabId, "echo token")
            runCurrent()
            shell.emitOutput("echo token\r\n") // remote TTY echo
            runCurrent()

            assertTrue(h.manager.sessionLogTranscript(tabId).orEmpty().contains("echo token"))
            assertEquals(listOf("echo token"), h.handles.single().pastedTexts)
        }
    }
}
