package com.raulshma.grack.core.model

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UpdateConfigAndBatchTest {

    private val nodeA = Server(id = "srv-a", name = "alpha", primaryHost = "10.0.0.1", tags = listOf("prod", "web"))
    private val nodeB = Server(id = "srv-b", name = "beta", primaryHost = "10.0.0.2", tags = listOf("media"))
    private val nodeC = Server(id = "srv-c", name = "gamma", primaryHost = "10.0.0.3", tags = listOf("prod"))

    @Test
    fun nodeUpdateConfigFiltersOsAndContainerExclusions() {
        val cfg = NodeUpdateConfig(
            enabled = true,
            includeOsUpdates = true,
            includeContainerUpdates = true,
            includeComposeStacks = true,
            includeStandaloneContainers = false,
            excludedOsPackages = setOf("linux-image-amd64"),
            excludedStacks = setOf("immich"),
            excludedContainers = setOf("redis-cache"),
        )
        val osPackages = listOf(
            OsPackageUpdate("curl", "8.0", "8.1"),
            OsPackageUpdate("linux-image-amd64", "6.1", "6.2"),
        )
        assertEquals(listOf("curl"), cfg.eligibleOsPackages(osPackages).map { it.packageName })

        val containers = listOf(
            ContainerUpdateEntry("web", "nginx:latest", composeProject = "caddy", status = ContainerUpdateStatus.UPDATE_AVAILABLE),
            ContainerUpdateEntry("redis-cache", "redis:7", composeProject = "caddy", status = ContainerUpdateStatus.UPDATE_AVAILABLE),
            ContainerUpdateEntry("immich-server", "immich:latest", composeProject = "immich", status = ContainerUpdateStatus.UPDATE_AVAILABLE),
            ContainerUpdateEntry("watchtower", "containrrr/watchtower:latest", composeProject = null, status = ContainerUpdateStatus.UPDATE_AVAILABLE),
        )
        assertEquals(listOf("web"), cfg.eligibleContainers(containers).map { it.containerName })
    }

    @Test
    fun resolveBatchTargetsAlwaysExcludesNonParticipatingNodes() {
        val configs = mapOf(
            nodeC.id to NodeUpdateConfig(enabled = false),
        )
        val allServers = listOf(nodeA, nodeB, nodeC)

        val allAction = UpdateBatchAction(id = "b1", name = "All", targetMode = BatchTargetMode.ALL_PARTICIPATING)
        assertEquals(listOf("srv-a", "srv-b"), resolveBatchTargets(allServers, configs, allAction).map { it.id })

        val tagAction = UpdateBatchAction(
            id = "b2",
            name = "Prod",
            targetMode = BatchTargetMode.BY_TAGS,
            targetTags = listOf("prod"),
        )
        assertEquals(listOf("srv-a"), resolveBatchTargets(allServers, configs, tagAction).map { it.id })

        val pickedAction = UpdateBatchAction(
            id = "b3",
            name = "Picked",
            targetMode = BatchTargetMode.SELECTED_NODES,
            targetServerIds = setOf("srv-b", "srv-c"),
        )
        assertEquals(listOf("srv-b"), resolveBatchTargets(allServers, configs, pickedAction).map { it.id })
    }

    @Test
    fun desiredSchedulesSuppressesAutoForExcludedNodesAndIncludesBatchSchedules() {
        val autoA = nodeA.copy(updatePolicy = UpdatePolicy.AUTO, updateOs = true)
        val autoB = nodeB.copy(updatePolicy = UpdatePolicy.AUTO, updateContainers = true)
        val batchEnabled = UpdateBatchAction(
            id = "batch-1",
            name = "Nightly Containers",
            enabled = true,
            schedule = UpdateBatchSchedule(cadence = UpdateBatchScheduleCadence.DAILY, hourOfDay = 3, minuteOfHour = 0),
        )
        val batchPaused = UpdateBatchAction(
            id = "batch-2",
            name = "Weekly OS",
            enabled = false,
            schedule = UpdateBatchSchedule(cadence = UpdateBatchScheduleCadence.WEEKLY, weekdayIso = 7, hourOfDay = 4, minuteOfHour = 0),
        )
        val prefs = UserPreferences(
            nodeUpdateConfigs = mapOf(autoB.id to NodeUpdateConfig(enabled = false)),
            updateBatchActions = listOf(batchEnabled, batchPaused),
        )

        val desired = desiredSchedules(emptyList(), listOf(autoA, autoB), prefs)
        assertEquals(
            listOf("sched-auto-srv-a", "sched-batch-update-batch-1"),
            desired.map { it.workName },
        )
        assertEquals(ScheduledWorkKind.UPDATE_BATCH, desired[1].kind)
        assertEquals(ScheduleSpec.AlignedDaily(3, 0), desired[1].spec)
    }

    @Test
    fun alignedDailyAndWeeklyDelaysAdvanceToNextFutureWindow() {
        // 2026-12-03T10:00:00Z (Thursday, weekdayIso = 4)
        val nowMs = 1_796_292_000_000L
        val utc = TimeZone.UTC

        // Same day 11:30 UTC -> 90 minutes away
        val sameDayDelay = nextAlignedRunDelayMs(ScheduleSpec.AlignedDaily(11, 30), nowMs, utc)
        assertEquals(90L * 60_000L, sameDayDelay)

        // Same day 09:00 UTC -> already passed, so next day (23h away)
        val nextDayDelay = nextAlignedRunDelayMs(ScheduleSpec.AlignedDaily(9, 0), nowMs, utc)
        assertEquals(23L * 60L * 60_000L, nextDayDelay)

        // Weekly Sunday (7) 03:00 UTC -> 2 days + 17h = 65h away
        val weeklyDelay = nextAlignedRunDelayMs(ScheduleSpec.Weekly(7, 3, 0), nowMs, utc)
        assertTrue(weeklyDelay > 24L * 60L * 60_000L)
        assertFalse(weeklyDelay > 7L * 24L * 60L * 60_000L)
    }
}
