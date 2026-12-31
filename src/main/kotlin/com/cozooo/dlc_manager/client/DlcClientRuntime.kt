package com.cozooo.dlc_manager.client

import com.cozooo.dlc_manager.bootstrap.DlcModpackAutoUpdater
import com.cozooo.dlc_manager.bootstrap.DlcStartupRequirements
import com.cozooo.dlc_manager.client.core.DlcMarkdownRenderer
import com.cozooo.dlc_manager.client.core.DlcTextFormatter
import com.cozooo.dlc_manager.client.notice.DlcNoticeConfig
import com.cozooo.dlc_manager.client.notice.DlcNoticeContent
import com.cozooo.dlc_manager.client.notice.DlcNoticeManager
import com.cozooo.dlc_manager.client.pack.DlcPackRecovery
import com.cozooo.dlc_manager.client.pack.DlcPackUpdateCoordinator
import com.cozooo.dlc_manager.client.remote.DlcRemoteManager
import com.cozooo.dlc_manager.client.required.DlcRequiredEntry
import com.cozooo.dlc_manager.client.required.DlcRequiredManager
import com.cozooo.dlc_manager.client.screen.DlcManagerScreen
import com.cozooo.dlc_manager.client.screen.DlcModpackUpdateScreen
import com.cozooo.dlc_manager.client.screen.DlcPackManagerScreen
import com.cozooo.dlc_manager.client.screen.DlcRequiredDownloadScreen
import com.cozooo.dlc_manager.client.screen.DlcScreenCompat
import com.cozooo.dlc_manager.client.screen.DlcSelfUpdateScreen
import com.cozooo.dlc_manager.client.screen.DlcServerListScreen
import com.cozooo.dlc_manager.client.screen.DlcServerManagerScreen
import com.cozooo.dlc_manager.client.screen.DlcServerPasswordScreen
import com.cozooo.dlc_manager.client.screen.DlcUpdateChangelogScreen
import com.cozooo.dlc_manager.client.screen.DlcUpdatePromptScreen
import com.cozooo.dlc_manager.client.screen.serverRequest
import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService
import com.cozooo.dlc_manager.client.server.DlcServerCache
import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.server.DlcServerList
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateClient
import com.cozooo.dlc_manager.client.update.DlcUpdateMeta
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateCheckResult
import com.cozooo.dlc_manager.client.update.DlcUpdateVersion
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcScanner
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.cozooo.dlc_manager.server.DlcServerApi
import com.mojang.logging.LogUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.client.multiplayer.ServerData
import net.minecraft.network.chat.Style
import net.minecraft.server.packs.repository.PackRepository
import net.minecraft.util.FormattedCharSequence
import org.slf4j.Logger
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.isDirectory
import kotlin.io.path.visitFileTree
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.TimeSource

object DlcClientRuntime {
    internal val clientTasks by lazy { CoroutineScope(SupervisorJob() + Minecraft.getInstance().asCoroutineDispatcher()) }
    private var startupChecksStarted = false
    private val panelConfig = DlcNoticeConfig.PanelCache()
    private val titleNotice by lazy { DlcNoticeContent(clientTasks) }
    private var noticeLayout: TitleNoticePanelLayout? = null
    private var titleNoticeScrollOffset = 0
    private var titleNoticeDraggingScrollbar = false
    private var titleNoticeDragStartY = 0
    private var titleNoticeDragStartScroll = 0
    @Volatile private var firstRunManagerHandled = false

    private val LOGGER: Logger = LogUtils.getLogger()

    fun findButtonByKey(screen: Screen, key: String?): AbstractWidget? {
        for (child in screen.children()) {
            if (child is AbstractWidget) {
                if (key == DlcScreenCompat.translationKey(child.message)) {
                    return child
                }
            }
        }
        return null
    }

    fun shouldShowMainMenuNoticeButton(): Boolean {
        return DlcConfig.isNoticeDisplayModeMainMenuButton() && DlcNoticeManager.isNoticeEnabled()
    }

    fun shouldShowMainMenuNoticePanel() = activeNoticePanel() != null

    private fun activeNoticePanel(): DlcNoticeConfig? {
        if (!DlcConfig.isNoticeDisplayModeMainMenuPanel() ||
            DlcConfig.getNoticePanelWidth() <= 0 || DlcConfig.getNoticePanelHeight() <= 0
        ) return null
        return panelConfig.current()?.takeIf { it.isNoticeEnabled() }
    }

    internal fun invalidateNoticeLayout() {
        noticeLayout = null
    }

    fun openNoticeFromTitle(parent: Screen?) {
        DlcNoticeManager.forceShow(parent)
    }

    fun openPackManagerFromTitle(parent: Screen?) {
        if (!DlcConfig.isPackFuncOn()) return
        Minecraft.getInstance().setScreen(DlcPackManagerScreen(parent))
    }

    fun maybeOpenManagerOnFirstRun(parent: Screen?) {
        if (firstRunManagerHandled) return
        firstRunManagerHandled = true
        if (parent == null || !DlcConfig.isShowOnFirstRun()) return
        val dlcRoot = DlcConfig.getDlcRoot()
        if (DlcFirstRunStore.wasShown(dlcRoot)) return
        if (DlcRequiredManager.tryShowFromTitle(parent)) return
        try {
            dlcRoot.createDirectories()
            ensurePackArchiveRoot(dlcRoot)
        } catch (_: IOException) {
            return
        }
        if (!DlcFirstRunStore.markShown(dlcRoot)) return
        val managerScreen: Screen = DlcManagerScreen(parent)
        if (DlcRemoteManager.tryShowFromManager(managerScreen)) return
        Minecraft.getInstance().setScreen(managerScreen)
    }

