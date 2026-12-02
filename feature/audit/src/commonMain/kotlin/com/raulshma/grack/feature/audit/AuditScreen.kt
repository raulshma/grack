package com.raulshma.grack.feature.audit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raulshma.grack.core.designsystem.ActionSafetyDialog
import com.raulshma.grack.core.designsystem.ExpressiveBadgeShape
import com.raulshma.grack.core.designsystem.ExpressiveCard
import com.raulshma.grack.core.designsystem.ExpressiveEmptyState
import com.raulshma.grack.core.designsystem.ExpressiveGroupedCard
import com.raulshma.grack.core.designsystem.ExpressiveGroupedItem
import com.raulshma.grack.core.designsystem.ExpressiveHeroCard
import com.raulshma.grack.core.designsystem.ExpressiveIconTile
import com.raulshma.grack.core.designsystem.ExpressiveSearchField
import com.raulshma.grack.core.designsystem.ExpressiveSectionHeader
import com.raulshma.grack.core.designsystem.LocalGlassrackDesign
import com.raulshma.grack.core.designsystem.NavigationMenuButton
import com.raulshma.grack.core.designsystem.expressiveHorizontalGroupShape
import com.raulshma.grack.core.designsystem.monoNumericStyle
import com.raulshma.grack.core.database.EmptyAuditExportException
import com.raulshma.grack.core.model.AuditEntry
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.Formatters
import com.raulshma.grack.core.model.TriggerSource
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.compose.rememberFileSaverLauncher
import io.github.vinceglb.filekit.writeString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel

