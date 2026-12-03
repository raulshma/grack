@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raulshma.grack.feature.overview

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raulshma.grack.core.designsystem.HoldToConfirmPill
import com.raulshma.grack.core.designsystem.LocalGlassrackDesign
import com.raulshma.grack.core.designsystem.monoNumericStyle
import com.raulshma.grack.core.model.BatchTargetMode
import com.raulshma.grack.core.model.NodeUpdateConfig
import com.raulshma.grack.core.model.NodeUpdateReport
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UpdateBatchAction
import com.raulshma.grack.core.model.UpdateBatchSchedule
import com.raulshma.grack.core.model.UpdateBatchScheduleCadence
import com.raulshma.grack.core.model.UpdatePolicy
import com.raulshma.grack.core.model.resolveBatchTargets
import com.raulshma.grack.core.model.weekdayShortLabel

@Composable
internal fun NodeUpdateConfigDialog(
    server: Server,
    initialConfig: NodeUpdateConfig,
    report: NodeUpdateReport?,
    onSave: (
        config: NodeUpdateConfig,
        updatePolicy: UpdatePolicy,
        autoOs: Boolean,
        autoContainers: Boolean,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    var enabled by remember(server.id) { mutableStateOf(initialConfig.enabled) }
    var includeOs by remember(server.id) { mutableStateOf(initialConfig.includeOsUpdates) }
    var includeContainers by remember(server.id) { mutableStateOf(initialConfig.includeContainerUpdates) }
    var includeStacks by remember(server.id) { mutableStateOf(initialConfig.includeComposeStacks) }
    var includeStandalone by remember(server.id) { mutableStateOf(initialConfig.includeStandaloneContainers) }
    var excludedOs by remember(server.id) { mutableStateOf(initialConfig.excludedOsPackages) }
    var excludedStacks by remember(server.id) { mutableStateOf(initialConfig.excludedStacks) }
    var excludedContainers by remember(server.id) { mutableStateOf(initialConfig.excludedContainers) }
    var pruneImages by remember(server.id) { mutableStateOf(initialConfig.pruneImagesAfterUpdate) }

    var updatePolicy by remember(server.id) { mutableStateOf(server.updatePolicy) }
    var autoOs by remember(server.id) { mutableStateOf(server.updateOs) }
    var autoContainers by remember(server.id) { mutableStateOf(server.updateContainers) }
    var pendingAutoConsent by remember(server.id) { mutableStateOf(false) }

    var customPkg by remember { mutableStateOf("") }
    var customStack by remember { mutableStateOf("") }
    var customContainer by remember { mutableStateOf("") }

    val discoveredPackages = remember(report) {
        report?.os?.packages.orEmpty().map { it.packageName }.distinct().sorted()
    }
    val discoveredStacks = remember(report) {
        report?.containers.orEmpty().mapNotNull { it.composeProject?.takeIf { p -> p.isNotBlank() } }.distinct().sorted()
    }
    val discoveredContainers = remember(report) {
        report?.containers.orEmpty().map { it.containerName }.distinct().sorted()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = {
            Text(
                text = "Configure ${server.name}",
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ConfigSwitchRow(
                    title = "Participate in updates",
                    subtitle = "Include this node in scans, batch updates, and scheduled runs",
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                )

                HorizontalDivider()

                ConfigSwitchRow(
                    title = "OS package updates",
                    subtitle = "Scan and allow OS package upgrades on this node",
                    checked = includeOs,
                    enabled = enabled,
                    onCheckedChange = { includeOs = it },
                )

                if (includeOs && enabled) {
                    Text(
                        text = "Excluded OS packages",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    ExclusionChipEditor(
                        discovered = discoveredPackages,
                        excluded = excludedOs,
                        inputText = customPkg,
                        inputPlaceholder = "Package name (e.g. linux-image-amd64)",
                        onInputChange = { customPkg = it },
                        onToggle = { pkg ->
                            excludedOs = if (pkg in excludedOs) excludedOs - pkg else excludedOs + pkg
                        },
                        onAddCustom = {
                            val trimmed = customPkg.trim()
                            if (trimmed.isNotEmpty()) {
                                excludedOs = excludedOs + trimmed
                                customPkg = ""
                            }
                        },
                    )
                }

                HorizontalDivider()

                ConfigSwitchRow(
                    title = "Container updates",
                    subtitle = "Check and update Docker images & Compose stacks",
                    checked = includeContainers,
                    enabled = enabled,
                    onCheckedChange = { includeContainers = it },
                )

                if (includeContainers && enabled) {
                    ConfigSwitchRow(
                        title = "Compose stacks",
                        subtitle = "Allow compose pull && up -d updates",
                        checked = includeStacks,
                        onCheckedChange = { includeStacks = it },
                    )
                    ConfigSwitchRow(
                        title = "Standalone containers",
                        subtitle = "Allow pulling & recreating non-Compose containers",
                        checked = includeStandalone,
                        onCheckedChange = { includeStandalone = it },
                    )
                    ConfigSwitchRow(
                        title = "Prune dangling images",
                        subtitle = "Run image prune -f after successful container updates",
                        checked = pruneImages,
                        onCheckedChange = { pruneImages = it },
                    )

                    if (includeStacks) {
                        Text(
                            text = "Excluded Compose stacks",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        ExclusionChipEditor(
                            discovered = discoveredStacks,
                            excluded = excludedStacks,
                            inputText = customStack,
                            inputPlaceholder = "Stack name",
                            onInputChange = { customStack = it },
                            onToggle = { s ->
                                excludedStacks = if (s in excludedStacks) excludedStacks - s else excludedStacks + s
                            },
                            onAddCustom = {
                                val trimmed = customStack.trim()
                                if (trimmed.isNotEmpty()) {
                                    excludedStacks = excludedStacks + trimmed
                                    customStack = ""
                                }
                            },
                        )
                    }

                    Text(
                        text = "Excluded containers",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    ExclusionChipEditor(
                        discovered = discoveredContainers,
                        excluded = excludedContainers,
                        inputText = customContainer,
                        inputPlaceholder = "Container name",
                        onInputChange = { customContainer = it },
                        onToggle = { c ->
                            excludedContainers = if (c in excludedContainers) excludedContainers - c else excludedContainers + c
                        },
                        onAddCustom = {
                            val trimmed = customContainer.trim()
                            if (trimmed.isNotEmpty()) {
                                excludedContainers = excludedContainers + trimmed
                                customContainer = ""
                            }
                        },
                    )
                }

                HorizontalDivider()

                Text(
                    text = "Unattended Policy",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoicePill(
                        label = "Manual",
                        selected = updatePolicy == UpdatePolicy.MANUAL && !pendingAutoConsent,
                        enabled = enabled,
                        onClick = {
                            updatePolicy = UpdatePolicy.MANUAL
                            pendingAutoConsent = false
                        },
                    )
                    ChoicePill(
                        label = "AUTO (Daily)",
                        selected = updatePolicy == UpdatePolicy.AUTO || pendingAutoConsent,
                        enabled = enabled,
                        onClick = {
                            if (updatePolicy != UpdatePolicy.AUTO) pendingAutoConsent = true
                        },
                    )
                }
                if ((pendingAutoConsent || updatePolicy == UpdatePolicy.AUTO) && enabled) {
                    ConfigSwitchRow(
                        title = "Auto-apply OS updates",
                        subtitle = null,
                        checked = autoOs && includeOs,
                        enabled = includeOs,
                        onCheckedChange = { autoOs = it },
                    )
                    ConfigSwitchRow(
                        title = "Auto-apply containers",
                        subtitle = null,
                        checked = autoContainers && includeContainers,
                        enabled = includeContainers,
                        onCheckedChange = { autoContainers = it },
                    )
                }
                if (pendingAutoConsent && enabled) {
                    Text(
                        text = "AUTO applies updates daily without prompting. Hold below to arm AUTO updates.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HoldToConfirmPill(
                        label = "Hold to enable AUTO",
                        onConfirmed = {
                            updatePolicy = UpdatePolicy.AUTO
                            pendingAutoConsent = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        NodeUpdateConfig(
                            enabled = enabled,
                            includeOsUpdates = includeOs,
                            includeContainerUpdates = includeContainers,
                            includeComposeStacks = includeStacks,
                            includeStandaloneContainers = includeStandalone,
                            excludedOsPackages = excludedOs,
                            excludedContainers = excludedContainers,
                            excludedStacks = excludedStacks,
                            pruneImagesAfterUpdate = pruneImages,
                        ),
                        updatePolicy,
                        autoOs,
                        autoContainers,
                    )
                    onDismiss()
                },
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

@Composable
internal fun UpdateBatchEditorDialog(
    initial: UpdateBatchAction?,
    servers: List<Server>,
    nodeConfigs: Map<String, NodeUpdateConfig>,
    onSave: (UpdateBatchAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val design = LocalGlassrackDesign.current
    var name by remember(initial?.id) { mutableStateOf(initial?.name ?: "Container Update Wave") }
    var enabled by remember(initial?.id) { mutableStateOf(initial?.enabled ?: true) }
    var scanBeforeApply by remember(initial?.id) { mutableStateOf(initial?.scanBeforeApply ?: true) }
    var applyOs by remember(initial?.id) { mutableStateOf(initial?.applyOsUpdates ?: false) }
    var applyStacks by remember(initial?.id) { mutableStateOf(initial?.applyComposeStacks ?: true) }
    var applyStandalone by remember(initial?.id) { mutableStateOf(initial?.applyStandaloneContainers ?: true) }
    var pruneImages by remember(initial?.id) { mutableStateOf(initial?.pruneDanglingImages ?: false) }
    var rescanAfter by remember(initial?.id) { mutableStateOf(initial?.rescanAfterApply ?: true) }

    var targetMode by remember(initial?.id) { mutableStateOf(initial?.targetMode ?: BatchTargetMode.ALL_PARTICIPATING) }
    var targetTags by remember(initial?.id) { mutableStateOf(initial?.targetTags ?: emptyList()) }
    var targetServerIds by remember(initial?.id) { mutableStateOf(initial?.targetServerIds ?: emptySet()) }

    var continueOnError by remember(initial?.id) { mutableStateOf(initial?.continueOnError ?: true) }
    var maxConcurrency by remember(initial?.id) { mutableIntStateOf(initial?.maxConcurrency ?: 1) }

    // Schedule state: null cadence means Manual only (Off)
    var hasSchedule by remember(initial?.id) { mutableStateOf(initial?.schedule != null) }
    var cadence by remember(initial?.id) { mutableStateOf(initial?.schedule?.cadence ?: UpdateBatchScheduleCadence.DAILY) }
    var intervalMinutes by remember(initial?.id) { mutableIntStateOf(initial?.schedule?.intervalMinutes ?: 360) }
    var hourOfDay by remember(initial?.id) { mutableIntStateOf(initial?.schedule?.hourOfDay ?: 3) }
    var minuteOfHour by remember(initial?.id) { mutableIntStateOf(initial?.schedule?.minuteOfHour ?: 0) }
    var weekdayIso by remember(initial?.id) { mutableIntStateOf(initial?.schedule?.weekdayIso ?: 7) }

    val draftAction = UpdateBatchAction(
        id = initial?.id ?: "",
        name = name.trim().ifBlank { "Update Batch" },
        enabled = enabled,
        scanBeforeApply = scanBeforeApply,
        applyOsUpdates = applyOs,
        applyComposeStacks = applyStacks,
        applyStandaloneContainers = applyStandalone,
        pruneDanglingImages = pruneImages,
        rescanAfterApply = rescanAfter,
        targetMode = targetMode,
        targetTags = targetTags,
        targetServerIds = targetServerIds,
        continueOnError = continueOnError,
        maxConcurrency = maxConcurrency,
        schedule = if (hasSchedule) {
            UpdateBatchSchedule(
                cadence = cadence,
                intervalMinutes = intervalMinutes,
                hourOfDay = hourOfDay,
                minuteOfHour = minuteOfHour,
                weekdayIso = weekdayIso,
            )
        } else {
            null
        },
        lastRunEpochMs = initial?.lastRunEpochMs,
        lastRunStatus = initial?.lastRunStatus,
        lastRunSummary = initial?.lastRunSummary,
    )

    val matchedTargets = remember(servers, nodeConfigs, draftAction) {
        resolveBatchTargets(servers, nodeConfigs, draftAction)
    }
    val allTags = remember(servers) { servers.flatMap { it.tags }.distinct().sorted() }
    val hasAnyStep = scanBeforeApply || draftAction.hasMutatingSteps
    val needsScheduleConsent = hasSchedule && enabled && draftAction.hasMutatingSteps &&
        (initial?.schedule == null || !initial.enabled || !initial.hasMutatingSteps)

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = {
            Text(
                text = if (initial == null) "New Batch Action" else "Edit Batch Action",
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text("Batch action name") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = "Batch steps",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                CheckRow("Scan nodes before applying", scanBeforeApply) { scanBeforeApply = it }
                CheckRow("Apply OS updates (per-node OS rules honoured)", applyOs) { applyOs = it }
                CheckRow("Update Compose stacks", applyStacks) { applyStacks = it }
                CheckRow("Pull standalone containers", applyStandalone) { applyStandalone = it }
                CheckRow("Prune dangling images after container updates", pruneImages) { pruneImages = it }
                if (draftAction.hasMutatingSteps) {
                    CheckRow("Rescan nodes after applying", rescanAfter) { rescanAfter = it }
                }

                HorizontalDivider()

                Text(
                    text = "Target nodes (participating only)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ChoicePill("All participating", targetMode == BatchTargetMode.ALL_PARTICIPATING) {
                        targetMode = BatchTargetMode.ALL_PARTICIPATING
                    }
                    ChoicePill("By tags", targetMode == BatchTargetMode.BY_TAGS) {
                        targetMode = BatchTargetMode.BY_TAGS
                    }
                    ChoicePill("Pick nodes", targetMode == BatchTargetMode.SELECTED_NODES) {
                        targetMode = BatchTargetMode.SELECTED_NODES
                    }
                }
                when (targetMode) {
                    BatchTargetMode.ALL_PARTICIPATING -> Unit
                    BatchTargetMode.BY_TAGS -> {
                        if (allTags.isEmpty()) {
                            Text(
                                text = "No tags found on your nodes yet — matches all participating nodes.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                allTags.forEach { tag ->
                                    val selected = tag in targetTags
                                    ChoicePill(tag, selected) {
                                        targetTags = if (selected) targetTags - tag else targetTags + tag
                                    }
                                }
                            }
                        }
                    }
                    BatchTargetMode.SELECTED_NODES -> {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            servers.forEach { srv ->
                                val participates = (nodeConfigs[srv.id]?.enabled ?: true)
                                val checked = srv.id in targetServerIds
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        enabled = participates,
                                        onCheckedChange = {
                                            targetServerIds = if (it) targetServerIds + srv.id else targetServerIds - srv.id
                                        },
                                    )
                                    Text(
                                        text = if (participates) srv.name else "${srv.name} (excluded)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (participates) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                Text(
                    text = "Matches ${matchedTargets.size} participating node(s): " +
                        matchedTargets.joinToString { it.name }.ifBlank { "none" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider()

                Text(
                    text = "Execution",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1 to "Sequential", 2 to "2 parallel", 4 to "4 parallel").forEach { (c, label) ->
                        ChoicePill(label, maxConcurrency == c) { maxConcurrency = c }
                    }
                }
                ConfigSwitchRow(
                    title = "Continue on error",
                    subtitle = "Keep updating remaining nodes if one fails",
                    checked = continueOnError,
                    onCheckedChange = { continueOnError = it },
                )

                HorizontalDivider()

                Text(
                    text = "Batch Schedule",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ChoicePill("Off", !hasSchedule) { hasSchedule = false }
                    ChoicePill("1h", hasSchedule && cadence == UpdateBatchScheduleCadence.INTERVAL && intervalMinutes == 60) {
                        hasSchedule = true
                        cadence = UpdateBatchScheduleCadence.INTERVAL
                        intervalMinutes = 60
                    }
                    ChoicePill("6h", hasSchedule && cadence == UpdateBatchScheduleCadence.INTERVAL && intervalMinutes == 360) {
                        hasSchedule = true
                        cadence = UpdateBatchScheduleCadence.INTERVAL
                        intervalMinutes = 360
                    }
                    ChoicePill("12h", hasSchedule && cadence == UpdateBatchScheduleCadence.INTERVAL && intervalMinutes == 720) {
                        hasSchedule = true
                        cadence = UpdateBatchScheduleCadence.INTERVAL
                        intervalMinutes = 720
                    }
                    ChoicePill("Daily", hasSchedule && cadence == UpdateBatchScheduleCadence.DAILY) {
                        hasSchedule = true
                        cadence = UpdateBatchScheduleCadence.DAILY
                    }
                    ChoicePill("Weekly", hasSchedule && cadence == UpdateBatchScheduleCadence.WEEKLY) {
                        hasSchedule = true
                        cadence = UpdateBatchScheduleCadence.WEEKLY
                    }
                }

                if (hasSchedule) {
                    ConfigSwitchRow(
                        title = "Schedule active",
                        subtitle = "Runs unattended via WorkManager when connected and battery is not low",
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                    )
                    if (cadence == UpdateBatchScheduleCadence.WEEKLY) {
                        Text(
                            text = "Day of week",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            (1..7).forEach { iso ->
                                ChoicePill(weekdayShortLabel(iso), weekdayIso == iso) { weekdayIso = iso }
                            }
                        }
                    }
                    if (cadence == UpdateBatchScheduleCadence.DAILY || cadence == UpdateBatchScheduleCadence.WEEKLY) {
                        Text(
                            text = "Preferred window (${hourOfDay.toString().padStart(2, '0')}:${minuteOfHour.toString().padStart(2, '0')})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf(0, 2, 3, 4, 6, 12, 22).forEach { h ->
                                ChoicePill("${h.toString().padStart(2, '0')}:00", hourOfDay == h && minuteOfHour == 0) {
                                    hourOfDay = h
                                    minuteOfHour = 0
                                }
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilledTonalButton(
                                onClick = { hourOfDay = (hourOfDay + 23) % 24 },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) { Text("-1h") }
                            Text(
                                text = "${hourOfDay.toString().padStart(2, '0')}:${minuteOfHour.toString().padStart(2, '0')}",
                                style = MaterialTheme.typography.labelLarge.merge(design.monoNumericStyle),
                            )
                            FilledTonalButton(
                                onClick = { hourOfDay = (hourOfDay + 1) % 24 },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) { Text("+1h") }
                            FilledTonalButton(
                                onClick = { minuteOfHour = (minuteOfHour + 15) % 60 },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) { Text("+15m") }
                        }
                    }
                }

                if (needsScheduleConsent) {
                    Text(
                        text = "Scheduled batch actions run unattended without confirmation prompts. Hold below to save & arm.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HoldToConfirmPill(
                        label = "Hold to arm scheduled batch",
                        onConfirmed = {
                            if (name.isNotBlank() && hasAnyStep) {
                                onSave(draftAction)
                                onDismiss()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            if (!needsScheduleConsent) {
                Button(
                    onClick = {
                        onSave(draftAction)
                        onDismiss()
                    },
                    enabled = name.isNotBlank() && hasAnyStep,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Save Batch")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = RoundedCornerShape(999.dp)) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun ConfigSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun CheckRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(text = label, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ChoicePill(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun ExclusionChipEditor(
    discovered: List<String>,
    excluded: Set<String>,
    inputText: String,
    inputPlaceholder: String,
    onInputChange: (String) -> Unit,
    onToggle: (String) -> Unit,
    onAddCustom: () -> Unit,
) {
    val allItems = remember(discovered, excluded) { (discovered + excluded).distinct().sorted() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (allItems.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                allItems.take(24).forEach { item ->
                    val isExcluded = item in excluded
                    Surface(
                        onClick = { onToggle(item) },
                        shape = RoundedCornerShape(999.dp),
                        color = if (isExcluded) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (isExcluded) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = if (isExcluded) "Skip: $item" else item,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (isExcluded) {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove exclusion", modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = onInputChange,
                placeholder = { Text(inputPlaceholder, style = MaterialTheme.typography.bodySmall) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onAddCustom, enabled = inputText.isNotBlank()) {
                Icon(Icons.Rounded.Add, contentDescription = "Add exclusion")
            }
        }
    }
}