    fun tryContinueFirstRun(parent: Screen?): Boolean {
        if (parent == null || parent !is TitleScreen) return false
        if (!DlcConfig.isShowOnFirstRun()) return false
        val dlcRoot = DlcConfig.getDlcRoot()
        if (DlcFirstRunStore.wasShown(dlcRoot)) return false
        try {
            dlcRoot.createDirectories()
            ensurePackArchiveRoot(dlcRoot)
        } catch (_: IOException) {
            return false
        }
        if (!DlcFirstRunStore.markShown(dlcRoot)) return false
        val managerScreen: Screen = DlcManagerScreen(parent)
        if (DlcRemoteManager.tryShowFromManager(managerScreen)) return true
        Minecraft.getInstance().setScreen(managerScreen)
        return true
    }

    fun renderTitleNoticePanel(screen: Screen?, guiGraphics: Any?) {
        renderTitleNoticePanel(screen, guiGraphics, Int.MIN_VALUE, Int.MIN_VALUE)
    }

    fun renderTitleNoticePanel(screen: Screen?, guiGraphics: Any?, mouseX: Int, mouseY: Int) {
        val layout = screen?.takeIf { guiGraphics != null }?.let(::titleNoticeLayout)
        if (guiGraphics == null || layout == null) {
            titleNoticeDraggingScrollbar = false
            return
        }
        clampTitleNoticeScroll(layout.maxScroll)
        if (titleNoticeDraggingScrollbar && mouseY != Int.MIN_VALUE && layout.maxScroll > 0) {
            val trackHeight = max(1, (layout.scrollbarBottom - layout.scrollbarTop) - layout.scrollbarHeight)
            val delta = mouseY - titleNoticeDragStartY
            val next = titleNoticeDragStartScroll + (delta * (layout.maxScroll / trackHeight.toDouble())).roundToInt()
            titleNoticeScrollOffset = max(0, min(layout.maxScroll, next))
        }

        DlcScreenCompat.fill(guiGraphics, layout.x, layout.y, layout.right, layout.bottom, 0xCC101215.toInt())
        DlcScreenCompat.fill(guiGraphics, layout.x, layout.y, layout.right, layout.y + 1, 0xFF2A2F36.toInt())
        DlcScreenCompat.fill(guiGraphics, layout.x, layout.bottom - 1, layout.right, layout.bottom, 0xFF2A2F36.toInt())
        DlcScreenCompat.fill(guiGraphics, layout.x, layout.y, layout.x + 1, layout.bottom, 0xFF2A2F36.toInt())
        DlcScreenCompat.fill(guiGraphics, layout.right - 1, layout.y, layout.right, layout.bottom, 0xFF2A2F36.toInt())

        val font = Minecraft.getInstance().font
        val titleY = layout.y + layout.padding
        DlcScreenCompat.drawCenteredString(guiGraphics,
            font,
            DlcTextFormatter.parse(layout.title),
            layout.x + (layout.right - layout.x) / 2,
            titleY,
            0xFFFFFF,
        )
        if (layout.subheadLines.isNotEmpty()) {
            var subheadY = titleY + font.lineHeight + 2
            for (subheadLine in layout.subheadLines) {
                val subheadWidth = font.width(subheadLine)
                var subheadX = layout.x + ((layout.right - layout.x) - subheadWidth) / 2
                if (subheadX < layout.textX) {
                    subheadX = layout.textX
                }
                DlcScreenCompat.drawString(guiGraphics, font, subheadLine, subheadX, subheadY, 0xBFC7D5, false)
                subheadY += layout.lineStep
            }
        }

        var drawY = layout.textTop - titleNoticeScrollOffset
        DlcScreenCompat.enableScissor(guiGraphics, layout.x + 1, layout.textTop, layout.right - 1, layout.textBottom)
        try {
            for (line in layout.bodyLines) {
                if (DlcMarkdownRenderer.isHrLine(line)) {
                    val hrY = drawY + layout.lineStep / 2
                    if (hrY >= layout.textTop && hrY <= layout.textBottom - 1) {
                        DlcScreenCompat.fill(guiGraphics, layout.textX, hrY, layout.textRight, hrY + 1, 0xFF5A5A5A.toInt())
                    }
                    drawY += layout.lineStep
                    continue
                }
                val scale = DlcMarkdownRenderer.getHeadingScale(font, line, layout.textWidth)
                val lineHeight = DlcMarkdownRenderer.getLineHeight(font, line, layout.lineStep, layout.textWidth)
                if (drawY > layout.textBottom - lineHeight) break
                if (drawY + lineHeight <= layout.textTop) {
                    drawY += lineHeight
                    continue
                }
                if (scale > 1.0f) {
                    DlcScreenCompat.pushPose(guiGraphics)
                    DlcScreenCompat.scale(guiGraphics, scale, scale, 1.0f)
                    DlcScreenCompat.drawString(guiGraphics,
                        font,
                        line,
                        (layout.textX / scale).toInt(),
                        (drawY / scale).toInt(),
                        0xFFFFFF,
                        false,
                    )
                    DlcScreenCompat.popPose(guiGraphics)
                } else {
                    DlcScreenCompat.drawString(guiGraphics, font, line, layout.textX, drawY, 0xE6E6E6, false)
                }
                drawY += lineHeight
            }
        } finally {
            DlcScreenCompat.disableScissor(guiGraphics)
        }
        drawTitleNoticeScrollbar(guiGraphics, layout)
    }

    fun handleTitleNoticePanelClick(screen: Screen?, mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (button != 0 || screen == null) return false
        val layout = titleNoticeLayout(screen) ?: return false
        clampTitleNoticeScroll(layout.maxScroll)
        if (!layout.contains(mouseX, mouseY)) return false
        if (layout.isOverScrollbar(mouseX, mouseY)) {
            updateTitleNoticeScrollFromTrack(layout, mouseY)
            titleNoticeDraggingScrollbar = true
            titleNoticeDragStartY = mouseY.toInt()
            titleNoticeDragStartScroll = titleNoticeScrollOffset
            return true
        }
        if (layout.isOverContent(mouseX, mouseY)) {
            var drawY = layout.textTop - titleNoticeScrollOffset
            val font = Minecraft.getInstance().font
            for (line in layout.bodyLines) {
                if (DlcMarkdownRenderer.isHrLine(line)) {
                    drawY += layout.lineStep
                    continue
                }
                val scale = DlcMarkdownRenderer.getHeadingScale(font, line, layout.textWidth)
                val lineHeight = DlcMarkdownRenderer.getLineHeight(font, line, layout.lineStep, layout.textWidth)
                if (drawY > layout.textBottom - lineHeight) break
                if (mouseY >= drawY && mouseY < drawY + lineHeight) {
                    val relX = mouseX.toInt() - layout.textX
                    val maxWidth = (font.width(line) * scale).roundToInt()
                    if (relX >= 0 && relX <= maxWidth) {
                        val styleX = if (scale > 1.0f) (relX / scale).toInt() else relX
                        val style = findStyleAt(line, styleX)
                        DlcScreenCompat.openClickEvent(style?.clickEvent)
                    }
                    return true
                }
                drawY += lineHeight
            }
        }
        return true
    }

