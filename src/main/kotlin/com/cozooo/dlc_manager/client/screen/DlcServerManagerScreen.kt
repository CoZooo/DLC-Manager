package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.server.DlcServerInfo
import com.cozooo.dlc_manager.client.server.DlcServerItem
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

class DlcServerManagerScreen(
    parent: Screen?,
    private val entry: DlcServerEntry?,
    info: DlcServerInfo?,
    private val openedFromIngame: Boolean = false,
) : DlcPageScreen(DlcUiPage.SERVER_TOOLS, parent, DlcTextCompat.translatable("dlc_manager.server.title")) {
    private var snapshot = (info ?: DlcServerInfo()).withPresetOverrides()
    private var refresh: Job? = null

    private fun DlcServerInfo.withPresetOverrides(): DlcServerInfo {
        DlcPresetRuntimeState.reload()
        val enabled = DlcPresetRuntimeState.getEnabledPresetIds()
        if (enabled.isEmpty()) return this
        val presets = DlcPresetRuntimeState.getPresets().associateBy { it.id }
        val enable = mutableSetOf<String>()
        val conflicts = mutableSetOf<String>()
        for (id in enabled) {
            val preset = presets[id] ?: continue
            preset.enable.mapNotNullTo(enable) { it.normalizedServerId() }
            preset.conflicts.mapNotNullTo(conflicts) { it.normalizedServerId() }
        }
        items.applyServerOverrides(enable, conflicts)
        return this
    }

    fun refreshServerInfo() {
        refresh?.cancel()
        refresh = pageTasks.launch {
            entry.fetchInfo()?.let { snapshot = it.withPresetOverrides() }
        }
    }

    override fun buildPage() {
        val list = section(entry?.name.orEmpty(), null)
        fun tool(key: String, label: String, open: () -> Screen?) {
            val name = tr(label)
            val line = row(list, name, tr("dlc_manager.ui.tool_$key"))
            action(node(line, "div", "row-controls"), name) {
                open()?.let { Minecraft.getInstance().setScreen(it) }
            }
        }
        tool("push", "dlc_manager.server.push") { DlcServerPushScreen(this, entry) }
        tool("rcon", "dlc_manager.server.rcon") { DlcServerRconScreen(this, entry) }
        tool("files", "dlc_manager.server.files") { DlcServerFileManagerScreen(this, entry) }
        tool("updates", "dlc_manager.update.manager") { DlcServerUpdateManagerScreen(this, entry) }
        tool("packs", "dlc_manager.pack.manager") { entry?.let { DlcServerPackManagerScreen(this, it) } }
        if (openedFromIngame) {
            action(footer, tr("menu.returnToGame")) { Minecraft.getInstance().setScreen(null) }
        }
    }

    override fun onClose() {
        if (!shouldCloseOnEsc()) return
        val parent = (pageParent as? DlcServerScreen)?.getRootParent() ?: pageParent
        val screen = DlcServerScreen(parent, entry, snapshot, openedFromIngame)
        Minecraft.getInstance().setScreen(screen)
        screen.refreshServerInfo()
    }
}

internal fun List<DlcServerItem>.applyServerOverrides(enable: Set<String>, conflicts: Set<String>) {
    if (enable.isEmpty() && conflicts.isEmpty()) return
    val blocked = if (conflicts.isEmpty()) emptySet() else DlcServerDependencies(this).expand(conflicts)
    for (item in this) {
        val id = item.identifier.normalizedServerId() ?: continue
        when (id) {
            in blocked -> item.enabled = false
            in enable -> item.enabled = true
        }
    }
}
