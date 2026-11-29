package com.raulshma.grack.core.model

/**
 * Entry points for the Android-only app self-update feature.
 *
 * Glassrack ships the same common code to Android and iOS, but Kairn's HTTP, download and
 * installer adapters have no Kotlin/Native target. Shared UI therefore asks the host platform
 * whether the feature exists and forwards user actions through this narrow bridge; iOS leaves
 * the handler unset and hides the entry point entirely.
 */
enum class AppUpdateAction {
    CHECK_FOR_UPDATES,
    WHATS_NEW,
    VIEW_RELEASES,
}

object AppUpdatesBridge {
    /** Version reported by the Android host; null when the feature is unavailable. */
    var versionName: String? = null

    /** Version code reported by the Android host; 0 when the feature is unavailable. */
    var versionCode: Long = 0L

    /** Registered by the Android host at startup. Shared UI never supplies its own handler. */
    var actionHandler: ((AppUpdateAction) -> Unit)? = null
}

/** True only on the Android host, which supplies the Kairn-backed implementation. */
expect val appUpdatesSupported: Boolean

/** Forwards a shared-UI action to the registered Android handler; a no-op on iOS. */
expect fun openAppUpdates(action: AppUpdateAction)
