package com.raulshma.grack.feature.servers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import platform.Foundation.NSNotificationCenter

@Composable
actual fun ObserveAppBackground(onBackground: () -> Unit) {
    val current = rememberUpdatedState(onBackground)
    DisposableEffect(Unit) {
        val center = NSNotificationCenter.defaultCenter()
        val observer = center.addObserverForName(
            "UIApplicationDidEnterBackgroundNotification",
            null,
            null,
        ) { _ -> current.value() }
        onDispose { center.removeObserver(observer) }
    }
}
