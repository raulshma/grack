package com.raulshma.grack.feature.servers

import com.raulshma.grack.core.model.AuthType
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.SshKeyRecord
import com.raulshma.grack.core.model.SudoAuth
import com.raulshma.grack.core.model.UpdatePolicy

const val MIN_SERVER_POLL_INTERVAL_SEC = 2
const val MAX_SERVER_POLL_INTERVAL_SEC = 300

/** Raw editor values. Secrets stay here only for the lifetime of the open sheet. */
data class ServerEditorDraft(
    val name: String,
    val groupTag: String,
    val tagsCsv: String,
    val primaryHost: String,
    val fallbackHost: String,
    val portText: String,
    val username: String,
    val authType: AuthType,
    val selectedKeyId: String?,
    val password: String = "",
    val clearLoginPassword: Boolean = false,
    val sudoAuth: SudoAuth,
    val sudoPassword: String = "",
    val clearSudoPassword: Boolean = false,
    val updatePolicy: UpdatePolicy,
    val updateOs: Boolean,
    val updateContainers: Boolean,
    val autoConsentPending: Boolean = false,
    val macAddress: String,
    val jumpHostId: String?,
    val pollInterval: String,
    val notes: String,
)

enum class ServerEditorField {
    NAME,
    PRIMARY_HOST,
    FALLBACK_HOST,
    PORT,
    USERNAME,
    AUTHENTICATION,
    SSH_KEY,
    LOGIN_PASSWORD,
    SUDO_AUTH,
    SUDO_PASSWORD,
    POLL_INTERVAL,
    MAC_ADDRESS,
}

/** A Wake action with no stored MAC would audit a command with an empty target. */
internal fun canWakeOnLan(server: Server): Boolean = normalizeWolMac(server.macAddress) != null

/** Six colon- or hyphen-separated hex octets, or a plain 12-hex form (Wake-on-LAN). */
internal fun isValidWolMac(raw: String): Boolean = normalizeWolMac(raw) != null

/**
 * One canonical form for storage: uppercase, colon-separated octets. Without this, the same
 * NIC entered as `aa-bb-…`, `AABB…` or with mixed case stored three different values.
 */
internal fun normalizeWolMac(raw: String): String? {
    val value = raw.trim()
    if (value.isEmpty()) return null
    val octets = when {
        value.contains(':') -> value.split(':')
        value.contains('-') -> value.split('-')
        else -> if (value.length == 12) value.chunked(2) else listOf(value)
    }
    if (octets.size != 6 || octets.any { it.length != 2 || !hexGroupPattern.matches(it) }) return null
    return octets.joinToString(":") { it.uppercase() }
}

data class ServerEditorValidation(
    val errors: Map<ServerEditorField, String> = emptyMap(),
) {
    val isValid: Boolean get() = errors.isEmpty()
}

fun serverEditorDraft(initial: Server): ServerEditorDraft = ServerEditorDraft(
    name = initial.name,
    groupTag = initial.groupTag,
    tagsCsv = initial.tags.joinToString(", "),
    primaryHost = initial.primaryHost,
    fallbackHost = initial.fallbackHost,
    portText = initial.port.toString(),
    username = initial.username,
    // Interactive login is completed by the password flow; it is never saved as a mode
    // that has no credential owner.
    authType = if (initial.authType == AuthType.INTERACTIVE) AuthType.PASSWORD else initial.authType,
    selectedKeyId = initial.sshKeyId,
    sudoAuth = initial.sudoAuth,
    updatePolicy = initial.updatePolicy,
    updateOs = initial.updateOs,
    updateContainers = initial.updateContainers,
    macAddress = initial.macAddress,
    jumpHostId = initial.jumpHostServerId,
    pollInterval = initial.pollIntervalSec.toString(),
    notes = initial.notes,
)

/**
 * Validates without normalizing away mistakes. In particular, a bad port, blank user or
 * missing credential can never silently become 22, root or a successful-looking save.
 */
