package com.raulshma.grack.core.ssh

import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.security.SecureVault
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Default budget for streamed binary transfers (image archives, backups); the transfer
 * functions accept `null` for an untimed transfer that only ends on completion or cancel.
 */
const val DEFAULT_TRANSFER_TIMEOUT_MS: Long = 15 * 60_000L

/**
 * The exact shell command both the Android transport executes and the controller audits
 * for `deployPublicKey` (Phase 8 audit honesty): one command appends the key idempotently
 * (grep -qxF guard), fixes the ~/.ssh permissions, and shell-escapes the key material.
 * The key is public — it belongs in the audit ledger verbatim.
 */
fun deployPublicKeyCommand(publicKeyOpenSsh: String): String {
    val escaped = publicKeyOpenSsh.trim().replace("'", "'\"'\"'")
    return "mkdir -p ~/.ssh && chmod 700 ~/.ssh && grep -qxF '$escaped' ~/.ssh/authorized_keys 2>/dev/null || echo '$escaped' >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys"
}

/**
 * The exact shell command both the Android transport executes and the controller audits for
 * [SshSessionClient.createRemoteDirectory] (Files screen "New folder"): one `mkdir -p` so
 * an already-existing directory is not an error and any missing parents are created on the
 * way. The path is shell-quoted, so names with spaces or quotes stay one argument.
 */
fun createRemoteDirectoryCommand(remotePath: String): String = "mkdir -p ${shellQuote(remotePath)}"

/** Budget for a read-only folder-size probe; a huge tree must not pin a Files row forever. */
const val FOLDER_SIZE_PROBE_TIMEOUT_MS: Long = 10_000L

/** The recursive on-disk size of a folder, plus its descendant count when it can be read. */
data class RemoteFolderSize(val bytes: Long, val itemCount: Int?)

/**
 * One read-only execution: `du -sk` for allocated KiB. The path is shell-quoted, so spaces and
 * quotes stay inside one argument. A second `find … | wc -l` used to double the recursive walk;
 * on a large tree that pushed the command past its budget and, with several rows probing at
 * once, starved the SFTP listings navigation depends on. The count is no longer requested —
 * [parseRemoteFolderSize] still reads one when a captured response carries the old marker.
 * No audit entry belongs to this command — it changes nothing.
 */
fun remoteFolderSizeCommand(remotePath: String): String = "du -sk -- ${shellQuote(remotePath)}"

/**
 * Parses the output of [remoteFolderSizeCommand]; a legacy `__GRACK_ITEM_COUNT__` marker is still
 * understood so an old capture keeps its count. `null` means the probe was unusable.
 */
fun parseRemoteFolderSize(stdout: String): RemoteFolderSize? {
    val marker = "__GRACK_ITEM_COUNT__"
    val sizeLine = stdout.substringBefore(marker).lineSequence().firstOrNull()?.trim().orEmpty()
    val kilobytes = sizeLine.split(Regex("\\s+")).firstOrNull()?.toLongOrNull() ?: return null
    if (kilobytes < 0L) return null
    val count = stdout.substringAfter(marker, missingDelimiterValue = "").trim().toIntOrNull()
    return RemoteFolderSize(kilobytes * 1024L, count)
}

data class SshExecResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val durationMs: Long,
)

/**
 * Progress of a streamed binary transfer. [totalBytes] is `-1` when the size could not be
 * determined up front (e.g. an upload of unknown length), in which case [fraction] and
 * [percent] are `null` and the UI shows an indeterminate indicator.
 */
data class FileTransferProgress(
    val bytesTransferred: Long,
    val totalBytes: Long = -1L,
) {
    /** 0..1 when [totalBytes] is known and positive, `null` otherwise. Clamped at both ends. */
    val fraction: Float?
        get() = if (totalBytes > 0) (bytesTransferred.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f) else null

    /** 0..100 when [totalBytes] is known and positive, `null` otherwise. */
    val percent: Int?
        get() = fraction?.let { (it * 100f).toInt().coerceIn(0, 100) }
}

/**
 * Local end of a streamed binary download. Platform code wraps its file stream (on Android
 * a ContentResolver-backed output stream for SAF destinations). The transport owns closing:
 * the sink is always closed when the transfer ends, whatever the outcome.
 */
interface TransferSink {
    fun write(buffer: ByteArray, offset: Int, length: Int)
    fun flush()
    fun close()
}