internal const val AuditChainHeroTag = "audit-chain-hero"
internal const val AuditVerificationAnnouncementTag = "audit-verification-announcement"
internal const val AuditFeedbackCardTag = "audit-feedback-card"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuditScreen(
    modifier: Modifier = Modifier,
    initialSearchQuery: String? = null,
    onOpenDrawer: () -> Unit = {},
    viewModel: AuditViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val design = LocalGlassrackDesign.current
    val scope = rememberCoroutineScope()
    var showExportMenu by remember { mutableStateOf(false) }
    var pendingExportFormat by remember { mutableStateOf("json") }
    var pendingExportScope by remember { mutableStateOf(AuditExportScope.FULL_LEDGER) }
    var showPruneConfirm by remember { mutableStateOf(false) }

    // Deep-link filter (runbook last-run row, AUTO update notification): seed the search once.
    LaunchedEffect(initialSearchQuery) {
        if (!initialSearchQuery.isNullOrBlank()) {
            // Reset leftover filters too: a linked event can be hidden by an old range/outcome.
            viewModel.applyFilterPreset(deepLinkAuditFilters(initialSearchQuery))
        }
    }

    val saverLauncher = rememberFileSaverLauncher(
        dialogSettings = FileKitDialogSettings.createDefault(),
    ) { file ->
        if (file != null) {
            val format = pendingExportFormat
            val exportScope = pendingExportScope
            scope.launch {
                viewModel.clearFeedback()
                try {
                    // The payload carries the counts its headers state, so the success
                    // feedback reports what the written file holds even if the live view
                    // changes while the saver is out.
                    val payload = viewModel.buildExport(format, exportScope)
                    file.writeString(payload.content)
                    viewModel.reportExportSuccess(format, exportScope, payload.inScopeEventCount)
                } catch (empty: EmptyAuditExportException) {
                    // Refused before any file was written; never a misleading empty export.
                    viewModel.reportEmptyFilteredExport()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    viewModel.reportExportFailure(exportScope)
                }
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        AuditVerificationAnnouncement(state.verification)
        // Editorial Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                NavigationMenuButton(onClick = onOpenDrawer)
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = state.resultSummary,
                        style = MaterialTheme.typography.labelMedium.merge(design.monoNumericStyle),
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            AuditExportMenu(
                expanded = showExportMenu,
                currentViewEventCount = state.entries.size,
                onExpandedChange = { showExportMenu = it },
                onExportFormat = { format, exportScope ->
                    pendingExportFormat = format
                    pendingExportScope = exportScope
                    val suggestedName = when (exportScope) {
                        AuditExportScope.FULL_LEDGER -> AuditExportContract.FILE_NAME
                        AuditExportScope.CURRENT_VIEW -> AuditExportContract.FILTERED_FILE_NAME
                    }
                    saverLauncher.launch(
                        suggestedName = suggestedName,
                        defaultExtension = format,
                    )
                },
            )
        }

        AnimatedVisibility(visible = state.feedback != null) {
            state.feedback?.let { feedback ->
                AuditActionFeedbackCard(
                    feedback = feedback,
                    onRetry = {
                        when (feedback.retryAction) {
                            AuditRetryAction.VERIFY_CHAIN -> viewModel.verifyChain()
                            AuditRetryAction.PRUNE -> showPruneConfirm = true
                            AuditRetryAction.EXPORT -> showExportMenu = true
                            null -> Unit
                        }
                    },
                    onDismiss = viewModel::clearFeedback,
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            item(key = "integrity-hero") {
                AuditVerificationHero(
                    state = state,
                    onVerify = viewModel::verifyChain,
                    onPrune = { showPruneConfirm = true },
                    modifier = Modifier.padding(bottom = 10.dp),
                )
            }

            item(key = "search-and-filters") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ExpressiveSearchField(
                        query = state.searchQuery,
                        onQueryChange = viewModel::setSearch,
                        placeholder = "Search action, server, or sanitized command...",
                        modifier = Modifier.semantics(mergeDescendants = true) {
                            contentDescription = "Search audit events"
                        },
                    )
                    AuditPillRow(
                        options = AuditFilterChip.entries,
                        label = { it.label },
                        selectedOption = state.selectedFilter,
                        onSelect = viewModel::setFilter,
                    )
                    AuditPillRow(
                        options = AuditDateRange.entries,
                        label = { it.label },
                        selectedOption = state.selectedRange,
                        onSelect = viewModel::setRange,
                        modifier = Modifier.semantics {
                            contentDescription = "Filter audit events by date range"
                        },
                    )
                    AuditPillRow(
                        options = AuditOutcomeFilter.entries,
                        label = { it.label },
                        selectedOption = state.selectedOutcome,
                        onSelect = viewModel::setOutcome,
                        modifier = Modifier.semantics {
                            contentDescription = "Filter audit events by outcome"
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Timeline order · ${state.sortOrder.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FilledTonalButton(
                            onClick = {
                                viewModel.setSortOrder(
                                    if (state.sortOrder == AuditSortOrder.NEWEST_FIRST) {
                                        AuditSortOrder.OLDEST_FIRST
                                    } else {
                                        AuditSortOrder.NEWEST_FIRST
                                    },
                                )
                            },
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.semantics {
                                contentDescription = "Reverse audit timeline order"
                            },
                        ) { Text(if (state.sortOrder == AuditSortOrder.NEWEST_FIRST) "Oldest first" else "Newest first") }
                    }
                }
            }

            if (state.entries.isEmpty()) {
                item(key = "audit-empty") {
                    val hasEntries = state.totalEntryCount > 0
                    ExpressiveEmptyState(
                        icon = Icons.Rounded.History,
                        title = if (hasEntries) "No Matching Audit Events" else "No Audit Events Yet",
                        description = auditEmptyStateDescription(hasEntries),
                        actionLabel = if (hasEntries) "Clear Filters" else null,
                        onAction = if (hasEntries) {
                            { viewModel.applyFilterPreset(clearedAuditFilters()) }
                        } else null,
                        outerShape = ExpressiveBadgeShape.Cookie9Sided,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            } else {
                item(key = "timeline-header") {
                    ExpressiveSectionHeader(
                        title = auditTimelineTitle(state.selectedRange),
                        count = state.entries.size,
                        modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                    )
                }
                itemsIndexed(state.entries, key = { _, entry -> entry.id }) { index, entry ->
                    AuditTimelineRow(
                        index = index,
                        count = state.entries.size,
                        entry = entry,
                        onClick = { viewModel.inspectEntry(entry) },
                    )
                }
            }
        }
    }

    if (showPruneConfirm) {
        ActionSafetyDialog(
            title = "Prune Expired Audit Events?",
            description = "Removes audit log entries older than ${state.retentionDays} days and re-anchors the remaining SHA-256 chain. This cannot be undone.",
            confirmationLevel = ConfirmationLevel.DIALOG,
            onConfirm = {
                showPruneConfirm = false
                viewModel.pruneOldEntries()
            },
            onDismiss = { showPruneConfirm = false },
        )
    }

    state.inspectedEntry?.let { entry ->
        val visual = outcomeVisuals(entry)
        ModalBottomSheet(onDismissRequest = { viewModel.inspectEntry(null) }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ExpressiveIconTile(
                        icon = visual.icon,
                        containerColor = visual.containerColor,
                        contentColor = visual.contentColor,
                        size = 44.dp,
                        iconSize = 22.dp,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.actionTitle,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${entry.serverNameSnapshot} · ${entry.triggerSource.displayLabel()} · ${Formatters.formatTimestamp(entry.timestampEpochMs)}",
                            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    AuditPill(
                        text = visual.label,
                        containerColor = visual.containerColor,
                        contentColor = visual.contentColor,
                    )
                }

                ExpressiveSectionHeader(title = "Sanitized Command")
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "$ ${entry.commandSanitized}",
                        style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(14.dp),
                    )
                }

                ExpressiveSectionHeader(title = "Output Snippet")
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = entry.outputSnippet.ifBlank { "No stdout/stderr captured for this event." },
                        style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                        color = if (entry.outputSnippet.isBlank()) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.padding(14.dp),
                    )
                }

                ExpressiveSectionHeader(title = "SHA-256 Chain Proof")
                ExpressiveGroupedCard {
                    val hashRows = listOf(
                        "Entry ID" to entry.id,
                        "Duration" to Formatters.formatDuration(entry.durationMs),
                        "Exit Code" to (entry.exitCode?.toString() ?: "Not reported"),
                        "Previous Hash" to entry.prevHash,
                        "Entry Hash" to entry.entryHash,
                    )
                    hashRows.forEachIndexed { idx, (label, value) ->
                        ExpressiveGroupedItem(
                            index = idx,
                            count = hashRows.size,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = value,
                                style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
internal fun AuditVerificationHero(
    state: AuditUiState,
    onVerify: () -> Unit,
    onPrune: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = LocalGlassrackDesign.current
    val verification = state.verification
    val result = verification.result
    // A missing result can never be presented as verified, even if a caller supplies an
    // inconsistent VERIFIED state during restoration or previewing.
    val verifiedResult = result?.takeIf {
        verification.status == AuditVerificationStatus.VERIFIED && it.isValid
    }
    val verified = verifiedResult != null
    val failed = verification.status == AuditVerificationStatus.FAILED
    val failedResult = result?.takeIf { failed && !it.isValid }
    val pending = !verified && !failed
    val heroBg = when {
        verified -> design.statusOkContainer
        failed -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val heroFg = when {
        verified -> design.onStatusOkContainer
        failed -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val headline = when {
        verified -> "Chain Verified"
        failed -> "Chain Verification Failed"
        else -> "Verification Pending"
    }
    val subtitle = when {
        pending && state.isPruning -> "Pruning expired events. The retained SHA-256 chain will be checked again."
        pending -> "Checking the SHA-256 ledger. No integrity result yet."
        verifiedResult != null -> {
            val count = verifiedResult.totalEntries
            val entryLabel = if (count == 1) "event" else "events"
            "$count SHA-256 chained $entryLabel intact"
        }
        failedResult != null -> "Hash mismatch at entry ${failedResult.brokenEntryId ?: "unknown"} (${failedResult.totalEntries} scanned)"
        else -> verification.failureMessage ?: "The ledger could not be validated. Try again."
    }
    val badgeIcon = when {
        verified -> Icons.Rounded.VerifiedUser
        failed -> Icons.Rounded.Warning
        else -> Icons.Rounded.History
    }
    val badgeShape = when {
        verified -> ExpressiveBadgeShape.Cookie9Sided
        failed -> ExpressiveBadgeShape.SoftBurst
        else -> ExpressiveBadgeShape.Circle
    }

    ExpressiveHeroCard(
        eyebrow = "CRYPTOGRAPHIC LEDGER",
        headline = headline,
        subtitle = subtitle,
        containerColor = heroBg,
        contentColor = heroFg,
        badgeIcon = badgeIcon,
        badgeShape = badgeShape,
        actions = {
            HeroConnectedPillAction(
                label = if (pending) "Verifying…" else "Verify",
                icon = Icons.Rounded.VerifiedUser,
                shape = expressiveHorizontalGroupShape(0, 2),
                containerColor = heroFg.copy(alpha = 0.14f),
                contentColor = heroFg,
                onClick = onVerify,
                enabled = !pending && !state.isPruning,
                modifier = Modifier.weight(1f),
            )
            HeroConnectedPillAction(
                label = if (state.isPruning) "Pruning…" else "Prune",
                icon = Icons.Rounded.DeleteSweep,
                shape = expressiveHorizontalGroupShape(1, 2),
                containerColor = heroFg.copy(alpha = 0.14f),
                contentColor = heroFg,
                onClick = onPrune,
                enabled = !pending && !state.isPruning,
                modifier = Modifier.weight(1f),
            )
        },
        modifier = modifier.testTag(AuditChainHeroTag),
    )
}

@Composable
internal fun AuditVerificationAnnouncement(
    verification: AuditVerificationState,
    modifier: Modifier = Modifier,
) {
    var announcedRevision by remember { mutableStateOf(-1) }
    LaunchedEffect(verification.revision) {
        announcedRevision = verification.revision
    }
    // Keep the live-region node mounted while pending, then change its text after the
    // completion frame so repeated identical results still produce an accessibility event.
    val announcement = if (announcedRevision == verification.revision) {
        verification.completionAnnouncement.orEmpty()
    } else {
        ""
    }
    Text(
        text = announcement,
        modifier = modifier
            .size(1.dp)
            .clipToBounds()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(AuditVerificationAnnouncementTag),
    )
}

/**
 * Export menu with the scope stated plainly on both sections: the full ledger (unchanged
 * contract) and the currently displayed view (search + category + date range). A current view
 * with no events offers no items rather than a misleading empty export.
 */
@Composable
internal fun AuditExportMenu(
    expanded: Boolean,
    currentViewEventCount: Int,
    onExpandedChange: (Boolean) -> Unit,
    onExportFormat: (String, AuditExportScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        FilledTonalButton(
            onClick = { onExpandedChange(true) },
            shape = RoundedCornerShape(999.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Export")
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            Text(
                text = "FULL AUDIT LEDGER",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Text(
                text = "Includes every event. Search and filters are not applied.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            AuditExportContract.formats.forEach { format ->
                DropdownMenuItem(
                    text = { Text(AuditExportContract.menuLabel(format)) },
                    onClick = {
                        onExpandedChange(false)
                        onExportFormat(format, AuditExportScope.FULL_LEDGER)
                    },
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            Text(
                text = "CURRENT VIEW",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Text(
                text = if (currentViewEventCount == 0) {
                    "Applies the active search, category, outcome, and date range. " +
                        "Nothing to export: no events match."
                } else {
                    "Applies the active search, category, outcome, and date range. " +
                        "$currentViewEventCount events in scope."
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            AuditExportContract.formats.forEach { format ->
                DropdownMenuItem(
                    text = { Text(AuditExportContract.filteredMenuLabel(format)) },
                    onClick = {
                        onExpandedChange(false)
                        onExportFormat(format, AuditExportScope.CURRENT_VIEW)
                    },
                    enabled = currentViewEventCount > 0,
                )
            }
        }
    }
}

/** The shared pill-row style for the category, date-range and outcome chips. */
@Composable
internal fun <T> AuditPillRow(
    options: List<T>,
    label: (T) -> String,
    selectedOption: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Filter chips wrap rather than run off the phone edge: the last chip used to be
    // clipped mid-word (e.g. "Cancel..."), hiding a real filter behind a horizontal scroll.
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { option ->
            val isSelected = option == selectedOption
            Surface(
                onClick = { onSelect(option) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .semantics { selected = isSelected },
                shape = RoundedCornerShape(999.dp),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                contentColor = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            ) {
                Text(
                    text = label(option),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                )
            }
        }
    }
}

/** The timeline header names the active range so a scoped list is never mistaken for the whole ledger. */
internal fun auditTimelineTitle(range: AuditDateRange): String =
    if (range == AuditDateRange.ANY) "Timeline" else "Timeline · ${range.label}"

@Composable
internal fun AuditActionFeedbackCard(
    feedback: AuditActionFeedback,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val failed = feedback.severity == AuditFeedbackSeverity.FAILURE
    ExpressiveCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag(AuditFeedbackCardTag),
        tonalContainerColor = if (failed) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            LocalGlassrackDesign.current.statusOkContainer
        },
        shape = RoundedCornerShape(18.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = feedback.message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (feedback.retryAction != null) {
                TextButton(onClick = onRetry) { Text("Retry") }
            }
            TextButton(onClick = onDismiss) { Text("Dismiss") }
        }
    }
}

private fun TriggerSource.displayLabel(): String = when (this) {
    TriggerSource.UI -> "User"
    TriggerSource.WIDGET -> "Widget"
    TriggerSource.QUICK_TILE -> "Quick tile"
    TriggerSource.TERMINAL -> "Terminal"
    TriggerSource.BACKGROUND_WORKER -> "Background worker"
    TriggerSource.SCHEDULED -> "Scheduled"
}

@Composable
private fun AuditTimelineRow(
    index: Int,
    count: Int,
    entry: AuditEntry,
    onClick: () -> Unit,
) {
    val design = LocalGlassrackDesign.current
    val visual = outcomeVisuals(entry)

    ExpressiveGroupedItem(
        index = index,
        count = count,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ExpressiveIconTile(
                icon = visual.icon,
                containerColor = visual.containerColor,
                contentColor = visual.contentColor,
                size = 40.dp,
                iconSize = 20.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = auditEntryTitleForDisplay(entry.actionTitle),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${entry.serverNameSnapshot} · ${entry.triggerSource.displayLabel()} · ${Formatters.formatTimestamp(entry.timestampEpochMs)}",
                    style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Text(
            text = "$ ${entry.commandSanitized}",
            style = MaterialTheme.typography.bodySmall.merge(design.monoNumericStyle),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AuditPill(
                text = visual.label,
                containerColor = visual.containerColor,
                contentColor = visual.contentColor,
                announcement = auditOutcomeAnnouncement(entry.outcome),
            )
            AuditPill(
                text = Formatters.formatDuration(entry.durationMs),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AuditPill(
                text = entry.category.name,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
private fun HeroConnectedPillAction(
    label: String,
    icon: ImageVector,
    shape: androidx.compose.ui.graphics.Shape,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun AuditPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    announcement: String? = null,
) {
    val design = LocalGlassrackDesign.current
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = text,
            modifier = Modifier
                .padding(horizontal = 9.dp, vertical = 4.dp)
                .then(
                    if (announcement != null) {
                        Modifier.semantics { contentDescription = announcement }
                    } else {
                        Modifier
                    },
                ),
            style = MaterialTheme.typography.labelSmall.merge(design.monoNumericStyle),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

private data class OutcomeVisual(
    val icon: ImageVector,
    val label: String,
    val containerColor: Color,
    val contentColor: Color,
)

@Composable
private fun outcomeVisuals(entry: AuditEntry): OutcomeVisual {
    val design = LocalGlassrackDesign.current
    return when (entry.outcome) {
        AuditOutcome.SUCCESS -> OutcomeVisual(
            icon = Icons.Rounded.CheckCircle,
            label = auditOutcomeLabel(AuditOutcome.SUCCESS).uppercase(),
            containerColor = design.statusOkContainer,
            contentColor = design.onStatusOkContainer,
        )
        AuditOutcome.BLOCKED -> OutcomeVisual(
            icon = Icons.Rounded.Block,
            label = "BLOCKED",
            containerColor = design.statusWarnContainer,
            contentColor = design.onStatusWarnContainer,
        )
        AuditOutcome.CANCELLED -> OutcomeVisual(
            icon = Icons.Rounded.Block,
            label = "CANCELLED",
            containerColor = design.statusWarnContainer,
            contentColor = design.onStatusWarnContainer,
        )
        AuditOutcome.TIMEOUT -> OutcomeVisual(
            icon = Icons.Rounded.Error,
            label = "TIMEOUT",
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )
        AuditOutcome.FAILED -> OutcomeVisual(
            icon = Icons.Rounded.Error,
            label = "FAILED",
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}