fun validateServerEditorDraft(
    draft: ServerEditorDraft,
    sshKeys: List<SshKeyRecord>,
    hasStoredLoginPassword: Boolean,
    hasStoredSudoPassword: Boolean,
): ServerEditorValidation {
    val errors = linkedMapOf<ServerEditorField, String>()
    val host = draft.primaryHost.trim()
    if (!isValidSshHost(host)) {
        errors[ServerEditorField.PRIMARY_HOST] =
            "Enter a hostname, IPv4 address or IPv6 address without a scheme, port or path"
    }
    val fallback = draft.fallbackHost.trim()
    if (fallback.isNotEmpty() && !isValidSshHost(fallback)) {
        errors[ServerEditorField.FALLBACK_HOST] = "Enter a valid hostname or IP address, or leave this blank"
    }
    val port = draft.portText.trim().toIntOrNull()
    if (draft.portText.isBlank() || draft.portText.any { !it.isDigit() } || port !in 1..65535) {
        errors[ServerEditorField.PORT] = "Port must be a whole number from 1 to 65535"
    }
    val username = draft.username.trim()
    if (!isValidSshUsername(username)) {
        errors[ServerEditorField.USERNAME] = "Enter the SSH user explicitly; spaces and blank users are not allowed"
    }
    val poll = draft.pollInterval.trim().toIntOrNull()
    if (draft.pollInterval.any { !it.isDigit() } ||
        poll == null || poll !in MIN_SERVER_POLL_INTERVAL_SEC..MAX_SERVER_POLL_INTERVAL_SEC
    ) {
        errors[ServerEditorField.POLL_INTERVAL] =
            "Poll interval must be from $MIN_SERVER_POLL_INTERVAL_SEC to $MAX_SERVER_POLL_INTERVAL_SEC seconds"
    }
    if (draft.macAddress.isNotBlank() && !isValidWolMac(draft.macAddress)) {
        errors[ServerEditorField.MAC_ADDRESS] =
            "Use six colon- or hyphen-separated hex octets (for example AA:BB:CC:DD:EE:FF)"
    }

    val hasLoginPassword = !draft.clearLoginPassword &&
        (hasStoredLoginPassword || draft.password.isNotEmpty())
    when (draft.authType) {
        AuthType.PASSWORD -> if (!hasLoginPassword) {
            errors[ServerEditorField.LOGIN_PASSWORD] =
                if (draft.clearLoginPassword) {
                    "Choose a new password or keep the stored password before saving"
                } else {
                    "Enter a password, or keep an existing stored password"
                }
        }
        AuthType.KEY -> {
            val selected = draft.selectedKeyId
            if (selected.isNullOrBlank() || sshKeys.none { it.id == selected }) {
                errors[ServerEditorField.SSH_KEY] = "Select an SSH key that is still present in the vault"
            }
        }
        AuthType.INTERACTIVE -> errors[ServerEditorField.AUTHENTICATION] =
            "Choose SSH key or password authentication"
    }

    when (draft.sudoAuth) {
        SudoAuth.NONE -> Unit
        SudoAuth.LOGIN_PASSWORD -> if (draft.authType != AuthType.PASSWORD || !hasLoginPassword) {
            errors[ServerEditorField.SUDO_AUTH] =
                "Reusing the login password requires password authentication with a complete login credential"
        }
        SudoAuth.SEPARATE_PASSWORD -> {
            val hasSudoPassword = !draft.clearSudoPassword &&
                (hasStoredSudoPassword || draft.sudoPassword.isNotEmpty())
            if (!hasSudoPassword) {
                errors[ServerEditorField.SUDO_PASSWORD] =
                    if (draft.clearSudoPassword) {
                        "Choose a new sudo password, change sudo mode, or keep the stored password"
                    } else {
                        "Enter the sudo password for this SSH user"
                    }
            }
        }
    }
    return ServerEditorValidation(errors)
}