    fun handleTitleNoticePanelScroll(screen: Screen?, mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        val layout = screen?.let(::titleNoticeLayout) ?: return false
        if (!layout.contains(mouseX, mouseY)) return false
        clampTitleNoticeScroll(layout.maxScroll)
        if (layout.maxScroll > 0 && verticalAmount != 0.0) {
            titleNoticeScrollOffset -= (verticalAmount * layout.lineStep).roundToInt()
            clampTitleNoticeScroll(layout.maxScroll)
        }
        return true
    }

    fun handleTitleNoticePanelDrag(screen: Screen?, mouseX: Double, mouseY: Double, button: Int, dragX: Double, dragY: Double): Boolean {
        if (button != 0 || !titleNoticeDraggingScrollbar || screen == null) return false
        val layout = titleNoticeLayout(screen)
        if (layout == null || layout.maxScroll <= 0) {
            titleNoticeDraggingScrollbar = false
            return false
        }
        val trackHeight = max(1, (layout.scrollbarBottom - layout.scrollbarTop) - layout.scrollbarHeight)
        val delta = mouseY.toInt() - titleNoticeDragStartY
        val next = titleNoticeDragStartScroll + (delta * (layout.maxScroll / trackHeight.toDouble())).roundToInt()
        titleNoticeScrollOffset = max(0, min(layout.maxScroll, next))
        return true
    }

    fun handleTitleNoticePanelRelease(screen: Screen?, mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (button != 0) return false
        if (titleNoticeDraggingScrollbar) {
            titleNoticeDraggingScrollbar = false
            return true
        }
        return false
    }

    private fun titleNoticeLayout(screen: Screen): TitleNoticePanelLayout? {
        val config = activeNoticePanel() ?: return null
        val client = Minecraft.getInstance()
        if (titleNotice.resolve(config, client.options.languageCode, ::invalidateNoticeLayout)) {
            invalidateNoticeLayout()
            titleNoticeScrollOffset = 0
            titleNoticeDraggingScrollbar = false
        }
        val panelWidth = DlcConfig.getNoticePanelWidth().coerceIn(120, max(120, screen.width - 8))
        val panelHeight = DlcConfig.getNoticePanelHeight().coerceIn(60, max(60, screen.height - 8))
        val pos = DlcConfig.computeNoticePanelPosition(screen.width, screen.height, panelWidth, panelHeight, 0, 0)
        val x = pos[0].coerceIn(0, max(0, screen.width - panelWidth))
        val y = pos[1].coerceIn(0, max(0, screen.height - panelHeight))
        val right = x + panelWidth
        val bottom = y + panelHeight
        val padding = 6
        val font = client.font
        val lineStep = font.lineHeight + 2
        noticeLayout?.let {
            if (it.x == x && it.y == y && it.right == right && it.bottom == bottom && it.lineStep == lineStep) return it
        }
        val title = titleNotice.title.ifBlank { DlcTextCompat.translatable("dlc_manager.notice_title").string }
        val body = titleNotice.text ?: DlcTextCompat.translatable("dlc_manager.notice.loading").string
        val subhead = titleNotice.subhead
        val titleY = y + padding
        var contentTop = titleY + font.lineHeight + 4
        var subheadLines: List<FormattedCharSequence> = listOf()
        if (subhead.isNotBlank()) {
            subheadLines = wrapMultiline(subhead, max(40, panelWidth - padding * 2))
            if (subheadLines.isNotEmpty()) {
                contentTop += subheadLines.size * lineStep + 2
            }
        }
        val contentBottom = bottom - padding
        val visibleHeight = max(10, contentBottom - contentTop)
        val textX = x + padding
        val scrollbarGap = 4
        val scrollbarWidth = 4
        val textRightNoBar = right - padding
        val textWidthNoBar = max(20, textRightNoBar - textX)

        val markdown = body.takeIf { it.isNotBlank() }?.let(DlcMarkdownRenderer::renderMarkdownComponent)
        var bodyLines = markdown?.let { font.split(it, textWidthNoBar) }.orEmpty()
        var totalContentHeight = computeTotalLineHeight(bodyLines, lineStep, textWidthNoBar)
        var maxScroll = max(0, totalContentHeight - visibleHeight)
        var textRight = textRightNoBar
        var textWidth = textWidthNoBar
        var scrollbarX = textRight - scrollbarWidth

        if (maxScroll > 0) {
            textRight = max(textX + 20, right - padding - scrollbarWidth - scrollbarGap)
            textWidth = max(20, textRight - textX)
            bodyLines = markdown?.let { font.split(it, textWidth) }.orEmpty()
            totalContentHeight = computeTotalLineHeight(bodyLines, lineStep, textWidth)
            maxScroll = max(0, totalContentHeight - visibleHeight)
            scrollbarX = textRight + scrollbarGap
        }

        var scrollbarHeight = max(12, visibleHeight * visibleHeight / max(1, totalContentHeight))
        if (scrollbarHeight > visibleHeight) {
            scrollbarHeight = visibleHeight
        }

        return TitleNoticePanelLayout(
            x, y, right, bottom, padding,
            textX, textRight, contentTop, contentBottom, textWidth,
            lineStep, visibleHeight, totalContentHeight, maxScroll,
            scrollbarX, contentTop, contentBottom, scrollbarWidth, scrollbarHeight,
            title, subheadLines, bodyLines,
        ).also { noticeLayout = it }
    }

