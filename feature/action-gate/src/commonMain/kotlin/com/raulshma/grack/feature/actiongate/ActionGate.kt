package com.raulshma.grack.feature.actiongate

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
    data class Cancelled(val request: PendingActionConfirmation, val reason: String) : GateEffect
    data class Authenticating(val active: Boolean) : GateEffect
}

/** The one decision rule for every destructive intent: safe mode, execute, dialog or biometrics. */
enum class GateDecision { SAFE_MODE, EXECUTE, CONFIRM_DIALOG, BIOMETRIC }

fun decideGate(prefs: UserPreferences, destructive: Boolean): GateDecision = when {
    prefs.safeReadOnlyMode -> GateDecision.SAFE_MODE
    !requiresConfirmation(actionIsDestructive = destructive, prefs = prefs) -> GateDecision.EXECUTE
    prefs.destructiveConfirmation == ConfirmationLevel.BIOMETRIC -> GateDecision.BIOMETRIC
    else -> GateDecision.CONFIRM_DIALOG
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
        if (decideGate(prefs, destructive) == GateDecision.SAFE_MODE) {
            block(request, "Safe Read-Only Mode is active")
            return
        }
        if (pending != null || biometricJob?.isActive == true) return
        when (decideGate(prefs, destructive)) {
            GateDecision.EXECUTE -> executeConfirmed(request)
            GateDecision.BIOMETRIC -> authenticateConfirmation(request)
            GateDecision.CONFIRM_DIALOG -> {
                pending = request
                onEffect(GateEffect.Stage(request))
            }
            GateDecision.SAFE_MODE -> Unit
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

    fun dispose() {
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
                    block(request, "Biometric confirmation cancelled")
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
