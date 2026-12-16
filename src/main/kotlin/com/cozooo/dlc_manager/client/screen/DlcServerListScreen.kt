package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerCache
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.server.DlcServerList
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.sighs.apricityui.init.Element
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

class DlcServerListScreen(parent: Screen?) :
    DlcPageScreen(DlcUiPage.SERVER_LIST, parent, DlcTextCompat.translatable("dlc_manager.server.list_title")) {
    private var servers = mutableListOf<DlcServerEntry>()
    private var selectedIndex = -1
    private val selectedEntry get() = servers.getOrNull(selectedIndex)
    private var connecting = false
    private var query = ""
    private var searchEntries = emptyList<DlcUiAsyncSearch.Entry<String>>()
    private val rows = mutableMapOf<Int, Element>()
    private lateinit var add: DlcUiButton
    private lateinit var edit: DlcUiButton
    private lateinit var delete: DlcUiButton
    private lateinit var connect: DlcUiButton

    private fun save() {
        DlcServerList.setEntries(servers)
        DlcServerList.save()
    }

    private fun editServer(index: Int?) {
        val current = if (index == null) null else servers.getOrNull(index) ?: return
        Minecraft.getInstance().setScreen(DlcServerEditScreen(this, current) { entry ->
            if (index == null) {
                servers.add(entry)
                selectedIndex = servers.lastIndex
            } else servers[index] = entry
            save()
        })
    }

    private fun deleteSelected() {
        val entry = selectedEntry ?: return
        Minecraft.getInstance().setScreen(DlcConfirmScreen({ accepted ->
            if (accepted && servers.remove(entry)) {
                selectedIndex = selectedIndex.coerceAtMost(servers.lastIndex)
                save()
            }
            Minecraft.getInstance().setScreen(this)
        }, DlcTextCompat.translatable("selectServer.deleteQuestion"),
            DlcTextCompat.translatable("selectServer.deleteWarning", entry.getDisplayName())))
    }

    private fun connectSelected() {
        if (connecting) return
        val entry = selectedEntry ?: return serverNotification("dlc_manager.server.select_required")
        connecting = true
        updateButtons()
        pageTasks.launch {
            val info = entry.fetchInfo()
            connecting = false
            updateButtons()
            if (info == null) return@launch serverNotification("dlc_manager.server.connect_failed")
            DlcServerCache.put(entry.getKey(), info)
            Minecraft.getInstance().setScreen(DlcServerScreen(this@DlcServerListScreen, entry, info))
        }
    }

    private fun updateButtons() {
        val enabled = !connecting && selectedEntry != null
        delete.setEnabled(enabled)
        edit.setEnabled(enabled)
        connect.setEnabled(enabled)
        add.setEnabled(!connecting)
        status(if (connecting) tr("dlc_manager.server.connecting") else "")
    }

    override fun buildPage() {
        DlcServerList.load()
        servers = DlcServerList.getEntries().toMutableList()
        val last = DlcServerList.getLastSelectedKey()
        val index = servers.indexOfFirst { it.getKey() == last }
        if (index >= 0 || selectedIndex !in servers.indices) selectedIndex = index
        searchEntries = servers.mapIndexed { i, entry -> DlcUiAsyncSearch.Entry(i.toString(), entry.getDisplayName(), entry.getKey()) }
        input(toolbar, tr("dlc_manager.ui.search_servers"), query, "search") {
            query = it
            searchServers()
        }
        add = action(toolbar, tr("selectServer.add")) { editServer(null) }
        delete = action(footer, tr("selectServer.delete"), ::deleteSelected)
        delete.getElement().setAttribute("class", "button danger")
        edit = action(footer, tr("selectServer.edit")) { editServer(selectedIndex) }
        connect = action(footer, tr("dlc_manager.server.connect"), ::connectSelected)
        connect.getElement().setAttribute("class", "button primary")
        updateButtons()
        searchServers()
    }

    private fun searchServers() {
        content.setAttribute("style", "pointer-events:none")
        content.setAttribute("aria-busy", "true")
        filterAsync(query, searchEntries) { matches ->
            content.setInnerHTML("")
            rows.clear()
            for ((index, entry) in servers.withIndex()) {
                if (index.toString() !in matches) continue
                val line = row(content, entry.getDisplayName(), entry.getKey())
                rows[index] = line
                line.setAttribute("tabindex", "0")
                line.setAttribute("role", "option")
                highlight(index, index == selectedIndex)
                line.addEventListener("click") {
                    if (connecting) return@addEventListener
                    highlight(selectedIndex, false)
                    selectedIndex = index
                    highlight(index, true)
                    DlcServerList.setLastSelectedKey(entry.getKey())
                    DlcServerList.save()
                    updateButtons()
                }
                line.addEventListener("dblclick") { connectSelected() }
            }
            if (rows.isEmpty()) text(content, tr(if (query.isBlank()) "dlc_manager.ui.empty_servers" else "dlc_manager.ui.no_results"), "empty-state")
            content.removeAttribute("style")
            content.removeAttribute("aria-busy")
        }
    }

    private fun highlight(index: Int, selected: Boolean) {
        val line = rows[index] ?: return
        line.setAttribute("class", "page-row server-row" + if (selected) " selected" else "")
        line.setAttribute("aria-selected", selected.toString())
    }

    override fun removed() {
        connecting = false
        super.removed()
    }

    override fun shouldCloseOnEsc() = !connecting

    override fun onClose() {
        if (!connecting) Minecraft.getInstance().setScreen(pageParent ?: DlcManagerScreen(null))
    }
}
