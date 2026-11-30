package com.raulshma.grack.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.ManageHistory
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raulshma.grack.core.designsystem.ExpressiveCard
import com.raulshma.grack.core.designsystem.ExpressiveGroupedCard
import com.raulshma.grack.core.designsystem.ExpressiveSearchField
import com.raulshma.grack.core.designsystem.ExpressiveGroupedItem
import com.raulshma.grack.core.designsystem.ExpressiveIconTile
import com.raulshma.grack.core.designsystem.ExpressiveSectionHeader
import com.raulshma.grack.core.designsystem.ActionSafetyDialog
import com.raulshma.grack.core.designsystem.ExpressiveSeedSwatches
import com.raulshma.grack.core.designsystem.ExpressiveSegmentedPillGroup
import com.raulshma.grack.core.designsystem.LocalGlassrackDesign
import com.raulshma.grack.core.designsystem.NavigationMenuButton
import com.raulshma.grack.core.designsystem.OperationAction
import com.raulshma.grack.core.designsystem.OperationFeedback
import com.raulshma.grack.core.designsystem.OperationFeedbackBanner
import com.raulshma.grack.core.designsystem.OperationFeedbackKind
import com.raulshma.grack.core.designsystem.monoNumericStyle
import com.raulshma.grack.core.database.BackupRestorePreview
import com.raulshma.grack.core.model.AppUpdateAction
import com.raulshma.grack.core.model.AppUpdatesBridge
import com.raulshma.grack.core.model.AlertMetric
import com.raulshma.grack.core.model.AlertRule
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.DensityMode
import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.Snippet
import com.raulshma.grack.core.model.TERMINAL_FONT_MAX_SP
import com.raulshma.grack.core.model.TERMINAL_FONT_MIN_SP
import com.raulshma.grack.core.model.SshKeyAlgorithm
import com.raulshma.grack.core.model.SshKeyRecord
import com.raulshma.grack.core.model.StorageUnit
import com.raulshma.grack.core.model.TemperatureUnit
import com.raulshma.grack.core.model.TerminalCursorShape
import com.raulshma.grack.core.model.TerminalThemePreset
import com.raulshma.grack.core.model.ThemeVariant
import com.raulshma.grack.core.model.appUpdatesSupported
import com.raulshma.grack.core.model.currentTimeEpochMs
import com.raulshma.grack.core.model.openAppUpdates
import com.raulshma.grack.core.model.parseScheduleSpec
import com.raulshma.grack.core.model.scheduleStatusLabel
import com.raulshma.grack.core.model.snippetTargetServers
import com.raulshma.grack.core.security.BiometricGate
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.dialogs.compose.rememberFileSaverLauncher
import io.github.vinceglb.filekit.readString
import io.github.vinceglb.filekit.writeString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.roundToInt

private enum class ThemeModeOption {
    SYSTEM,
    LIGHT,
    DARK,
}

