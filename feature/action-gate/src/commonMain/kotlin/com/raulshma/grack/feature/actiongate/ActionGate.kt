package com.raulshma.grack.feature.actiongate

import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.ConfirmationLevel
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.requiresConfirmation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The single gated-action implementation. Every **Destructive action** — Containers, Processes,
 * update applies, widget taps — crosses this interface, so a refusal is decided and audited
 * in one place.
 *
 * The gate owns the pending action, the cancellable biometric job and refusal bookkeeping.
 * Callers are thin adapters: they render [GateEffect]s into their own UI state and supply the
 * biometric and audit adapters rather than constructing them.
 */
sealed interface GateEffect {
    data class Stage(val request: PendingActionConfirmation) : GateEffect
    data class Execute(val request: PendingActionConfirmation) : GateEffect
    data class Blocked(val request: PendingActionConfirmation, val reason: String) : GateEffect
    /**
     * A second intent arrived while one was staged or authenticating. Unlike [Blocked] this
     * must not clear the visible confirmation: the first intent is still awaiting approval.
     */
    data class BusyRefusal(val request: PendingActionConfirmation, val reason: String) : GateEffect
    data class Cancelled(val request: PendingActionConfirmation, val reason: String) : GateEffect
    data class Authenticating(val active: Boolean) : GateEffect
}

/**
 * Every refusal is visible to the operator, but only a refusal of the *staged* intent may
 * clear its confirmation. A BusyRefusal belongs to a second intent: clearing the staged
 * dialog would strand the first request with no way to approve it.
 */
val GateEffect.isRefusal: Boolean
    get() = when (this) {
        is GateEffect.Blocked, is GateEffect.BusyRefusal, is GateEffect.Cancelled -> true
        else -> false
    }

val GateEffect.clearsStagedConfirmation: Boolean
    get() = when (this) {
        is GateEffect.Blocked, is GateEffect.Cancelled -> true
        else -> false
    }

/**
 * The ledger outcome an adapter should record for a refusal. `Execute` is deliberately not
 * SUCCESS: it only means the intent was dispatched, and the operation's real exit code is
 * reported by the operation itself.
 */
fun GateEffect.auditOutcome(): AuditOutcome? = when (this) {
    is GateEffect.Blocked, is GateEffect.BusyRefusal -> AuditOutcome.BLOCKED
    is GateEffect.Cancelled -> AuditOutcome.CANCELLED
    else -> null
}

/** The one decision rule for every destructive intent: safe mode, execute, dialog or biometrics. */
enum class GateDecision { SAFE_MODE, EXECUTE, CONFIRM_DIALOG, BIOMETRIC }

fun decideGate(prefs: UserPreferences, destructive: Boolean): GateDecision = when {
    prefs.safeReadOnlyMode -> GateDecision.SAFE_MODE
    !requiresConfirmation(actionIsDestructive = destructive, prefs = prefs) -> GateDecision.EXECUTE
    prefs.destructiveConfirmation == ConfirmationLevel.BIOMETRIC -> GateDecision.BIOMETRIC
    else -> GateDecision.CONFIRM_DIALOG
}

/**
 * Why a newly submitted intent cannot be staged because the gate is still busy. A second
 * tap is a real refusal, not a no-op: it must reach the UI and the ledger so the operator
 * can see that the request was dropped rather than quietly queued or executed later.
 */
fun busyGateReason(pending: Boolean, authenticating: Boolean): String? = when {
    pending -> "Another destructive action is already awaiting confirmation"
    authenticating -> "Biometric confirmation is already in progress"
    else -> null
}

/**
 * The one decision for a newly submitted intent. Busy is checked *before* safe mode: a
 * second tap while a dialog is open is a refusal of that tap, and emitting `Blocked` for it
 * would let an adapter clear the still-staged first confirmation and strand it forever.
 */
enum class GateSubmission { SAFE_MODE, BUSY, EXECUTE, BIOMETRIC, CONFIRM_DIALOG }

internal fun gateSubmission(
    prefs: UserPreferences,
    destructive: Boolean,
    pending: Boolean,
    authenticating: Boolean,
): GateSubmission = if (busyGateReason(pending, authenticating) != null) {
    GateSubmission.BUSY
} else when (decideGate(prefs, destructive)) {
    GateDecision.SAFE_MODE -> GateSubmission.SAFE_MODE
    GateDecision.EXECUTE -> GateSubmission.EXECUTE
    GateDecision.BIOMETRIC -> GateSubmission.BIOMETRIC
    GateDecision.CONFIRM_DIALOG -> GateSubmission.CONFIRM_DIALOG
}