    private fun drawTitleNoticeScrollbar(guiGraphics: Any, layout: TitleNoticePanelLayout) {
        if (layout.maxScroll <= 0 || layout.visibleHeight <= 0) return
        val barY = layout.scrollbarYForScroll(titleNoticeScrollOffset)
        DlcScreenCompat.fill(guiGraphics, layout.scrollbarX, layout.scrollbarTop, layout.scrollbarX + layout.scrollbarWidth, layout.scrollbarBottom, 0xFF2B2B2B.toInt())
        DlcScreenCompat.fill(guiGraphics, layout.scrollbarX, barY, layout.scrollbarX + layout.scrollbarWidth, barY + layout.scrollbarHeight, 0xFF6B6B6B.toInt())
    }

    private fun updateTitleNoticeScrollFromTrack(layout: TitleNoticePanelLayout, mouseY: Double) {
        if (layout.maxScroll <= 0 || layout.visibleHeight <= 0) {
            titleNoticeScrollOffset = 0
            return
        }
        val maxTrack = max(1, layout.visibleHeight - layout.scrollbarHeight)
        val barCenter = mouseY.toInt() - layout.scrollbarTop - (layout.scrollbarHeight / 2)
        val next = ((barCenter / maxTrack.toDouble()) * layout.maxScroll).roundToInt()
        titleNoticeScrollOffset = max(0, min(layout.maxScroll, next))
    }

    private fun clampTitleNoticeScroll(maxScroll: Int) {
        if (titleNoticeScrollOffset < 0) {
            titleNoticeScrollOffset = 0
        } else if (titleNoticeScrollOffset > maxScroll) {
            titleNoticeScrollOffset = maxScroll
        }
    }

    private fun computeTotalLineHeight(lines: List<FormattedCharSequence>, lineStep: Int, textWidth: Int): Int {
        var total = 0
        for (line in lines) {
            total += if (DlcMarkdownRenderer.isHrLine(line)) {
                lineStep
            } else {
                DlcMarkdownRenderer.getLineHeight(Minecraft.getInstance().font, line, lineStep, textWidth)
            }
        }
        return total
    }

    private fun wrapMultiline(text: String, maxWidth: Int): List<FormattedCharSequence> {
        return DlcTextFormatter.splitMultiline(Minecraft.getInstance().font, text, maxWidth)
    }

    private class TitleNoticePanelLayout(
        val x: Int,
        val y: Int,
        val right: Int,
        val bottom: Int,
        val padding: Int,
        val textX: Int,
        val textRight: Int,
        val textTop: Int,
        val textBottom: Int,
        val textWidth: Int,
        val lineStep: Int,
        val visibleHeight: Int,
        val totalContentHeight: Int,
        val maxScroll: Int,
        val scrollbarX: Int,
        val scrollbarTop: Int,
        val scrollbarBottom: Int,
        val scrollbarWidth: Int,
        val scrollbarHeight: Int,
        val title: String,
        val subheadLines: List<FormattedCharSequence>,
        val bodyLines: List<FormattedCharSequence>,
    ) {
        fun contains(mouseX: Double, mouseY: Double): Boolean {
            return mouseX >= x && mouseX <= right && mouseY >= y && mouseY <= bottom
        }

        fun isOverContent(mouseX: Double, mouseY: Double): Boolean {
            return mouseX >= textX && mouseX <= textRight && mouseY >= textTop && mouseY <= textBottom
        }

        fun isOverScrollbar(mouseX: Double, mouseY: Double): Boolean {
            if (maxScroll <= 0) return false
            return mouseX >= scrollbarX - 2 && mouseX <= scrollbarX + scrollbarWidth + 2 &&
                mouseY >= scrollbarTop && mouseY <= scrollbarBottom
        }

        fun scrollbarYForScroll(scrollOffset: Int): Int {
            if (maxScroll <= 0) return scrollbarTop
            val maxTrack = max(1, visibleHeight - scrollbarHeight)
            return scrollbarTop + ((scrollOffset / maxScroll.toFloat()) * maxTrack).toInt()
        }
    }

    private fun findStyleAt(sequence: FormattedCharSequence, x: Int): Style? {
        var width = 0
        var result: Style? = null
        sequence.accept { _, style, codePoint ->
            if (result != null) {
                return@accept false
            }
            val text = String(Character.toChars(codePoint))
            val charWidth = Minecraft.getInstance().font.width(text)
            if (width + charWidth > x) {
                result = style
                return@accept false
            }
            width += charWidth
            true
        }
        return result
    }

    fun canOpenServerManager(): Boolean {
        if (!DlcConfig.isServerSupportOn()) return false
        val minecraft = Minecraft.getInstance()
        if (minecraft.player == null) return false
        if (minecraft.hasSingleplayerServer()) return false
        return DlcScreenCompat.hasCommandPermission(minecraft.player, 2)
    }

    fun openManagerFromCommand() {
        val minecraft = Minecraft.getInstance()
        val parent = minecraft.screen
        val managerScreen: Screen = DlcManagerScreen(parent)
        if (DlcRemoteManager.tryShowFromManager(managerScreen)) return
        minecraft.setScreen(managerScreen)
    }

    fun openSelfUpdateFromCommand() {
        val minecraft = Minecraft.getInstance()
        minecraft.setScreen(DlcSelfUpdateScreen(minecraft.screen, null))
    }

    fun openUpdateManagerFromCommand() {
        val minecraft = Minecraft.getInstance()
        DlcUpdateClient.openUpdateManager(minecraft.screen)
    }

    fun openUpdatePromptFromCommand() {
        val minecraft = Minecraft.getInstance()
        val result = DlcUpdateService.checkForUpdates()
        if (!result.hasUpdates()) {
            DlcScreenCompat.addOrUpdatePeriodicNotification(
                DlcScreenCompat.toastManager(minecraft),
                DlcTextCompat.translatable("dlc_manager.update.no_updates"),
                DlcTextCompat.empty(),
            )
            return
        }
        DlcUpdateClient.showPrompt(minecraft.screen, result)
    }

