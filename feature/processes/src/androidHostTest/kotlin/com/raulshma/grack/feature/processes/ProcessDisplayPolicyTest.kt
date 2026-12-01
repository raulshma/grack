package com.raulshma.grack.feature.processes

import com.raulshma.grack.core.model.CronEntry
import com.raulshma.grack.core.model.ProcessInfo
import com.raulshma.grack.core.model.SystemdActiveState
import com.raulshma.grack.core.model.SystemdUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun resultFooterNamesTheVisibleSliceAndTheWholeSnapshot() {
        assertEquals("0 processes", processResultSummary(0, 0))
        assertEquals("1 process", processResultSummary(1, 1))
        assertEquals("4 processes", processResultSummary(4, 4))
        assertEquals("2 of 20 processes", processResultSummary(2, 20))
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
    fun everyImplementedSortIsOfferedToTheUser() {
        assertEquals(ProcessSort.entries.toList(), visibleProcessSortOptions())
        assertEquals(
            listOf(30, 10, 20),
            filterAndSortProcesses(processes, "", ProcessSort.COMMAND, ProcessSortDirection.ASCENDING)
                .map { it.pid },
        )
    }

    @Test
    fun selectedProcessIsResolvedAgainstTheCurrentSnapshot() {
        val stale = proc(20, 5f, 30f, "/usr/bin/redis")
        val fresh = proc(20, 99f, 91f, "recycled: PID 20")
        // The PID was reused by a different command: the tapped process is gone, so its
        // detail sheet must close rather than show another process's metrics under its name.
        assertEquals(null, resolvedSelectedProcess(stale, processes - stale + fresh))
        val refreshed = stale.copy(cpuPct = 6f, memPct = 31f)
        assertEquals(refreshed, resolvedSelectedProcess(stale, processes - stale + refreshed))
        assertEquals(null, resolvedSelectedProcess(proc(99, 1f, 1f, "gone"), processes))
        assertEquals(null, resolvedSelectedProcess(null, processes))
    }

    @Test
    fun systemdActionsAndFiltersCoverEveryTransitionalState() {
        val states = SystemdActiveState.entries
        assertEquals(7, states.size)
        states.forEach { state ->
            val actions = serviceActionSetFor(state)
            assertTrue(actions.allowRestart)
            if (state in setOf(
                SystemdActiveState.ACTIVE,
                SystemdActiveState.RELOADING,
                SystemdActiveState.ACTIVATING,
            )) {
                assertEquals("stop", actions.primaryVerb)
                assertTrue(actions.primaryIsStop)
                assertTrue(matchesServiceStateFilter(state, ServiceStateFilter.ACTIVE))
                assertFalse(matchesServiceStateFilter(state, ServiceStateFilter.INACTIVE))
            } else {
                assertEquals("start", actions.primaryVerb)
                assertFalse(actions.primaryIsStop)
                assertFalse(matchesServiceStateFilter(state, ServiceStateFilter.ACTIVE))
            }
        }
        assertTrue(matchesServiceStateFilter(SystemdActiveState.DEACTIVATING, ServiceStateFilter.INACTIVE))
        assertTrue(matchesServiceStateFilter(SystemdActiveState.INACTIVE, ServiceStateFilter.INACTIVE))
        assertTrue(matchesServiceStateFilter(SystemdActiveState.FAILED, ServiceStateFilter.FAILED))
        states.forEach { assertTrue(matchesServiceStateFilter(it, ServiceStateFilter.ALL)) }

        val activating = SystemdUnit("job.service", "loaded", SystemdActiveState.ACTIVATING, "start", "Job")
        assertEquals(
            listOf("job.service"),
            filterSystemdUnits(listOf(activating), "", ServiceStateFilter.ACTIVE).map { it.name },
        )
        assertEquals(
            emptyList<String>(),
            filterSystemdUnits(listOf(activating), "", ServiceStateFilter.INACTIVE).map { it.name },
        )
    }

    @Test
    fun pastedProcessQueriesAreNormalizedOnce() {
        assertEquals("nginx.service", normalizeProcessQuery("  NGINX.SERVICE  "))
        assertEquals("", normalizeProcessQuery(" \t "))
        assertEquals(
            filterAndSortProcesses(processes, "ROOT", ProcessSort.CPU),
            filterAndSortProcesses(processes, " root ", ProcessSort.CPU),
        )
    }

    @Test
    fun ascendingCpuSortDoesNotPromoteNonFiniteReadings() {
        val unknown = proc(101, Float.NEGATIVE_INFINITY, 1f, "unknown")
        val real = proc(102, 20f, 1f, "real")
        assertEquals(
            listOf(101, 102),
            filterAndSortProcesses(
                listOf(unknown, real),
                "",
                ProcessSort.CPU,
                ProcessSortDirection.ASCENDING,
            ).map { it.pid },
        )
        val original = SystemdUnit(
            name = "web.service",
            loadState = "loaded",
            activeState = SystemdActiveState.ACTIVE,
            subState = "running",
            description = "old description",
        )
        val refreshed = original.copy(description = "new description")
        assertEquals(refreshed, refreshedJournalUnit(listOf(refreshed), original))
        assertEquals(null, refreshedJournalUnit(emptyList(), original))
    }

    @Test
    fun unknownSystemdStateIsReachableUnderInactive() {
        assertTrue(matchesServiceStateFilter(SystemdActiveState.UNKNOWN, ServiceStateFilter.INACTIVE))
        assertFalse(matchesServiceStateFilter(SystemdActiveState.UNKNOWN, ServiceStateFilter.ACTIVE))
        val nan = proc(101, Float.NaN, 1f, "nan-cpu")
        val real = proc(102, 20f, 1f, "real-cpu")
        assertEquals(
            listOf(102, 101),
            filterAndSortProcesses(listOf(nan, real), "", ProcessSort.CPU).map { it.pid },
        )
    }

    @Test
    fun journalPlaceholderHasOneSharedSpelling() {
        assertTrue(isJournalLoadingPlaceholder("${JOURNAL_LOADING_PREFIX}web.service..."))
        assertFalse(isJournalLoadingPlaceholder("real journal line"))
        assertEquals(ServiceStateFilter.entries.toList(), visibleServiceStateFilters())
        assertEquals("—", formatPctOneDecimal(Float.NaN))
        assertEquals("—", formatPctOneDecimal(Float.POSITIVE_INFINITY))
        assertEquals("12.3%", formatPctOneDecimal(12.34f))
        assertEquals("0%", formatPctOneDecimal(-4f))
    }

    @Test
    fun journalLogsAreReusedOnlyForTheSameNodeAndUnit() {
        val unit = SystemdUnit("web.service", "loaded", SystemdActiveState.ACTIVE, "running", "Web")
        val key = journalKey("srv-1", unit)
        assertEquals(JournalTarget("srv-1", "web.service"), key)
        assertTrue(shouldReuseJournalLogs(key, key, "real log output"))
        assertFalse(shouldReuseJournalLogs(key, key, "Loading journalctl for web.service..."))
        assertFalse(shouldReuseJournalLogs(key, key, ""))
        assertFalse(shouldReuseJournalLogs(journalKey("srv-2", unit), key, "another node's logs"))
        assertFalse(shouldReuseJournalLogs(journalKey("srv-1", unit.copy(name = "db.service")), key, "other unit"))
        assertFalse(shouldReuseJournalLogs(null, key, "logs"))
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
