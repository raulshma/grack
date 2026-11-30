package com.raulshma.grack.feature.actiongate

import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.model.UserPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ActionGateTest {
    private val server = Server(id = "srv-1", name = "node1", primaryHost = "10.0.0.1")

    private fun request(
        title: String = "Stop web",
        onExecute: suspend () -> Unit = {},
    ) = PendingActionConfirmation(
        server = server,
        category = AuditCategory.CONTAINER,
        actionTitle = title,
        command = "docker stop web",
        dialogTitle = "$title?",
        dialogDescription = "description",
        execute = onExecute,
    )

    private class Biometrics(
        private val available: Boolean = true,
        private val approved: Boolean = true,
        private val throwCancel: Boolean = false,
    ) : ActionGate.BiometricAdapter {
        var authenticateCalls = 0
            private set

        override fun canAuthenticate(): Boolean = available

        override suspend fun authenticate(title: String, subtitle: String): Boolean {
            authenticateCalls++
            if (throwCancel) throw CancellationException("cancelled by user")
            return approved
        }
    }

    @Test
    fun safeReadOnlyRefusalWritesOneEntryAndNeverExecutes() = runTest {
        val effects = mutableListOf<GateEffect>()
        val refusals = mutableListOf<String>()
        var executed = false
        val gate = ActionGate(
            scope = this,
            preferences = { UserPreferences(safeReadOnlyMode = true) },
            biometrics = Biometrics(),
            onEffect = { effects += it },
            recordRefusal = { _, reason -> refusals += reason },
        )

        gate.submit(request(onExecute = { executed = true }), destructive = true)
        runCurrent()

        assertEquals(listOf("Safe Read-Only Mode is active"), refusals)
        assertEquals(1, effects.count { it is GateEffect.Blocked })
        assertFalse(executed)
    }

    @Test
    fun unavailableBiometricsFailClosedWithoutStagingADialog() = runTest {
        val effects = mutableListOf<GateEffect>()
        val refusals = mutableListOf<String>()
        var executed = false
        val gate = ActionGate(
            scope = this,
            preferences = { UserPreferences(destructiveConfirmation = ConfirmationLevel.BIOMETRIC) },
            biometrics = BiometricAdapterWhichThrowsOnAvailability(),
            onEffect = { effects += it },
            recordRefusal = { _, reason -> refusals += reason },
        )

        gate.submit(request(onExecute = { executed = true }), destructive = true)
        runCurrent()

        assertEquals(listOf("Biometric confirmation is unavailable on this device"), refusals)
        assertEquals(0, effects.count { it is GateEffect.Stage })
        assertFalse(executed)
    }

    private class BiometricAdapterWhichThrowsOnAvailability : ActionGate.BiometricAdapter {
        override fun canAuthenticate(): Boolean = throw IllegalStateException("no hardware")
        override suspend fun authenticate(title: String, subtitle: String): Boolean = true
    }

    @Test
    fun rejectedBiometricsWriteExactlyOneBlockedEntry() = runTest {
        val effects = mutableListOf<GateEffect>()
        val refusals = mutableListOf<String>()
        val biometrics = Biometrics(approved = false)
        val gate = ActionGate(
            scope = this,
            preferences = { UserPreferences(destructiveConfirmation = ConfirmationLevel.BIOMETRIC) },
            biometrics = biometrics,
            onEffect = { effects += it },
            recordRefusal = { _, reason -> refusals += reason },
        )

        gate.submit(request(), destructive = true)
        runCurrent()

        assertEquals(1, biometrics.authenticateCalls)
        assertEquals(listOf("Biometric confirmation cancelled"), refusals)
        assertEquals(1, effects.count { it is GateEffect.Blocked })
    }

    @Test
    fun cancelledBiometricsWriteOneBlockedEntryUnderCancellation() = runTest {
        val effects = mutableListOf<GateEffect>()
        val refusals = mutableListOf<String>()
        val scope = CoroutineScope(
            UnconfinedTestDispatcher() + CoroutineExceptionHandler { _, _ -> },
        )
        val gate = ActionGate(
            scope = scope,
            preferences = { UserPreferences(destructiveConfirmation = ConfirmationLevel.BIOMETRIC) },
            biometrics = Biometrics(throwCancel = true),
            onEffect = { effects += it },
            recordRefusal = { _, reason -> refusals += reason },
        )

        gate.submit(request(), destructive = true)

        assertEquals(listOf("Biometric confirmation cancelled"), refusals)
        assertEquals(1, effects.count { it is GateEffect.Cancelled })
        gate.dispose()
    }

    @Test
    fun secondSubmitWhilePendingIsAuditedInsteadOfSilentlyDropped() = runTest {
        val effects = mutableListOf<GateEffect>()
        val refusals = mutableListOf<String>()
        val gate = ActionGate(
            scope = this,
            preferences = { UserPreferences() },
            biometrics = Biometrics(),
            onEffect = { effects += it },
            recordRefusal = { _, reason -> refusals += reason },
        )

        gate.submit(request("Stop web"), destructive = true)
        gate.submit(request("Stop db"), destructive = true)
        runCurrent()

        assertEquals(1, effects.count { it is GateEffect.Stage })
        assertEquals(0, effects.count { it is GateEffect.Blocked })
        assertEquals(1, effects.count { it is GateEffect.BusyRefusal })
        assertEquals(listOf("Another destructive action is already awaiting confirmation"), refusals)
        // The first intent is still the staged one; the refusal did not clear it.
        val staged = effects.filterIsInstance<GateEffect.Stage>().single().request
        assertEquals("Stop web", staged.actionTitle)
        gate.dispose()
    }

    @Test
    fun busyGateReasonNamesTheBlockingState() {
        assertEquals(null, busyGateReason(pending = false, authenticating = false))
        assertEquals(
            "Another destructive action is already awaiting confirmation",
            busyGateReason(pending = true, authenticating = false),
        )
        assertEquals(
            "Biometric confirmation is already in progress",
            busyGateReason(pending = false, authenticating = true),
        )
        // A staged dialog is the more specific state when both flags are set.
        assertEquals(
            "Another destructive action is already awaiting confirmation",
            busyGateReason(pending = true, authenticating = true),
        )
    }
}