class ActionGate(
    private val scope: CoroutineScope,
    private val preferences: () -> UserPreferences,
    private val biometrics: BiometricAdapter,
    private val onEffect: (GateEffect) -> Unit,
    private val recordRefusal: suspend (PendingActionConfirmation, String) -> Unit,
) {
    interface BiometricAdapter {
        fun canAuthenticate(): Boolean
        suspend fun authenticate(title: String, subtitle: String): Boolean
    }

    private var pending: PendingActionConfirmation? = null
    private var biometricJob: Job? = null

    fun submit(request: PendingActionConfirmation, destructive: Boolean) {
        val prefs = preferences()
        when (gateSubmission(prefs, destructive, pending != null, biometricJob?.isActive == true)) {
            GateSubmission.BUSY -> {
                val reason = busyGateReason(pending != null, biometricJob?.isActive == true)
                    ?: "Another destructive action is already in progress"
                onEffect(GateEffect.BusyRefusal(request, reason))
                scope.launch {
                    // The refusal is a fact even though the first intent stays staged.
                    withContext(NonCancellable) { recordRefusal(request, reason) }
                }
            }
            GateSubmission.SAFE_MODE -> block(request, "Safe Read-Only Mode is active")
            GateSubmission.EXECUTE -> executeConfirmed(request)
            GateSubmission.BIOMETRIC -> authenticateConfirmation(request)
            GateSubmission.CONFIRM_DIALOG -> {
                pending = request
                onEffect(GateEffect.Stage(request))
            }
        }
    }

    fun confirm() {
        val request = pending ?: return
        pending = null
        executeConfirmed(request)
    }

    fun dismiss() {
        val request = pending ?: return
        pending = null
        cancelEffect(request, "Destructive confirmation dismissed")
    }

    /** Called when the screen leaves composition; a visible confirmation is never left silently pending. */
    fun cancel() {
        val request = pending
        pending = null
        request?.let {
            cancelEffect(it, "Confirmation screen closed before approval")
        }
        biometricJob?.takeIf { it.isActive }?.cancel()
    }

    /**
     * Clearing the owner must not silently swallow a live confirmation: [cancel] records the
     * refusal and clears any staged dialog first, then a running biometric job's own
     * cancellation path records its refusal and emits `Authenticating(false)`.
     */
    fun dispose() {
        cancel()
        biometricJob?.cancel()
        biometricJob = null
        pending = null
    }

    private fun executeConfirmed(request: PendingActionConfirmation) {
        scope.launch {
            if (preferences().safeReadOnlyMode) {
                block(request, "Safe Read-Only Mode was enabled before execution")
                return@launch
            }
            onEffect(GateEffect.Execute(request))
        }
    }

    private fun authenticateConfirmation(request: PendingActionConfirmation) {
        val available = try {
            biometrics.canAuthenticate()
        } catch (_: Throwable) {
            false
        }
        if (!available) {
            block(request, "Biometric confirmation is unavailable on this device")
            return
        }
        onEffect(GateEffect.Authenticating(true))
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                val approved = biometrics.authenticate(
                    request.actionTitle,
                    "Confirm operation on ${request.server.name}",
                )
                if (approved) {
                    executeConfirmed(request)
                } else {
                    // The operator declined the prompt; that is a cancellation everywhere
                    // else in the app, not a BLOCKED policy refusal.
                    cancelEffect(request, "Biometric confirmation cancelled")
                }
            } catch (cancel: CancellationException) {
                withContext(NonCancellable) {
                    recordRefusal(request, "Biometric confirmation cancelled")
                }
                onEffect(GateEffect.Cancelled(request, "Biometric confirmation cancelled"))
                throw cancel
            } catch (_: Throwable) {
                block(request, "Biometric confirmation failed")
            } finally {
                if (biometricJob === currentJob) biometricJob = null
                onEffect(GateEffect.Authenticating(false))
            }
        }
        biometricJob = job
        job.start()
    }

    private fun block(request: PendingActionConfirmation, reason: String) {
        onEffect(GateEffect.Blocked(request, reason))
        scope.launch {
            // A refusal is already a fact; clearing the screen must not drop its audit entry.
            withContext(NonCancellable) { recordRefusal(request, reason) }
        }
    }

    private fun cancelEffect(request: PendingActionConfirmation, reason: String) {
        onEffect(GateEffect.Cancelled(request, reason))
        scope.launch {
            withContext(NonCancellable) { recordRefusal(request, reason) }
        }
    }
}
