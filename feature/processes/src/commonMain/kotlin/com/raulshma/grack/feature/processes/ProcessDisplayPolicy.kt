package com.raulshma.grack.feature.processes

import com.raulshma.grack.core.model.CronEntry
import com.raulshma.grack.core.model.ProcessInfo
import com.raulshma.grack.core.model.SystemdActiveState
import com.raulshma.grack.core.model.SystemdUnit
import kotlin.math.roundToInt

/** Which way the active process sort runs; ties always keep a stable PID name order. */
enum class ProcessSortDirection(val label: String) {
    DESCENDING("Descending"),
    ASCENDING("Ascending"),
}

/** Service view filter; FAILED is separate from INACTIVE because a failed unit needs attention. */
enum class ServiceStateFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    INACTIVE("Inactive"),
    FAILED("Failed"),
}

/** Every sort the comparator below implements must be reachable from the pill group. */
fun visibleProcessSortOptions(): List<ProcessSort> = ProcessSort.entries.toList()

/** Every implemented service-state filter is reachable from the pill group. */
fun visibleServiceStateFilters(): List<ServiceStateFilter> = ServiceStateFilter.entries.toList()

/** Non-finite telemetry is unknown, never a real 0% idle process. */
internal fun formatPctOneDecimal(pct: Float): String {
    if (!pct.isFinite()) return "—"
    val rounded = (pct.coerceAtLeast(0f) * 10f).roundToInt() / 10f
    return if (rounded % 1f == 0f) "${rounded.toInt()}%" else "$rounded%"
}

/**
 * A detail sheet keeps a PID, not the snapshot tapped: a refresh replaces every [ProcessInfo],
 * and a recycled PID must not keep showing another process's metrics or accept its signals.
 */
fun resolvedSelectedProcess(selected: ProcessInfo?, current: List<ProcessInfo>): ProcessInfo? {
    if (selected == null) return null
    // A recycled PID carrying a different command is a different process. Showing its
    // metrics under the tapped row's title would be confidently wrong, so close the sheet.
    return current.firstOrNull { it.pid == selected.pid && it.command == selected.command }
}

/**
 * Table footer for a filtered process view: shows the visible slice and the full snapshot so
 * an operator never mistakes a search result for the whole process table.
 */
fun processResultSummary(visible: Int, total: Int): String = if (visible == total) {
    "$total ${if (total == 1) "process" else "processes"}"
} else {
    "$visible of $total processes"
}

/** Pasted process/service queries are normalized once for every table in the pane. */
internal fun normalizeProcessQuery(raw: String): String = raw.trim().lowercase()

/** Pure display rule shared by the ViewModel and the composable list. */
fun filterAndSortProcesses(
    processes: List<ProcessInfo>,
    query: String,
    sort: ProcessSort,
    direction: ProcessSortDirection = ProcessSortDirection.DESCENDING,
): List<ProcessInfo> {
    val needle = normalizeProcessQuery(query)
    // Only the primary key follows the direction; the PID tiebreak stays ascending so equal
    // rows never swap when telemetry refreshes.
    // Non-finite readings are hidden as "—" in the table; they must not float to the top of
    // a descending sort as if they were the busiest processes.
    fun finite(value: Float): Float = if (value.isFinite()) value else 0f
    val primary = when (sort) {
        ProcessSort.CPU -> if (direction == ProcessSortDirection.DESCENDING) {
            compareByDescending<ProcessInfo> { finite(it.cpuPct) }
        } else {
            compareBy<ProcessInfo> { finite(it.cpuPct) }
        }
        ProcessSort.MEMORY -> if (direction == ProcessSortDirection.DESCENDING) {
            compareByDescending<ProcessInfo> { finite(it.memPct) }
        } else {
            compareBy<ProcessInfo> { finite(it.memPct) }
        }
        ProcessSort.PID -> if (direction == ProcessSortDirection.DESCENDING) {
            compareByDescending<ProcessInfo> { it.pid }
        } else {
            compareBy<ProcessInfo> { it.pid }
        }
        ProcessSort.COMMAND -> if (direction == ProcessSortDirection.DESCENDING) {
            compareBy<ProcessInfo, String>(String.CASE_INSENSITIVE_ORDER) { it.command }.reversed()
        } else {
            compareBy<ProcessInfo, String>(String.CASE_INSENSITIVE_ORDER) { it.command }
        }
    }
    return processes
        .filter {
            needle.isEmpty() ||
                it.command.lowercase().contains(needle) ||
                it.user.lowercase().contains(needle) ||
                it.pid.toString().contains(needle)
        }
        .sortedWith(primary.thenBy { it.pid })
}

