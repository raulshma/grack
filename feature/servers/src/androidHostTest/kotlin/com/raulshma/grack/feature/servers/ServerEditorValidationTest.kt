package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.AuthType
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.SudoAuth
import com.raulshma.grack.core.model.UpdatePolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Editor validation, including the Wake-on-LAN address that gates a magic packet. */
class ServerEditorValidationTest {

    private fun draft(mac: String = "") = ServerEditorDraft(
        name = "node",
        groupTag = "Rack",
        tagsCsv = "lab",
        primaryHost = "10.0.0.2",
        fallbackHost = "",
        portText = "22",
        username = "pi",
        authType = AuthType.PASSWORD,
        selectedKeyId = null,
        password = "pw",
        sudoAuth = SudoAuth.NONE,
        sudoPassword = "",
        updatePolicy = UpdatePolicy.MANUAL,
        updateOs = false,
        updateContainers = false,
        macAddress = mac,
        jumpHostId = null,
        pollInterval = "30",
        notes = "",
    )

    @Test
    fun trustedFingerprintAcceptedDuringTestSurvivesSave() {
        // A new node has no database row yet, so TOFU trust cannot be persisted by acceptChallenge.
        // The wizard carries it in the draft; Save must not drop it and re-prompt on first poll.
        val initial = Server(
            id = "srv-new",
            name = "",
            primaryHost = "",
            hostKeyFingerprint = "SHA256:trusted-during-test",
        )
        val fields = draft()
        val validated = buildValidatedServer(
            initial,
            fields,
            validateServerEditorDraft(fields, emptyList(), false, false),
        )
        assertEquals("SHA256:trusted-during-test", validated?.hostKeyFingerprint)
    }

    @Test
    fun validMacFormsAreAcceptedAndBlankIsOptional() {
        assertTrue(isValidWolMac("AA:BB:CC:DD:EE:FF"))
        assertTrue(isValidWolMac("aa:bb:cc:dd:ee:ff"))
        assertTrue(isValidWolMac("AA-BB-CC-DD-EE-FF"))
        assertTrue(isValidWolMac("AABBCCDDEEFF"))
        assertTrue(draft().isValidEditor())
        assertTrue(draft("AA:BB:CC:DD:EE:FF").isValidEditor())
    }

    @Test
    fun equivalentMacInputsStoreOneCanonicalValue() {
        assertEquals("AA:BB:CC:DD:EE:FF", normalizeWolMac("aa-bb-cc-dd-ee-ff"))
        assertEquals("AA:BB:CC:DD:EE:FF", normalizeWolMac("aabbccddeeff"))
        assertEquals("AA:BB:CC:DD:EE:FF", normalizeWolMac(" AA:BB:CC:DD:EE:FF "))
        assertEquals(null, normalizeWolMac("00:11:22:33:44:ZZ"))
    }

    @Test
    fun malformedMacIsAnExplicitEditorError() {
        listOf("abc", "00:11:22:33:44:ZZ", "AA:BB:CC:DD:EE", "AA:BB:CC:DD:EE:FF:00", "AA BB CC DD EE FF")
            .forEach { mac ->
                assertFalse(isValidWolMac(mac), mac)
                val validation = validateServerEditorDraft(draft(mac), emptyList(), false, false)
                assertEquals(
                    "Use six colon- or hyphen-separated hex octets (for example AA:BB:CC:DD:EE:FF)",
                    validation.errors[ServerEditorField.MAC_ADDRESS],
                    mac,
                )
                assertFalse(validation.isValid, mac)
            }
    }

    @Test
    fun hostPortPollAndCredentialRulesRemainStrict() {
        assertTrue(validateServerEditorDraft(draft(), emptyList(), false, false).isValid)
        assertEquals(
            ServerEditorField.PRIMARY_HOST,
            validateServerEditorDraft(draft().copy(primaryHost = "ssh://10.0.0.2"), emptyList(), false, false)
                .errors.keys.single(),
        )
        assertEquals(
            ServerEditorField.PORT,
            validateServerEditorDraft(draft().copy(portText = "0"), emptyList(), false, false).errors.keys.single(),
        )
        assertEquals(
            ServerEditorField.POLL_INTERVAL,
            validateServerEditorDraft(draft().copy(pollInterval = "1"), emptyList(), false, false).errors.keys.single(),
        )
        assertEquals(
            ServerEditorField.LOGIN_PASSWORD,
            validateServerEditorDraft(draft().copy(password = ""), emptyList(), false, false).errors.keys.single(),
        )
    }

    private fun ServerEditorDraft.isValidEditor(): Boolean =
        validateServerEditorDraft(this, emptyList(), false, false).isValid
}
