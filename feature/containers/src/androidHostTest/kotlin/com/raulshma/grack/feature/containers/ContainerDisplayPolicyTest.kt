package com.raulshma.grack.feature.containers

import com.raulshma.grack.core.model.ContainerInfo
import com.raulshma.grack.core.model.ContainerState
import org.junit.Assert.assertEquals
import org.junit.Test

class ContainerDisplayPolicyTest {
    private fun container(
        id: String,
        name: String = id,
        image: String = "image:$id",
        state: ContainerState = ContainerState.RUNNING,
        project: String? = null,
    ) = ContainerInfo(
        id = id,
        shortId = id.take(8),
        name = name,
        image = image,
        state = state,
        composeProject = project,
    )

    private val sample = listOf(
        container("c1", name = "zeta", image = "repo/a:1", state = ContainerState.EXITED),
        container("c2", name = "Alpha", image = "repo/z:2", state = ContainerState.RUNNING),
        container("c3", name = "alpha", image = "repo/a:0", state = ContainerState.UNKNOWN),
        container("c4", name = "web", image = "repo/z:1", state = ContainerState.RESTARTING),
    )

    @Test
    fun nameSortIsCaseInsensitiveWithStableIdTiebreak() {
        val names = filterAndSortContainers(sample, "", ContainerFilter.ALL, ContainerSortOption.NAME)
            .map { it.id }
        assertEquals(listOf("c2", "c3", "c4", "c1"), names)
    }

    @Test
    fun stateSortPutsRunningFirstAndUnknownLast() {
        val ids = filterAndSortContainers(sample, "", ContainerFilter.ALL, ContainerSortOption.STATE)
            .map { it.id }
        assertEquals(listOf("c2", "c4", "c1", "c3"), ids)
    }

    @Test
    fun imageSortGroupsByRepositoryThenName() {
        val ids = filterAndSortContainers(sample, "", ContainerFilter.ALL, ContainerSortOption.IMAGE)
            .map { it.id }
        assertEquals(listOf("c3", "c1", "c4", "c2"), ids)
    }

    @Test
    fun searchAndStateFilterCombineWithAndAndKeepTheChosenOrder() {
        val withProject = sample + container("c5", name = "api", state = ContainerState.RUNNING, project = "stack-prod")
        val ids = filterAndSortContainers(
            containers = withProject,
            query = "stack",
            filter = ContainerFilter.RUNNING,
            sort = ContainerSortOption.NAME,
        ).map { it.id }
        assertEquals(listOf("c5"), ids)

        val stopped = filterAndSortContainers(
            containers = withProject,
            query = "",
            filter = ContainerFilter.STOPPED,
            sort = ContainerSortOption.STATE,
        ).map { it.id }
        // STOPPED means "not running", so a restarting container stays in scope.
        assertEquals(listOf("c4", "c1", "c3"), stopped)
    }
}