/** Builds only an already-valid draft; there are deliberately no parsing fallbacks here. */
fun buildValidatedServer(
    initial: Server,
    draft: ServerEditorDraft,
    validation: ServerEditorValidation,
): Server? {
    if (!validation.isValid) return null
    val host = draft.primaryHost.trim()
    return initial.copy(
        name = draft.name.trim().ifBlank { host },
        groupTag = draft.groupTag.trim().ifBlank { "Homelab" },
        tags = draft.tagsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        primaryHost = host,
        fallbackHost = draft.fallbackHost.trim(),
        port = draft.portText.trim().toInt(),
        username = draft.username.trim(),
        authType = draft.authType,
        sshKeyId = if (draft.authType == AuthType.KEY) draft.selectedKeyId else null,
        macAddress = normalizeWolMac(draft.macAddress) ?: draft.macAddress.trim(),
        jumpHostServerId = draft.jumpHostId,
        pollIntervalSec = draft.pollInterval.trim().toInt(),
        notes = draft.notes.trim(),
        sudoAuth = draft.sudoAuth,
        updatePolicy = draft.updatePolicy,
        updateOs = draft.updateOs,
        updateContainers = draft.updateContainers,
    )
}

fun isServerEditorDirty(initial: Server, draft: ServerEditorDraft): Boolean {
    val baseline = serverEditorDraft(initial)
    return draft != baseline || draft.autoConsentPending
}

private val ipv4Pattern = Regex("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}")
private val dnsLabelPattern = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
private val usernamePattern = Regex("[A-Za-z_][A-Za-z0-9_.-]*\\$?")
private val hexGroupPattern = Regex("[0-9A-Fa-f]{1,4}")

private fun isValidSshUsername(value: String): Boolean =
    value.isNotEmpty() && value.length <= 64 && usernamePattern.matches(value) &&
        value.none { it.isISOControl() }

/** Hostname/IPv4/IPv6 only: no URL scheme, user info, path, whitespace or embedded port. */
private fun isValidSshHost(raw: String): Boolean {
    if (raw.isEmpty() || raw.length > 253 || raw.any { it.isWhitespace() || it.isISOControl() }) return false
    if (raw.any { it in "/\\@?#," }) return false
    if (raw.startsWith("[")) {
        if (!raw.endsWith("]")) return false
        return isValidIpv6(raw.substring(1, raw.length - 1))
    }
    if (raw.contains(':')) return isValidIpv6(raw)
    if (ipv4Pattern.matches(raw)) return raw.split('.').all { it.toInt() in 0..255 }
    val dns = raw.removeSuffix(".")
    if (dns.isEmpty() || dns.length > 253) return false
    return dns.split('.').all { dnsLabelPattern.matches(it) }
}

private fun isValidIpv6(raw: String): Boolean {
    if (raw.isEmpty() || raw.contains('[') || raw.contains(']')) return false
    val address = if ('%' in raw) {
        val zone = raw.substringAfter('%')
        if (zone.isEmpty() || zone.any { !it.isLetterOrDigit() && it !in "_.-" }) return false
        raw.substringBefore('%')
    } else raw
    if (address.isEmpty()) return false

    val ipv4Tail = address.substringAfterLast('.', "").takeIf { address.contains('.') }
    if (ipv4Tail != null && (!ipv4Pattern.matches(address.substringAfterLast(':')) ||
            address.substringAfterLast(':').split('.').any { it.toInt() !in 0..255 })
    ) return false
    val normalized = if (ipv4Tail != null) {
        address.substringBeforeLast(':') + ":" +
            (address.substringAfterLast(':').split('.').fold(0L) { acc, part -> (acc shl 8) + part.toInt() }
                .toString(16).chunked(4).joinToString(":").trimStart('0').ifEmpty { "0" })
    } else address

    if ("::" in normalized) {
        if (normalized.indexOf("::") != normalized.lastIndexOf("::")) return false
        val (left, right) = normalized.split("::", limit = 2)
        val leftGroups = left.split(':').filter { it.isNotEmpty() }
        val rightGroups = right.split(':').filter { it.isNotEmpty() }
        if (leftGroups.any { !hexGroupPattern.matches(it) } || rightGroups.any { !hexGroupPattern.matches(it) }) return false
        // `::` must stand for at least one omitted group.
        return leftGroups.size + rightGroups.size < 8
    }
    val groups = normalized.split(':')
    return groups.size == 8 && groups.all { hexGroupPattern.matches(it) }
}
