package com.raulshma.grack.core.model

/** What a restored/edited connection actually needs before it can authenticate. */
enum class CredentialReadiness {
    READY,
    MISSING_KEY_METADATA,
    MISSING_PRIVATE_KEY,
    MISSING_PASSPHRASE,
    MISSING_LOGIN_PASSWORD,
    MISSING_SUDO_PASSWORD,
    SUDO_REUSES_LOGIN_PASSWORD,
    INTERACTIVE_NO_STORED_PASSWORD,
    /** Restore metadata omitted a reference: unknown, not a definite credential failure. */
    METADATA_OMITTED_UNKNOWN,
}

/**
 * Only references and presence booleans cross this boundary. No secret value is ever read,
 * logged or compared here; the caller asks the vault "does this id exist?" and passes a boolean.
 */
data class CredentialReadinessInput(
    val authType: AuthType,
    val sshKeyId: String?,
    val metadataOmitted: Boolean = false,
    val keyRecordPresent: Boolean = false,
    val privateKeyPresent: Boolean = false,
    val keyHasPassphrase: Boolean = false,
    val passphrasePresent: Boolean = false,
    val loginPasswordPresent: Boolean = false,
    val sudoAuth: SudoAuth = SudoAuth.NONE,
    val sudoPasswordPresent: Boolean = false,
)

fun deriveCredentialReadiness(input: CredentialReadinessInput): CredentialReadiness {
    if (input.authType == AuthType.INTERACTIVE) return CredentialReadiness.INTERACTIVE_NO_STORED_PASSWORD

    val credentialIssue = when (input.authType) {
        AuthType.KEY -> when {
            input.sshKeyId.isNullOrBlank() && input.metadataOmitted -> CredentialReadiness.METADATA_OMITTED_UNKNOWN
            input.sshKeyId.isNullOrBlank() || !input.keyRecordPresent -> CredentialReadiness.MISSING_KEY_METADATA
            !input.privateKeyPresent -> CredentialReadiness.MISSING_PRIVATE_KEY
            input.keyHasPassphrase && !input.passphrasePresent -> CredentialReadiness.MISSING_PASSPHRASE
            else -> null
        }
        AuthType.PASSWORD -> if (!input.loginPasswordPresent) CredentialReadiness.MISSING_LOGIN_PASSWORD else null
        AuthType.INTERACTIVE -> null
    }
    if (credentialIssue != null) return credentialIssue

    return when {
        input.sudoAuth == SudoAuth.SEPARATE_PASSWORD && !input.sudoPasswordPresent ->
            CredentialReadiness.MISSING_SUDO_PASSWORD
        input.sudoAuth == SudoAuth.LOGIN_PASSWORD && input.loginPasswordPresent ->
            CredentialReadiness.SUDO_REUSES_LOGIN_PASSWORD
        else -> CredentialReadiness.READY
    }
}

/** Ready means usable as-is; reuse-of-login and interactive are usable but worth surfacing. */
fun CredentialReadiness.requiresRepair(): Boolean = this in setOf(
    CredentialReadiness.MISSING_KEY_METADATA,
    CredentialReadiness.MISSING_PRIVATE_KEY,
    CredentialReadiness.MISSING_PASSPHRASE,
    CredentialReadiness.MISSING_LOGIN_PASSWORD,
    CredentialReadiness.MISSING_SUDO_PASSWORD,
)
