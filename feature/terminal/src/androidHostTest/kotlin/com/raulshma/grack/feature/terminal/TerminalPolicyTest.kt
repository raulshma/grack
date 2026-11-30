package com.raulshma.grack.feature.terminal

import com.raulshma.grack.core.model.Server
import com.raulshma.grack.core.ssh.SshShellSession
import com.raulshma.grack.core.terminal.ExtraKeyCode
import com.raulshma.grack.core.terminal.ManagedTerminalTab
import com.raulshma.grack.core.terminal.TerminalConnectionState
import com.raulshma.grack.core.terminal.TerminalController
import com.raulshma.grack.core.terminal.TerminalTabHandle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Snippet inputs, confirmation delivery and pinch gesture math. */
class TerminalPolicyTest {

    @Test
    fun blankVariablesAreNeverSentAsPlaceholders() {
        val template = "systemctl {{action}} {{service}}"
        val blank = evaluateSnippetInputs(template, mapOf("action" to "restart", "service" to "  "))
        assertEquals(listOf("service"), blank.missing)
        assertFalse(blank.canRun)
        assertTrue(blank.resolvedCommand.contains("{{service}}"))

        val filled = evaluateSnippetInputs(template, mapOf("action" to "restart", "service" to "sshd"))
        assertTrue(filled.canRun)
        assertEquals("systemctl restart sshd", filled.resolvedCommand)
        assertTrue(evaluateSnippetInputs("echo fixed", emptyMap()).canRun)
    }

    private object NoopHandle : TerminalTabHandle {
        override val controller: TerminalController
            get() = error("Not rendered in a pure policy test")
        override fun sendText(text: String) = Unit
        override fun sendExtraKey(key: ExtraKeyCode) = Unit
        override fun pasteText(text: String) = Unit
        override fun reattach(shell: SshShellSession) = Unit
        override fun reconcileDimensions(cols: Int, rows: Int) = Unit
        override fun close() = Unit
    }

    private fun tab(
        id: String,
        state: TerminalConnectionState = TerminalConnectionState.CONNECTED,
        title: String = "title-$id",
    ) = ManagedTerminalTab(
        tabId = id,
        server = Server(id = "srv-$id", name = "srv-$id", primaryHost = "10.0.0.1"),
        title = title,
        handle = NoopHandle,
        state = state,
    )

    @Test
    fun broadcastTargetsOnlyConnectedTabs() {
        val tabs = listOf(
            tab("a"),
            tab("b", TerminalConnectionState.DISCONNECTED),
            tab("c", TerminalConnectionState.RECONNECTING),
        )
        assertEquals(listOf(BroadcastTarget("a", "title-a")), connectedBroadcastTargets(tabs))
        assertTrue(connectedBroadcastTargets(emptyList()).isEmpty())
    }

    @Test
    fun aLiteralPlaceholderValueIsNotSentAsASubstitution() {
        val status = evaluateSnippetInputs(
            "systemctl {{action}} {{service}}",
            mapOf("action" to "{{action}}", "service" to "sshd"),
        )
        assertEquals(listOf("action"), status.missing)
        assertEquals(false, status.canRun)
        assertNotNull(broadcastKeyError(TerminalConfirmationKind.BROADCAST_KEY, hasKey = false))
        assertEquals(
            null,
            broadcastKeyError(TerminalConfirmationKind.BROADCAST_KEY, hasKey = true),
        )
        assertEquals(null, broadcastKeyError(TerminalConfirmationKind.SNIPPET, hasKey = false))
    }

    @Test
    fun modifierKeysStayLocalAndNamesNeverGoBlank() {
        assertTrue(isLocalModifierKey(ExtraKeyCode.CTRL))
        assertTrue(isLocalModifierKey(ExtraKeyCode.ALT))
        assertFalse(isLocalModifierKey(ExtraKeyCode.TAB))
        assertEquals(
            listOf("a"),
            connectedBroadcastTargets(listOf(tab("a", TerminalConnectionState.CONNECTED, title = "  "))).map { it.name },
        )
        assertEquals(12f, TerminalFontSizePolicy.fontSizeFromScale(12f, Float.NaN))
        assertEquals(
            listOf("token"),
            evaluateSnippetInputs("echo {{token}} and {{token}}", emptyMap()).missing,
        )
    }