/**
 * The primary action a unit offers. Transitional states are already running (or already
 * stopping), so offering "Start" for ACTIVATING/RELOADING or "Stop" for DEACTIVATING acts on
 * a state the daemon is itself changing.
 */
data class ServiceActionSet(
    val primaryVerb: String,
    val primaryIsStop: Boolean,
    val allowRestart: Boolean = true,
)

fun serviceActionSetFor(state: SystemdActiveState): ServiceActionSet = when (state) {
    SystemdActiveState.ACTIVE,
    SystemdActiveState.RELOADING,
    SystemdActiveState.ACTIVATING,
        -> ServiceActionSet("stop", primaryIsStop = true)

    SystemdActiveState.INACTIVE,
    SystemdActiveState.DEACTIVATING,
    SystemdActiveState.FAILED,
    SystemdActiveState.UNKNOWN,
        -> ServiceActionSet("start", primaryIsStop = false)
}

/**
 * The state filter must classify all seven systemd states: ACTIVATING belongs with the
 * running states and DEACTIVATING with the stopped ones, otherwise these units match no pill
 * and cannot be reached from the service pane at all.
 */
fun matchesServiceStateFilter(state: SystemdActiveState, filter: ServiceStateFilter): Boolean = when (filter) {
    ServiceStateFilter.ALL -> true
    ServiceStateFilter.ACTIVE -> state == SystemdActiveState.ACTIVE ||
        state == SystemdActiveState.RELOADING ||
        state == SystemdActiveState.ACTIVATING
    // UNKNOWN belongs with the not-active states so those units stay reachable; putting it
    // only in ALL would make them disappear as soon as any state pill is selected.
    ServiceStateFilter.INACTIVE -> state == SystemdActiveState.INACTIVE ||
        state == SystemdActiveState.DEACTIVATING ||
        state == SystemdActiveState.UNKNOWN
    ServiceStateFilter.FAILED -> state == SystemdActiveState.FAILED
}

fun filterSystemdUnits(
    units: List<SystemdUnit>,
    query: String,
    filter: ServiceStateFilter = ServiceStateFilter.ALL,
): List<SystemdUnit> {
    val needle = normalizeProcessQuery(query)
    return units.filter { unit ->
        val textMatch = needle.isEmpty() ||
            unit.name.lowercase().contains(needle) ||
            unit.description.lowercase().contains(needle) ||
            unit.activeState.name.lowercase().contains(needle)
        textMatch && matchesServiceStateFilter(unit.activeState, filter)
    }
}

/** A journal belongs to one unit on one node; the ViewModel survives node switches. */
data class JournalTarget(val serverId: String, val unitName: String)

fun journalKey(serverId: String, unit: SystemdUnit): JournalTarget = JournalTarget(serverId, unit.name)

/** Re-resolves a tapped unit against a refreshed snapshot; a removed unit closes the sheet. */
fun refreshedJournalUnit(units: List<SystemdUnit>, selected: SystemdUnit?): SystemdUnit? =
    selected?.let { unit -> units.firstOrNull { it.name == unit.name } }

/** The placeholder the ViewModel shows while a follow starts; one spelling shared by both sides. */
const val JOURNAL_LOADING_PREFIX = "Loading journalctl for "

fun isJournalLoadingPlaceholder(logs: String): Boolean = logs.startsWith(JOURNAL_LOADING_PREFIX)

/** The one placeholder wording used while a follow starts. */
fun journalLoadingMessage(unitName: String): String = "$JOURNAL_LOADING_PREFIX$unitName..."

fun shouldReuseJournalLogs(
    cacheKey: JournalTarget?,
    next: JournalTarget,
    logs: String,
): Boolean = cacheKey == next && logs.isNotBlank() && !isJournalLoadingPlaceholder(logs)

fun filterCronEntries(crons: List<CronEntry>, query: String): List<CronEntry> {
    val needle = normalizeProcessQuery(query)
    return if (needle.isEmpty()) crons else crons.filter {
        it.command.lowercase().contains(needle) ||
            it.schedule.lowercase().contains(needle) ||
            it.source.lowercase().contains(needle)
    }
}
