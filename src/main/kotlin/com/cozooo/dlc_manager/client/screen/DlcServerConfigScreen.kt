package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.config.DlcConfigValue
import com.cozooo.dlc_manager.client.config.DlcServerConfigClient
import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

class DlcServerConfigScreen(
    parent: Screen?,
    private val entry: DlcServerEntry?,
    tab: Tab? = Tab.SERVER,
) : DlcConfigScreen(DlcUiPage.SERVER_CONFIG, parent, DlcTextCompat.translatable("dlc_manager.server.config_title"), categories(), key(tab)) {
    enum class Tab { SERVER, PATHS, UI, MODPACK, DOWNLOADS }
    private var loaded = false
    private var error: String? = null

    private fun load() {
        busy = true
        error = null
        pageTasks.launch {
            val json = serverRequest { DlcServerConnection.fetchServerConfig(entry, 5000) }
            busy = false
            if (json == null) error = tr("dlc_manager.server.connect_failed")
            else {
                DlcServerConfigClient.loadFromJson(json)
                captureValues()
                loaded = true
            }
            refreshPage()
        }
    }

    override fun buildPage() {
        if (loaded) return super.buildPage()
        if (!busy && error == null) load()
        text(content, error ?: tr("dlc_manager.server.connecting"), "empty-state")
        if (!busy) primary(tr("dlc_manager.server.rcon_refresh")) {
            load()
            refreshPage()
        }
    }

    override fun updatePage() {
        if (loaded) super.updatePage()
        error?.let { status(it) }
    }

    override fun persist() {
        busy = true
        error = null
        status(tr("dlc_manager.ui.saving"))
        val json = DlcServerConfigClient.toJson()
        pageTasks.launch {
            val saved = serverRequest { DlcServerConnection.saveServerConfig(entry, 5000, json) }
            busy = false
            if (saved == true) Minecraft.getInstance().setScreen(pageParent)
            else {
                error = tr("dlc_manager.server.config_save_failed")
                status(error)
            }
        }
    }

    override fun removed() {
        busy = false
        super.removed()
    }

    companion object {
        private fun key(tab: Tab?) = "dlc_manager.config.tab." + when (tab) {
            Tab.DOWNLOADS -> "download"
            null -> "server"
            else -> tab.name.lowercase()
        }

        private fun categories(): Map<String, List<DlcConfigValue>> = linkedMapOf(
            key(Tab.SERVER) to DlcServerConfigClient.getServerConfigs(),
            key(Tab.PATHS) to DlcServerConfigClient.getPathConfigs(),
            key(Tab.UI) to DlcServerConfigClient.getUiConfigs(),
            key(Tab.MODPACK) to DlcServerConfigClient.getModpackConfigs(),
            key(Tab.DOWNLOADS) to DlcServerConfigClient.getDownloadConfigs(),
        )
    }
}
