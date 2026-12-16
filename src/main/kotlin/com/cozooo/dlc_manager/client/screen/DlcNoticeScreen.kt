package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.DlcClientRuntime
import com.cozooo.dlc_manager.client.notice.DlcNoticeConfig
import com.cozooo.dlc_manager.client.notice.DlcNoticeContent
import com.cozooo.dlc_manager.platform.DlcTextCompat
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

class DlcNoticeScreen(parent: Screen?, private val config: DlcNoticeConfig) :
    DlcPageScreen(DlcUiPage.NOTICE, parent, DlcTextCompat.translatable("dlc_manager.notice_title")) {
    private var neverShow = config.isNeverShow()
    private val notice = DlcNoticeContent(DlcClientRuntime.clientTasks)

    override fun showHeaderBackButton() = false

    override fun buildPage() {
        notice.resolve(config, Minecraft.getInstance().options.languageCode, ::refreshPage)
        DlcUiText.set(pageDocument.getElementById("page-title"), notice.title.ifBlank { getTitle().string })
        val subhead = notice.subhead
        val headerSubhead = pageDocument.getElementById("page-subhead")
        if (headerSubhead != null) {
            DlcUiText.set(headerSubhead, subhead)
            headerSubhead.setAttribute("style", if (subhead.isBlank()) "display:none" else "display:block")
        }
        val body = node(content, "article", "page-prose")
        markdown(body, notice.text ?: tr("dlc_manager.notice.loading"))
        if (config.showFrequency != DlcNoticeConfig.ShowFrequency.ONCE) {
            footerLeading.setAttribute("style", "display:flex")
            toggle(footerLeading, tr("dlc_manager.notice.never_show"), neverShow) {
                neverShow = if (config.persistNeverShow(it)) it else config.isNeverShow()
                refreshPage()
            }
        }
        primary(tr("dlc_manager.notice.read")) { onClose() }
        status(if (notice.text == null) tr("dlc_manager.notice.loading") else "")
    }

    override fun updatePage() {
        if (Minecraft.getInstance().options.languageCode != notice.language) refreshPage()
    }

    override fun removed() {
        notice.clear()
        super.removed()
    }
}