    fun openServerManagerFromCommand() {
        if (!canOpenServerManager()) return
        openServerManagerFromIngame(null)
    }

    fun openUiPageFromCommand(page: String?): Boolean {
        val normalized = page?.trim()?.lowercase() ?: "manager"
        val minecraft = minecraftOrNull() ?: return false
        return when (normalized) {
            "", "manager", "main" -> {
                minecraft.execute { openManagerFromCommand() }
                true
            }
            "presets", "preset" -> {
                if (!DlcConfig.isPresetFuncOn()) return false
                minecraft.execute {
                    val mc = Minecraft.getInstance()
                    mc.setScreen(com.cozooo.dlc_manager.client.screen.DlcPresetManagerScreen(mc.screen))
                }
                true
            }
            "packs", "pack" -> {
                if (!DlcConfig.isPackFuncOn()) return false
                minecraft.execute {
                    val mc = Minecraft.getInstance()
                    mc.setScreen(DlcPackManagerScreen(mc.screen))
                }
                true
            }
            "notice" -> {
                minecraft.execute { DlcNoticeManager.forceShow(Minecraft.getInstance().screen) }
                true
            }
            "update" -> {
                minecraft.execute { openUpdatePromptFromCommand() }
                true
            }
            "updatemanager" -> {
                minecraft.execute { openUpdateManagerFromCommand() }
                true
            }
            "selfupdate" -> {
                minecraft.execute { openSelfUpdateFromCommand() }
                true
            }
            "server" -> {
                if (!canOpenServerManager()) return false
                minecraft.execute { openServerManagerFromCommand() }
                true
            }
            "settings", "config" -> {
                minecraft.execute {
                    val mc = Minecraft.getInstance()
                    mc.setScreen(com.cozooo.dlc_manager.client.screen.DlcConfigScreen(mc.screen))
                }
                true
            }
            else -> false
        }
    }

    fun openServerManagerFromIngame(parent: Screen?) {
        val minecraft = Minecraft.getInstance()
        val current = minecraft.currentServer?.let(::createEntryFromServer)
            ?: return minecraft.setScreen(DlcServerListScreen(parent))
        DlcServerList.load()
        val key = current.getKey()
        val entry = DlcServerList.getEntries().firstOrNull { it.getKey() == key } ?: current
        if (entry.password.isNullOrBlank()) {
            minecraft.setScreen(DlcServerPasswordScreen(parent, entry, false, true))
            return
        }
        val name = currentPlayerName()
        val uuid = currentPlayerUuid()
        clientTasks.launch {
            val info = serverRequest { DlcServerConnection.fetchServerInfo(entry, 5000, name, uuid) }
            if (info == null) {
                minecraft.setScreen(DlcServerPasswordScreen(parent, entry, false, true))
                return@launch
            }
            DlcServerList.rememberConnection(entry)
            DlcServerCache.put(entry.getKey(), info)
            minecraft.setScreen(DlcServerManagerScreen(parent, entry, info, openedFromIngame = true))
        }
    }

    private sealed interface StartupPrompt {
        class SelfUpdate(val result: DlcSelfUpdateService.SelfUpdateResult) : StartupPrompt
        class Modpack(val result: DlcPackReleaseUpdateService.CheckResult) : StartupPrompt
        class Changelog(val text: String, val marker: String) : StartupPrompt
        class Update(val result: UpdateCheckResult) : StartupPrompt
        class Required(val missing: List<DlcRequiredEntry>) : StartupPrompt
    }

    fun runStartupChecksAsync(screen: Screen?) {
        if (startupChecksStarted) return
        if (DlcUpdateClient.startPendingFromTitle(screen) || DlcUpdateClient.showPendingResult(screen)) return
        DlcServerApi.start(null)
        DlcServerApi.setClientStateChangedListener { Minecraft.getInstance().execute(DlcManagerScreen::refreshCurrentOpenScreen) }
        ensurePackArchiveRoot(DlcPaths.dlcRoot())
        DlcPackRecovery.recover(DlcPaths.gameDir(), DlcPaths.dlcRoot())
        uninstallIncompatiblePacksForCurrentVersion()
        DlcStartupStateSync.syncOnStartup()
        startupChecksStarted = true
        clientTasks.launch {
            LOGGER.info("[dlc-manager] startup check begin")
            val start = TimeSource.Monotonic.markNow()
            val prompts = try {
                collectStartupPrompts()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LOGGER.error("[dlc-manager] startup check failed", error)
                return@launch
            }
            LOGGER.info("[dlc-manager] startup check finished in {}ms", start.elapsedNow().inWholeMilliseconds)
            if (Minecraft.getInstance().screen !is TitleScreen || DlcUpdateClient.showPendingResult(screen)) return@launch
            showStartupPrompts(screen, prompts.iterator())
        }
    }

    private suspend fun collectStartupPrompts(): List<StartupPrompt> = withContext(Dispatchers.IO) {
        val updateManagerOn = DlcConfig.isUpdateManagerOn()
        val selfUpdateOn = DlcConfig.isSelfUpdateAutoCheckOn()
        val root = DlcPaths.dlcRoot()
        if (!DlcStartupRequirements.usesEarlyInstallation()) {
            DlcModpackAutoUpdater.awaitIfConfigured(false) { LOGGER.info("[dlc-manager] {}", it) }
        }
        val selfUpdate = if (selfUpdateOn) async { checkSelfUpdate() } else null
        // 自动更新已经在引导阶段或上面的 awaitIfConfigured 检查过清单。
        val checked = DlcConfig.isModpackAutoUpdateOn() || DlcConfig.isModpackForceUpdateOn()
        val pack = if (checked || DlcStartupRequirements.skippedModpackUpdate()) null else checkModpackUpdate(DlcUpdateVersion.load(root))
        val changelog = if (updateManagerOn) pendingChangelog(root) else null
        val update = if (updateManagerOn && !DlcUpdateClient.isPrompted()) checkLocalUpdate() else null
        val start = TimeSource.Monotonic.markNow()
        val missing = DlcRequiredManager.collectMissingDownloadsForPrompt()
        LOGGER.info(
            "[dlc-manager] required check done: hasRequired={}, missingCount={}, took={}ms",
            missing.isNotEmpty(), missing.size, start.elapsedNow().inWholeMilliseconds,
        )
        val required = if (missing.isEmpty()) null else StartupPrompt.Required(missing)
        listOfNotNull(selfUpdate?.await(), pack, changelog, update, required)
    }

