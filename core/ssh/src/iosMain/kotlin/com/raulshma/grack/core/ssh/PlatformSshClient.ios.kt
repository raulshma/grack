package com.raulshma.grack.core.ssh

import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.HostKeyChallenge
import com.raulshma.grack.core.model.RemoteFileEntry
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.security.SecureVault

actual class PlatformSshClient actual constructor(
    private val vault: SecureVault,
    private val repository: GlassrackRepository,
) : SshSessionClient {
    override val capabilities = SshPlatformCapabilities(
        liveSsh = false,
        interactiveShell = false,
        sftp = false,
        portForwarding = false,
    )

    private fun unsupported(operation: String): Nothing =
        throw UnsupportedSshOperationException("$operation is not supported on iOS; use Android for live SSH.")

    override suspend fun testConnection(
        server: Server,
        allServers: List<Server>,
        trustFingerprintOnFirstConnect: Boolean,
        transientPassword: String?,
    ): Result<HostKeyChallenge?> = Result.failure(unsupported("SSH connection testing"))

    override suspend fun execute(
        server: Server,
        allServers: List<Server>,
        command: String,
        timeoutMs: Long,
        stdinText: String?,
    ): SshExecResult = unsupported("Live SSH command execution")

    override suspend fun executeStreaming(
        server: Server,
        allServers: List<Server>,
        command: String,
        timeoutMs: Long?,
        stdinText: String?,
        onChunk: suspend (String) -> Unit,
    ): SshExecResult = execute(server, allServers, command, timeoutMs ?: 60_000L, stdinText)

    override suspend fun openShell(server: Server, allServers: List<Server>, cols: Int, rows: Int): SshShellSession =
        unsupported("Interactive SSH terminals")

    override suspend fun listFiles(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        timeoutMs: Long,
    ): List<RemoteFileEntry> = unsupported("Remote file browsing")

    override suspend fun readFileText(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        timeoutMs: Long,
    ): String = unsupported("Remote text-file reading")

    override suspend fun writeFileTextWithBackup(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        newContent: String,
        timeoutMs: Long,
    ): Boolean = unsupported("Remote text-file editing")

    override suspend fun uploadFileText(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        content: String,
        timeoutMs: Long,
    ): Unit = unsupported("Remote text-file uploads")

    override suspend fun downloadFile(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        destination: TransferSink,
        timeoutMs: Long?,
        onProgress: suspend (FileTransferProgress) -> Unit,
    ): Long = unsupported("Binary SFTP transfers")

    override suspend fun uploadFile(
        server: Server,
        allServers: List<Server>,
        localSource: TransferSource,
        remotePath: String,
        totalBytes: Long,
        timeoutMs: Long?,
        onProgress: suspend (FileTransferProgress) -> Unit,
    ): Long = unsupported("Binary SFTP transfers")

    override suspend fun copyBetweenServers(
        source: Server,
        target: Server,
        allServers: List<Server>,
        sourcePath: String,
        targetTempPath: String,
        timeoutMs: Long?,
        onProgress: suspend (FileTransferProgress) -> Unit,
    ): Long = unsupported("Node-to-node file copy")

    override suspend fun moveRemoteFileWithBackup(
        server: Server,
        allServers: List<Server>,
        fromPath: String,
        toPath: String,
        timeoutMs: Long,
    ): Boolean = unsupported("Remote rename")

    override suspend fun deleteRemoteFile(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        timeoutMs: Long,
    ): Unit = unsupported("Remote delete")

    override suspend fun deleteRemoteTree(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        timeoutMs: Long,
    ): Unit = unsupported("Remote tree delete")

    override suspend fun createRemoteDirectory(
        server: Server,
        allServers: List<Server>,
        remotePath: String,
        timeoutMs: Long,
    ): Unit = unsupported("Remote directory creation")

    override suspend fun deployPublicKey(server: Server, allServers: List<Server>, publicKeyOpenSsh: String): SshExecResult =
        execute(server, allServers, "")

    override suspend fun openLocalPortForward(tunnelId: String, server: Server, allServers: List<Server>, localPort: Int, remoteHost: String, remotePort: Int): Int =
        unsupported("SSH port forwarding")

    override suspend fun closePortForward(tunnelId: String): Unit = unsupported("SSH port forwarding")

    override suspend fun disconnect(serverId: String) = Unit

    override suspend fun disconnectIdle(maxIdleMs: Long) = Unit
}

actual object WakeOnLanSender {
    actual suspend fun sendDirectMagicPacket(macAddress: String, broadcastIp: String, port: Int): Unit =
        throw UnsupportedSshOperationException("Direct Wake-on-LAN is not supported on iOS; configure a relay node on Android.")
}
