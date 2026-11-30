package com.raulshma.grack.core.ssh

/**
 * Shared `{{variable}}` contract for Terminal snippets and Settings runbooks. Keys are
 * alphanumeric/underscore, de-duplicated and kept in template order so both surfaces show
 * the same prompts in the same order.
 */
private val RUNBOOK_VARIABLE_REGEX = Regex("""\{\{([a-zA-Z0-9_]+)\}\}""")

fun extractRunbookVariables(commandTemplate: String): List<String> =
    RUNBOOK_VARIABLE_REGEX.findAll(commandTemplate)
        .map { it.groupValues[1] }
        .distinct()
        .toList()

/** Substitutes only supplied keys; unresolved placeholders remain visible for the preview. */
fun substituteRunbookVariables(commandTemplate: String, values: Map<String, String>): String {
    var resolved = commandTemplate
    values.forEach { (key, value) -> resolved = resolved.replace("{{$key}}", value) }
    return resolved
}

/** Variables that are still unresolved after substitution — never silently dropped. */
fun missingRunbookVariables(commandTemplate: String, values: Map<String, String>): List<String> =
    extractRunbookVariables(substituteRunbookVariables(commandTemplate, values))