    private fun checkSelfUpdate(): StartupPrompt.SelfUpdate? {
        val start = TimeSource.Monotonic.markNow()
        val result = DlcSelfUpdateService.checkForUpdate()
        val skipped = result.hasUpdate && DlcSelfUpdateService.isPromptSkippedForUpdate(result)
        val show = result.hasUpdate && !skipped
        LOGGER.info(
            "[dlc-manager] self update check done: hasUpdate={}, promptSkipped={}, took={}ms",
            show, skipped, start.elapsedNow().inWholeMilliseconds,
        )
        return if (show) StartupPrompt.SelfUpdate(result) else null
    }

    private suspend fun checkModpackUpdate(version: DlcUpdateVersion): StartupPrompt.Modpack? {
        val manifestUrl = DlcConfig.getUpdateManifestUrl().takeIf { it.isNotBlank() } ?: return null
        val start = TimeSource.Monotonic.markNow()
        val side = DlcPackReleaseUpdateService.Side.CLIENT
        val result = DlcPackReleaseUpdateService.checkForUpdates(
            DlcConfig.getModpackUrl(), manifestUrl, version.base?.takeIf { it.isNotBlank() } ?: "1.0.0",
            version.dlc?.takeIf { it.isNotBlank() }, side,
        )
        val available = result.hasUpdate
        val skipped = available && DlcPackReleaseUpdateService.isPromptSkippedForUpdate(result, side)
        val downloaded = available && DlcPackReleaseUpdateService.hasDownloadedClientPackages(result)
        val show = available && !downloaded && !skipped
        LOGGER.info(
            "[dlc-manager] pack update check done: hasUpdate={}, alreadyDownloaded={}, promptSkipped={}, took={}ms",
            show, downloaded, skipped, start.elapsedNow().inWholeMilliseconds,
        )
        return if (show) StartupPrompt.Modpack(result) else null
    }

    private fun pendingChangelog(root: Path): StartupPrompt.Changelog? {
        val version = DlcUpdateVersion.load(root)
        val base = version.base
        val dlc = version.dlc
        val previous = version.changelogShown?.takeIf { it.isNotBlank() } ?: return null
        val shown = if (isPairMarker(previous)) previous else composeChangelogMarker(base, previous).also {
            version.changelogShown = it
            version.save(root)
        }
        val marker = composeChangelogMarker(base, dlc)
        if (dlc.isNullOrBlank() || isSameChangelogMarker(shown, marker, dlc)) return null
        val pending = collectPendingChangelogMeta(shown, marker, base, dlc)
        if (pending.isEmpty()) return null
        val text = buildPendingChangelogText(pending, DlcPlatformServices.languageCode())
        return if (text.isBlank()) null else StartupPrompt.Changelog(text, marker)
    }

    private fun checkLocalUpdate(): StartupPrompt.Update? {
        val start = TimeSource.Monotonic.markNow()
        val result = DlcUpdateService.checkForUpdates()
        val available = result.hasUpdates()
        val skipped = available && DlcUpdateService.isPromptSkippedForUpdate(result)
        val show = available && !skipped
        LOGGER.info(
            "[dlc-manager] update check done: hasUpdate={}, count={}, promptSkipped={}, took={}ms",
            show, result.updates.size, skipped, start.elapsedNow().inWholeMilliseconds,
        )
        return if (show) StartupPrompt.Update(result) else null
    }

    private fun showStartupPrompts(fallback: Screen?, prompts: Iterator<StartupPrompt>) {
        if (!prompts.hasNext()) {
            DlcNoticeManager.showFromTitle(fallback)
            return
        }
        val continuation = object : Screen(DlcTextCompat.empty()) {
            private var started = false

            override fun init() {
                if (started) return
                started = true
                val client = Minecraft.getInstance()
                showStartupPrompts(fallback, prompts)
                if (client.screen === this) client.setScreen(fallback)
            }

            override fun shouldCloseOnEsc() = false
        }
        val next = when (val prompt = prompts.next()) {
            is StartupPrompt.SelfUpdate -> DlcSelfUpdateScreen(continuation, prompt.result, true)
            is StartupPrompt.Modpack -> DlcModpackUpdateScreen(continuation, prompt.result, allowSkipThisUpdate = true)
            is StartupPrompt.Changelog -> DlcUpdateChangelogScreen(continuation, prompt.text) {
                val root = DlcPaths.dlcRoot()
                DlcUpdateVersion.load(root).apply {
                    changelogShown = prompt.marker
                    save(root)
                }
                Minecraft.getInstance().setScreen(continuation)
            }
            is StartupPrompt.Update -> {
                DlcUpdateClient.markPrompted()
                DlcUpdatePromptScreen(continuation, prompt.result, true)
            }
            is StartupPrompt.Required -> {
                DlcRequiredManager.markPrompted()
                DlcRequiredDownloadScreen(continuation, prompt.missing)
            }
        }
        Minecraft.getInstance().setScreen(next)
    }

