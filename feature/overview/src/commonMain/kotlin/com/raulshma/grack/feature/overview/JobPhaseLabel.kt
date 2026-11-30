package com.raulshma.grack.feature.overview

/** A job phase shown in the sheet never renders as an empty label or a raw enum token. */
internal fun jobPhaseLabel(raw: String?): String =
    raw?.trim()?.lowercase()?.replace('_', ' ')?.takeIf(String::isNotBlank) ?: "unknown phase"
