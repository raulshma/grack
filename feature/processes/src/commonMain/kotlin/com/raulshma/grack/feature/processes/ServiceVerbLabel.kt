package com.raulshma.grack.feature.processes

/** A service verb shown in a confirmation is normalized exactly once. */
internal fun serviceVerbLabel(raw: String?): String =
    raw?.trim()?.lowercase()?.takeIf(String::isNotBlank) ?: "unknown action"
