package com.cozooo.dlc_manager.model

import com.cozooo.dlc_manager.client.preset.DlcPresetEntry
import com.cozooo.dlc_manager.client.preset.DlcPresetStatus
import com.cozooo.dlc_manager.client.server.DlcServerPackInfo
import com.cozooo.dlc_manager.core.DlcType
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PresetAndRemoteModelsTest {
    @Test
    fun presetFlowTracksPendingToggleDiffs() {
        val items = listOf("a" to false, "b" to true)
        val flow = PresetFlow<Pair<String, Boolean>>({ it.first }, { it.second })
        assertFalse(flow.hasPendingChanges())
        flow.setPending(items[0], true)
        assertTrue(flow.hasPendingChanges())
        assertTrue(flow.isPending(items[0]))
        flow.setPending(items[0], false)
        assertFalse(flow.hasPendingChanges())
        flow.setAll(items, true)
        assertEquals(mapOf("a" to true), flow.pendingChanges())
    }

    @Test
    fun presetResolverExpandsReferencesAndConflicts() {
        val base = DlcPresetEntry("Base", "Base.dc", null, emptyMap(), emptyMap(), listOf("rail-core", "track-api"), emptyList(), false, DlcPresetStatus.OFF)
        val target = DlcPresetEntry("Target", "Target.dc", null, emptyMap(), emptyMap(), listOf("Base", "preset:Base"), listOf("preset:Base"), false, DlcPresetStatus.OFF)
        val byId = PresetResolver.byId(listOf(base, target))

        assertEquals(
            setOf("Base", "rail-core", "track-api"),
            PresetResolver.resolveEnableIdentifiers("Target", byId) { it == "Base" },
        )
        assertEquals(
            setOf("rail-core", "track-api"),
            PresetResolver.resolveConflictIdentifiers("Target", byId) { false },
        )
    }

    @Test
    fun resourceOperationAndProgressModelsUpdatePerItem() {
        val ops = ResourceOperationModel()
        ops.beginBatch(listOf("a", "b"))
        val status = buildJsonObject {
            put("items", buildJsonArray {
                add(buildJsonObject {
                    put("key", "a")
                    put("downloadedBytes", 25L)
                    put("totalBytes", 100L)
                })
                add(buildJsonObject {
                    put("key", "b")
                    put("done", true)
                })
            })
        }
        RemoteDownloadProgressModel.applyItemProgress(status, ops)
        assertEquals(0.25f, ops.progress("a"), 0.001f)
        assertEquals(1f, ops.progress("b"), 0.001f)
        assertEquals(0.625f, ops.batchProgress(), 0.001f)
        ops.finishBatch()
        assertFalse(ops.hasAnyActive())
    }

    @Test
    fun remoteDownloadListModelGroupsFolders() {
        data class Item(val name: String, val folder: String, val type: DlcType)
        val rows = RemoteDownloadListModel.rows(
            items = listOf(Item("a", "", DlcType.MOD), Item("b", "sub", DlcType.MOD)),
            typeFilter = DlcType.MOD,
            folderResolver = Item::folder,
            typeResolver = Item::type,
            collapsedPredicate = { it == "sub" },
            labelResolver = { if (it == RemoteDownloadListModel.ROOT_GROUP) "Root" else it },
        )
        assertEquals(3, rows.size)
        assertEquals("Root", rows[0].groupLabel)
        assertEquals(RemoteDownloadListModel.RowType.ITEM, rows[1].type)
        assertEquals("sub", rows[2].groupLabel)
        assertTrue(rows[2].collapsed)
    }

    @Test
    fun resourceDownloadActionFlowDispatchesProperly() {
        val events = mutableListOf<String>()
        val flow = ResourceDownloadActionFlow(object : ResourceDownloadActionFlow.Actions<String> {
            override fun requireAvailable() = true
            override fun missingItems() = emptyList<String>()
            override fun selectedItems() = listOf("x")
            override fun startDownload(items: List<String>) { events += "dl:${items.joinToString()}" }
            override fun showNoMissingDownloads() { events += "none" }
            override fun showSelectListItem() { events += "select" }
        })
        flow.downloadMissing()
        flow.downloadSelected()
        flow.downloadOne("y")
        assertEquals(listOf("none", "dl:x", "dl:y"), events)
    }

    @Test
    fun serverPackListModelGroupsVersionsAndAppliesOrder() {
        val v1 = DlcServerPackInfo(
            archivePath = "a-1.zip",
            identifier = "packA",
            version = "1.0.0",
        )
        val v2 = DlcServerPackInfo(
            archivePath = "a-2.zip",
            identifier = "packA",
            version = "2.0.0",
            installed = true,
            installedVersion = "2.0.0",
        )
        val b = DlcServerPackInfo(
            archivePath = "b-1.zip",
            identifier = "packB",
            version = "1.0.0",
        )
        val groups = ServerPackListModel.groups(listOf(v1, b, v2), listOf("b-1.zip#packB@1.0.0"))
        assertEquals(listOf("packB", "packA"), groups.map { it.identifier })
        assertEquals("2.0.0", groups[1].displayEntry()?.version)
    }
}
