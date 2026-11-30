package com.raulshma.grack.feature.files

/** A transfer receipt with a blank stored outcome must never read as a completed transfer. */
internal fun transferOutcomeLabel(raw: String?): String =
    raw?.trim()?.lowercase()?.replace('_', ' ')?.takeIf(String::isNotBlank) ?: "unknown outcome"