    @Test
    fun duplicateConnectedTabsAreOneBroadcastTarget() {
        val tabs = listOf(tab("a"), tab("a"), tab("b", TerminalConnectionState.DISCONNECTED))
        assertEquals(listOf("a"), connectedBroadcastTargets(tabs).map { it.id })
        assertEquals(
            listOf("a", "b"),
            connectedBroadcastTargets(listOf(tab("b", title = "z"), tab("a", title = "A")))
                .map { it.id },
        )
    }

    @Test
    fun duplicateCapturedTargetsAreCountedOnce() {
        val pending = TerminalConfirmation(
            kind = TerminalConfirmationKind.BROADCAST_INPUT,
            command = "echo hi",
            targetTabIds = listOf("a", "a", "b", "b"),
        )
        val delivered = reconcileConfirmationTargets(pending, listOf(tab("a"), tab("b")))
        assertEquals(listOf("a", "b"), delivered.targetTabIds)
        assertTrue(delivered.skippedTabIds.isEmpty())

        val skipped = reconcileConfirmationTargets(pending, listOf(tab("a")))
        assertEquals(listOf("a"), skipped.targetTabIds)
        assertEquals(listOf("b"), skipped.skippedTabIds)
    }

    @Test
    fun previewDoesNotPromiseACommandItWillNotSend() {
        val template = "systemctl {{action}} {{service}}"
        val blank = evaluateSnippetInputs(template, mapOf("action" to "restart", "service" to "  "))
        assertEquals("Fill service to preview the command", previewCommandForDisplay(blank))
        val filled = evaluateSnippetInputs(template, mapOf("action" to "restart", "service" to "sshd"))
        assertEquals("systemctl restart sshd", previewCommandForDisplay(filled))
        assertFalse(TerminalFontSizePolicy.isMeaningfulPinch(1f))
        assertFalse(TerminalFontSizePolicy.isMeaningfulPinch(1.0005f))
        assertTrue(TerminalFontSizePolicy.isMeaningfulPinch(0.9f))
    }

    @Test
    fun confirmationRechecksCapturedTargetsAtDeliveryTime() {
        val pending = TerminalConfirmation(
            kind = TerminalConfirmationKind.BROADCAST_INPUT,
            command = "echo hi",
            targetTabIds = listOf("a", "b"),
        )
        val both = reconcileConfirmationTargets(pending, listOf(tab("a"), tab("b")))
        assertTrue(both.complete)
        assertEquals(listOf("a", "b"), both.targetTabIds)
        assertTrue(both.skippedTabIds.isEmpty())

        val oneDropped = reconcileConfirmationTargets(
            pending,
            listOf(tab("a"), tab("b", TerminalConnectionState.DISCONNECTED)),
        )
        assertFalse(oneDropped.complete)
        assertEquals(listOf("a"), oneDropped.targetTabIds)
        assertEquals(listOf("b"), oneDropped.skippedTabIds)

        val none = reconcileConfirmationTargets(pending, listOf(tab("a", TerminalConnectionState.DISCONNECTED)))
        assertTrue(none.targetTabIds.isEmpty())
    }

    @Test
    fun pinchIgnoresSinglePointersAndDoesNotReuseStaleDistances() {
        val tracker = PinchScaleTracker()
        assertNull(tracker.onFrame(listOf(PinchPoint(0f, 0f)), allReleased = false))
        assertNull(tracker.onFrame(listOf(PinchPoint(0f, 0f), PinchPoint(0f, 0f)), allReleased = false))
        assertNull(
            tracker.onFrame(
                listOf(PinchPoint(0f, 0f), PinchPoint(10f, 0f)),
                allReleased = false,
            ),
        )
        // One finger lifts, then a fresh pair appears: no zoom jump from the stale 10 px.
        tracker.onFrame(listOf(PinchPoint(5f, 0f)), allReleased = false)
        assertNull(
            tracker.onFrame(
                listOf(PinchPoint(5f, 0f), PinchPoint(15f, 0f)),
                allReleased = false,
            ),
        )
        assertEquals(1f, tracker.accumulatedScale)
    }

    @Test
    fun pinchAccumulatesAndSettlesOnce() {
        val tracker = PinchScaleTracker()
        tracker.onFrame(listOf(PinchPoint(0f, 0f), PinchPoint(10f, 0f)), allReleased = false)
        tracker.onFrame(listOf(PinchPoint(0f, 0f), PinchPoint(20f, 0f)), allReleased = false)
        val settled = tracker.onFrame(emptyList(), allReleased = true)
        assertEquals(2f, settled ?: 0f, 0.001f)
        assertNull(tracker.onFrame(emptyList(), allReleased = true))
        assertEquals(1f, tracker.accumulatedScale)
    }
}
