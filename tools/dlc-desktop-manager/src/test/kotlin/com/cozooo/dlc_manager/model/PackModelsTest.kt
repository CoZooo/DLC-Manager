package com.cozooo.dlc_manager.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PackModelsTest {
    @Test
    fun packActionStateCoversIdleAndBusyStates() {
        val disabled = PackActionState.compute(available = false, busy = false, hasPendingChanges = true, busyApplyCanControl = false)
        assertTrue(disabled.applyDisabled)
        assertFalse(disabled.cancelVisible)

        val busyPaused = PackActionState.computeBusy(applying = true, paused = true, cancelRequested = false, cancelApplyRequested = false, deleting = false)
        assertEquals("dlc_manager.pack.continue_install", busyPaused.applyTextKey)
        assertFalse(busyPaused.applyDisabled)
    }

    @Test
    fun packApplyDecisionAndFlowFollowOrderAndConfirmations() {
        assertEquals(
            PackApplyDecision.Action.COMMIT_ORDER_ONLY,
            PackApplyDecision.decide(true, false, true, false, null, null).action,
        )
        val events = mutableListOf<String>()
        var confirmRep: (() -> Unit)? = null
        var confirmRun: (() -> Unit)? = null
        val flow = PackApplyFlow(object : PackApplyFlow.Actions {
            override fun enabled() = true
            override fun busy() = false
            override fun hasPendingChanges() = true
            override fun hasOperationChanges() = true
            override fun replacementConfirmText() = "replace?"
            override fun runtimeConfirmText() = "runtime?"
            override fun disabled() { events += "disabled" }
            override fun commitOrderOnly() { events += "order" }
            override fun confirmReplacement(message: String, confirm: () -> Unit) {
                events += "rep:$message"
                confirmRep = confirm
            }
            override fun confirmRuntime(message: String, allowRuntimeChanges: Boolean, confirm: () -> Unit) {
                events += "run:$message:$allowRuntimeChanges"
                confirmRun = confirm
            }
            override fun startApply(allowRuntimeChanges: Boolean) { events += "start:$allowRuntimeChanges" }
        })
        flow.start()
        confirmRep!!.invoke()
        confirmRun!!.invoke()
        assertEquals(listOf("rep:replace?", "run:runtime?:true", "start:true"), events)
    }

    @Test
    fun packPendingActionOrderAndVersionSelectionModelsWork() {
        data class Entry(val id: String, val version: String, val key: String = "$id@$version")
        val pending = PackPendingActionModel<Entry>(Entry::id, Entry::version)
        val v1 = Entry("p1", "1.0.0")
        val v2 = Entry("p1", "2.0.0")
        assertEquals(PackPendingActionModel.Action.UPGRADE, pending.action(v2, v1))
        pending.toggle(v2, v1)
        assertEquals(PackPendingActionModel.Action.PENDING_UPGRADE, pending.action(v2, v1))

        val selected = mutableMapOf<String, String>()
        PackVersionSelectionModel(selected, pending, Entry::id, Entry::key).select(v1)
        assertEquals("p1@1.0.0", selected["p1"])
        assertFalse(pending.hasOperationChanges())

        val order = PackOrderModel(Entry::key)
        order.reset(listOf(v1.key, "p2@1.0.0"))
        val moved = order.move(listOf(v1, Entry("p2", "1.0.0")), v1, 1)
        assertEquals("p2", moved[0].id)
        assertTrue(order.hasOrderChanges())
        order.cancel()
        assertFalse(order.hasOrderChanges())
    }

    @Test
    fun packReplacementConfirmRowStateAndLinkActionsWork() {
        data class Entry(val name: String, val installed: String, val target: String)
        val lines = PackReplacementConfirmModel.lines(
            listOf(Entry("A", "1.0", "2.0"), Entry("B", "2.0", "1.0"), Entry("C", "1.0", "1.0")),
            pendingInstallPredicate = { true },
            installedVersionResolver = Entry::installed,
            targetVersionResolver = Entry::target,
            displayNameResolver = Entry::name,
        )
        assertEquals(
            listOf(
                PackReplacementConfirmModel.Kind.UPGRADE,
                PackReplacementConfirmModel.Kind.DOWNGRADE,
                PackReplacementConfirmModel.Kind.REPLACE,
            ),
            lines.map { it.kind },
        )
        val row = PackRowState.of(0, 2, 2, mapOf("homepage" to "https://a", "issue" to "https://b"), true)
        assertFalse(row.showMoveUp)
        assertTrue(row.showMoveDown)
        assertTrue(row.showHomepageHint)
        assertTrue(row.showIssueAction)
        assertFalse(row.showSponsorAction)
        assertTrue(row.canSwitchVersion)

        assertEquals("https://last.example", PackLinkActions.extractLastUrlLine("line 1\nhttps://first.example\nhttps://last.example"))
        assertNull(PackLinkActions.extractLastUrlLine("no urls"))
    }
}
