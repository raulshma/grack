package com.raulshma.grack.feature.settings

/** An absent schedule is stated as unscheduled, not as an empty row. */
internal fun scheduleLabel(raw: String?): String =
    raw?.trim()?.takeIf(String::isNotBlank) ?: "Unscheduled"