/** "N matching nodes" for a runbook row; untagged runbooks target the whole cluster. */
internal fun runbookTargetLabel(targetTags: List<String>, servers: List<Server>): String {
    if (servers.isEmpty()) return "No nodes available"
    val count = snippetTargetServers(servers, targetTags).size
    return if (targetTags.isEmpty()) {
        "Broadcasts to all $count node(s)"
    } else {
        "Broadcasts to $count matching node(s)"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    onOpenAudit: (String) -> Unit = {},
    onOpenDrawer: () -> Unit = {},
    viewModel: SettingsViewModel = koinViewModel(),
    biometricGate: BiometricGate = koinInject(),
    // TerminalSessionManager currently exposes read-only history. The shared caller can wire
    // its clear API here without Settings depending on terminal implementation details.
    onClearTerminalHistory: (() -> Unit)? = null,
    scheduleHealth: Map<String, SnippetScheduleHealth> = emptyMap(),
    onResumeSchedule: (String) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()
    val prefs = state.preferences
    val design = LocalGlassrackDesign.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var showGenerateKeyDialog by remember { mutableStateOf(false) }
    var showRunbookExecution by remember { mutableStateOf(false) }
    var executionSnippetId by remember { mutableStateOf<String?>(null) }
    var showNewSnippetDialog by remember { mutableStateOf(false) }
    var editTargetSnippet by remember { mutableStateOf<Snippet?>(null) }
    var showNewAlertDialog by remember { mutableStateOf(false) }
    var deployTargetKey by remember { mutableStateOf<SshKeyRecord?>(null) }
    var pendingDeleteKey by remember { mutableStateOf<SshKeyRecord?>(null) }
    var pendingDeleteSnippet by remember { mutableStateOf<Snippet?>(null) }
    var pendingDeleteRule by remember { mutableStateOf<AlertRule?>(null) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showResetPreferencesDialog by remember { mutableStateOf(false) }
    var authenticatorAvailable by remember { mutableStateOf<Boolean?>(null) }
    var backupPassphraseDialog by remember { mutableStateOf<Boolean?>(null) } // true=export, false=import
    var pendingPassphrase by remember { mutableStateOf("") }
    var scheduleTargetSnippet by remember { mutableStateOf<Snippet?>(null) }

    // Re-check the OS notification permission and authenticator capability on return.
    LifecycleResumeEffect(Unit) {
        authenticatorAvailable = runCatching { biometricGate.canAuthenticate() }.getOrDefault(false)
        viewModel.refreshNotificationState()
        onPauseOrDispose { }
    }

    val importKeyLauncher = rememberFilePickerLauncher(
        type = FileKitType.File(),
        dialogSettings = FileKitDialogSettings.createDefault(),
    ) { file ->
        if (file != null) {
            scope.launch {
                try {
                    val pem = file.readString()
                    viewModel.importSshKey("imported-key", pem, null)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    viewModel.setMessage("SSH key import failed: the selected file could not be read")
                }
            }
        }
    }

    val exportBackupLauncher = rememberFileSaverLauncher(
        dialogSettings = FileKitDialogSettings.createDefault(),
    ) { file ->
        if (file != null) {
            scope.launch {
                try {
                    val bundle = viewModel.exportEncryptedBackup(pendingPassphrase)
                    file.writeString(bundle)
                    viewModel.setMessage("Encrypted backup exported successfully")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (err: Exception) {
                    viewModel.setMessage("Backup export failed: ${err.message ?: "could not encrypt or write the bundle"}")
                } finally {
                    pendingPassphrase = ""
                }
            }
        } else {
            pendingPassphrase = ""
        }
    }

    val importBackupLauncher = rememberFilePickerLauncher(
        type = FileKitType.File(),
        dialogSettings = FileKitDialogSettings.createDefault(),
    ) { file ->
        viewModel.clearBackupPreview()
        if (file != null) {
            scope.launch {
                try {
                    val bundleJson = file.readString()
                    viewModel.previewBackupRestore(bundleJson, pendingPassphrase)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    viewModel.clearBackupPreview()
                    viewModel.setMessage("Backup import failed: the selected file could not be read")
                } finally {
                    pendingPassphrase = ""
                }
            }
        } else {
            pendingPassphrase = ""
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Editorial Header
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NavigationMenuButton(onClick = onOpenDrawer)
                Text(
                    text = "Appearance, safety gates, SSH keys, runbooks, and encrypted backups",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Status Feedback Banner
        item {
            AnimatedVisibility(visible = state.statusMessage != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = state.statusMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { viewModel.setMessage(null) },
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text("OK")
                        }
                    }
                }
            }
        }

        // 1. Appearance Section
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ExpressiveSectionHeader("Appearance")

                // Theme Mode
                val selectedThemeMode = when (prefs.darkModeOverride) {
                    null -> ThemeModeOption.SYSTEM
                    false -> ThemeModeOption.LIGHT
                    true -> ThemeModeOption.DARK
                }
                ExpressiveSegmentedPillGroup(
                    options = ThemeModeOption.entries,
                    selected = selectedThemeMode,
                    onSelected = { option ->
                        val next = when (option) {
                            ThemeModeOption.SYSTEM -> null
                            ThemeModeOption.LIGHT -> false
                            ThemeModeOption.DARK -> true
                        }
                        viewModel.updatePreferences { it.copy(darkModeOverride = next) }
                    },
                    label = { option ->
                        when (option) {
                            ThemeModeOption.SYSTEM -> "System"
                            ThemeModeOption.LIGHT -> "Light"
                            ThemeModeOption.DARK -> "Dark"
                        }
                    },
                    icon = { option ->
                        when (option) {
                            ThemeModeOption.SYSTEM -> Icons.Rounded.AutoAwesome
                            ThemeModeOption.LIGHT -> Icons.Rounded.LightMode
                            ThemeModeOption.DARK -> Icons.Rounded.DarkMode
                        }
                    },
                )

                // Seed Accent Swatches
                val activeSwatchName = ExpressiveSeedSwatches
                    .firstOrNull { it.second == prefs.seedColorArgb }
                    ?.first ?: "Custom"
                ExpressiveCard(
                    tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(24.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Seed Accent", style = MaterialTheme.typography.titleSmall)
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) {
                            Text(
                                text = activeSwatchName,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ExpressiveSeedSwatches.forEach { (name, hex) ->
                            val isSelected = prefs.seedColorArgb == hex
                            val swatchColor = Color(hex)
                            val checkTint = if (swatchColor.luminance() > 0.5f) Color.Black else Color.White
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .then(
                                        if (isSelected) {
                                            Modifier.border(
                                                width = 2.5.dp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                shape = RoundedCornerShape(16.dp),
                                            )
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .padding(3.dp)
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(swatchColor)
                                    .clickable { viewModel.setSeedColor(hex) }
                                    // TalkBack previously saw nothing here: the swatch was an
                                    // unlabelled image tile and its check icon read only when
                                    // selected. Label the swatch itself with a selection state.
                                    .semantics(mergeDescendants = true) {
                                        role = Role.RadioButton
                                        contentDescription = "$name seed accent"
                                        stateDescription = if (isSelected) "Selected" else "Not selected"
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = checkTint,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Theme Style
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Theme Style",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ExpressiveSegmentedPillGroup(
                        options = listOf(
                            ThemeVariant.DYNAMIC_SYSTEM,
                            ThemeVariant.PRISMATIC_RACK,
                            ThemeVariant.AMOLED_OBSIDIAN,
                        ),
                        selected = prefs.themeVariant,
                        onSelected = viewModel::setThemeVariant,
                        label = { variant ->
                            when (variant) {
                                ThemeVariant.DYNAMIC_SYSTEM -> "Dynamic"
                                ThemeVariant.PRISMATIC_RACK -> "Expressive"
                                ThemeVariant.AMOLED_OBSIDIAN -> "Obsidian"
                            }
                        },
                    )
                }

                if (prefs.themeVariant == ThemeVariant.AMOLED_OBSIDIAN && prefs.darkModeOverride == false) {
                    Text(
                        text = "Obsidian needs Dark mode to take effect. Switch Theme Mode above to Dark, or use System while your device is in dark mode.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Card Density
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Card Density",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ExpressiveSegmentedPillGroup(
                        options = listOf(
                            DensityMode.EXPRESSIVE,
                            DensityMode.BALANCED,
                            DensityMode.COMPACT,
                        ),
                        selected = prefs.densityMode,
                        onSelected = viewModel::setDensity,
                        label = { density ->
                            when (density) {
                                DensityMode.EXPRESSIVE -> "Expressive"
                                DensityMode.BALANCED -> "Balanced"
                                DensityMode.COMPACT -> "Compact"
                            }
                        },
                    )
                }

                // Grouped Tonal Preferences
                ExpressiveGroupedCard(itemSpacing = 2.dp) {
                    ExpressiveGroupedItem(index = 0, count = 3) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.Animation,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Column {
                                    Text("Expressive Spring Motion", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = "Physics-driven transitions & morphing pills",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Switch(
                                checked = prefs.useExpressiveMotion,
                                onCheckedChange = { v -> viewModel.updatePreferences { it.copy(useExpressiveMotion = v) } },
                            )
                        }
                    }

                    ExpressiveGroupedItem(index = 1, count = 3) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.Thermostat,
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                Text("Temperature Unit", style = MaterialTheme.typography.bodyLarge)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TemperatureUnit.entries.forEach { u ->
                                    SettingsUnitPill(
                                        label = if (u == TemperatureUnit.CELSIUS) "°C" else "°F",
                                        selected = prefs.temperatureUnit == u,
                                        onClick = { viewModel.setTempUnit(u) },
                                    )
                                }
                            }
                        }
                    }

                    ExpressiveGroupedItem(index = 2, count = 3) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.Storage,
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Text("Storage Unit", style = MaterialTheme.typography.bodyLarge)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                StorageUnit.entries.forEach { u ->
                                    SettingsUnitPill(
                                        label = if (u == StorageUnit.BINARY_GIB) "GiB" else "GB",
                                        selected = prefs.storageUnit == u,
                                        onClick = { viewModel.setStorageUnit(u) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Safety & Security Section
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ExpressiveSectionHeader("Safety & Security")
                ExpressiveGroupedCard(itemSpacing = 2.dp) {
                    ExpressiveGroupedItem(index = 0, count = 4) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.Lock,
                                    containerColor = design.statusWarnContainer,
                                    contentColor = design.onStatusWarnContainer,
                                )
                                Column {
                                    Text("Safe Read-Only Mode", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = "Blocks mutating container, process, and power actions",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Switch(
                                checked = prefs.safeReadOnlyMode,
                                onCheckedChange = { v -> viewModel.updatePreferences { it.copy(safeReadOnlyMode = v) } },
                            )
                        }
                    }

                    ExpressiveGroupedItem(index = 1, count = 4) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.Fingerprint,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Column {
                                    Text("Biometric App Lock", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = when (authenticatorAvailable) {
                                            true -> "Device authentication is available"
                                            false -> "Unavailable on this device or OS"
                                            null -> "Checking device authentication…"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (authenticatorAvailable == false) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                            Switch(
                                checked = prefs.biometricAppLock,
                                enabled = authenticatorAvailable == true,
                                onCheckedChange = { v -> viewModel.updatePreferences { it.copy(biometricAppLock = v) } },
                            )
                        }
                    }

                    ExpressiveGroupedItem(index = 2, count = 4) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.Shield,
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Column {
                                    Text("Destructive Action Gate", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = "Confirmation required for reboot, stop, or prune",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            ExpressiveSegmentedPillGroup(
                                options = ConfirmationLevel.entries,
                                selected = prefs.destructiveConfirmation,
                                onSelected = viewModel::setConfirmationLevel,
                                label = { lvl ->
                                    when (lvl) {
                                        ConfirmationLevel.NONE -> "None"
                                        ConfirmationLevel.DIALOG -> "Dialog"
                                        ConfirmationLevel.HOLD_TO_CONFIRM -> "Hold"
                                        ConfirmationLevel.BIOMETRIC -> "Bio"
                                    }
                                },
                            )
                        }
                    }

                    ExpressiveGroupedItem(index = 3, count = 4) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.ManageHistory,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                )
                                Column {
                                    Text("Audit Retention", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = "Entries older than this are pruned automatically (the hash chain re-anchors)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                listOf(7, 30, 90, 180, 365).forEach { days ->
                                    SettingsUnitPill(
                                        label = "$days d",
                                        selected = prefs.auditRetentionDays == days,
                                        onClick = { viewModel.setAuditRetentionDays(days) },
                                    )
                                }
                            }
                        }
                    }
                }

                state.preferencesReadIssue?.let { issue ->
                    OperationFeedbackBanner(
                        feedback = OperationFeedback(
                            kind = OperationFeedbackKind.RETRYABLE_FAILURE,
                            message = issue.message + "\n\n" +
                                "Defaults are shown, but the damaged data has not been repaired. " +
                                "Reset explicitly or restore a valid backup.",
                            retry = OperationAction("Reset damaged settings") {
                                showResetPreferencesDialog = true
                            },
                        ),
                    )
                }

                // Notification permission was denied: alerts stay silent until it is granted.
                if (!state.notificationsEnabled) {
                    ExpressiveCard(
                        tonalContainerColor = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(24.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.NotificationsActive,
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                )
                                Column {
                                    Text("Alerts Are Muted", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = "Notification permission was denied, so threshold and offline alerts stay silent",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Button(
                                onClick = viewModel::openNotificationSettings,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text("Enable")
                            }
                        }
                    }
                }
            }
        }

        // 2b. Known Hosts (Phase 8): saved host-key fingerprints; Forget re-arms the TOFU challenge.
        item {
            val knownHosts = state.servers.filter { !it.hostKeyFingerprint.isNullOrBlank() }
            var pendingForgetHost by remember { mutableStateOf<Server?>(null) }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ExpressiveSectionHeader(title = "Known Hosts", count = knownHosts.size)
                ExpressiveGroupedCard(itemSpacing = 2.dp) {
                    knownHosts.forEachIndexed { index, srv ->
                        ExpressiveGroupedItem(index = index, count = knownHosts.size) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    ExpressiveIconTile(
                                        icon = Icons.Rounded.Fingerprint,
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Column {
                                        Text(srv.name, style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            text = srv.hostKeyFingerprint.orEmpty(),
                                            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                FilledTonalButton(
                                    onClick = { pendingForgetHost = srv },
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text("Forget")
                                }
                            }
                        }
                    }
                }
                Text(
                    text = "Forgetting a fingerprint makes the next connect verify the host key again (trust-on-first-use re-arms).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            pendingForgetHost?.let { srv ->
                ActionSafetyDialog(
                    title = "Forget host key for ${srv.name}?",
                    description = "Clears the trusted fingerprint for ${srv.primaryHost}. The next connect re-raises " +
                        "the host-key verification challenge before any credential is sent.",
                    confirmationLevel = prefs.destructiveConfirmation,
                    onConfirm = {
                        pendingForgetHost = null
                        viewModel.forgetHostKey(srv)
                    },
                    onDismiss = { pendingForgetHost = null },
                )
            }
        }

        // 3. Telemetry & Polling (plus Terminal Profile)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ExpressiveSectionHeader("Telemetry & Polling")
                ExpressiveGroupedCard(itemSpacing = 2.dp) {
                    ExpressiveGroupedItem(index = 0, count = 9) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.NetworkCheck,
                                    containerColor = design.statusActiveContainer,
                                    contentColor = design.onStatusActiveContainer,
                                )
                                Column {
                                    Text("Pause Polling on Metered Network", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = "Conserves cellular data when off Wi-Fi",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Switch(
                                checked = prefs.pausePollingOnMetered,
                                onCheckedChange = { v -> viewModel.updatePreferences { it.copy(pausePollingOnMetered = v) } },
                            )
                        }
                    }

                    ExpressiveGroupedItem(index = 1, count = 9) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    ExpressiveIconTile(
                                        icon = Icons.Rounded.Speed,
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Text("Default Poll Interval", style = MaterialTheme.typography.bodyLarge)
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ) {
                                    Text(
                                        text = "${prefs.globalPollIntervalSec}s",
                                        style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            Text(
                                text = "Applied to newly added nodes; each node can override it",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                listOf(2, 5, 10, 30, 60, 120).forEach { sec ->
                                    SettingsUnitPill(
                                        label = "${sec}s",
                                        selected = prefs.globalPollIntervalSec == sec,
                                        onClick = { viewModel.setGlobalPollInterval(sec) },
                                    )
                                }
                            }
                        }
                    }

                    ExpressiveGroupedItem(index = 2, count = 9) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    ExpressiveIconTile(
                                        icon = Icons.Rounded.TextFields,
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                    Text("Terminal Font Size", style = MaterialTheme.typography.bodyLarge)
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ) {
                                    Text(
                                        text = "${prefs.terminalAppearance.fontSizeSp.toInt()} sp",
                                        style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            Slider(
                                value = prefs.terminalAppearance.fontSizeSp,
                                onValueChange = { sz ->
                                    viewModel.updatePreferences {
                                        it.copy(terminalAppearance = it.terminalAppearance.copy(fontSizeSp = sz))
                                    }
                                },
                                valueRange = TERMINAL_FONT_MIN_SP..TERMINAL_FONT_MAX_SP,
                            )
                        }
                    }

                    ExpressiveGroupedItem(index = 3, count = 9) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.Palette,
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                Text("Terminal Color Theme", style = MaterialTheme.typography.bodyLarge)
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                TerminalThemePreset.entries.forEach { preset ->
                                    SettingsUnitPill(
                                        label = preset.displayName,
                                        selected = prefs.terminalAppearance.themePreset == preset,
                                        onClick = { viewModel.setTerminalPreset(preset) },
                                    )
                                }
                            }
                        }
                    }

                    ExpressiveGroupedItem(index = 4, count = 9) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.Mouse,
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Text("Terminal Cursor", style = MaterialTheme.typography.bodyLarge)
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                TerminalCursorShape.entries.forEach { shape ->
                                    SettingsUnitPill(
                                        label = shape.name.lowercase().replaceFirstChar { it.uppercase() },
                                        selected = prefs.terminalAppearance.cursorShape == shape,
                                        onClick = { viewModel.setTerminalCursor(shape) },
                                    )
                                }
                            }
                        }
                    }

                    ExpressiveGroupedItem(index = 5, count = 9) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    ExpressiveIconTile(
                                        icon = Icons.Rounded.History,
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Text("Terminal Scrollback", style = MaterialTheme.typography.bodyLarge)
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ) {
                                    Text(
                                        text = "${clampedScrollback(prefs.terminalAppearance.scrollbackLines)} lines",
                                        style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            Slider(
                                value = clampedScrollback(prefs.terminalAppearance.scrollbackLines).toFloat(),
                                onValueChange = { viewModel.setTerminalScrollback(it.roundToInt()) },
                                valueRange = SettingsViewModel.MIN_SCROLLBACK_LINES.toFloat()..
                                    SettingsViewModel.MAX_SCROLLBACK_LINES.toFloat(),
                                steps = (SettingsViewModel.MAX_SCROLLBACK_LINES - SettingsViewModel.MIN_SCROLLBACK_LINES) / 100 - 1,
                            )
                            Text(
                                text = "History kept above the prompt (the terminal emulator caps at ${SettingsViewModel.MAX_SCROLLBACK_LINES} lines)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    ExpressiveGroupedItem(index = 6, count = 9) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.Terminal,
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Column {
                                    Text("Tmux Auto-Attach", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = "Attach to (or create) a tmux session whenever a shell opens; nodes without tmux are skipped",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Switch(
                                checked = prefs.tmuxAutoAttach,
                                onCheckedChange = { v -> viewModel.setTmuxAutoAttach(v) },
                            )
                        }
                    }

                    ExpressiveGroupedItem(index = 7, count = 9) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.History,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Column {
                                    Text("Record Terminal Commands", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = "Save recent commands in memory for recall; turning this off stops new entries",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Switch(
                                checked = prefs.recordTerminalCommands,
                                onCheckedChange = viewModel::setRecordTerminalCommands,
                            )
                        }
                    }

                    ExpressiveGroupedItem(index = 8, count = 9) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.ManageHistory,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                )
                                Column {
                                    Text("Clear Command History", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = if (onClearTerminalHistory == null) {
                                            "History clearing is not available from this screen yet"
                                        } else {
                                            "Remove recalled commands for every node; open terminal sessions stay connected"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            FilledTonalButton(
                                onClick = { showClearHistoryDialog = true },
                                enabled = onClearTerminalHistory != null,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text("Clear History")
                            }
                        }
                    }
                }
            }
        }

        // 4. SSH Key Vault
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ExpressiveSectionHeader(
                    title = "SSH Key Vault",
                    count = state.sshKeys.size,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { showGenerateKeyDialog = true },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Generate")
                    }
                    FilledTonalButton(
                        onClick = { importKeyLauncher.launch() },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Import")
                    }
                }

                if (state.sshKeys.isEmpty()) {
                    ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Text(
                            text = "Generate an Ed25519 key in Tink Keystore or import an existing OpenSSH private key.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    ExpressiveGroupedCard(itemSpacing = 2.dp) {
                        state.sshKeys.forEachIndexed { idx, key ->
                            ExpressiveGroupedItem(index = idx, count = state.sshKeys.size) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        ExpressiveIconTile(
                                            icon = Icons.Rounded.Key,
                                            containerColor = design.statusOkContainer,
                                            contentColor = design.onStatusOkContainer,
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    text = key.alias,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(999.dp),
                                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                ) {
                                                    Text(
                                                        text = key.algorithm.name,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                    )
                                                }
                                            }
                                            Text(
                                                text = key.fingerprintSha256,
                                                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        IconButton(
                                            onClick = {
                                                clipboard.setText(AnnotatedString(key.publicKeyOpenSsh))
                                                viewModel.setMessage("Copied public key to clipboard")
                                            },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(17.dp))
                                        }
                                        FilledTonalButton(
                                            onClick = { deployTargetKey = key },
                                            shape = RoundedCornerShape(999.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        ) {
                                            Text("Deploy", style = MaterialTheme.typography.labelMedium)
                                        }
                                        IconButton(
                                            onClick = { pendingDeleteKey = key },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Delete,
                                                contentDescription = "Delete key ${key.alias}",
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Command Runbooks
        item {
            val shownSnippets = remember(state.snippets, state.snippetQuery) {
                filterSnippets(state.snippets, state.snippetQuery)
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ExpressiveSectionHeader(
                    title = "Command Runbooks",
                    count = if (state.snippetQuery.isBlank()) state.snippets.size else shownSnippets.size,
                    actionLabel = "Add",
                    onAction = { showNewSnippetDialog = true },
                )
                Text(
                    text = snippetResultSummary(shownSnippets.size, state.snippets.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.snippets.isNotEmpty()) {
                    ExpressiveSearchField(
                        query = state.snippetQuery,
                        onQueryChange = viewModel::setSnippetQuery,
                        placeholder = "Search runbooks by name, command or tag...",
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Search command runbooks" },
                    )
                }
                if (state.snippets.isEmpty()) {
                    ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Save reusable SSH commands for multi-node broadcast.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(12.dp))
                            FilledTonalButton(
                                onClick = { showNewSnippetDialog = true },
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text("Add")
                            }
                        }
                    }
                } else if (shownSnippets.isEmpty()) {
                    ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Text(
                            text = "No runbooks match '${state.snippetQuery.trim()}'.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { viewModel.setSnippetQuery("") }) { Text("Clear search") }
                    }
                } else {
                    ExpressiveGroupedCard(itemSpacing = 2.dp) {
                        shownSnippets.forEachIndexed { idx, snip ->
                            ExpressiveGroupedItem(index = idx, count = shownSnippets.size) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        ExpressiveIconTile(
                                            icon = Icons.Rounded.Terminal,
                                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = snip.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = snip.commandTemplate,
                                                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = runbookTargetLabel(snip.targetTags, state.servers),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (snip.requiresConfirmation) {
                                                Text(
                                                    text = "Manual runs require confirmation · not schedulable",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            if (snip.scheduleSpec != null) {
                                                Text(
                                                    text = "Schedule: ${snip.scheduleSpec} · " +
                                                        "targets ${snippetTargetServers(state.servers, snip.scheduleTargets ?: snip.targetTags).size} node(s)",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.tertiary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            // Last scheduled run: tapping it opens the audit ledger
                                            // filtered by this runbook's name.
                                            snip.lastRunStatus?.let { status ->
                                                val label = scheduleStatusLabel(status)
                                                Text(
                                                    text = "Last run: $label" +
                                                        (snip.lastRunEpochMs?.let {
                                                            " · " + Formatters.formatWidgetAge(it, currentTimeEpochMs())
                                                        }.orEmpty()),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.clickable(
                                                        onClickLabel = "Open audit for ${snip.name}",
                                                    ) { onOpenAudit(snip.name) },
                                                )
                                            }
                                            scheduleHealth[snip.id]?.let { health ->
                                                Text(
                                                    text = "${health.status}: ${health.reason}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (health.resumable) {
                                                        MaterialTheme.colorScheme.error
                                                    } else {
                                                        MaterialTheme.colorScheme.tertiary
                                                    },
                                                )
                                                if (health.resumable) {
                                                    TextButton(
                                                        onClick = { onResumeSchedule(snip.id) },
                                                        enabled = !prefs.safeReadOnlyMode,
                                                    ) {
                                                        Text("Resume schedule")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        FilledTonalButton(
                                            onClick = {
                                                executionSnippetId = snip.id
                                                viewModel.prepareRunbookExecution(snip)
                                                showRunbookExecution = true
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) {
                                            Text("Run")
                                        }
                                        FilledTonalIconButton(
                                            enabled = !prefs.safeReadOnlyMode,
                                            onClick = { viewModel.broadcastSnippet(snip) },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Broadcast", modifier = Modifier.size(18.dp))
                                        }
                                        FilledTonalIconButton(
                                            onClick = { editTargetSnippet = snip },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Edit,
                                                contentDescription = "Edit runbook ${snip.name}",
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        FilledTonalIconButton(
                                            onClick = { scheduleTargetSnippet = snip },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Schedule,
                                                contentDescription = "Schedule",
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        IconButton(
                                            onClick = { pendingDeleteSnippet = snip },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Delete,
                                                contentDescription = "Delete runbook ${snip.name}",
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6. Alert Thresholds
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ExpressiveSectionHeader(
                    title = "Alert Thresholds",
                    count = state.alertRules.size,
                    actionLabel = "Add",
                    onAction = { showNewAlertDialog = true },
                )
                if (state.alertRules.isEmpty()) {
                    ExpressiveCard(tonalContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Configure CPU, temperature, memory, or offline alert rules.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(12.dp))
                            FilledTonalButton(
                                onClick = { showNewAlertDialog = true },
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text("Add")
                            }
                        }
                    }
                } else {
                    ExpressiveGroupedCard(itemSpacing = 2.dp) {
                        state.alertRules.forEachIndexed { idx, rule ->
                            ExpressiveGroupedItem(index = idx, count = state.alertRules.size) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        ExpressiveIconTile(
                                            icon = Icons.Rounded.NotificationsActive,
                                            containerColor = design.statusWarnContainer,
                                            contentColor = design.onStatusWarnContainer,
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = rule.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = if (rule.metric == AlertMetric.SERVER_OFFLINE) {
                                                    "Offline threshold ${rule.threshold} · current engine alerts after 3 failed polls"
                                                } else {
                                                    val unit = if (rule.metric == AlertMetric.TEMP_C) "°C" else "%"
                                                    "${rule.metric.name.replace('_', ' ')} ≥ ${rule.threshold}$unit"
                                                },
                                                style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Switch(
                                            checked = rule.enabled,
                                            onCheckedChange = { viewModel.toggleAlertRule(rule) },
                                        )
                                        IconButton(
                                            onClick = { pendingDeleteRule = rule },
                                            modifier = Modifier.size(48.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Delete,
                                                contentDescription = "Delete alert rule ${rule.name}",
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 7. Encrypted Backup
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ExpressiveSectionHeader("Encrypted Backup")
                ExpressiveGroupedCard(itemSpacing = 2.dp) {
                    ExpressiveGroupedItem(index = 0, count = 2) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.Backup,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Column {
                                    Text("Export Encrypted Bundle", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = "Passphrase-protected JSON snapshot",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Button(
                                onClick = { backupPassphraseDialog = true },
                                enabled = !state.backupBusy,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text("Export")
                            }
                        }
                    }
                    ExpressiveGroupedItem(index = 1, count = 2) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.Restore,
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Column {
                                    Text("Restore from Bundle", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = "Decrypt and preview before replacing anything",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = { backupPassphraseDialog = false },
                                enabled = !state.backupBusy,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text("Restore")
                            }
                        }
                    }
                }
            }
        }

        // 8. App & updates. Hosted by the Android app; iOS hides the whole section.
        if (appUpdatesSupported) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ExpressiveSectionHeader("App & Updates")
                    ExpressiveGroupedCard(itemSpacing = 2.dp) {
                        ExpressiveGroupedItem(index = 0, count = 4) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ExpressiveIconTile(
                                    icon = Icons.Rounded.SystemUpdate,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                Column {
                                    Text("Installed version", style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        text = AppUpdatesBridge.versionName?.let { name ->
                                            "GRack v$name (${AppUpdatesBridge.versionCode})"
                                        } ?: "Unavailable",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        ExpressiveGroupedItem(index = 1, count = 4) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    ExpressiveIconTile(
                                        icon = Icons.Rounded.SystemUpdate,
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                    Column {
                                        Text("Check for updates", style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            text = "Look for a newer release on GitHub",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                FilledTonalButton(
                                    onClick = { openAppUpdates(AppUpdateAction.CHECK_FOR_UPDATES) },
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text("Check")
                                }
                            }
                        }
                        ExpressiveGroupedItem(index = 2, count = 4) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    ExpressiveIconTile(
                                        icon = Icons.Rounded.NewReleases,
                                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                    )
                                    Column {
                                        Text("What's new", style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            text = "Changes since the version you installed",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                FilledTonalButton(
                                    onClick = { openAppUpdates(AppUpdateAction.WHATS_NEW) },
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text("View")
                                }
                            }
                        }
                        ExpressiveGroupedItem(index = 3, count = 4) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    ExpressiveIconTile(
                                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Column {
                                        Text("Release history", style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            text = "Open raulshma/grack releases in a browser",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                FilledTonalButton(
                                    onClick = { openAppUpdates(AppUpdateAction.VIEW_RELEASES) },
                                    shape = RoundedCornerShape(999.dp),
                                ) {
                                    Text("Open")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    state.pendingBroadcastSnippet?.let { snippet ->
        val targets = snippetTargetServers(state.servers, snippet.targetTags)
        ActionSafetyDialog(
            title = "Broadcast '${snippet.name}'?",
            description = "This runbook requires confirmation. It will run on ${targets.size} node(s): " +
                "${targets.joinToString { it.name }.ifBlank { "no matching nodes" }}.\n\n${snippet.commandTemplate}",
            confirmationLevel = prefs.destructiveConfirmation,
            onConfirm = viewModel::confirmBroadcastSnippet,
            onDismiss = viewModel::dismissBroadcastConfirmation,
        )
    }

    pendingDeleteKey?.let { key ->
        ActionSafetyDialog(
            title = "Delete SSH key '${key.alias}'?",
            description = "Removes the key metadata and its private key/passphrase from this device's vault. " +
                "Nodes that reference this key may stop connecting. Public keys already deployed to servers are not removed.",
            confirmationLevel = prefs.destructiveConfirmation,
            onConfirm = {
                pendingDeleteKey = null
                viewModel.deleteSshKey(key.id)
            },
            onDismiss = { pendingDeleteKey = null },
        )
    }

    pendingDeleteSnippet?.let { snippet ->
        ActionSafetyDialog(
            title = "Delete runbook '${snippet.name}'?",
            description = "Removes the saved command, targeting, confirmation requirement, and any schedule. " +
                "Commands already running are not stopped.",
            confirmationLevel = prefs.destructiveConfirmation,
            onConfirm = {
                pendingDeleteSnippet = null
                viewModel.deleteSnippet(snippet.id)
            },
            onDismiss = { pendingDeleteSnippet = null },
        )
    }

    pendingDeleteRule?.let { rule ->
        ActionSafetyDialog(
            title = "Delete alert '${rule.name}'?",
            description = "Stops future alerts for this rule. Existing notifications and audit entries remain.",
            confirmationLevel = prefs.destructiveConfirmation,
            onConfirm = {
                pendingDeleteRule = null
                viewModel.deleteAlertRule(rule.id)
            },
            onDismiss = { pendingDeleteRule = null },
        )
    }

    if (showClearHistoryDialog && onClearTerminalHistory != null) {
        ActionSafetyDialog(
            title = "Clear terminal command history?",
            description = "Removes recalled commands for every node from memory. Open terminal sessions stay connected.",
            confirmationLevel = prefs.destructiveConfirmation,
            onConfirm = {
                showClearHistoryDialog = false
                try {
                    onClearTerminalHistory()
                    viewModel.setMessage("Terminal command history cleared")
                } catch (err: Exception) {
                    viewModel.setMessage("Could not clear command history: ${err.message ?: "unknown error"}")
                }
            },
            onDismiss = { showClearHistoryDialog = false },
        )
    }

    if (showResetPreferencesDialog) {
        ActionSafetyDialog(
            title = "Reset damaged settings?",
            description = "Replaces the unreadable preferences JSON with defaults. This cannot be undone. " +
                "SSH keys, runbooks, alerts, and backups are not deleted.",
            confirmationLevel = prefs.destructiveConfirmation,
            onConfirm = {
                showResetPreferencesDialog = false
                viewModel.recoverPreferencesWithDefaults()
            },
            onDismiss = { showResetPreferencesDialog = false },
        )
    }

    state.backupPreview?.let { preview ->
        BackupRestorePreviewDialog(
            preview = preview,
            busy = state.backupBusy,
            onApply = viewModel::applyBackupRestore,
            onDismiss = viewModel::clearBackupPreview,
        )
    }

    if (showGenerateKeyDialog) {
        var alias by remember { mutableStateOf("glassrack-ed25519") }
        var alg by remember { mutableStateOf(SshKeyAlgorithm.ED25519) }
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showGenerateKeyDialog = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Generate SSH Key", style = MaterialTheme.typography.headlineSmall) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = alias,
                        onValueChange = { alias = it },
                        label = { Text("Key Alias") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ExpressiveSegmentedPillGroup(
                        options = SshKeyAlgorithm.entries,
                        selected = alg,
                        onSelected = { alg = it },
                        label = { it.name },
                    )
                    OutlinedTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = { Text("Passphrase (optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.generateSshKey(alias, alg, pass.takeIf { it.isNotEmpty() })
                        showGenerateKeyDialog = false
                    },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Generate")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showGenerateKeyDialog = false },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    deployTargetKey?.let { key ->
        AlertDialog(
            onDismissRequest = { deployTargetKey = null },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Deploy '${key.alias}'", style = MaterialTheme.typography.headlineSmall) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Pick target server to append ~/.ssh/authorized_keys:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.servers.isEmpty()) {
                        Text(
                            text = "No servers configured yet.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        ExpressiveGroupedCard(itemSpacing = 2.dp) {
                            state.servers.forEachIndexed { idx, srv ->
                                ExpressiveGroupedItem(
                                    index = idx,
                                    count = state.servers.size,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    onClick = {
                                        viewModel.deployPublicKey(key, srv)
                                        deployTargetKey = null
                                    },
                                ) {
                                    Text(srv.name, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "${srv.username}@${srv.primaryHost}",
                                        style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { deployTargetKey = null },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Close")
                }
            },
        )
    }

    if (showNewSnippetDialog) {
        SnippetEditorDialog(
            snippet = null,
            servers = state.servers,
            onSave = { name, command, tags, requiresConfirm ->
                viewModel.saveSnippet(name, command, tags, requiresConfirm)
                showNewSnippetDialog = false
            },
            onDismiss = { showNewSnippetDialog = false },
        )
    }

    editTargetSnippet?.let { snippet ->
        SnippetEditorDialog(
            snippet = snippet,
            servers = state.servers,
            onSave = { name, command, tags, requiresConfirm ->
                viewModel.saveSnippet(name, command, tags, requiresConfirm, snippet.id)
                editTargetSnippet = null
            },
            onDismiss = { editTargetSnippet = null },
        )
    }

    scheduleTargetSnippet?.let { snippet ->
        SnippetScheduleEditorDialog(
            snippet = snippet,
            servers = state.servers,
            onSave = { specRaw, targets -> viewModel.saveSchedule(snippet, specRaw, targets) },
            onDismiss = { scheduleTargetSnippet = null },
            health = scheduleHealth[snippet.id],
            onResume = { onResumeSchedule(snippet.id) },
        )
    }

    if (showNewAlertDialog) {
        var name by remember { mutableStateOf("") }
        var metric by remember { mutableStateOf(AlertMetric.TEMP_C) }
        var threshold by remember { mutableStateOf("80") }
        val thresholdError = alertThresholdError(metric, threshold)
        AlertDialog(
            onDismissRequest = { showNewAlertDialog = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text("New Threshold Alert", style = MaterialTheme.typography.headlineSmall) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Rule Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AlertMetric.entries.forEach { m ->
                            SettingsUnitPill(
                                label = m.name.replace("_", " "),
                                selected = metric == m,
                                onClick = { metric = m },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = threshold,
                        onValueChange = { threshold = it },
                        label = { Text("Threshold") },
                        supportingText = {
                            Text(
                                text = thresholdError ?: alertThresholdHint(metric),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (thresholdError != null) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        },
                        isError = thresholdError != null,
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addAlertRule(name, metric, threshold)
                        showNewAlertDialog = false
                    },
                    enabled = thresholdError == null,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Add")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showNewAlertDialog = false },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    backupPassphraseDialog?.let { isExport ->
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { backupPassphraseDialog = null },
            shape = RoundedCornerShape(28.dp),
            title = {
                Text(
                    text = if (isExport) "Encrypt Backup Bundle" else "Decrypt Backup Bundle",
                    style = MaterialTheme.typography.headlineSmall,
                )
            },
            text = {
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Passphrase (min 4 chars)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    enabled = pass.length >= 4,
                    onClick = {
                        pendingPassphrase = pass
                        backupPassphraseDialog = null
                        if (isExport) {
                            exportBackupLauncher.launch(suggestedName = "grack-backup", extension = "json")
                        } else {
                            importBackupLauncher.launch()
                        }
                    },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Continue")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { backupPassphraseDialog = null },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showRunbookExecution) {
        RunbookExecutionSheet(
            execution = state.runbookExecution,
            confirmationLevel = prefs.destructiveConfirmation,
            onDismiss = {
                showRunbookExecution = false
                viewModel.dismissRunbookExecution()
            },
            onPreview = { values ->
                val id = executionSnippetId
                if (id != null) {
                    state.snippets.firstOrNull { it.id == id }?.let { viewModel.prepareRunbookExecution(it, values) }
                }
            },
            onExecute = viewModel::requestRunbookExecution,
            onConfirm = viewModel::confirmRunbookExecution,
            onDismissGate = viewModel::dismissRunbookExecution,
            onCancelRemaining = viewModel::cancelRemainingRunbookNodes,
            onRetryFailures = viewModel::retryFailedRunbookNodes,
            onOpenAudit = onOpenAudit,
        )
    }
}

/** The preview is immutable once execution starts; edits while running never change a target. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RunbookExecutionSheet(
    execution: RunbookExecutionState,
    confirmationLevel: ConfirmationLevel,
    onDismiss: () -> Unit,
    onPreview: (Map<String, String>) -> Unit,
    onExecute: (Map<String, String>) -> Unit,
    onConfirm: () -> Unit,
    onDismissGate: () -> Unit,
    onCancelRemaining: () -> Unit,
    onRetryFailures: () -> Unit,
    onOpenAudit: (String) -> Unit,
) {
    val preview = execution.preview ?: return
    val values = remember(preview.runbookId) { mutableStateMapOf<String, String>() }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text("Runbook · ${preview.runbookName}", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Preview (fixed at preparation): ${preview.resolvedCommand}",
                    style = MaterialTheme.typography.bodySmall.merge(LocalGlassrackDesign.current.monoNumericStyle),
                )
                Text(
                    text = "Targets: ${preview.targetNames.joinToString(", ").ifBlank { "none" }}",
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    text = runbookProgressLabel(execution),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val missingNow = RunbookInputPolicy.missingFor(preview, values)
                if (missingNow.isNotEmpty()) {
                    Text(
                        "Fill variables to continue: ${missingNow.joinToString(", ")}",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            preview.variables.forEach { key ->
                item {
                    OutlinedTextField(
                        value = values[key].orEmpty(),
                        onValueChange = { values[key] = it },
                        label = { Text(key) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onPreview(values.toMap()) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Refresh preview") }
                    Button(
                        onClick = { onExecute(values.toMap()) },
                        enabled = RunbookInputPolicy.readyFor(preview, values) && !execution.isRunning,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Execute") }
                }
                if (execution.isRunning) {
                    TextButton(onClick = onCancelRemaining, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Cancel remaining")
                    }
                }
                if (!execution.isRunning && execution.rows.any {
                        it.status == RunbookRowStatus.FAILED ||
                            it.status == RunbookRowStatus.CANCELLED ||
                            it.status == RunbookRowStatus.BLOCKED
                    }
                ) {
                    TextButton(onClick = onRetryFailures, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Retry failures only")
                    }
                }
            }
            execution.rows.forEach { row ->
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().semantics {
                            stateDescription = "Runbook node ${row.serverName}: ${row.status.name}"
                        },
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("${row.serverName} · ${row.status.name}")
                            row.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                            if (row.output.isNotBlank()) {
                                Text(row.output.takeLast(400), style = MaterialTheme.typography.bodySmall)
                            }
                            row.auditId?.let { id ->
                                TextButton(onClick = { onOpenAudit(id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text("View audit $id")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (execution.pendingConfirmation) {
        val previewForGate = preview
        ActionSafetyDialog(
            title = "Run '${previewForGate.runbookName}' on ${previewForGate.targetNames.size} node(s)?",
            description = "Command: ${previewForGate.resolvedCommand}\nTargets: ${previewForGate.targetNames.joinToString(", ")}",
            confirmationLevel = confirmationLevel,
            onConfirm = onConfirm,
            onDismiss = onDismissGate,
        )
    }
}

@Composable
private fun SnippetEditorDialog(
    snippet: Snippet?,
    servers: List<Server>,
    onSave: (name: String, command: String, tagsCsv: String, requiresConfirm: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(snippet?.id) { mutableStateOf(snippet?.name.orEmpty()) }
    var command by remember(snippet?.id) { mutableStateOf(snippet?.commandTemplate.orEmpty()) }
    var tags by remember(snippet?.id) { mutableStateOf(snippet?.targetTags?.joinToString(",") ?: "docker,raspberrypi") }
    var requiresConfirm by remember(snippet?.id) { mutableStateOf(snippet?.requiresConfirmation == true) }
    val scheduled = parseScheduleSpec(snippet?.scheduleSpec) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = {
            Text(
                text = if (snippet == null) "New Snippet / Runbook" else "Edit '${snippet.name}'",
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = command,
                    onValueChange = { command = it },
                    label = { Text("Command (supports {{var}})") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it },
                    label = { Text("Target Tags (comma separated)") },
                    supportingText = {
                        val targetTags = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        val targetCount = snippetTargetServers(servers, targetTags).size
                        Text(
                            text = if (targetTags.isEmpty()) {
                                "No tags: broadcasts run on all ${servers.size} node(s)"
                            } else {
                                "Targets $targetCount of ${servers.size} matching node(s)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Confirm before manual run", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = "Runbooks that require confirmation cannot run unattended on a schedule.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = requiresConfirm,
                        enabled = !scheduled || requiresConfirm,
                        onCheckedChange = { requiresConfirm = it },
                        modifier = Modifier.semantics {
                            contentDescription = "Require confirmation before manual run"
                        },
                    )
                }
                if (scheduled) {
                    Text(
                        text = "Remove the schedule before enabling confirmation.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, command, tags, requiresConfirm) },
                enabled = name.isNotBlank() && command.isNotBlank(),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = RoundedCornerShape(999.dp)) {
                Text("Cancel")
            }
        },
    )
}

/** Explicit second step after decrypt/validate. Mounting this dialog never applies anything. */
@Composable
internal fun BackupRestorePreviewDialog(
    preview: BackupRestorePreview,
    busy: Boolean,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = RoundedCornerShape(28.dp),
        title = { Text("Review backup restore", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Payload v${preview.payloadVersion} · exported ${Formatters.formatTimestamp(preview.exportedAtEpochMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("Records to merge/upsert: ${preview.counts.total}", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "Servers ${preview.counts.servers} · dashboards ${preview.counts.dashboards} · " +
                        "tiles ${preview.counts.tiles} · runbooks ${preview.counts.snippets} · " +
                        "alert rules ${preview.counts.alertRules} · SSH key metadata ${preview.counts.sshKeyMetadata} · " +
                        "tunnels ${preview.counts.tunnels}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Matching IDs replaced: ${preview.conflicts.total}", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "Servers ${preview.conflicts.servers} · dashboards ${preview.conflicts.dashboards} · " +
                        "tiles ${preview.conflicts.tiles} · runbooks ${preview.conflicts.snippets} · " +
                        "alert rules ${preview.conflicts.alertRules} · SSH key metadata ${preview.conflicts.sshKeyMetadata} · " +
                        "tunnels ${preview.conflicts.tunnels}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "Merge/upsert replaces matching IDs. Existing local records not present in the bundle remain.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = if (preview.preferencesChanged) {
                        "Preferences will be fully replaced with the backup's settings."
                    } else {
                        "Preferences will be replaced; they currently match the backup."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (preview.excludedMetricSamples || preview.excludedAuditHistory) {
                    Text(
                        text = buildString {
                            append("Excluded from backup: ")
                            if (preview.excludedMetricSamples) append("metric samples")
                            if (preview.excludedMetricSamples && preview.excludedAuditHistory) append(" and ")
                            if (preview.excludedAuditHistory) append("audit history")
                            append(". Existing data remains unchanged.")
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    text = "Private keys omitted: ${preview.omittedPrivateKeys}. Only metadata/references are restored; " +
                        "import private keys again on this device before using affected nodes.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "Repair required for node ids: ${preview.repairRequiredServerIds.joinToString(", ").ifBlank { "none detected" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (preview.repairRequiredServerIds.isEmpty()) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
                Text(
                    text = "Login passwords omitted by design: ${preview.omittedPasswordServerCount} node(s). " +
                        "Restore stays available; import/relink a private key, edit credentials, then Test transiently.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "Nothing has been changed yet. Confirm below to apply this validated snapshot.",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onApply,
                enabled = !busy,
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(if (busy) "Restoring…" else "Restore backup")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy, shape = RoundedCornerShape(999.dp)) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun SettingsUnitPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}
