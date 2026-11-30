package com.raulshma.grack.core.ssh

import kotlin.test.Test
import kotlin.test.assertEquals

/** Terminal and Settings must resolve the same placeholders in the same order. */
class RunbookVariablesTest {

    @Test
    fun extractsDistinctVariablesInTemplateOrder() {
        assertEquals(
            listOf("service", "port", "env"),
            extractRunbookVariables("systemctl {{service}} --port {{port}} # {{service}} {{env}}"),
        )
        assertEquals(emptyList<String>(), extractRunbookVariables("uptime"))
    }

    @Test
    fun substitutesOnlySuppliedValuesAndReportsTheRest() {
        val template = "systemctl {{service}} --port {{port}}"
        val values = mapOf("service" to "sshd")
        assertEquals("systemctl sshd --port {{port}}", substituteRunbookVariables(template, values))
        assertEquals(listOf("port"), missingRunbookVariables(template, values))
        assertEquals(emptyList<String>(), missingRunbookVariables(template, values + ("port" to "22")))
    }

    @Test
    fun valuesCannotInjectNewPlaceholders() {
        val template = "echo {{name}}"
        val resolved = substituteRunbookVariables(template, mapOf("name" to "{{other}}"))
        // Deliberately literal: no recursive expansion, so a value cannot change the command later.
        assertEquals("echo {{other}}", resolved)
        assertEquals(listOf("other"), missingRunbookVariables(template, mapOf("name" to "{{other}}")))
    }
}
