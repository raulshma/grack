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
    fun decliningBiometricsIsACancellationNotAPolicyBlock() = runTest {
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
        assertEquals(0, effects.count { it is GateEffect.Blocked })
        assertEquals(1, effects.count { it is GateEffect.Cancelled })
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
    fun aSecondSubmitWhileAConfirmationIsStagedIsBusyEvenInSafeMode() = runTest {
        val effects = mutableListOf<GateEffect>()
        val refusals = mutableListOf<String>()
        var prefs = UserPreferences()
        val gate = ActionGate(
            scope = this,
            preferences = { prefs },
            biometrics = Biometrics(),
            onEffect = { effects += it },
            recordRefusal = { _, reason -> refusals += reason },
        )

        gate.submit(request("Stop web"), destructive = true)
        // Safe Read-Only Mode is switched on while the first dialog is still open.
        prefs = UserPreferences(safeReadOnlyMode = true)
        gate.submit(request("Stop db"), destructive = true)
        runCurrent()

        assertEquals(1, effects.count { it is GateEffect.Stage })
        assertEquals(1, effects.count { it is GateEffect.BusyRefusal })
        // A Blocked effect would make adapters clear the still-staged first confirmation.
        assertEquals(0, effects.count { it is GateEffect.Blocked })
        assertEquals(
            listOf("Another destructive action is already awaiting confirmation"),
            refusals,
        )
        assertEquals("Stop web", effects.filterIsInstance<GateEffect.Stage>().single().request.actionTitle)
        gate.dispose()
    }

    @Test
    fun gateSubmissionChecksBusyBeforeSafeMode() {
        val safe = UserPreferences(safeReadOnlyMode = true)
        assertEquals(GateSubmission.BUSY, gateSubmission(safe, true, pending = true, authenticating = false))
        assertEquals(GateSubmission.BUSY, gateSubmission(safe, true, pending = false, authenticating = true))
        assertEquals(GateSubmission.SAFE_MODE, gateSubmission(safe, true, pending = false, authenticating = false))
        assertEquals(
            GateSubmission.CONFIRM_DIALOG,
            gateSubmission(UserPreferences(), true, pending = false, authenticating = false),
        )
        assertEquals(
            GateSubmission.EXECUTE,
            gateSubmission(UserPreferences(), false, pending = false, authenticating = false),
        )
        assertEquals(
            GateSubmission.BIOMETRIC,
            gateSubmission(
                UserPreferences(destructiveConfirmation = ConfirmationLevel.BIOMETRIC),
                true,
                pending = false,
                authenticating = false,
            ),
        )
    }

    @Test
    fun disposeAuditsAStagedConfirmationInsteadOfSilentlyDroppingIt() = runTest {
        val effects = mutableListOf<GateEffect>()
        val refusals = mutableListOf<String>()
        val gate = ActionGate(
            scope = this,
            preferences = { UserPreferences() },
            biometrics = Biometrics(),
            onEffect = { effects += it },
            recordRefusal = { _, reason -> refusals += reason },
        )

        gate.submit(request(), destructive = true)
        gate.dispose()
        runCurrent()
        gate.dispose()
        runCurrent()

        assertEquals(1, effects.count { it is GateEffect.Cancelled })
        assertEquals(
            listOf("Confirmation screen closed before approval"),
            refusals,
        )
    }

    @Test
    fun disposeAuditsAnInFlightBiometricConfirmation() = runTest {
        val effects = mutableListOf<GateEffect>()
        val refusals = mutableListOf<String>()
        val biometrics = object : ActionGate.BiometricAdapter {
            override fun canAuthenticate(): Boolean = true
            override suspend fun authenticate(title: String, subtitle: String): Boolean {
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val gate = ActionGate(
            scope = this,
            preferences = { UserPreferences(destructiveConfirmation = ConfirmationLevel.BIOMETRIC) },
            biometrics = biometrics,
            onEffect = { effects += it },
            recordRefusal = { _, reason -> refusals += reason },
        )

        gate.submit(request(), destructive = true)
        runCurrent()
        gate.dispose()
        runCurrent()

        assertEquals(1, effects.count { it is GateEffect.Cancelled })
        assertEquals(1, effects.count { it is GateEffect.Authenticating && !it.active })
        assertEquals(listOf("Biometric confirmation cancelled"), refusals)
    }

    @Test
    fun onlyRefusalsOfTheStagedIntentClearItsConfirmation() {
        val staged = GateEffect.Stage(request())
        val executing = GateEffect.Execute(request())
        val blocked = GateEffect.Blocked(request(), "safe mode")
        val cancelled = GateEffect.Cancelled(request(), "dismissed")
        val busy = GateEffect.BusyRefusal(request(), "another action is pending")
        val authenticating = GateEffect.Authenticating(true)

        assertEquals(false, staged.isRefusal)
        assertEquals(false, executing.isRefusal)
        assertEquals(false, authenticating.isRefusal)
        assertEquals(true, blocked.isRefusal)
        assertEquals(true, cancelled.isRefusal)
        assertEquals(true, busy.isRefusal)

        assertEquals(true, blocked.clearsStagedConfirmation)
        assertEquals(true, cancelled.clearsStagedConfirmation)
        // The staged dialog belongs to the first intent, not the one that arrived too late.
        assertEquals(false, busy.clearsStagedConfirmation)
        assertEquals(false, staged.clearsStagedConfirmation)
        assertEquals(false, executing.clearsStagedConfirmation)
        assertEquals(false, authenticating.clearsStagedConfirmation)
    }

    @Test
    fun aDispatchedIntentIsNotAuditedAsACompletedSuccess() {
        assertEquals(
            com.raulshma.grack.core.model.AuditOutcome.BLOCKED,
            GateEffect.Blocked(request(), "safe mode").auditOutcome(),
        )
        assertEquals(
            com.raulshma.grack.core.model.AuditOutcome.BLOCKED,
            GateEffect.BusyRefusal(request(), "busy").auditOutcome(),
        )
        assertEquals(
            com.raulshma.grack.core.model.AuditOutcome.CANCELLED,
            GateEffect.Cancelled(request(), "dismissed").auditOutcome(),
        )
        assertEquals(null, GateEffect.Execute(request()).auditOutcome())
        assertEquals(null, GateEffect.Stage(request()).auditOutcome())
        assertEquals(null, GateEffect.Authenticating(true).auditOutcome())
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
