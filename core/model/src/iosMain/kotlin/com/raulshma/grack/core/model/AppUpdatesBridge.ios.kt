package com.raulshma.grack.core.model

actual val appUpdatesSupported: Boolean get() = false

actual fun openAppUpdates(action: AppUpdateAction): Unit = Unit