/**
 * Local end of a streamed binary upload. [read] follows the `java.io.InputStream` contract:
 * it fills [buffer] and returns the number of bytes read, or `-1` when the source is
 * exhausted. The transport owns closing.
 */
interface TransferSource {
    fun read(buffer: ByteArray): Int
    fun close()
}

class HostKeyChallengeException(
    val challenge: HostKeyChallenge,
) : Exception(
    if (challenge.isMismatch) {
        "Host key mismatch for ${challenge.host}:${challenge.port}! Expected ${challenge.expectedFingerprint}, got ${challenge.fingerprintSha256}"
    } else {
        "Verify host key fingerprint ${challenge.fingerprintSha256} for ${challenge.host}:${challenge.port}"
    },
)

interface SshShellSession {
    val outputFlow: Flow<ByteArray>
    val isConnected: StateFlow<Boolean>
    suspend fun sendBytes(bytes: ByteArray)
    suspend fun resizePty(cols: Int, rows: Int)
    suspend fun close()
}

data class SshPlatformCapabilities(
    val liveSsh: Boolean,
    val interactiveShell: Boolean,
    val sftp: Boolean,
    val portForwarding: Boolean,
)

interface SshSessionClient {
    val capabilities: SshPlatformCapabilities

    suspend fun testConnection(
        server: Server,
        allServers: List<Server>,
        trustFingerprintOnFirstConnect: Boolean = false,
        transientPassword: String? = null,
    ): Result<HostKeyChallenge?>

    suspend fun execute(
        server: Server,
        allServers: List<Server>,
        command: String,
        timeoutMs: Long = 15_000L,
        stdinText: String? = null,
    ): SshExecResult

    /**
     * Runs [command] streaming stdout/stderr chunks to [onChunk] as they arrive.
     *
     * [timeoutMs] is nullable: `null` means untimed, for long-lived streams such as
     * `logs -f` that only end when the caller cancels. Cancellation (of the calling
     * coroutine, or of a non-null timeout) always disconnects the channel in `finally`,
     * so a cancelled stream leaves no leaked channel behind.
     */
    suspend fun executeStreaming(
        server: Server,
        allServers: List<Server>,
        command: String,
        timeoutMs: Long? = 60_000L,
        stdinText: String? = null,
        onChunk: suspend (String) -> Unit,
    ): SshExecResult

    suspend fun openShell(
        server: Server,
        allServers: List<Server>,
        cols: Int = 80,
        rows: Int = 24,
    ): SshShellSession

    suspend fun listFiles(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        timeoutMs: Long = 15_000L,
    ): List<RemoteFileEntry>

    /**
     * Reads [remotePath] as text. Refused with [TextFileGuardException] when the file is
     * larger than 1 MiB or contains NUL bytes (binary payloads must not enter the editor).
     */
    suspend fun readFileText(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        timeoutMs: Long = 15_000L,
    ): String

    /**
     * Writes [newContent] to [remotePath], first capturing the previous content at
     * `<remotePath>.bak`. Returns true when a `.bak` snapshot was taken (false when the
     * target did not exist yet, so there was nothing to back up). If the backup itself
     * fails, nothing is written and an exception is thrown, so the original file is never
     * lost. Payloads refused by [TextFileGuard] (over 1 MiB or containing NUL bytes) are
     * rejected before any byte reaches the host. Timeout semantics of [timeoutMs] apply.
     *
     * When the write is refused with `SSH_FX_PERMISSION_DENIED`, [FilePermissionDeniedException]
     * is thrown so callers can fall back to the privileged save path (temp upload + `install`).
     */
    suspend fun writeFileTextWithBackup(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        newContent: String,
        timeoutMs: Long = 15_000L,
    ): Boolean

    /**
     * Uploads [content] to [remotePath] over SFTP without any backup semantics: the caller
     * owns placement (used by the privileged save for its temp file). Payloads refused by
     * [TextFileGuard] are rejected before any byte reaches the host.
     */
    suspend fun uploadFileText(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        content: String,
        timeoutMs: Long = 15_000L,
    )

    /**
     * Streams [remotePath] from the node into [destination] with a fixed-size buffer loop —
     * never the whole file in memory. Progress is reported through [onProgress] as counted
     * by a JSch `SftpProgressMonitor`; the total is taken from the remote file attributes.
     * Cancelling the calling coroutine disconnects the SFTP channel, which unblocks an
     * in-flight read; the loop also re-checks cancellation between buffer reads so it never
     * keeps writing after the caller gave up. Returns the number of bytes transferred.
     * [timeoutMs] follows [executeStreaming] semantics: `null` means untimed. The sink is
     * closed when the transfer ends (success, failure, timeout or cancellation).
     */
    suspend fun downloadFile(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        destination: TransferSink,
        timeoutMs: Long? = DEFAULT_TRANSFER_TIMEOUT_MS,
        onProgress: suspend (FileTransferProgress) -> Unit = {},
    ): Long

