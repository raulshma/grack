package com.raulshma.grack.feature.processes

import com.raulshma.grack.core.model.CronEntry
import com.raulshma.grack.core.model.ProcessInfo
import com.raulshma.grack.core.model.SystemdActiveState
import com.raulshma.grack.core.model.SystemdUnit
import org.junit.Assert.assertEquals
import org.junit.Test

class ProcessDisplayPolicyTest {
    private fun proc(pid: Int, cpu: Float, mem: Float, command: String) = ProcessInfo(
        pid = pid,
        user = "root",
        cpuPct = cpu,
        memPct = mem,
        rssKb = 1024L,
        state = "S",
        elapsed = "01:00",
        command = command,
    )

    private val processes = listOf(
        proc(10, 5f, 20f, "/usr/bin/nginx"),
        proc(20, 5f, 30f, "/usr/bin/redis"),
        proc(30, 40f, 2f, "/usr/bin/java"),
    )

    @Test
    fun sortDirectionFlipsThePrimaryKeyButNotTheTiebreak() {
        assertEquals(
            listOf(30, 10, 20),
            filterAndSortProcesses(processes, "", ProcessSort.CPU).map { it.pid },
        )
        assertEquals(
            listOf(10, 20, 30),
            filterAndSortProcesses(processes, "", ProcessSort.CPU, ProcessSortDirection.ASCENDING).map { it.pid },
        )
        assertEquals(
            listOf(20, 10, 30),
            filterAndSortProcesses(processes, "", ProcessSort.MEMORY).map { it.pid },
        )
    }

    @Test
    fun searchAndSortCombineWithAndSemantics() {
        assertEquals(
            listOf(30),
            filterAndSortProcesses(processes, "java", ProcessSort.CPU).map { it.pid },
        )
        assertEquals(
            listOf(30, 10, 20),
            filterAndSortProcesses(processes, "", ProcessSort.COMMAND, ProcessSortDirection.ASCENDING)
                .map { it.pid },
        )
    }

    @Test
    fun serviceStateFilterSeparatesFailedFromInactive() {
        val units = listOf(
            SystemdUnit("web.service", "loaded", SystemdActiveState.ACTIVE, "running", "Web"),
            SystemdUnit("db.service", "loaded", SystemdActiveState.FAILED, "failed", "DB"),
            SystemdUnit("old.service", "loaded", SystemdActiveState.INACTIVE, "dead", "Old"),
            SystemdUnit("job.service", "loaded", SystemdActiveState.RELOADING, "running", "Job"),
        )
        assertEquals(2, filterSystemdUnits(units, "", ServiceStateFilter.ACTIVE).size)
        assertEquals(listOf("db.service"), filterSystemdUnits(units, "", ServiceStateFilter.FAILED).map { it.name })
        assertEquals(listOf("old.service"), filterSystemdUnits(units, "", ServiceStateFilter.INACTIVE).map { it.name })
        assertEquals(
            listOf("db.service"),
            filterSystemdUnits(units, "db", ServiceStateFilter.FAILED).map { it.name },
        )
    }

    @Test
    fun cronSearchMatchesScheduleCommandAndSource() {
        val crons = listOf(
            CronEntry("0 2 * * *", "backup.sh", "user"),
            CronEntry("*/5 * * * *", "healthcheck.sh", "system"),
        )
        assertEquals(2, filterCronEntries(crons, "").size)
        assertEquals(listOf("backup.sh"), filterCronEntries(crons, "backup").map { it.command })
        assertEquals(listOf("healthcheck.sh"), filterCronEntries(crons, "system").map { it.command })
    }
}
