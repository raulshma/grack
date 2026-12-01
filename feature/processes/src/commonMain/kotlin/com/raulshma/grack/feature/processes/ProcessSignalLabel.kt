package com.raulshma.grack.feature.processes

/** A signal name shown in a confirmation has one canonical, non-empty form. */
internal fun processSignalLabel(raw: String?): String =
    raw?.trim()?.uppercase()?.takeIf(String::isNotBlank) ?: "UNKNOWN SIGNAL"
