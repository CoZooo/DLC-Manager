package com.cozooo.dlc_manager.model

import com.cozooo.dlc_manager.client.remote.DlcRedirectEntry
import com.cozooo.dlc_manager.core.DlcItem
import com.cozooo.dlc_manager.core.DlcType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ManagementModelsTest {
    @Test
    fun selectionModelSelectsInvertsAndPrunes() {
        val model = SelectionModel<String> { it }
        val items = listOf("a", "b", "c")
        model.selectAll(items) { it != "c" }
        assertEquals(setOf("a", "b"), model.selectedIds)
        model.invert(items) { it != "c" }
        assertTrue(model.selectedIds.isEmpty())

        model.setSelected("a", true)
        model.invertVisible(listOf("a", "b"))
        assertEquals(setOf("b"), model.selectedIds)
        model.pruneTo(listOf("a"))
        assertTrue(model.selectedIds.isEmpty())
    }

    @Test
    fun groupCollapseModelGuardsAnimation() {
        val model = GroupCollapseModel()
        assertTrue(model.beginCollapse("g1"))
        assertTrue(model.isCollapsed("g1"))
        assertTrue(model.isAnimating("g1"))
        assertFalse(model.beginExpand("g1"))
        model.finishAnimation("g1")
        assertTrue(model.beginExpand("g1"))
        assertFalse(model.isCollapsed("g1"))
        model.finishAnimation("g1")
        model.toggle("g1")
        assertTrue(model.isCollapsed("g1"))
    }

    @Test
    fun pendingToggleModelTracksDirtyResetAndCommit() {
        data class Entry(val id: String, var enabled: Boolean)
        val a = Entry("a", false)
        val b = Entry("b", true)
        val model = PendingToggleModel(
            items = listOf(a, b),
            idResolver = Entry::id,
            enabledResolver = Entry::enabled,
            enabledWriter = { e, v -> e.enabled = v },
        )
        assertFalse(model.hasPendingChanges())
        model.setEffectiveEnabled(a, true)
        assertTrue(model.hasPendingChanges())
        assertEquals(listOf(a), model.changedItems())

        model.resetChanges()
        assertFalse(a.enabled)
        assertFalse(model.hasPendingChanges())

        model.setEffectiveEnabled(b, false)
        model.commitCurrentState()
        assertFalse(model.hasPendingChanges())
        assertFalse(model.baselineEnabled(b))
    }

    @Test
    fun togglePlannerHandlesDependenciesConflictsAndHiddenDeps() {
        val a = DlcTogglePlanner.Item("a", "a", false, dependencies = listOf("dep"), alarm = true)
        val dep = DlcTogglePlanner.Item("dep", "dep", false, conflicts = listOf("enabled"))
        val enabled = DlcTogglePlanner.Item("enabled", "enabled", true)
        val plan = DlcTogglePlanner.planEnable(listOf(a, dep, enabled), listOf("a"))
        assertEquals(listOf("dep", "a"), plan.idsToEnable)
        assertEquals(listOf(DlcTogglePlanner.Dependency("a", "dep")), plan.dependencies)
        assertEquals(listOf(DlcTogglePlanner.Conflict("dep", "enabled")), plan.conflicts)
        assertTrue(plan.hasAlarm)

        assertTrue(DlcTogglePlanner.collectConflictsForIds(listOf(a, dep, enabled), listOf("a")).isEmpty())
        val filtered = DlcTogglePlanner.filterConflictTargetIds(listOf("a", "b"), listOf(DlcTogglePlanner.Conflict("a", "enabled")))
        assertEquals(listOf("b"), filtered)

        val base = DlcTogglePlanner.Item("base", "base", true, dependencies = listOf("hidden"))
        val child = DlcTogglePlanner.Item("child", "child", true, dependencies = listOf("base"))
        val hidden = DlcTogglePlanner.Item("hidden", "hidden", true, hidden = true)
        assertEquals(listOf("base", "child", "hidden"), DlcTogglePlanner.planDisable(listOf(base, child, hidden), listOf("base")))
    }

    @Test
    fun dlcManagementListModelGroupsRedirectsAndFilters() {
        val item = DlcItem("id1", "ident1", "TrackPack", DlcType.RESOURCE_PACK, null, null, false, emptyMap(), emptyMap(), emptyList(), emptyList(), true, false)
        val redirect = DlcRedirectEntry().apply {
            setFallbackName("r1")
            setRedirectUrl("https://example.com")
        }
        val rows = DlcManagementListModel.rows(
            items = listOf(item),
            redirects = listOf(redirect),
            searchText = "track",
            typeFilter = null,
            folderResolver = { "sub" },
            displayNameResolver = { it.getName() },
            redirectHeaderText = "Links",
        )
        assertEquals(DlcManagementListModel.RowType.REDIRECT_HEADER, rows[0].type)
        assertEquals(DlcManagementListModel.RowType.REDIRECT_ITEM, rows[1].type)
        assertEquals(DlcManagementListModel.RowType.GROUP_HEADER, rows[2].type)
        assertEquals(DlcManagementListModel.RowType.PATH_HEADER, rows[3].type)
        assertEquals(DlcManagementListModel.RowType.ITEM, rows[4].type)
    }

    @Test
    fun dlcManagementFlowOrdersConflictsDependenciesAndAlarms() {
        data class Item(val id: String, var enabled: Boolean = false, val alarm: Boolean = false)
        val skipped = Item("skipped")
        val kept = Item("kept")
        val conflict = Item("conflict", enabled = true)
        val dep = Item("dep")
        val applied = mutableListOf<String>()
        val events = mutableListOf<String>()
        var onSkip: (() -> Unit)? = null
        var onDeps: (() -> Unit)? = null
        var onAlarm: (() -> Unit)? = null

        val flow = DlcManagementFlow(
            adapter = object : DlcManagementFlow.Adapter<Item> {
                override fun allItems() = listOf(skipped, kept, conflict, dep)
                override fun id(item: Item) = item.id
                override fun identifier(item: Item) = item.id
                override fun displayName(item: Item) = item.id
                override fun alarm(item: Item) = item.alarm
                override fun collectConflicts(targets: List<Item>): DlcManagementFlow.ConflictBatch<Item> {
                    return if (targets.contains(skipped)) {
                        DlcManagementFlow.ConflictBatch(
                            listOf(DlcManagementFlow.ConflictLine(skipped, conflict, "skipped", "conflict", "skipped", "conflict")),
                        )
                    } else {
                        DlcManagementFlow.ConflictBatch.empty()
                    }
                }
                override fun collectMissingDependencies(targets: List<Item>): DlcManagementFlow.DependencyBatch<Item> {
                    return if (targets.contains(kept) && !targets.contains(dep)) {
                        DlcManagementFlow.DependencyBatch(
                            listOf(DlcManagementFlow.DependencyLine(kept, dep, "kept", "dep")),
                            listOf(dep),
                        )
                    } else {
                        DlcManagementFlow.DependencyBatch.empty()
                    }
                }
                override fun planDisable(targets: List<Item>) = targets
                override fun applyEnabled(items: List<Item>, enabled: Boolean) {
                    items.forEach {
                        it.enabled = enabled
                        applied += "${if (enabled) "enable" else "disable"}:${it.id}"
                    }
                }
            },
            prompts = object : DlcManagementFlow.Prompts<Item> {
                override fun showConflict(lines: List<DlcManagementFlow.ConflictLine<Item>>, skipConflictingTargets: () -> Unit) {
                    events += "conflict"
                    onSkip = skipConflictingTargets
                }
                override fun showDependencies(lines: List<DlcManagementFlow.DependencyLine<Item>>, enableDependencies: () -> Unit) {
                    events += "dependency"
                    onDeps = enableDependencies
                }
                override fun showAlarm(items: List<Item>, confirm: () -> Unit) {
                    events += "alarm"
                    onAlarm = confirm
                }
            },
        )

        flow.enable(listOf(skipped, kept))
        assertEquals(listOf("conflict"), events)
        onSkip!!.invoke()
        assertEquals(listOf("conflict", "dependency"), events)
        onDeps!!.invoke()
        assertEquals(listOf("enable:dep", "enable:kept"), applied)

        val alarmItem = Item("warn", alarm = true)
        flow.enable(listOf(alarmItem))
        assertEquals(listOf("conflict", "dependency", "alarm"), events)
        onAlarm!!.invoke()
        assertTrue("enable:warn" in applied)
    }

    @Test
    fun tooltipTextAndServerFileSearchWork() {
        val sb = StringBuilder()
        TooltipText.appendBlock(sb, "First")
        TooltipText.appendBlock(sb, "  ")
        TooltipText.appendLine(sb, "Second")
        assertEquals("First\nSecond", sb.toString())

        val filtered = ServerFileSearchModel.filter(listOf("Alpha.zip", "Beta.jar", "gamma.zip"), "ZIP") { it }
        assertEquals(listOf("Alpha.zip", "gamma.zip"), filtered)
    }
}
