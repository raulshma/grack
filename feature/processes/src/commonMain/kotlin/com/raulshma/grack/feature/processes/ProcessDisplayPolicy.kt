package com.raulshma.grack.feature.processes

import com.raulshma.grack.core.model.CronEntry
import com.raulshma.grack.core.model.ProcessInfo
import com.raulshma.grack.core.model.SystemdActiveState
import com.raulshma.grack.core.model.SystemdUnit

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

/** Pure display rule shared by the ViewModel and the composable list. */
fun filterAndSortProcesses(
    processes: List<ProcessInfo>,
    query: String,
    sort: ProcessSort,
    direction: ProcessSortDirection = ProcessSortDirection.DESCENDING,
): List<ProcessInfo> {
    val needle = query.trim().lowercase()
    // Only the primary key follows the direction; the PID tiebreak stays ascending so equal
    // rows never swap when telemetry refreshes.
    val primary = when (sort) {
        ProcessSort.CPU -> if (direction == ProcessSortDirection.DESCENDING) {
            compareByDescending<ProcessInfo> { it.cpuPct }
        } else {
            compareBy<ProcessInfo> { it.cpuPct }
        }
        ProcessSort.MEMORY -> if (direction == ProcessSortDirection.DESCENDING) {
            compareByDescending<ProcessInfo> { it.memPct }
        } else {
            compareBy<ProcessInfo> { it.memPct }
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

fun filterSystemdUnits(
    units: List<SystemdUnit>,
    query: String,
    filter: ServiceStateFilter = ServiceStateFilter.ALL,
): List<SystemdUnit> {
    val needle = query.trim().lowercase()
    return units.filter { unit ->
        val textMatch = needle.isEmpty() ||
            unit.name.lowercase().contains(needle) ||
            unit.description.lowercase().contains(needle) ||
            unit.activeState.name.lowercase().contains(needle)
        val stateMatch = when (filter) {
            ServiceStateFilter.ALL -> true
            ServiceStateFilter.ACTIVE ->
                unit.activeState == SystemdActiveState.ACTIVE || unit.activeState == SystemdActiveState.RELOADING
            ServiceStateFilter.INACTIVE -> unit.activeState == SystemdActiveState.INACTIVE
            ServiceStateFilter.FAILED -> unit.activeState == SystemdActiveState.FAILED
        }
        textMatch && stateMatch
    }
}

fun filterCronEntries(crons: List<CronEntry>, query: String): List<CronEntry> {
    val needle = query.trim().lowercase()
    return if (needle.isEmpty()) crons else crons.filter {
        it.command.lowercase().contains(needle) ||
            it.schedule.lowercase().contains(needle) ||
            it.source.lowercase().contains(needle)
    }
}
