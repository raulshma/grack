package com.raulshma.grack.feature.actiongate

import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.Server
import org.junit.Assert.assertEquals
import org.junit.Test

/** Effects are displayed in one stable order, independent of emission order. */
class GateEffectOrderTest {

    private fun request(title: String) = PendingActionConfirmation(
        server = Server(id = "srv-1", name = "node", primaryHost = "10.0.0.1"),
        category = AuditCategory.CONTAINER,
        actionTitle = title,
        command = "docker stop web",
        dialogTitle = "$title?",
        dialogDescription = "description",
        execute = {},
    )

    @Test
    fun aStagedEffectAlwaysSortsBeforeItsOutcome() {
        val staged = GateEffect.Stage(request("web"))
        val cancelled = GateEffect.Cancelled(request("web"), "dismissed")
        val blocked = GateEffect.Blocked(request("web"), "safe mode")

        assertEquals(
            listOf(staged, blocked, cancelled),
            stableGateEffects(listOf(cancelled, staged, blocked)),
        )
        assertEquals(
            stableGateEffects(listOf(cancelled, staged, blocked)),
            stableGateEffects(listOf(blocked, cancelled, staged)),
        )
    }
}
