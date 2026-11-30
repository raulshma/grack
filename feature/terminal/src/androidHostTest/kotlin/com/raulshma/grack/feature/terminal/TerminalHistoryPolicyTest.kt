package com.raulshma.grack.feature.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalHistoryPolicyTest {
    private val history = listOf("docker ps", "systemctl restart nginx", "docker logs web", "docker ps")

    @Test
    fun blankQueryShowsMostRecentFirstWithoutDroppingDuplicates() {
        assertEquals(
            listOf("docker ps", "docker logs web", "systemctl restart nginx", "docker ps"),
            filterCommandHistory(history, ""),
        )
    }

    @Test
    fun searchIsCaseInsensitiveRecentFirstAndLeavesHistoryUntouched() {
        assertEquals(
            listOf("docker ps", "docker logs web", "docker ps"),
            filterCommandHistory(history, "DOCKER"),
        )
        assertEquals(listOf("systemctl restart nginx"), filterCommandHistory(history, "NGINX"))
        assertEquals(emptyList<String>(), filterCommandHistory(history, "does-not-exist"))
        assertEquals(
            listOf("docker ps", "systemctl restart nginx", "docker logs web", "docker ps"),
            history,
        )
    }
}
