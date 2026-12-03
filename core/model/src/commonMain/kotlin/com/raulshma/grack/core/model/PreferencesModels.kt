package com.raulshma.grack.core.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
enum class ThemeVariant {
    PRISMATIC_RACK,
    AMOLED_OBSIDIAN,
    DYNAMIC_SYSTEM,
}

@Serializable
enum class DensityMode {
    EXPRESSIVE,
    BALANCED,
    COMPACT,
}

@Serializable
enum class ConfirmationLevel {
    NONE,
    DIALOG,
    HOLD_TO_CONFIRM,
    BIOMETRIC,
}

@Serializable
enum class TemperatureUnit {
    CELSIUS,
    FAHRENHEIT,
}

@Serializable
enum class StorageUnit {
    BINARY_GIB,
    SI_GB,
}

@Serializable
enum class TerminalThemePreset(
    val displayName: String,
    val backgroundArgb: Long,
    val foregroundArgb: Long,
    val accentArgb: Long,
) {
    /** Follows the app theme: Prismatic normally, Obsidian's pure black when that theme is active. */
    AUTO("Follow App Theme", 0xFF0A0E17, 0xFFE6EDF7, 0xFF00D1FF),
    PRISMATIC("Prismatic Slate", 0xFF0A0E17, 0xFFE6EDF7, 0xFF00D1FF),
    OBSIDIAN("Obsidian", 0xFF000000, 0xFFE6EDF7, 0xFF00D1FF),
    CATPPUCCIN_MOCHA("Catppuccin Mocha", 0xFF1E1E2E, 0xFFCDD6F4, 0xFF89B4FA),
    DRACULA("Dracula", 0xFF282A36, 0xFFF8F8F2, 0xFFBD93F9),
    GRUVBOX("Gruvbox Dark", 0xFF282828, 0xFFEBDBB2, 0xFFFABD2F),
    NORD("Nord", 0xFF2E3440, 0xFFECEFF4, 0xFF88C0D0),
    SOLARIZED_DARK("Solarized Dark", 0xFF002B36, 0xFF839496, 0xFF268BD2),
}

@Serializable
enum class TerminalCursorShape(val oscShapeCode: Int) {
    BLOCK(0),
    BAR(1),
    UNDERLINE(2),
}

/**
 * Persisted bounds for the terminal font size in sp, shared by every writer of
 * `terminalAppearance.fontSizeSp`: the Settings slider, pinch-to-zoom in the terminal
 * screen, and the backup-import validation ([com.raulshma.grack.core.database.GlassrackRepository]),
 * so no writer can persist a value another part of the app would reject or render.
 */
const val TERMINAL_FONT_MIN_SP: Float = 8f
const val TERMINAL_FONT_MAX_SP: Float = 24f

@Immutable
@Serializable
data class TerminalAppearance(
    val themePreset: TerminalThemePreset = TerminalThemePreset.AUTO,
    val fontSizeSp: Float = 13f,
    val cursorShape: TerminalCursorShape = TerminalCursorShape.BLOCK,
    /** Hard cap 1000: termlib 0.3.15 fixes its scrollback buffer at 1000 lines. */
    val scrollbackLines: Int = 1000,
    val customExtraKeys: List<String> = listOf("ESC", "TAB", "CTRL", "ALT", "UP", "DOWN", "LEFT", "RIGHT", "|", "~", "/", "-", ":", "CTRL_C"),
)

/** Bounds for persisted inventory triage state (also enforced on backup import). */
const val MAX_SAVED_INVENTORY_VIEWS: Int = 12
const val MAX_PINNED_NODES: Int = 50

/** Named inventory filters. Stored as plain strings/ids — never a command or credential. */
@Immutable
@Serializable
data class SavedInventoryView(
    val id: String,
    val name: String,
    val searchQuery: String = "",
    val selectedTag: String = "All",
    val health: String = "ALL",
    val freshness: String = "ALL",
    val updateState: String = "ALL",
)

