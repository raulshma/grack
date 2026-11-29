package com.raulshma.grack.widget

import android.app.Application
import android.content.Context
import androidx.glance.appwidget.AppWidgetId
import com.raulshma.grack.core.model.Server
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WidgetTargetsTest {
    private lateinit var context: Context
    private lateinit var store: WidgetTargetStore

    private val first = Server(id = "node-a", name = "Alpha", primaryHost = "alpha.local", macAddress = "AA:BB:CC:DD:EE:FF")
    private val second = Server(id = "node-b", name = "Beta", primaryHost = "beta.local")

    @BeforeTest
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("glassrack_widget_targets", Context.MODE_PRIVATE).edit().clear().commit()
        store = WidgetTargetStore(context)
    }

    @AfterTest
    fun tearDown() {
        context.getSharedPreferences("glassrack_widget_targets", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `targets are per widget instance and per node widget kind`() {
        val firstWidget = AppWidgetId(11)
        val secondWidget = AppWidgetId(12)
        store.select(WidgetKind.SERVER_TELEMETRY, firstWidget, first.id)
        store.select(WidgetKind.CONTAINER_CONTROL, firstWidget, second.id)
        store.select(WidgetKind.SERVER_TELEMETRY, secondWidget, second.id)

        assertEquals(first.id, store.selectedServerId(WidgetKind.SERVER_TELEMETRY, firstWidget))
        assertEquals(second.id, store.selectedServerId(WidgetKind.CONTAINER_CONTROL, firstWidget))
        assertEquals(second.id, store.selectedServerId(WidgetKind.SERVER_TELEMETRY, secondWidget))
    }

    @Test
    fun `unconfigured and deleted targets never fall back to first node`() {
        val widget = AppWidgetId(20)
        val unconfigured = WidgetTargetResolver.resolve(WidgetKind.ACTION_STRIP, null, listOf(first, second))
        assertTrue(unconfigured.needsConfiguration)
        assertNull(unconfigured.server)

        store.select(WidgetKind.ACTION_STRIP, widget, "deleted-node")
        val missing = WidgetTargetResolver.resolve(
            WidgetKind.ACTION_STRIP,
            store.selectedServerId(WidgetKind.ACTION_STRIP, widget),
            listOf(first, second),
        )
        assertTrue(missing.isMissing)
        assertNull(missing.server)
    }

    @Test
    fun `cluster pulse ignores node configuration and wol requires an explicit mac`() {
        val cluster = WidgetTargetResolver.resolve(WidgetKind.CLUSTER_PULSE, first.id, listOf(first, second))
        assertFalse(cluster.needsConfiguration)
        assertFalse(cluster.isMissing)
        assertNull(cluster.server)
        assertNull(store.selectedServerId(WidgetKind.CLUSTER_PULSE, AppWidgetId(30)))
        assertFailsWith<IllegalStateException> {
            store.select(WidgetKind.CLUSTER_PULSE, AppWidgetId(30), first.id)
        }
        assertEquals(listOf(first), WidgetTargetResolver.wolTargets(listOf(first, second)))
    }

    @Test
    fun `freshness distinguishes no cache retained data and stale data`() {
        val now = 2_000_000_000_000L
        val missing = WidgetFreshnessResolver.resolve(null, now)
        assertEquals("No cache", missing.statusLabel)
        assertFalse(missing.isStale)

        val fresh = WidgetFreshnessResolver.resolve(now - 60_000L, now)
        assertEquals("Updated 1m ago", fresh.statusLabel)
        assertFalse(fresh.isStale)

        val stale = WidgetFreshnessResolver.resolve(now - 20 * 60_000L, now)
        assertEquals("Stale · Updated 20m ago", stale.statusLabel)
        assertTrue(stale.isStale)

        val intervalAdjusted = WidgetFreshnessResolver.resolve(now - 20 * 60_000L, now, pollIntervalSec = 20 * 60)
        assertTrue(intervalAdjusted.isStale)
    }

    @Test
    fun `deleting widget clears only its own target`() {
        val widget = AppWidgetId(40)
        store.select(WidgetKind.SERVER_TELEMETRY, widget, first.id)
        store.clear(WidgetKind.SERVER_TELEMETRY, widget)
        assertNull(store.selectedServerId(WidgetKind.SERVER_TELEMETRY, widget))
    }
}
