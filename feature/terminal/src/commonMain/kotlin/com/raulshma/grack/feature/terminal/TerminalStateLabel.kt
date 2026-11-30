package com.raulshma.grack.feature.terminal

/** A terminal connection state shown in the tab strip has one honest fallback. */
internal fun terminalStateLabel(raw: String?): String =
    raw?.trim()?.lowercase()?.replace('_', ' ')?.takeIf(String::isNotBlank) ?: "unknown state"