@Immutable
@Serializable
data class UserPreferences(
    val themeVariant: ThemeVariant = ThemeVariant.DYNAMIC_SYSTEM,
    val seedColorArgb: Long = 0xFF006B7D,
    val densityMode: DensityMode = DensityMode.EXPRESSIVE,
    val useExpressiveMotion: Boolean = true,
    val darkModeOverride: Boolean? = null, // null = follow system light/dark
    val safeReadOnlyMode: Boolean = false,
    val biometricAppLock: Boolean = false,
    val destructiveConfirmation: ConfirmationLevel = ConfirmationLevel.HOLD_TO_CONFIRM,
    val globalPollIntervalSec: Int = 5,
    val pausePollingOnMetered: Boolean = true,
    val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    val storageUnit: StorageUnit = StorageUnit.BINARY_GIB,
    val auditRetentionDays: Int = 90,
    val recordTerminalCommands: Boolean = true,
    /** Auto-attach (or create) a tmux session when an interactive shell opens. */
    val tmuxAutoAttach: Boolean = false,
    val terminalAppearance: TerminalAppearance = TerminalAppearance(),
    /** Last node opened in the Files screen; restored on next launch when it still exists. */
    val lastFilesServerId: String? = null,
    /** Last browsed remote directory per node; keyed by safe node id, never a credential. */
    val lastFilesPathsByServerId: Map<String, String> = emptyMap(),
    /** Files staged for node copy; survives process death and is cleared when Files is left. */
    val pendingNodeCopySourceId: String? = null,
    val pendingNodeCopyPaths: Set<String> = emptySet(),
    /** Bounded named inventory views; included in encrypted backups via preferences. */
    val savedInventoryViews: List<SavedInventoryView> = emptyList(),
    /** Node ids pinned to the top of the inventory; bounded and validated on import. */
    val pinnedServerIds: List<String> = emptyList(),
    /** Inventory sort choice, stored as an enum name so core:model stays free of feature types. */
    val inventorySortOption: String = "CUSTOM",
    val inventorySortDirection: String = "NATURAL",
    /** Per-node update preferences (participation, wanted update types, exclusions), keyed by server id. */
    val nodeUpdateConfigs: Map<String, NodeUpdateConfig> = emptyMap(),
    /** Configured batch update actions and their optional schedules. */
    val updateBatchActions: List<UpdateBatchAction> = emptyList(),
)

/** Returns the persisted [NodeUpdateConfig] for [serverId], or default (participating, all types enabled). */
fun UserPreferences.nodeUpdateConfig(serverId: String): NodeUpdateConfig =
    nodeUpdateConfigs[serverId] ?: NodeUpdateConfig()

/**
 * Pure preference decision: choosing the OLED theme also switches to dark so the choice takes
 * effect immediately. Every other variant leaves the user's System/Light/Dark choice untouched.
 */
fun UserPreferences.selectingThemeVariant(variant: ThemeVariant): UserPreferences =
    if (variant == ThemeVariant.AMOLED_OBSIDIAN) {
        copy(themeVariant = variant, darkModeOverride = true)
    } else {
        copy(themeVariant = variant)
    }

/** Resolves [TerminalThemePreset.AUTO] against the active app theme; explicit presets always win. */
fun TerminalAppearance.effectivePreset(isAmoled: Boolean): TerminalThemePreset = when (themePreset) {
    TerminalThemePreset.AUTO -> if (isAmoled) TerminalThemePreset.OBSIDIAN else TerminalThemePreset.PRISMATIC
    else -> themePreset
}

@Serializable
data class GlassrackBackupPayload(
    val version: Int = BACKUP_FORMAT_VERSION,
    val exportedAtEpochMs: Long,
    val servers: List<Server>,
    val dashboards: List<DashboardProfile>,
    val tiles: List<DashboardTile>,
    val snippets: List<Snippet>,
    val alertRules: List<AlertRule>,
    val preferences: UserPreferences,
    val sshKeyMetadata: List<SshKeyRecord>,
    val tunnels: List<PortForwardTunnel> = emptyList(),
) {
    companion object {
        /**
         * v2 adds `tunnels`. v1 payloads (no `tunnels` field) are still accepted on import;
         * their tunnels simply default to empty.
         */
        const val BACKUP_FORMAT_VERSION: Int = 2
    }
}

@Serializable
data class EncryptedBackupBundle(
    val formatVersion: Int = 1,
    val saltBase64: String,
    val ivBase64: String,
    val ciphertextBase64: String,
)
