package com.raulshma.grack.core.model

actual val appUpdatesSupported: Boolean get() = true

actual fun openAppUpdates(action: AppUpdateAction) {
    AppUpdatesBridge.actionHandler?.invoke(action)
}
