package com.raulshma.grack.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The full auth/sudo matrix, derived only from references and presence booleans. */
class CredentialReadinessTest {

    private fun input(
        auth: AuthType = AuthType.KEY,
        keyId: String? = "key-1",
        metadataOmitted: Boolean = false,
        record: Boolean = true,
        privateKey: Boolean = true,
        keyPassphrase: Boolean = false,
        passphrase: Boolean = false,
        login: Boolean = false,
        sudo: SudoAuth = SudoAuth.NONE,
        sudoPassword: Boolean = false,
    ) = CredentialReadinessInput(
        authType = auth,
        sshKeyId = keyId,
        metadataOmitted = metadataOmitted,
        keyRecordPresent = record,
        privateKeyPresent = privateKey,
        keyHasPassphrase = keyPassphrase,
        passphrasePresent = passphrase,
        loginPasswordPresent = login,
        sudoAuth = sudo,
        sudoPasswordPresent = sudoPassword,
    )

    @Test
    fun keyWithStoredPrivateKeyIsReady() {
        assertEquals(CredentialReadiness.READY, deriveCredentialReadiness(input()))
    }

    @Test
    fun missingMetadataKeyPassphraseAndLoginAreDistinguished() {
        assertEquals(CredentialReadiness.MISSING_KEY_METADATA, deriveCredentialReadiness(input(keyId = null)))
        assertEquals(CredentialReadiness.MISSING_KEY_METADATA, deriveCredentialReadiness(input(record = false)))
        assertEquals(CredentialReadiness.MISSING_PRIVATE_KEY, deriveCredentialReadiness(input(privateKey = false)))
        assertEquals(
            CredentialReadiness.MISSING_PASSPHRASE,
            deriveCredentialReadiness(input(keyPassphrase = true, passphrase = false)),
        )
        assertEquals(
            CredentialReadiness.MISSING_LOGIN_PASSWORD,
            deriveCredentialReadiness(input(auth = AuthType.PASSWORD, keyId = null, record = false, privateKey = false)),
        )
    }

    @Test
    fun sudoMatrixSeparatesDedicatedPasswordFromReuse() {
        assertEquals(
            CredentialReadiness.MISSING_SUDO_PASSWORD,
            deriveCredentialReadiness(input(sudo = SudoAuth.SEPARATE_PASSWORD, sudoPassword = false)),
        )
        assertEquals(
            CredentialReadiness.SUDO_REUSES_LOGIN_PASSWORD,
            deriveCredentialReadiness(input(auth = AuthType.PASSWORD, keyId = null, record = false, privateKey = false, login = true, sudo = SudoAuth.LOGIN_PASSWORD)),
        )
    }

    @Test
    fun interactiveNeedsNoStoredPassword() {
        val result = deriveCredentialReadiness(input(auth = AuthType.INTERACTIVE, keyId = null, record = false, privateKey = false))
        assertEquals(CredentialReadiness.INTERACTIVE_NO_STORED_PASSWORD, result)
        assertFalse(result.requiresRepair())
    }

    @Test
    fun omittedMetadataIsNotADefiniteFailure() {
        val result = deriveCredentialReadiness(input(keyId = null, metadataOmitted = true))
        assertEquals(CredentialReadiness.METADATA_OMITTED_UNKNOWN, result)
        assertFalse(result.requiresRepair())
        assertTrue(deriveCredentialReadiness(input(privateKey = false)).requiresRepair())
    }
}
