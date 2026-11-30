package com.raulshma.grack.feature.terminal

import com.raulshma.grack.core.ssh.extractRunbookVariables
import com.raulshma.grack.core.ssh.substituteRunbookVariables

/** Settings and Terminal must reject the same literally typed placeholder text. */
private val PLACEHOLDER_VALUE = Regex("\\{\\{[^}]+\\}\\}")

/** Live input status for the snippet variable dialog, shared by the sheet and the VM. */
data class SnippetInputStatus(
    val missing: List<String>,
    val resolvedCommand: String,
    val canRun: Boolean,
)

/**
 * Blank values are not substitutions: sending `{{token}}` to a PTY executes a different
 * command than the preview promised. Execute is gated on every placeholder being filled.
 */
fun evaluateSnippetInputs(commandTemplate: String, values: Map<String, String>): SnippetInputStatus {
    val filled = values.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }
    val missing = extractRunbookVariables(commandTemplate)
        .distinct()
        .filter { name ->
            val value = filled[name]
            value.isNullOrBlank() || PLACEHOLDER_VALUE.containsMatchIn(value)
        }
    return SnippetInputStatus(
        missing = missing,
        resolvedCommand = substituteRunbookVariables(commandTemplate, filled),
        canRun = missing.isEmpty(),
    )
}

/**
 * The dialog never previews a command it will refuse to send: unresolved placeholders are
 * replaced by a prompt to fill them rather than shown as if they would be substituted.
 */
fun previewCommandForDisplay(status: SnippetInputStatus): String = if (status.canRun) {
    status.resolvedCommand
} else {
    "Fill ${status.missing.joinToString(", ")} to preview the command"
}