    private fun collectPendingChangelogMeta(
        shownMarker: String?,
        currentMarker: String?,
        currentBaseVersion: String?,
        currentDlcVersion: String?,
    ): List<DlcUpdateMeta> {
        if (shownMarker.isNullOrBlank() ||
            currentMarker.isNullOrBlank() ||
            currentBaseVersion.isNullOrBlank() ||
            currentDlcVersion.isNullOrBlank()
        ) {
            return listOf()
        }
        val shown = shownMarker.trim()
        val currentBase = safeVersion(currentBaseVersion)
        val currentDlc = safeVersion(currentDlcVersion)
        val shownBase = extractBaseFromMarker(shown)
        val shownDlc = extractDlcFromMarker(shown)
        if (!isPairMarker(shown) && shownDlc == currentDlc) {
            return listOf()
        }
        if (isPairMarker(shown) && shownBase == currentBase && shownDlc == currentDlc) {
            val latest = DlcUpdateService.loadMetaForVersion(currentBase, currentDlc) ?: return listOf()
            val fromMarker = composeChangelogMarker(latest.baseOld, latest.dlcOld)
            val toMarker = composeChangelogMarker(resolveMetaTargetBase(latest), resolveMetaTargetDlc(latest))
            return if (fromMarker == shown && toMarker == currentMarker.trim()) {
                listOf(latest)
            } else {
                listOf()
            }
        }
        val history = ArrayDeque<DlcUpdateMeta>()
        val visited = mutableSetOf<String>()
        var cursorBase = currentBase
        var cursorDlc = currentDlc
        val pairShown = isPairMarker(shown)
        while (cursorDlc.isNotBlank() &&
            !(if (pairShown) cursorBase == shownBase && cursorDlc == shownDlc else cursorDlc == shownDlc) &&
            visited.add(composeChangelogMarker(cursorBase, cursorDlc))
        ) {
            val meta = DlcUpdateService.loadMetaForVersion(cursorBase, cursorDlc) ?: break
            val oldBase = resolveMetaSourceBase(meta)
            val oldDlc = resolveMetaSourceDlc(meta)
            val newBase = resolveMetaTargetBase(meta)
            val newDlc = resolveMetaTargetDlc(meta)
            if (oldBase.isBlank() || oldDlc.isBlank() || newBase.isBlank() || newDlc.isBlank()) break
            if (cursorBase != newBase || cursorDlc != newDlc) break
            history.addFirst(meta)
            cursorBase = oldBase
            cursorDlc = oldDlc
        }
        val reached = if (pairShown) shownBase == cursorBase && shownDlc == cursorDlc else shownDlc == cursorDlc
        return if (reached) history else emptyList()
    }

    private fun buildPendingChangelogText(metas: List<DlcUpdateMeta>, lang: String?): String = buildString {
        for (meta in metas) {
            val log = meta.resolveChangelog(lang)
            if (log.isBlank()) continue
            if (isNotEmpty()) append("\n\n")
            val fromMarker = composeChangelogMarker(meta.baseOld, meta.dlcOld)
            val toMarker = composeChangelogMarker(resolveMetaTargetBase(meta), resolveMetaTargetDlc(meta))
            append(fromMarker)
            if (fromMarker != toMarker) {
                append(" -> ").append(toMarker)
            }
            appendLine().append(log.trim())
        }
    }

    private fun isSameChangelogMarker(shown: String?, currentMarker: String?, currentDlc: String?): Boolean {
        if (shown.isNullOrBlank()) return false
        val normalizedShown = shown.trim()
        if (isPairMarker(normalizedShown)) {
            return normalizedShown == (currentMarker ?: "").trim()
        }
        return safeVersion(normalizedShown) == safeVersion(currentDlc)
    }

    private fun isPairMarker(marker: String?): Boolean {
        return marker != null && marker.indexOf('+') > 0
    }

    private fun extractDlcFromMarker(marker: String?): String {
        if (marker.isNullOrBlank()) return safeVersion(null)
        val plus = marker.lastIndexOf('+')
        return if (plus >= 0 && plus + 1 < marker.length) {
            safeVersion(marker.substring(plus + 1))
        } else {
            safeVersion(marker)
        }
    }

    private fun extractBaseFromMarker(marker: String?): String {
        if (marker.isNullOrBlank()) return safeVersion(null)
        val plus = marker.indexOf('+')
        return if (plus > 0) {
            safeVersion(marker.substring(0, plus))
        } else {
            safeVersion(null)
        }
    }

    private fun composeChangelogMarker(base: String?, dlc: String?): String {
        return safeVersion(base) + "+" + safeVersion(dlc)
    }

    private fun resolveMetaSourceDlc(meta: DlcUpdateMeta?): String {
        return safeVersion(meta?.dlcOld)
    }

    private fun resolveMetaTargetDlc(meta: DlcUpdateMeta?): String {
        if (meta == null) return safeVersion(null)
        val dlcNew = meta.dlcNew
        if (dlcNew.isNullOrBlank()) {
            return resolveMetaSourceDlc(meta)
        }
        return safeVersion(dlcNew)
    }

    private fun resolveMetaSourceBase(meta: DlcUpdateMeta?): String {
        return safeVersion(meta?.baseOld)
    }

    private fun resolveMetaTargetBase(meta: DlcUpdateMeta?): String {
        if (meta == null) return safeVersion(null)
        val baseNew = meta.baseNew
        if (baseNew.isNullOrBlank()) {
            return resolveMetaSourceBase(meta)
        }
        return safeVersion(baseNew)
    }

    private fun safeVersion(value: String?): String {
        return if (value.isNullOrBlank()) "1.0.0" else value.trim()
    }

    fun syncEnabledResourcePacks() {
        syncResourcePacks(true, "startup")
    }

    fun syncResourcePacks(triggerReload: Boolean, source: String?): Boolean {
        val minecraft = minecraftOrNull() ?: return false
        val eventSource = if (source.isNullOrBlank()) "api" else source
        minecraft.execute { applyResourcePackSyncOnRenderThread(minecraft, triggerReload, eventSource) }
        return true
    }

