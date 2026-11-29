package com.raulshma.grack.feature.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raulshma.grack.core.model.AppUpdateAction
import com.raulshma.grack.core.model.AppUpdatesBridge
import com.raulshma.grack.core.model.appUpdatesSupported
import com.raulshma.grack.core.model.openAppUpdates
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The shared Settings entry point depends on this bridge, not on any Kairn type. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class AppUpdatesBridgeTest {
    @AfterTest
    fun clearBridge() {
        AppUpdatesBridge.actionHandler = null
        AppUpdatesBridge.versionName = null
        AppUpdatesBridge.versionCode = 0L
    }

    @Test
    fun `android host reports app updates as supported`() {
        assertTrue(appUpdatesSupported)
    }

    @Test
    fun `shared UI action reaches the registered host handler`() {
        var received: AppUpdateAction? = null
        AppUpdatesBridge.actionHandler = { received = it }

        openAppUpdates(AppUpdateAction.CHECK_FOR_UPDATES)

        assertEquals(AppUpdateAction.CHECK_FOR_UPDATES, received)
    }

    @Test
    fun `unbound bridge is a safe no-op`() {
        openAppUpdates(AppUpdateAction.WHATS_NEW)
        openAppUpdates(AppUpdateAction.VIEW_RELEASES)
    }
}
