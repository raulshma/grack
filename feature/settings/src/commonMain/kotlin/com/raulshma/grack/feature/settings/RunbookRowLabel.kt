package com.raulshma.grack.feature.settings

/** A runbook row status never renders as an empty label. */
internal fun runbookRowLabel(raw: String?): String =
    raw?.trim()?.lowercase()?.replace('_', ' ')?.takeIf(String::isNotBlank) ?: "unknown status"