    private fun applyResourcePackSyncOnRenderThread(minecraft: Minecraft, triggerReload: Boolean, eventSource: String) {
        val repo = minecraft.resourcePackRepository
        try {
            repo.reload()
            val selected = LinkedHashSet(repo.selectedIds)
            val originalSelected = LinkedHashSet(selected)
            var modified = false
            val grouped = DlcScanner().scan()
            val resourcePacks = (grouped.getOrDefault(DlcType.RESOURCE_PACK, listOf()) ?: listOf()).filterNotNull()
            for (item in resourcePacks) {
                val sourcePath = item.getSourcePath() ?: continue
                val fileName = sourcePath.fileName.toString()
                var packId = resolvePackId(repo, fileName)
                if (item.isEnabled()) {
                    if (packId == null) {
                        val target = Path.of(minecraft.resourcePackDirectory.toString(), fileName)
                        copyRecursive(sourcePath, target)
                        repo.reload()
                        packId = resolvePackId(repo, fileName)
                        modified = true
                    }
                    if (packId != null && !isPackSelected(repo, selected, fileName)) {
                        if (selected.add(packId)) {
                            modified = true
                        }
                    }
                } else {
                    if (selected.removeIf { id -> isMatchingPackId(id, fileName) }) {
                        modified = true
                    }
                }
            }
            if (modified || selected != originalSelected) {
                repo.setSelected(selected)
                minecraft.options.resourcePacks = ArrayList(selected)
                minecraft.options.save()
            }
            if (triggerReload && (modified || selected != originalSelected || eventSource != "startup")) {
                DlcScreenCompat.addOrUpdatePeriodicNotification(
                    DlcScreenCompat.toastManager(minecraft),
                    DlcTextCompat.translatable("dlc_manager.toast.reload_title"),
                    DlcTextCompat.translatable("dlc_manager.toast.reload_start"),
                )
                com.cozooo.dlc_manager.core.control.DlcControlEvents.fireReloadTriggered("resource_pack", "start", eventSource)
                minecraft.reloadResourcePacks().thenRun {
                    minecraft.execute {
                        for (item in resourcePacks) {
                            item.getId()?.let { id ->
                                com.cozooo.dlc_manager.core.DlcRuntimeState.updateBaseline(id, item.isEnabled())
                                com.cozooo.dlc_manager.core.DlcRuntimeState.clearPendingReload(id)
                            }
                        }
                        DlcScreenCompat.addOrUpdatePeriodicNotification(
                            DlcScreenCompat.toastManager(minecraft),
                            DlcTextCompat.translatable("dlc_manager.toast.reload_title"),
                            DlcTextCompat.translatable("dlc_manager.toast.reload_done"),
                        )
                        com.cozooo.dlc_manager.core.control.DlcControlEvents.fireReloadTriggered("resource_pack", "done", eventSource)
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun isMatchingPackId(id: String?, fileName: String?): Boolean {
        if (id.isNullOrBlank() || fileName.isNullOrBlank()) return false
        return id.endsWith(fileName)
    }

    private fun createEntryFromServer(data: ServerData): DlcServerEntry {
        val entry = DlcServerEntry()
        entry.name = data.name
        //? if >=26.1 {
        //val ip = data.ip
        //?}
        //? if <26.1 {
        val ip = data.ip ?: ""
        //?}
        var host = ip
        var port = 25565
        if (ip.startsWith("[") && ip.contains("]")) {
            val end = ip.indexOf(']')
            if (end > 1) {
                host = ip.substring(1, end)
                if (end + 1 < ip.length && ip[end + 1] == ':') {
                    port = parseMinecraftPort(ip.substring(end + 2), port)
                }
            }
        } else {
            val index = ip.lastIndexOf(':')
            if (index > 0 && index < ip.length - 1 && ip.indexOf(':') == index) {
                host = ip.substring(0, index)
                port = parseMinecraftPort(ip.substring(index + 1), port)
            }
        }
        entry.host = host
        entry.port = port
        return entry
    }

    private fun parseMinecraftPort(value: String, fallback: Int): Int {
        return value.toIntOrNull()?.takeIf { it in 1..65535 } ?: fallback
    }

    private fun currentPlayerName(): String? {
        val minecraft = Minecraft.getInstance()
        val profile = minecraft.player?.gameProfile
        val name = profile?.name
        if (!name.isNullOrBlank()) {
            return name
        }
        return DlcPlatformServices.playerName()
    }

    private fun currentPlayerUuid(): String? {
        val minecraft = Minecraft.getInstance()
        val id = minecraft.player?.gameProfile?.id
        if (id != null) {
            return id.toString()
        }
        return DlcPlatformServices.playerUuid()
    }

    private fun resolvePackId(repo: PackRepository, fileName: String): String? {
        val fileId = "file/$fileName"
        return when {
            repo.isAvailable(fileId) -> fileId
            repo.isAvailable(fileName) -> fileName
            else -> repo.availableIds.firstOrNull { it.endsWith(fileName) }
        }
    }

    private fun isPackSelected(repo: PackRepository, selected: Set<String>, fileName: String): Boolean =
        selected.any { repo.isAvailable(it) && it.endsWith(fileName) }

    private fun ensurePackArchiveRoot(dlcRoot: Path) {
        try {
            dlcRoot.resolve("pack").createDirectories()
        } catch (_: IOException) {
        }
    }

    @OptIn(ExperimentalPathApi::class)
    private fun copyRecursive(source: Path, target: Path) {
        if (!source.isDirectory()) {
            target.parent.createDirectories()
            source.copyTo(target, overwrite = true)
            return
        }
        source.visitFileTree {
            onPreVisitDirectory { dir, _ ->
                target.resolve(source.relativize(dir)).createDirectories()
                FileVisitResult.CONTINUE
            }
            onVisitFile { file, _ ->
                file.copyTo(target.resolve(source.relativize(file)), overwrite = true)
                FileVisitResult.CONTINUE
            }
        }
    }

    private fun uninstallIncompatiblePacksForCurrentVersion() {
        try {
            val reports = DlcPackUpdateCoordinator(DlcPaths.gameDir(), DlcPaths.dlcRoot()).uninstallIncompatibleForCurrentVersion()
            if (reports.isNotEmpty()) {
                LOGGER.info("[dlc-manager] auto uninstalled incompatible DLC packs: count={}", reports.size)
            }
        } catch (ex: Exception) {
            LOGGER.warn("[dlc-manager] failed to auto uninstall incompatible DLC packs", ex)
        }
    }

    private fun minecraftOrNull(): Minecraft? = try {
        Minecraft.getInstance()
    } catch (_: NullPointerException) {
        null
    }
}
