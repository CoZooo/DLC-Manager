package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.cozooo.dlc_manager.client.core.DlcFilePicker
import com.cozooo.dlc_manager.client.core.DlcMarkdownRenderer
import com.cozooo.dlc_manager.client.core.DlcTextFormatter
import com.cozooo.dlc_manager.client.pack.DlcPackMetadata
import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.server.DlcServerPackInfo
import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import java.io.ByteArrayInputStream
import java.nio.file.Path
import java.util.Base64

class DlcServerPackManagerScreen(
    private val parent: Screen?,
    private val entry: DlcServerEntry,
) : DlcPackPageScreen(DlcUiPage.SERVER_PACKS, parent, DlcTextCompat.translatable("dlc_manager.server.pack.manager_title")) {
    private val scope by lazy { serverPageScope() }
    private var refreshJob: Job? = null
    private var savingOrder: Job? = null
    private var queuedOrder: List<String>? = null
    private var dirty = false
    private var started = false
    private val pendingInstalls = mutableMapOf<String, PackEntry>()
    private val pendingUninstalls = mutableSetOf<String>()
    private var archiveGroups: List<PackGroup> = emptyList()
    private var entryOrder: List<String> = emptyList()
    private var currentOrder: List<String> = emptyList()
    private val selectedVersionByIdentifier = LinkedHashMap<String, String>()
    private var status: Component? = null
    private var loading = false
    private var working = false
    private var iconTextureSerial = 0

    fun refresh(finalStatus: Component? = null) {
        started = true
        loading = true
        dirty = true
        status = DlcTextCompat.translatable("dlc_manager.server.files_loading")
        refreshJob?.cancel()
        refreshJob = scope.launch {
            savingOrder?.join()
            val result = serverRequest { DlcServerConnection.fetchPackList(entry, TIMEOUT_MS) }
            loading = false
            if (result == null) {
                releaseIconTextures()
                archiveGroups = emptyList()
                entryOrder = emptyList()
                currentOrder = emptyList()
                status = DlcTextCompat.translatable("dlc_manager.server.pack.load_failed")
            } else {
                rebuildEntries(result.packs, result.order)
                status = finalStatus ?: DlcTextCompat.translatable("dlc_manager.pack.archive_count", archiveGroups.sumOf { it.versions.size })
            }
            dirty = true
        }
    }

    private fun importPack() {
        val zip: Path = DlcFilePicker.pickAnyFile(DlcTextCompat.translatable("dlc_manager.pack.import").string) ?: return
        startWork(DlcTextCompat.translatable("dlc_manager.pack.importing"), DlcTextCompat.translatable("dlc_manager.pack.import_staged", zip.fileName.toString())) {
            try {
                val ok = DlcServerConnection.importPackPackage(entry, TIMEOUT_MS, zip)
                if (!ok) DlcTextCompat.translatable("dlc_manager.pack.import_failed", "upload failed") else null
            } catch (error: Exception) {
                DlcTextCompat.translatable("dlc_manager.pack.import_failed", error.message ?: error.javaClass.simpleName)
            }
        }
    }

    private fun applyPendingChanges() {
        if (!canEditPacks() || !hasPendingChanges()) return
        if (pendingInstalls.isEmpty() && pendingUninstalls.isEmpty()) {
            startWork(DlcTextCompat.translatable("dlc_manager.pack.applying"), DlcTextCompat.translatable("dlc_manager.pack.order_applied")) {
                val orderResponse = try {
                    DlcServerConnection.savePackOrder(entry, TIMEOUT_MS, currentOrder)
                } catch (error: Exception) {
                    return@startWork DlcTextCompat.translatable("dlc_manager.pack.apply_failed", error.message ?: error.javaClass.simpleName)
                }
                if (orderResponse == null || !orderResponse.ok) {
                    return@startWork DlcTextCompat.translatable("dlc_manager.pack.apply_failed", orderResponse?.message ?: "save order failed")
                }
                null
            }
            return
        }
        working = true
        dirty = true
        val screen = DlcServerPackApplyScreen(
            this, entry, currentOrder.toList(), pendingUninstalls.toList(), pendingInstalls.values.map { it.archivePath },
        )
        scope.launch {
            savingOrder?.join()
            val client = Minecraft.getInstance()
            if (client.screen === this@DlcServerPackManagerScreen) client.setScreen(screen) else working = false
        }
    }

    fun finishServerPackApply(success: Boolean, message: String?) {
        working = false
        if (success) {
            pendingInstalls.clear()
            pendingUninstalls.clear()
            refresh(DlcTextCompat.translatable("dlc_manager.pack.apply_success"))
        } else {
            status = DlcTextCompat.translatable("dlc_manager.pack.apply_failed", message ?: "failed")
            dirty = true
        }
    }

    fun showServerRestartPrompt() {
        Minecraft.getInstance().setScreen(DlcConfirmScreen({ restart ->
            if (restart) {
                scope.launch { serverRequest { DlcServerConnection.restartServer(entry, TIMEOUT_MS) } }
            }
            Minecraft.getInstance().setScreen(this)
        }, DlcTextCompat.translatable("dlc_manager.server.restart_title"), DlcTextCompat.translatable("dlc_manager.server.restart_prompt"), DlcTextCompat.translatable("dlc_manager.restart_now"), DlcTextCompat.translatable("dlc_manager.restart_later")))
    }

    private fun startWork(workingText: Component, successText: Component, action: () -> Component?) {
        if (!canEditPacks()) return
        working = true
        status = workingText
        dirty = true
        scope.launch {
            savingOrder?.join()
            val error = try {
                withContext(Dispatchers.IO) { action() }
            } finally {
                working = false
                dirty = true
            }
            if (error == null) refresh(successText) else status = error
        }
    }

    private fun toggleInstall(group: PackGroup) {
        val pack = group.displayEntry
        if (pendingInstalls[pack.identifier] === pack) {
            pendingInstalls.remove(pack.identifier)
            dirty = true
            return
        }
        if (pendingUninstalls.remove(pack.identifier)) {
            dirty = true
            return
        }
        if (isEntryCurrentlyInstalled(pack)) {
            pendingUninstalls.add(pack.identifier)
        } else {
            pendingInstalls[pack.identifier] = pack
            pendingUninstalls.remove(pack.identifier)
        }
        dirty = true
    }

    private fun confirmDelete(pack: PackEntry) {
        val prompt = if (isIdentifierInstalled(pack.identifier)) {
            DlcTextCompat.translatable("dlc_manager.pack.delete_confirm_uninstall", pack.displayNameText)
        } else {
            DlcTextCompat.translatable("dlc_manager.pack.delete_confirm", pack.displayNameText)
        }
        Minecraft.getInstance().setScreen(DlcConfirmScreen({ accepted ->
            Minecraft.getInstance().setScreen(this)
            if (accepted) {
                val successText = if (isIdentifierInstalled(pack.identifier)) {
                    DlcTextCompat.translatable("dlc_manager.pack.delete_uninstalled_success", pack.displayNameText)
                } else {
                    DlcTextCompat.translatable("dlc_manager.pack.delete_success", pack.displayNameText)
                }
                startWork(DlcTextCompat.translatable("dlc_manager.pack.delete"), successText) {
                    val response = try {
                        DlcServerConnection.deletePack(entry, TIMEOUT_MS, pack.archivePath)
                    } catch (error: Exception) {
                        return@startWork DlcTextCompat.translatable("dlc_manager.pack.delete_failed", error.message ?: error.javaClass.simpleName)
                    }
                    if (response == null || !response.ok) DlcTextCompat.translatable("dlc_manager.pack.delete_failed", response?.message ?: pack.displayNameText) else null
                }
            }
        }, DlcTextCompat.translatable("dlc_manager.pack.delete_confirm_title"), prompt, DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()))
    }

    private fun confirmOpenLink(pack: PackEntry, key: String) {
        val url = pack.links[key]
        if (url.isNullOrBlank()) return
        Minecraft.getInstance().setScreen(DlcConfirmScreen({ accepted ->
            Minecraft.getInstance().setScreen(this)
            if (accepted) {
                DlcScreenCompat.openUri(url)
            }
        }, DlcTextCompat.translatable("dlc_manager.pack.open_link_title"), DlcTextCompat.translatable("dlc_manager.pack.open_link_prompt", url), DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()))
    }

    private fun moveGroup(index: Int, delta: Int) {
        val target = index + delta
        if (target !in archiveGroups.indices || index !in archiveGroups.indices) return
        val groups = archiveGroups.toMutableList()
        val moved = groups.removeAt(index)
        groups.add(target, moved)
        archiveGroups = groups
        currentOrder = groups.map { it.orderKey }
        saveOrderLive(currentOrder)
        dirty = true
    }

    private fun saveOrderLive(order: List<String>) {
        queuedOrder = order.toList()
        if (savingOrder?.isActive == true) return
        savingOrder = scope.launch {
            while (true) {
                val latest = queuedOrder ?: break
                queuedOrder = null
                serverRequest { DlcServerConnection.savePackOrder(entry, TIMEOUT_MS, latest) }
            }
        }
    }

    private fun onBackOrCancel() {
        if (hasPendingChanges()) {
            pendingInstalls.clear()
            pendingUninstalls.clear()
            currentOrder = entryOrder.toList()
            saveOrderLive(entryOrder)
            sortGroupsByCurrentOrder()
            status = DlcTextCompat.translatable("dlc_manager.pack.changes_cancelled")
            dirty = true
            return
        }
        returnToParent()
    }

    private fun returnToParent() {
        refreshJob?.cancel()
        releaseIconTextures()
        Minecraft.getInstance().setScreen(parent)
    }

    private fun rebuildEntries(packs: List<DlcServerPackInfo>, order: List<String>) {
        val pendingInstallKeys = pendingInstalls.mapValues { it.value.key }
        releaseIconTextures()
        val entries = packs.filter {
            !it.identifier.isNullOrBlank() && !it.version.isNullOrBlank() && !it.archivePath.isNullOrBlank()
        }.map(::toEntry)
        val groups = groupEntries(entries)
        entryOrder = normalizeGroupOrder(order, groups)
        currentOrder = entryOrder.toList()
        archiveGroups = groups
        selectedVersionByIdentifier.clear()
        groups.associateTo(selectedVersionByIdentifier) { it.identifier to it.selectedVersionKey }
        sortGroupsByCurrentOrder()
        pendingInstalls.clear()
        for (group in archiveGroups) {
            val pack = group.displayEntry
            if (!isEntryCurrentlyInstalled(pack) && pendingInstallKeys[pack.identifier] == pack.key) {
                pendingInstalls[pack.identifier] = pack
            }
        }
        pendingUninstalls.retainAll(archiveGroups.mapTo(mutableSetOf()) { it.identifier })
    }

    private fun toEntry(info: DlcServerPackInfo): PackEntry {
        val identifier = info.identifier.orEmpty()
        val version = info.version.orEmpty()
        val archivePath = info.archivePath.orEmpty()
        val orderKey = info.orderKey?.takeIf { it.isNotBlank() } ?: "$archivePath#$identifier@$version"
        val displayName = DlcTextFormatter.parse(info.displayName?.takeIf { it.isNotBlank() } ?: identifier)
        val description = DlcMarkdownRenderer.renderMarkdownComponent(info.description)
        val authors = info.authors?.filter { it.isNotBlank() }?.ifEmpty { null } ?: listOf(DlcTextCompat.translatable("dlc_manager.pack.unknown_author").string)
        return PackEntry(
            archivePath,
            orderKey,
            identifier,
            version,
            displayName,
            description,
            authors,
            info.links ?: emptyMap(),
            info.installed,
            info.installedVersion.orEmpty(),
            loadIconTexture(info.iconBase64),
        )
    }

    private fun groupEntries(entries: List<PackEntry>): List<PackGroup> =
        entries.groupBy { it.identifier }.map { (identifier, packs) ->
            val versions = packs.sortedWith { a, b ->
                val compare = DlcPackMetadata.compareVersionStrings(b.version, a.version)
                if (compare != 0) compare else a.archivePath.compareTo(b.archivePath, ignoreCase = true)
            }
            val orderEntry = versions.firstOrNull { it.installed } ?: versions.first()
            val selected = selectedVersionByIdentifier[identifier]
            val display = versions.firstOrNull { it.key == selected || it.version == selected } ?: orderEntry
            PackGroup(identifier, versions, orderEntry.key, display.key)
        }

    private fun normalizeGroupOrder(savedOrder: Collection<String>?, groups: List<PackGroup>): List<String> {
        val byId = groups.associateBy { it.identifier }
        val keys = savedOrder.orEmpty().mapNotNullTo(linkedSetOf()) { byId[identifierFromOrderKey(it)]?.orderKey }
        groups.mapTo(keys) { it.orderKey }
        return keys.toList()
    }

    private fun sortGroupsByCurrentOrder() {
        val rank = currentOrder.withIndex().associate { it.value to it.index }
        archiveGroups = archiveGroups.sortedBy { rank[it.orderKey] ?: Int.MAX_VALUE }
    }

    private fun identifierFromOrderKey(key: String?): String? {
        if (key.isNullOrBlank()) return null
        val hash = key.lastIndexOf('#')
        val at = key.lastIndexOf('@')
        if (hash < 0 || at <= hash + 1) return null
        return key.substring(hash + 1, at)
    }

    private fun loadIconTexture(base64: String?): IconTexture? {
        if (base64.isNullOrBlank()) return null
        var image: NativeImage? = null
        return try {
            val bytes = Base64.getDecoder().decode(base64)
            ByteArrayInputStream(bytes).use { input ->
                image = NativeImage.read(input)
            }
            val loaded = image ?: return null
            iconTextureSerial += 1
            val texture = DlcScreenCompat.createDynamicTexture("dlc_server_pack_icon/$iconTextureSerial", loaded)
            image = null
            val location = DlcScreenCompat.registerTexture(Minecraft.getInstance().textureManager, "dlc_server_pack_icon/$iconTextureSerial", texture)
            IconTexture(location)
        } catch (_: Exception) {
            image?.close()
            null
        }
    }

    private fun releaseIconTextures() {
        for (group in archiveGroups) {
            for (pack in group.versions) {
                pack.iconTexture?.let { DlcScreenCompat.releaseTexture(Minecraft.getInstance().textureManager, it.location) }
            }
        }
    }

    private fun hasPendingChanges(): Boolean {
        return pendingInstalls.isNotEmpty() || pendingUninstalls.isNotEmpty() || currentOrder != entryOrder
    }

    private fun isEntryCurrentlyInstalled(entry: PackEntry): Boolean = entry.installed && entry.installedVersion == entry.version
    private fun isIdentifierInstalled(identifier: String): Boolean = archiveGroups.any { it.identifier == identifier && it.versions.any(PackEntry::installed) }

    private fun installButtonLabel(group: PackGroup): Component {
        val pack = group.displayEntry
        val installed = group.versions.firstOrNull { it.installed }
        val compare = installed?.let { DlcPackMetadata.compareVersionStrings(pack.version, it.installedVersion.ifBlank { it.version }) } ?: 0
        if (pendingInstalls[pack.identifier] === pack) {
            return when {
                installed == null -> DlcTextCompat.translatable("dlc_manager.pack.pending_install")
                compare > 0 -> DlcTextCompat.translatable("dlc_manager.pack.pending_upgrade")
                compare < 0 -> DlcTextCompat.translatable("dlc_manager.pack.pending_downgrade")
                else -> DlcTextCompat.translatable("dlc_manager.pack.pending_install")
            }
        }
        if (pendingUninstalls.contains(pack.identifier)) return DlcTextCompat.translatable("dlc_manager.pack.pending_uninstall")
        if (installed != null && compare == 0) return DlcTextCompat.translatable("dlc_manager.pack.uninstall")
        if (installed != null) return if (compare > 0) DlcTextCompat.translatable("dlc_manager.pack.upgrade") else DlcTextCompat.translatable("dlc_manager.pack.downgrade")
        return DlcTextCompat.translatable("dlc_manager.pack.install")
    }

    private fun versionOptionLabel(entry: PackEntry): Component {
        return if (entry.installed) DlcTextCompat.translatable("dlc_manager.pack.version_installed", entry.version) else DlcTextCompat.literal(entry.version)
    }

    override fun shouldCloseOnEsc(): Boolean = !working

    override fun onClose() {
        if (!working) onBackOrCancel()
    }

    private class IconTexture(val location: Any)

    private data class PackEntry(
        val archivePath: String,
        val key: String,
        val identifier: String,
        val version: String,
        val displayName: Component,
        val description: Component,
        val authorNames: List<String>,
        val links: Map<String, String>,
        val installed: Boolean,
        val installedVersion: String,
        val iconTexture: IconTexture?,
    ) {
        val displayNameText: String = displayName.string.ifBlank { identifier }
    }

    private data class PackGroup(
        val identifier: String,
        val versions: List<PackEntry>,
        val orderKey: String,
        val selectedVersionKey: String,
    ) {
        val displayEntry: PackEntry
            get() = versions.firstOrNull { it.key == selectedVersionKey } ?: versions.first()
    }

    companion object {
        private const val TIMEOUT_MS = 8000
    }

    private val packAdapter = object : PackAdapter<PackGroup> {
        override fun details(group: PackGroup): PackDetails {
            val pack = group.displayEntry
            return PackDetails(pack.displayName, pack.description, pack.authorNames, pack.version, pack.iconTexture?.location?.toString(), group.selectedVersionKey)
        }
        override fun versions(group: PackGroup): List<PackVersion> = group.versions.map { PackVersion(it.key, versionOptionLabel(it).string) }
        override fun actions(group: PackGroup): List<PackAction> = buildList {
            val pack = group.displayEntry
            add(PackAction(installButtonLabel(group).string, false) { toggleInstall(group) })
            add(PackAction(tr("dlc_manager.pack.delete"), true) { confirmDelete(pack) })
            fun link(key: String, label: String) {
                if (!pack.links[key].isNullOrBlank()) add(PackAction(tr(label), false) { confirmOpenLink(pack, key) })
            }
            link("issue", "dlc_manager.pack.feedback")
            link("sponsor", "dlc_manager.pack.support_author")
            link("homepage", "dlc_manager.pack.homepage")
        }

        override fun selectVersion(group: PackGroup, key: String) { selectServerVersion(group, key) }
        override fun move(index: Int, direction: Int) { moveGroup(index, direction) }
    }
    override fun canEditPacks(): Boolean = !loading && !working

    override fun buildPage() {
        if (!started) refresh()
        dirty = false
        val list = section(null, null)
        live(content, { status?.string }, "page-description")
        if (archiveGroups.isEmpty() && !loading) text(list, tr("dlc_manager.ui.empty_packs"), "page-description")
        renderPackRows(list, archiveGroups, packAdapter)

        val pending = hasPendingChanges()
        footerLeading.setAttribute("style", "display:flex")
        action(footerLeading, tr("dlc_manager.pack.import")) { if (canEditPacks()) importPack() }.setEnabled(canEditPacks())
        action(footerLeading, tr("dlc_manager.pack.import_url")) {
            if (canEditPacks()) Minecraft.getInstance().setScreen(DlcServerPackUrlScreen(this, entry))
        }.setEnabled(canEditPacks())
        if (pending) action(footer, tr("dlc_manager.pack.cancel_changes")) { onClose() }.setEnabled(!working)
        val apply = action(footer, tr("dlc_manager.pack.apply"), ::applyPendingChanges)
        apply.getElement().setAttribute("class", "button primary")
        apply.setEnabled(canEditPacks() && pending)
        action(toolbar, tr("dlc_manager.server.files_refresh")) {
            if (canEditPacks() && !hasPendingChanges()) refresh()
        }.setEnabled(canEditPacks() && !pending)
    }

    override fun updatePage() {
        if (dirty) refreshPage()
    }

    private fun selectServerVersion(group: PackGroup, key: String) {
        val selected = group.versions.firstOrNull { it.key == key } ?: return
        selectedVersionByIdentifier[group.identifier] = key
        archiveGroups = archiveGroups.map { if (it.identifier == group.identifier) it.copy(selectedVersionKey = key) else it }
        if (group.identifier in pendingInstalls) {
            if (isEntryCurrentlyInstalled(selected)) pendingInstalls.remove(group.identifier)
            else pendingInstalls[group.identifier] = selected
        }
        refreshPage()
    }
}