    /**
     * Streams a local [localSource] up to [remotePath] with the same bounded-memory loop as
     * [downloadFile]. When the remote file already exists it is first captured at
     * `<remotePath>.bak` (chunk-wise, so arbitrarily large originals stay memory-bounded);
     * a failed backup aborts the upload so the original is never lost, and a brand-new file
     * simply skips the backup. Overwriting a binary transfer does NOT escalate to the
     * privileged save path on permission errors — that path is text-editor-only.
     * [totalBytes] (-1 when unknown) feeds the `SftpProgressMonitor` total; [onProgress]
     * and cancellation semantics match [downloadFile]. Returns bytes uploaded.
     */
    suspend fun uploadFile(
        server: Server,
        allServers: List<Server>,
        localSource: TransferSource,
        remotePath: String,
        totalBytes: Long = -1L,
        timeoutMs: Long? = DEFAULT_TRANSFER_TIMEOUT_MS,
        onProgress: suspend (FileTransferProgress) -> Unit = {},
    ): Long

    /**
     * Streams one file from [source] into a temporary path on [target] using two independent
     * sessions and a bounded pipe: no device temp file and no whole-file buffer. Both SFTP
     * channels are disconnected on success, failure, timeout or cancellation.
     */
    suspend fun copyBetweenServers(
        source: Server,
        target: Server,
        allServers: List<Server>,
        sourcePath: String,
        targetTempPath: String,
        timeoutMs: Long? = DEFAULT_TRANSFER_TIMEOUT_MS,
        onProgress: suspend (FileTransferProgress) -> Unit = {},
    ): Long = throw UnsupportedSshOperationException("Node-to-node copy is not supported on this platform")

    /** Moves [fromPath] onto [toPath], preserving any previous target at `<toPath>.bak`. */
    suspend fun moveRemoteFileWithBackup(
        server: Server,
        allServers: List<Server>,
        fromPath: String,
        toPath: String,
        timeoutMs: Long = 15_000L,
    ): Boolean = throw UnsupportedSshOperationException("Remote rename is not supported on this platform")

    /**
     * Deletes a single remote file if present (used to clean up a partial copy). Narrow by
     * contract: a directory path is a failure, never a silent recursive removal — tree
     * deletion lives in [deleteRemoteTree].
     */
    suspend fun deleteRemoteFile(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        timeoutMs: Long = 15_000L,
    ): Unit = throw UnsupportedSshOperationException("Remote delete is not supported on this platform")

    /**
     * Deletes [remotePath] whether it is a file or a directory tree (the Files screen's
     * Delete): directories lose their children first, then the directory itself; symlinks
     * are removed as links, a missing path is already the requested end state.
     */
    suspend fun deleteRemoteTree(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        timeoutMs: Long = 15_000L,
    ): Unit = throw UnsupportedSshOperationException("Remote tree delete is not supported on this platform")

    /**
     * Creates [remotePath] and any missing parents (the [createRemoteDirectoryCommand] text
     * is what runs), succeeding when the directory already exists. Never removes anything.
     */
    suspend fun createRemoteDirectory(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        timeoutMs: Long = 15_000L,
    ): Unit = throw UnsupportedSshOperationException("Remote directory creation is not supported on this platform")

    suspend fun deployPublicKey(
        server: Server,
        allServers: List<Server>,
        publicKeyOpenSsh: String,
    ): SshExecResult

    suspend fun openLocalPortForward(
        tunnelId: String,
        server: Server,
        allServers: List<Server>,
        localPort: Int,
        remoteHost: String,
        remotePort: Int,
    ): Int

    suspend fun closePortForward(tunnelId: String)

    suspend fun disconnect(serverId: String)
    suspend fun disconnectIdle(maxIdleMs: Long)
}

expect class PlatformSshClient(
    vault: SecureVault,
    repository: GlassrackRepository,
) : SshSessionClient

expect object WakeOnLanSender {
    suspend fun sendDirectMagicPacket(
        macAddress: String,
        broadcastIp: String = "255.255.255.255",
        port: Int = 9,
    )
}
