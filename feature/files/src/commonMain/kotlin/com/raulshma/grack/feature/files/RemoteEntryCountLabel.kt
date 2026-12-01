package com.raulshma.grack.feature.files

/** The explorer count names one entry or many; a negative count is never shown as a real value. */
internal fun remoteEntryCountLabel(count: Int): String = when {
    count < 0 -> "unknown entries"
    count == 1 -> "1 entry"
    else -> "$count entries"
}
