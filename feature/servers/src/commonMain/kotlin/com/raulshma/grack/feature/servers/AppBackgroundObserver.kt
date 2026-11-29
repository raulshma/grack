package com.raulshma.grack.feature.servers

import androidx.compose.runtime.Composable

/**
 * Runs [onBackground] when the app leaves the foreground. Lifecycle owners are platform APIs;
 * the shared editor uses this seam so no Android-only type reaches commonMain.
 */
@Composable
expect fun ObserveAppBackground(onBackground: () -> Unit)
