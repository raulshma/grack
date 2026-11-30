package com.raulshma.grack.core.ssh

import com.raulshma.grack.core.model.AuditOutcome

/**
 * Where a credential was handed to the transport. This is a **surface label**, never the
 * credential itself: a receipt may travel through ViewModels, logs and tests, so the only
 * thing it may say about a sudo password is which channel carried it.
 */
enum class CredentialSurface(val label: String) {
    NONE("none"),
    STDIN_TEXT("stdinText"),
}

/** The label for a nullable `stdinText` passed to the transport. */
fun credentialSurfaceOf(stdinText: String?): CredentialSurface =
    if (stdinText == null) CredentialSurface.NONE else CredentialSurface.STDIN_TEXT

/**
 * One small call record: a command really dispatched inside an audited operation, the budget
 * it was given, and the **surface** (never the value) a credential rode on. Call records stay
 * ordered by dispatch, so a scan's refresh-before-list sequence is observable without reading
 * the transport's request log.
 */
data class OperationCall(
    val command: String,
    val timeoutMs: Long?,
    val stdinTextSurface: CredentialSurface = CredentialSurface.NONE,
) {
    /** True when this call received a credential on stdin. */
    val deliversCredential: Boolean get() = stdinTextSurface == CredentialSurface.STDIN_TEXT
}

/**
 * Typed receipt of an audited operation. The controller's public methods keep their legacy
 * `SshExecResult` signatures and unwrap this with [exec]; callers that need to know *what*
 * actually ran, *how* it was privileged and *where* the credential went get the receipt.
 *
 * No field contains a secret: [credentialSurface] and [OperationCall.stdinTextSurface] only
 * name the channel, while [command] is the sanitize-safe text also written to the ledger.
 */
data class OperationReceipt(
    /** The resolved command the transport received, privilege wrapping included. */
    val command: String,
    /** How the operation gained root, resolved fresh at dispatch time. */
    val privilegeMode: PrivilegeMode,
    /** The only surface a credential used on this operation, never its value. */
    val credentialSurface: CredentialSurface,
    /** The real outcome written to the ledger. */
    val outcome: AuditOutcome,
    /** The transport's real result (or, for a refused scan, the outcome's exit code and real elapsed time). */
    val exec: SshExecResult,
    /** Id of the single ledger entry this operation wrote. */
    val auditId: String?,
    /** Every command dispatched by this operation, in order. */
    val calls: List<OperationCall>,
) {
    val exitCode: Int get() = exec.exitCode
    val durationMs: Long get() = exec.durationMs
    val stdout: String get() = exec.stdout
    val stderr: String get() = exec.stderr

    /** Budget of the last (usually only) dispatched call. */
    val timeoutMs: Long? get() = calls.lastOrNull()?.timeoutMs

    /** Convenience for the single-call operations: the one call that was dispatched. */
    fun singleCall(): OperationCall = calls.single()

    companion object {
        /** A refused operation: no command was dispatched, but the BLOCKED entry still has an id. */
        fun refused(
            command: String,
            outcome: AuditOutcome,
            reason: String,
            auditId: String?,
            durationMs: Long = 0L,
        ): OperationReceipt = OperationReceipt(
            command = command,
            privilegeMode = PrivilegeMode.NOT_RESOLVED,
            credentialSurface = CredentialSurface.NONE,
            outcome = outcome,
            exec = SshExecResult(-1, "", reason, durationMs),
            auditId = auditId,
            calls = emptyList(),
        )
    }
}

/**
 * The single audit entry written by one binary transfer. Feature-level receipts use this
 * instead of measuring a second, approximate operation or querying the ledger by title.
 */
data class FileTransferAuditReceipt(
    val bytesTransferred: Long,
    val outcome: AuditOutcome,
    val durationMs: Long,
    val auditId: String?,
    val error: String? = null,
)

/** A multi-command scan: its report plus the receipt of everything it dispatched. */
data class NodeUpdateOperationResult(
    val report: com.raulshma.grack.core.model.NodeUpdateReport,
    val receipt: OperationReceipt,
)

/** A container update scan: its verdicts plus the ordered call records that produced them. */
data class ContainerUpdateOperationResult(
    val result: ContainerUpdateScanResult,
    val receipt: OperationReceipt,
)

/** An OS apply: its receipt plus the read-only reboot recommendation that followed it. */
data class OsApplyOperationResult(
    val receipt: OperationReceipt,
    val rebootRecommended: Boolean,
    val family: com.raulshma.grack.core.model.DistroFamily,
)
