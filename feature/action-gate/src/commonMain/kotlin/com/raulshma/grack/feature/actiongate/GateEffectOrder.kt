package com.raulshma.grack.feature.actiongate

/**
 * A stable display order for gate effects emitted in the same frame. The lifecycle rank keeps
 * staging/authenticating ahead of outcomes, while the action title breaks ties so repeated
 * emissions never reshuffle a visible effect list.
 */
internal fun gateEffectOrderKey(effect: GateEffect): String = when (effect) {
    is GateEffect.Stage -> "0:${effect.request.actionTitle}"
    is GateEffect.Authenticating -> "1:${effect.active}"
    is GateEffect.Execute -> "2:${effect.request.actionTitle}"
    is GateEffect.BusyRefusal -> "3:${effect.request.actionTitle}:${effect.reason}"
    is GateEffect.Blocked -> "4:${effect.request.actionTitle}:${effect.reason}"
    is GateEffect.Cancelled -> "5:${effect.request.actionTitle}:${effect.reason}"
}

fun stableGateEffects(effects: Iterable<GateEffect>): List<GateEffect> =
    effects.sortedBy(::gateEffectOrderKey)
