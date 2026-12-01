package com.raulshma.grack.feature.containers

import com.raulshma.grack.core.model.ContainerImageInfo
import com.raulshma.grack.core.model.ContainerInfo
import com.raulshma.grack.core.model.ContainerState

/** Every implemented filter must be reachable from the pill group. */
fun visibleContainerFilters(): List<ContainerFilter> = ContainerFilter.entries.toList()

/**
 * One-line header breakdown using the very same states as the STOPPED pill: "not running"
 * covers exited, dead and transitional/unknown states alike, so the count and the filter
 * can never appear to disagree.
 */
fun containerStateSummary(containers: List<ContainerInfo>): String {
    if (containers.isEmpty()) return "No containers"
    val running = containers.count { it.state == ContainerState.RUNNING }
    val notRunning = containers.size - running
    return buildList {
        if (running > 0) add("$running running")
        if (notRunning > 0) add("$notRunning not running")
    }.joinToString(" · ")
}

/** Every implemented sort is offered in the pane's pill group. */
fun visibleContainerSortOptions(): List<ContainerSortOption> = ContainerSortOption.entries.toList()

/** Pasted queries are normalized once for containers, stacks and images alike. */
internal fun normalizeContainerQuery(raw: String): String = raw.trim().lowercase()

/** Images follow the same search field as containers, matched across every identifier. */
fun filterImages(images: List<ContainerImageInfo>, query: String): List<ContainerImageInfo> {
    val needle = normalizeContainerQuery(query)
    if (needle.isEmpty()) return images
    return images.filter { image ->
        image.repoTag.lowercase().contains(needle) ||
            image.repository.lowercase().contains(needle) ||
            image.tag.lowercase().contains(needle) ||
            image.id.lowercase().contains(needle) ||
            image.digest.lowercase().contains(needle)
    }
}

/** Presentation-only order for the container list. Stored state and the runtime are untouched. */
enum class ContainerSortOption(val label: String) {
    NAME("Name"),
    STATE("State"),
    IMAGE("Image"),
}

/**
 * A running container first, unknown state last; the middle ranks follow the lifecycle order
 * so a restarting container is not buried under stopped ones.
 */
internal fun containerStateRank(state: ContainerState): Int = when (state) {
    ContainerState.RUNNING -> 0
    ContainerState.RESTARTING -> 1
    ContainerState.TRANSITIONING -> 2
    ContainerState.PAUSED -> 3
    ContainerState.CREATED -> 4
    ContainerState.EXITED -> 5
    ContainerState.DEAD -> 6
    ContainerState.UNKNOWN -> 7
}

/**
 * One display rule shared by Compose stacks and standalone containers: AND the text search
 * with the state filter, then apply the chosen order with a stable name/id tiebreak so a
 * telemetry refresh cannot shuffle equal rows.
 */
fun filterAndSortContainers(
    containers: List<ContainerInfo>,
    query: String,
    filter: ContainerFilter,
    sort: ContainerSortOption = ContainerSortOption.NAME,
): List<ContainerInfo> {
    val needle = normalizeContainerQuery(query)
    val matching = containers.filter { container ->
        val textMatch = needle.isEmpty() ||
            container.name.lowercase().contains(needle) ||
            container.image.lowercase().contains(needle) ||
            container.id.lowercase().contains(needle) ||
            container.shortId.lowercase().contains(needle) ||
            container.composeProject?.lowercase()?.contains(needle) == true
        val stateMatch = when (filter) {
            ContainerFilter.ALL, ContainerFilter.STACKS_ONLY -> true
            ContainerFilter.RUNNING -> container.state == ContainerState.RUNNING
            ContainerFilter.STOPPED -> container.state != ContainerState.RUNNING
        }
        textMatch && stateMatch
    }
    return when (sort) {
        ContainerSortOption.NAME -> matching.sortedWith(
            compareBy<ContainerInfo, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id },
        )
        ContainerSortOption.STATE -> matching.sortedWith(
            compareBy<ContainerInfo> { containerStateRank(it.state) }
                .thenBy<ContainerInfo, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
                .thenBy { it.id },
        )
        ContainerSortOption.IMAGE -> matching.sortedWith(
            compareBy<ContainerInfo, String>(String.CASE_INSENSITIVE_ORDER) { it.image }
                .thenBy<ContainerInfo, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
                .thenBy { it.id },
        )
    }
}
