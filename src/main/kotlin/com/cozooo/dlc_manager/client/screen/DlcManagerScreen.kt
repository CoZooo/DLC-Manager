package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.cozooo.dlc_manager.client.notice.DlcNoticeConfig
import com.cozooo.dlc_manager.client.notice.DlcNoticeManager
import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState
import com.cozooo.dlc_manager.client.remote.DlcInlineRemoteDownloader
import com.cozooo.dlc_manager.client.remote.DlcRedirectEntry
import com.cozooo.dlc_manager.client.remote.DlcRedirectLoader
import com.cozooo.dlc_manager.client.remote.DlcRemoteEntry
import com.cozooo.dlc_manager.client.remote.DlcRemoteManager
import com.cozooo.dlc_manager.client.required.DlcRequiredRuntimeState
import com.cozooo.dlc_manager.client.required.DlcRequiredRuntime
import com.cozooo.dlc_manager.client.core.DlcTextFormatter
import com.cozooo.dlc_manager.client.update.DlcUpdateClient
import com.cozooo.dlc_manager.core.DlcApplyMode
import com.cozooo.dlc_manager.core.DlcApplier
import com.cozooo.dlc_manager.core.DlcStateConfig
import com.cozooo.dlc_manager.core.DlcConfigTypeSupport
import com.cozooo.dlc_manager.core.DlcItem
import com.cozooo.dlc_manager.core.DlcFolderMetadata
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcRuntimeState
import com.cozooo.dlc_manager.core.DlcScanner
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.core.copyTreeTo
import com.cozooo.dlc_manager.core.ensureParentDirectories
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
//? if >=1.20.1 <26.1 {
import net.minecraft.client.gui.GuiGraphics
//?}
//? if <1.20.1 {
//import com.mojang.blaze3d.vertex.PoseStack
//?}
//? if >=26.1 {
//import net.minecraft.client.gui.GuiGraphicsExtractor
//?}
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.TitleScreen
import net.minecraft.network.chat.Component
import net.minecraft.server.packs.repository.PackRepository
import java.nio.file.Path
import java.util.EnumMap
import java.util.concurrent.CompletableFuture
import java.util.function.Function
import com.sighs.apricityui.init.Document
import com.sighs.apricityui.init.Element
import kotlin.io.path.copyTo
import kotlin.io.path.isDirectory

class DlcManagerScreen(private val parent: Screen?) : DlcManagerPageScreen(DlcUiPage.MANAGER), DlcReturnPositionHost {
    private val rows: MutableList<DlcListRow> = ArrayList()
    private val items: MutableList<DlcItem> = ArrayList()
    private val allItems: MutableList<DlcItem> = ArrayList()
    private val remoteEntries: MutableList<DlcRemoteEntry> = ArrayList()
    private val allRemoteEntries: MutableList<DlcRemoteEntry> = ArrayList()
    private val inlineDownloadBindings: MutableList<Runnable> = ArrayList()
    private var applyMode = DlcApplyMode.RESTART_ONLY
    private var hasModItems = false
    private var hasModChanges = false
    private var userSelectedDlcApplyMode = false
    private var noticeChecked = false
    private var hasMissingRemoteEntries = false
    private var activeFilter: DlcType? = null
    private val hasTaczMod = DlcPlatformServices.isModLoaded("tacz")
    private val presetSnapshot: MutableSet<String> = LinkedHashSet()
    private var presetSnapshotCaptured = false
    private var modeButton: DlcUiButton? = null
    private var backButton: DlcUiButton? = null
    private var enableAllButton: DlcUiButton? = null
    private var disableAllButton: DlcUiButton? = null
    private var sidebarCompleteButton: DlcUiButton? = null
    private var pendingScrollRestore = false
    private var savedScrollOffset = 0.0
    private var savedScrollFilter: DlcType? = null
    private var observedInlineDownloadRevision = 0L

    private class DisplayEntry(
        val item: DlcItem? = null,
        val remote: DlcRemoteEntry? = null,
    )

    private fun canShowServerButton(): Boolean = DlcConfig.isServerSupportOn()

    private fun rebuildRows() {
        observedInlineDownloadRevision = DlcInlineRemoteDownloader.getCompletionRevision()
        invalidateSearchEntries()
        rows.clear()
        items.clear()
        allItems.clear()
        remoteEntries.clear()
        allRemoteEntries.clear()
        hasModItems = false
        hasModChanges = false
        userSelectedDlcApplyMode = false
        if (DlcConfig.isPresetFuncOn()) {
            DlcPresetRuntimeState.reload()
        } else {
            DlcPresetRuntimeState.clearAll()
        }
        if (activeFilter == null) {
            appendRedirectRows()
        }
        val grouped = DlcScanner().scan()
        val folders = DlcFolderMetadata(DlcConfig.getDlcRoots(), DlcPaths.gameDir())
        val enabledById: MutableMap<String?, Boolean> = HashMap()
        val collectionIncludedIds = LinkedHashSet<String>()
        for (collection in grouped[DlcType.COLLECTION].orEmpty()) {
            if (collection == null) continue
            for (includedId in collection.getCollectionIncludeIdentifiers()) {
                if (!includedId.isNullOrBlank()) {
                    collectionIncludedIds.add(includedId)
                }
            }
        }
        for (type in DlcType.values()) {
            if (type == DlcType.TACZ_PACK && !hasTaczMod) {
                continue
            }
            val typeItems = grouped[type]?.filterNotNull()
            if (typeItems.isNullOrEmpty()) {
                continue
            }
            if (type == DlcType.MOD) {
                hasModItems = true
            }
            for (item in typeItems) {
                val enabled = item.isEnabled()
                enabledById[item.getId()] = enabled
                DlcRuntimeState.ensureBaseline(item.getId(), enabled)
                DlcRuntimeState.getOverride(item.getId())?.let { item.setEnabled(it) }
                allItems.add(item)
            }
        }

        val allMissing = DlcRemoteManager.collectMissing()
        hasMissingRemoteEntries = allMissing.isNotEmpty()
        val missingByType = EnumMap<DlcType, MutableList<DlcRemoteEntry>>(DlcType::class.java)
        if (DlcConfig.isComplementInlineListEnabled()) {
            for (remote in allMissing) {
                if (remote.isHidden) continue
                val effectiveType = remote.type ?: DlcType.MOD
                if (effectiveType == DlcType.DLC_PACK || (effectiveType == DlcType.TACZ_PACK && !hasTaczMod)) {
                    continue
                }
                if (effectiveType == DlcType.UNKNOWN && remote.appliedTargetRaw.isNullOrBlank()) {
                    continue
                }
                val identifier = remote.dlcIdentifier
                if (!identifier.isNullOrBlank() && identifier in collectionIncludedIds) {
                    continue
                }
                missingByType.getOrPut(effectiveType) { ArrayList() }.add(remote)
                allRemoteEntries.add(remote)
            }
        }

        for (type in DlcType.values()) {
            if (type == DlcType.DLC_PACK || (type == DlcType.TACZ_PACK && !hasTaczMod)) {
                continue
            }
            if (activeFilter != null && type != activeFilter) {
                continue
            }
            val visibleItems = grouped[type].orEmpty().filterNotNull().filter { !it.isHidden() && !it.isIncludedHidden() }
            val visibleRemotes = missingByType[type].orEmpty()
            if (visibleItems.isEmpty() && visibleRemotes.isEmpty()) {
                continue
            }
            if (activeFilter == null) {
                rows.add(DlcListRow.GroupHeader(type))
            }
            val combined = ArrayList<DisplayEntry>(visibleItems.size + visibleRemotes.size)
            for (item in visibleItems) combined.add(DisplayEntry(item = item))
            for (remote in visibleRemotes) combined.add(DisplayEntry(remote = remote))
            val byPath = folders.groupBy(
                combined,
                Function { displayEntrySourcePath(it) },
                Function { displayEntryGroupDir(it) },
                DlcPlatformServices.languageCode(),
            )
            val hasSubDir = byPath.any { !it.isRoot() }
            var firstPathHeader = true
            for (group in byPath) {
                val groupLocalItems = group.items.mapNotNull { it.item }
                val groupRemoteEntries = group.items.mapNotNull { it.remote }
                if (!group.isRoot() || hasSubDir) {
                    val label = if (group.isRoot()) translate("dlc_manager.group.root") else group.label
                    rows.add(DlcListRow.PathHeader(label, groupLocalItems, group.isRoot(), firstPathHeader, group.key, type, groupRemoteEntries))
                    firstPathHeader = false
                }
                for (displayEntry in group.items) {
                    displayEntry.item?.let { item ->
                        val enabled = enabledById[item.getId()] ?: item.isEnabled()
                        DlcRuntimeState.ensureBaseline(item.getId(), enabled)
                        DlcRuntimeState.getOverride(item.getId())?.let { item.setEnabled(it) }
                        item.setDirty(isItemModified(item))
                        rows.add(DlcListRow.Item(item))
                        items.add(item)
                    } ?: displayEntry.remote?.let { remote ->
                        rows.add(DlcListRow.RemoteItem(remote))
                        remoteEntries.add(remote)
                    }
                }
            }
        }
        DlcRuntimeState.updateItemIndex(allItems)
        DlcPresetRuntimeState.applyOverridesToRuntime()
        hasModChanges = computeModReloadChanges()
        updateHeaderButtonsState()
    }

    private fun displayEntrySourcePath(entry: DisplayEntry): Path? =
        entry.item?.getSourcePath() ?: entry.remote?.let { it.configPath ?: it.baseDir }

    private fun displayEntryGroupDir(entry: DisplayEntry): Path? =
        entry.item?.getGroupDirectory() ?: entry.remote?.let { it.configPath?.parent ?: it.baseDir }

    private fun appendRedirectRows() {
        val redirectEntries: MutableList<DlcRedirectEntry> = ArrayList()
        for (dlcRoot in DlcConfig.getDlcRoots()) {
            redirectEntries.addAll(DlcRedirectLoader.load(dlcRoot))
        }
        if (redirectEntries.isEmpty()) {
            return
        }
        val lang = Minecraft.getInstance().options.languageCode
        val visible = redirectEntries.filter { !it.isHidden() && it.isAvailableFor(lang) }
        if (visible.isEmpty()) {
            return
        }
        rows.add(DlcListRow.RedirectHeader(translate("dlc_manager.redirect.header")))
        for (entry in visible) {
            rows.add(DlcListRow.RedirectItem(entry))
        }
    }

    private fun getDlcApplyModeLabel(): String {
        val modeName = translate(applyMode.getLabelKey())
        return translate("dlc_manager.apply_mode_label", modeName)
    }

    private fun syncVisibleItemOverrides() {
        for (item in items) {
            val id = item.getId()
            if (id.isNullOrBlank()) {
                continue
            }
            DlcRuntimeState.setOverride(id, item.isEnabled())
        }
    }

    private fun applyChanges() {
        val applyNeeded = computeApplyChanges()
        var modReloadNeeded = computeModReloadChanges()
        var otherReloadNeeded = computeNonModReloadChanges()
        val requiredPending = DlcRequiredRuntimeState.hasPendingChanges()
        val presetChanged = DlcConfig.isPresetFuncOn() && hasPresetChanges()
        if (!applyNeeded && !modReloadNeeded && !otherReloadNeeded) {
            if (presetChanged) {
                DlcPresetRuntimeState.syncStatusFromRuntime()
            }
            if (requiredPending) {
                showRequiredRestartPrompt()
            } else {
                Minecraft.getInstance().setScreen(parent)
            }
            return
        }
        var applyResult: DlcApplier.ApplyResult? = null
        if (applyNeeded) {
            val eventChanges = ArrayList<com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView>()
            for (item in allItems) {
                if (hasPendingApplyChange(item)) {
                    eventChanges.add(
                        com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView(
                            item.getId(),
                            item.getIdentifier(),
                            DlcDisplayNameUtil.resolveDisplayName(item),
                            item.isEnabled(),
                            true,
                            false,
                        )
                    )
                }
            }
            applyResult = DlcApplier.apply(allItems, applyMode)
            if (applyResult.requiresRestart()) {
                modReloadNeeded = true
            }
            if (applyResult.helperScheduled()) {
                modReloadNeeded = true
                otherReloadNeeded = false
            }
            updateResourcePackSelection()
            if (shouldShowApplyFailureScreen(applyResult)) {
                showApplyFailureScreen(applyResult)
                return
            }
            com.cozooo.dlc_manager.core.control.DlcControlEvents.fireApplied(
                if (applyMode == DlcApplyMode.TRY_HOT_RELOAD) "reload" else "restart",
                eventChanges.size,
                eventChanges,
                modReloadNeeded,
                !modReloadNeeded && otherReloadNeeded,
                false,
                applyResult.helperScheduled(),
                applyResult.messages(),
                "ui",
            )
            val completion = DlcRequiredRuntime.collectMissingOrApply()
            if (completion.isNotEmpty()) {
                Minecraft.getInstance().setScreen(DlcRequiredDownloadScreen(this, completion))
                return
            }
        }
        if (DlcConfig.isPresetFuncOn() && (presetChanged || applyNeeded)) {
            DlcPresetRuntimeState.syncStatusFromRuntime()
        }
        if (!modReloadNeeded && !otherReloadNeeded) {
            if (requiredPending) {
                showRequiredRestartPrompt()
            } else {
                Minecraft.getInstance().setScreen(parent)
            }
            return
        }
        val helperScheduled = applyResult?.helperScheduled() == true
        val message = when {
            helperScheduled -> "dlc_manager.apply.deferred_restart"
            modReloadNeeded -> "dlc_manager.message.restart"
            otherReloadNeeded && applyMode == DlcApplyMode.TRY_HOT_RELOAD -> "dlc_manager.message.reload_prompt"
            else -> "dlc_manager.message.reopen_world"
        }
        val minecraft = Minecraft.getInstance()
        if (modReloadNeeded || applyMode == DlcApplyMode.RESTART_ONLY) {
            minecraft.setScreen(
                DlcConfirmScreen(
                    { accepted -> if (accepted) minecraft.stop() else minecraft.setScreen(parent) },
                    DlcTextCompat.translatable("dlc_manager.title"),
                    DlcTextCompat.translatable(message),
                    DlcTextCompat.translatable("dlc_manager.restart_now"),
                    DlcTextCompat.translatable("dlc_manager.restart_later"),
                )
            )
        } else if (applyMode == DlcApplyMode.TRY_HOT_RELOAD) {
            minecraft.setScreen(
                DlcConfirmScreen(
                    { accepted ->
                        if (accepted) {
                            val future = tryReloadResources()
                            future.thenRun {
                                minecraft.execute {
                                    updateBaselineAfterReload()
                                    minecraft.setScreen(parent)
                                }
                            }
                        } else {
                            minecraft.setScreen(parent)
                        }
                    },
                    DlcTextCompat.translatable("dlc_manager.title"),
                    DlcTextCompat.translatable(message),
                    DlcTextCompat.translatable("dlc_manager.reload_now"),
                    DlcTextCompat.translatable("dlc_manager.reload_later"),
                )
            )
        } else {
            minecraft.setScreen(
                DlcConfirmScreen(
                    { minecraft.setScreen(parent) },
                    DlcTextCompat.translatable("dlc_manager.title"),
                    DlcTextCompat.translatable(message),
                )
            )
        }
    }

    private fun shouldShowApplyFailureScreen(result: DlcApplier.ApplyResult?): Boolean = hasFailureMessage(result)

    private fun hasFailureMessage(result: DlcApplier.ApplyResult?): Boolean {
        val messages = result?.messages() ?: return false
        return messages.any { it.startsWith("Failed to ") }
    }

    private fun showApplyFailureScreen(result: DlcApplier.ApplyResult?) {
        Minecraft.getInstance().setScreen(
            DlcSingleButtonScreen(
                parent,
                DlcTextCompat.translatable("dlc_manager.server.apply_failed"),
                DlcTextCompat.literal(joinFailureMessages(result)),
                DlcTextCompat.translatable("dlc_manager.back"),
            )
        )
    }

    private fun joinFailureMessages(result: DlcApplier.ApplyResult?): String {
        val messages = result?.messages() ?: return ""
        return messages.filter { it.startsWith("Failed to ") }.joinToString("\n")
    }

    private fun updateModeAvailability() {
        val modChanges = computeModReloadChanges()
        val otherChanges = computeNonModReloadChanges()
        hasModChanges = modChanges
        if (modChanges) {
            applyMode = DlcApplyMode.RESTART_ONLY
            userSelectedDlcApplyMode = false
        } else if (otherChanges) {
            if (!userSelectedDlcApplyMode) {
                applyMode = DlcApplyMode.TRY_HOT_RELOAD
            }
        } else if (!userSelectedDlcApplyMode) {
            applyMode = DlcApplyMode.RESTART_ONLY
        }
        modeButton?.setEnabled(!modChanges)
        modeButton?.setDisplayString(getDlcApplyModeLabel())
        updateBackButtonLabel()
    }

    private fun getBackButtonLabel(): String {
        val hasChanges = computeApplyChanges() || hasPresetChanges()
        return if (hasChanges) translate("dlc_manager.back_discard") else translate("dlc_manager.back")
    }

    private fun updateBackButtonLabel() {
        backButton?.setDisplayString(getBackButtonLabel())
        backButton?.setEnabled(true)
    }

    private fun computeModReloadChanges(): Boolean {
        for (item in allItems) {
            if (!DlcApplier.requiresRestartOnToggle(item)) {
                continue
            }
            if (DlcRuntimeState.isBaselineDifferent(item.getId(), item.isEnabled())) {
                return true
            }
        }
        return false
    }

    private fun computeNonModReloadChanges(): Boolean {
        for (item in allItems) {
            if (DlcApplier.requiresRestartOnToggle(item)) {
                continue
            }
            if (DlcRuntimeState.isBaselineDifferent(item.getId(), item.isEnabled())) {
                return true
            }
        }
        return false
    }

    private fun isItemModified(item: DlcItem): Boolean = hasPendingApplyChange(item)

    private fun computeApplyChanges(): Boolean {
        if (DlcPresetRuntimeState.hasPendingFileConflictChanges()) {
            return true
        }
        for (item in allItems) {
            if (hasPendingApplyChange(item)) {
                return true
            }
        }
        return false
    }

    private fun hasPendingApplyChange(item: DlcItem?): Boolean {
        if (item == null || item.getId().isNullOrBlank()) {
            return false
        }
        val state = DlcStateConfig.getState(item.getId())
        val appliedEnabled = state != null && state.enabled
        return appliedEnabled != item.isEnabled()
    }

    private fun tryReloadResources(): CompletableFuture<Void> {
        val minecraft = Minecraft.getInstance()
        return try {
            DlcScreenCompat.addOrUpdatePeriodicNotification(
                DlcScreenCompat.toastManager(minecraft),
                DlcTextCompat.translatable("dlc_manager.toast.reload_title"),
                DlcTextCompat.translatable("dlc_manager.toast.reload_start"),
            )
            val future = minecraft.reloadResourcePacks()
            future.thenRun {
                minecraft.execute {
                    DlcScreenCompat.addOrUpdatePeriodicNotification(
                        DlcScreenCompat.toastManager(minecraft),
                        DlcTextCompat.translatable("dlc_manager.toast.reload_title"),
                        DlcTextCompat.translatable("dlc_manager.toast.reload_done"),
                    )
                }
            }
            future
        } catch (_: Throwable) {
            CompletableFuture.completedFuture(null)
        }
    }

    private fun updateBaselineAfterReload() {
        for (item in items) {
            if (item.getType() == DlcType.MOD) {
                continue
            }
            DlcRuntimeState.updateBaseline(item.getId(), item.isEnabled())
        }
    }

    private fun updateResourcePackSelection() {
        val minecraft = Minecraft.getInstance()
        val repo = minecraft.resourcePackRepository
        try {
            repo.reload()
            val selected: MutableSet<String> = LinkedHashSet(repo.selectedIds)
            for (item in items) {
                if (item.getType() != DlcType.RESOURCE_PACK) {
                    continue
                }
                val sourcePath = item.getSourcePath() ?: continue
                val fileName = sourcePath.fileName.toString()
                var packId = resolvePackId(repo, fileName)
                if (item.isEnabled() && packId == null) {
                    val target = java.nio.file.Path.of(minecraft.resourcePackDirectory.toString(), fileName)
                    copyRecursive(sourcePath, target)
                    repo.reload()
                    packId = resolvePackId(repo, fileName)
                }
                if (packId == null) {
                    continue
                }
                if (item.isEnabled()) {
                    selected.add(packId)
                } else {
                    selected.remove(packId)
                }
            }
            repo.setSelected(selected)
            minecraft.options.resourcePacks = ArrayList(selected)
            minecraft.options.save()
        } catch (_: Throwable) {
        }
    }

    private fun resolvePackId(repo: PackRepository, fileName: String): String? {
        val fileId = "file/$fileName"
        if (repo.isAvailable(fileId)) {
            return fileId
        }
        if (repo.isAvailable(fileName)) {
            return fileName
        }
        for (id in repo.availableIds) {
            if (id.endsWith("/$fileName") || id.endsWith(fileName)) {
                return id
            }
        }
        return null
    }

    private fun copyRecursive(source: Path, target: Path) {
        if (source.isDirectory()) {
            source.copyTreeTo(target, replaceExisting = true)
        } else {
            target.ensureParentDirectories()
            source.copyTo(target, overwrite = true)
        }
    }

    private fun updateHeaderButtonsState() {
        val disableButton = disableAllButton ?: return
        var any = false
        var anyEligible = false
        var allEligibleEnabled = true
        var allDisabled = true
        for (item in allItems) {
            if (!isActionItem(item)) continue
            any = true
            if (item.isEnabled()) {
                allDisabled = false
            }
            if (item.AllowEnableByAll() && !DlcRuntimeState.hasMissingDependencies(item)) {
                anyEligible = true
                if (!item.isEnabled()) {
                    allEligibleEnabled = false
                }
            }
            if (!allDisabled && !allEligibleEnabled && anyEligible) {
                break
            }
        }
        val labels = getHeaderLabels()
        val enableButton = enableAllButton
        if (!any) {
            enableButton?.setEnabled(false)
            enableButton?.setDisplayString(labels.enableLabel)
            disableButton.setEnabled(false)
            disableButton.setDisplayString(labels.disableLabel)
            return
        }
        if (enableButton != null) {
            if (!anyEligible) {
                enableButton.setEnabled(false)
                enableButton.setDisplayString(labels.enableLabel)
            } else if (allEligibleEnabled) {
                enableButton.setEnabled(false)
                enableButton.setDisplayString(labels.enableDone)
            } else {
                enableButton.setEnabled(true)
                enableButton.setDisplayString(labels.enableLabel)
            }
        }
        if (allDisabled) {
            disableButton.setEnabled(false)
            disableButton.setDisplayString(labels.disableDone)
        } else {
            disableButton.setEnabled(true)
            disableButton.setDisplayString(labels.disableLabel)
        }
    }

    private fun isActionItem(item: DlcItem) =
        (activeFilter == null || item.getType() == activeFilter) &&
            (searchQuery.isBlank() || (!item.isHidden() && !item.isIncludedHidden() && matchesItem(item)))

    private fun handleBatchEnable(targets: List<DlcItem>, scopeLabel: Component) {
        val conflicts = DlcRuntimeState.collectConflicts(targets)
        if (conflicts.getLines().isNotEmpty()) {
            val filteredTargets = filterConflictTargets(targets, conflicts)
            showBatchConflictSkipPrompt(conflicts.getLines()) {
                if (filteredTargets.isEmpty()) {
                    updateModeAvailability()
                    return@showBatchConflictSkipPrompt
                }
                continueBatchEnable(filteredTargets, scopeLabel)
            }
            return
        }
        continueBatchEnable(targets, scopeLabel)
    }

    private fun continueBatchEnable(targets: List<DlcItem>?, scopeLabel: Component) {
        if (targets.isNullOrEmpty()) {
            updateModeAvailability()
            return
        }
        val deps = DlcRuntimeState.collectMissingDependencies(targets)
        if (deps.getLines().isNotEmpty()) {
            showBatchDependencyPrompt(deps.getLines(), deps.getItemsToEnable(), targets, scopeLabel)
            return
        }
        val alarmItems = targets.filter { it.isAlarm() }
        if (alarmItems.isNotEmpty()) {
            rememberListScroll()
            val tip = DlcConfirmUtil.buildBatchAlarmTip(alarmItems)
            Minecraft.getInstance().setScreen(
                DlcAlarmConfirmScreen(this, tip) {
                    enableItems(targets, true)
                    refreshAfterStateChange()
                }
            )
            return
        }
        enableItems(targets, true)
        updateModeAvailability()
    }

    private fun filterConflictTargets(targets: List<DlcItem>?, conflicts: DlcRuntimeState.ConflictBatchResult?): List<DlcItem> {
        if (targets.isNullOrEmpty()) {
            return emptyList()
        }
        val targetIds = HashSet<String>()
        for (item in targets) {
            val identifier = item.getIdentifier()
            if (!identifier.isNullOrBlank()) {
                targetIds.add(identifier)
            }
        }
        if (targetIds.isEmpty()) {
            return emptyList()
        }
        if (conflicts == null || conflicts.getLines().isEmpty()) {
            return targets
        }
        val skipped = HashSet<String>()
        for (line in conflicts.getLines()) {
            val left = line.getLeftName()
            val right = line.getRightName()
            if (targetIds.contains(left)) {
                skipped.add(left)
            }
            if (targetIds.contains(right)) {
                skipped.add(right)
            }
        }
        if (skipped.isEmpty()) {
            return targets
        }
        return targets.filter { item ->
            val identifier = item.getIdentifier()
            identifier == null || !skipped.contains(identifier)
        }
    }

    private fun showBatchConflictSkipPrompt(lines: List<DlcRuntimeState.ConflictLine>, onSkipConfirm: Runnable?) {
        val message = DlcConfirmUtil.buildConflictMessage(lines)
        val title = DlcTextCompat.translatable("dlc_manager.batch.conflicts_title").withStyle(ChatFormatting.DARK_RED)
        rememberListScroll()
        Minecraft.getInstance().setScreen(
            DlcConfirmScreen(
                { accepted ->
                    Minecraft.getInstance().setScreen(this)
                    if (!accepted) {
                        return@DlcConfirmScreen
                    }
                    onSkipConfirm?.run()
                },
                title,
                message,
                DlcTextCompat.translatable("dlc_manager.batch.conflicts_skip_enable"),
                DlcConfirmUtil.confirmNo(),
            )
        )
    }

    private fun enableItems(items: Collection<DlcItem>?, enabled: Boolean) {
        if (items.isNullOrEmpty()) {
            return
        }
        for (item in items) {
            item.setEnabled(enabled)
            DlcRuntimeState.setOverride(item.getId(), enabled)
        }
    }

    private fun disableItemsWithDependents(items: Collection<DlcItem>?) {
        if (items.isNullOrEmpty()) {
            return
        }
        val toDisable = LinkedHashSet<DlcItem>()
        for (item in items) {
            toDisable.addAll(DlcRuntimeState.collectDependentsRecursive(item))
        }
        enableItems(toDisable, false)
        val hiddenDeps = DlcRuntimeState.collectHiddenDependenciesToDisable(toDisable)
        enableItems(hiddenDeps, false)
    }

    private fun showBatchDependencyPrompt(
        lines: List<DlcRuntimeState.DependencyLine>,
        depsToEnable: List<DlcItem>?,
        targets: List<DlcItem>?,
        scopeLabel: Component,
    ) {
        if (!DlcConfig.isShowDependencyReminder()) {
            enableBatchDependencies(depsToEnable, targets)
            return
        }
        val message = DlcConfirmUtil.buildDependencyMessage(lines)
        val title = DlcTextCompat.translatable("dlc_manager.batch.dependencies_title")
        val enableLabel = DlcTextCompat.translatable("dlc_manager.batch.enable_deps", scopeLabel)
        rememberListScroll()
        Minecraft.getInstance().setScreen(
            DlcConfirmScreen(
                { accepted ->
                    Minecraft.getInstance().setScreen(this)
                    if (!accepted) {
                        return@DlcConfirmScreen
                    }
                    enableBatchDependencies(depsToEnable, targets)
                },
                title,
                message,
                enableLabel,
                DlcConfirmUtil.confirmNo(),
            )
        )
    }

    private fun enableBatchDependencies(depsToEnable: List<DlcItem>?, targets: List<DlcItem>?) {
        val planned = ArrayList<DlcItem>()
        if (depsToEnable != null) {
            planned.addAll(depsToEnable)
        }
        if (targets != null) {
            planned.addAll(targets)
        }
        val conflicts = DlcRuntimeState.collectConflicts(planned)
        if (conflicts.getLines().isNotEmpty()) {
            val filteredTargets = filterConflictTargets(planned, conflicts)
            if (filteredTargets.isEmpty()) {
                refreshAfterStateChange()
                return
            }
            showBatchConflictSkipPrompt(conflicts.getLines()) {
                enableItems(filteredTargets, true)
                refreshAfterStateChange()
            }
            return
        }
        enableItems(planned, true)
        refreshAfterStateChange()
    }

    private fun getHeaderLabels(): HeaderLabels {
        if (activeFilter == null && searchQuery.isBlank()) {
            return HeaderLabels(
                translate("dlc_manager.enable_all"),
                translate("dlc_manager.disable_all"),
                translate("dlc_manager.all_enabled"),
                translate("dlc_manager.all_disabled"),
            )
        }
        val typeName = if (searchQuery.isBlank()) translate(activeFilter!!.getDisplayKey()) else translate("dlc_manager.scope.search")
        return HeaderLabels(
            translate("dlc_manager.enable_all_type", typeName),
            translate("dlc_manager.disable_all_type", typeName),
            translate("dlc_manager.all_enabled_type", typeName),
            translate("dlc_manager.all_disabled_type", typeName),
        )
    }

    private fun returnToMainMenu() {
        if (hasPresetChanges()) {
            DlcPresetRuntimeState.restoreEnabledPresets(presetSnapshot)
        }
        DlcRuntimeState.clearOverrides()
        Minecraft.getInstance().setScreen(TitleScreen())
    }

    private fun capturePresetSnapshot() {
        if (presetSnapshotCaptured) {
            return
        }
        if (!DlcConfig.isPresetFuncOn()) {
            presetSnapshot.clear()
            presetSnapshotCaptured = true
            return
        }
        presetSnapshot.clear()
        presetSnapshot.addAll(DlcPresetRuntimeState.getEnabledPresetIds())
        presetSnapshotCaptured = true
    }

    private fun hasPresetChanges(): Boolean {
        if (!DlcConfig.isPresetFuncOn() || !presetSnapshotCaptured) {
            return false
        }
        return DlcPresetRuntimeState.getEnabledPresetIds() != presetSnapshot
    }

    private data class HeaderLabels(
        val enableLabel: String,
        val disableLabel: String,
        val enableDone: String,
        val disableDone: String,
    )

    companion object {
        private fun translate(key: String, vararg args: Any): String = plain(DlcTextCompat.translatable(key, *args).string)
        private fun plain(value: String?): String = value?.let { DlcTextFormatter.parse(it).string } ?: ""

        fun refreshCurrentOpenScreen() {
            val minecraft = Minecraft.getInstance()
            val screen = minecraft.screen
            if (screen is DlcManagerScreen) {
                screen.refreshAfterStateChange()
            }
        }

        fun getPendingSuffix(item: DlcItem): String {
            if (!DlcRuntimeState.isBaselineDifferent(item.getId(), item.isEnabled())) {
                return ""
            }
            return if (item.getType() == DlcType.MOD || DlcConfigTypeSupport.isConfigType(item)) {
                translate("dlc_manager.pending.restart")
            } else {
                translate("dlc_manager.pending.reload")
            }
        }
    }

    private fun handleBatchToggle(enable: Boolean) {
        val activeFilterLabel = if (searchQuery.isNotBlank()) DlcTextCompat.translatable("dlc_manager.scope.search") else activeFilter?.let { DlcTextCompat.translatable(it.getDisplayKey()) }
        val message = DlcConfirmUtil.buildHeaderConfirmMessage(enable, activeFilterLabel)
        rememberListScroll()
        Minecraft.getInstance().setScreen(
            DlcConfirmScreen(
                { accepted ->
                    Minecraft.getInstance().setScreen(this@DlcManagerScreen)
                    if (!accepted) {
                        return@DlcConfirmScreen
                    }
                    val actionItems = allItems.filter(::isActionItem)
                    if (enable) {
                        val targets = actionItems.filter {
                            it.AllowEnableByAll() && !DlcRuntimeState.hasMissingDependencies(it) && !it.isEnabled()
                        }
                        if (targets.isNotEmpty()) {
                            val scopeLabel = if (searchQuery.isNotBlank()) {
                                DlcTextCompat.translatable("dlc_manager.scope.search")
                            } else if (activeFilter == null) {
                                DlcTextCompat.translatable("dlc_manager.scope.all")
                            } else {
                                DlcTextCompat.translatable("dlc_manager.scope.group")
                            }
                            handleBatchEnable(targets, scopeLabel)
                        }
                    } else {
                        disableItemsWithDependents(actionItems)
                        updateModeAvailability()
                    }
                },
                DlcTextCompat.translatable("dlc_manager.title"),
                message,
                DlcConfirmUtil.confirmYes(),
                DlcConfirmUtil.confirmNo(),
            )
        )
    }

    override fun init() {
        if (DlcRemoteManager.tryShowFromManager(this)) return
        if (!noticeChecked) {
            noticeChecked = true
            if (DlcNoticeManager.tryShowFromManager(this)) return
        }
        rebuildRows()
        capturePresetSnapshot()
        super.init()
    }

    override fun bindDocument(document: Document) {
        bindManagerLayout(document, translate("dlc_manager.title"))
        renderSidebarTools(document)
        val context = document.getElementById("manager-context")
        clearUiContent(context)
        renderBatchActions(document)
        val footer = document.getElementById("manager-actions")
        clearUiContent(footer)
        clearUiContent(document.getElementById("manager-mode"))
        modeButton = button(document, document.getElementById("manager-mode"), getDlcApplyModeLabel()) { toggleDlcApplyMode() }
        modeButton!!.getElement().setAttribute("class", "button mode-button")
        backButton = button(document, footer, getBackButtonLabel()) { returnToMainMenu() }
        button(document, footer, translate("dlc_manager.apply")) { applyChanges() }.getElement().setAttribute("class", "button primary")
        renderFilters(document)
        renderRows(document)
        updateModeAvailability()
        updateHeaderButtonsState()
        restoreListScroll()
        if (searchQuery.isNotBlank()) onManagerSearch(document, searchQuery)
    }

    private fun renderSidebarTools(document: Document) {
        val tools = document.getElementById("manager-tools")
        clearUiContent(tools)
        sidebarCompleteButton = null
        if (DlcConfig.isUpdateManagerOn() && !DlcConfig.isUButtomShown())
            button(document, tools, translate("dlc_manager.update.manager")) { open { DlcUpdateClient.openUpdateManager(this) } }
        if (DlcConfig.isNoticeDisplayModeManagerButton() && hasNoticeContent())
            button(document, tools, translate("dlc_manager.notice")) { open { DlcNoticeManager.forceShow(this) } }
        if (DlcConfig.isPresetFuncOn())
            button(document, tools, translate("dlc_manager.preset.manager")) { open { Minecraft.getInstance().setScreen(DlcPresetManagerScreen(this)) } }
        if (DlcConfig.isPackFuncOn() && !DlcConfig.isPButtomShown())
            button(document, tools, translate("dlc_manager.pack.manager")) { open { Minecraft.getInstance().setScreen(DlcPackManagerScreen(this)) } }
        if (canShowServerButton())
            button(document, tools, translate("dlc_manager.server.manage")) { open { Minecraft.getInstance().setScreen(DlcServerListScreen(this)) } }
        if (DlcConfig.isComplementModeUnified() && hasMissingRemoteEntries) {
            sidebarCompleteButton = button(document, tools, translate("dlc_manager.remote.complete")) { openRemoteCompletionPage() }
        }
        if (DlcConfig.isConfigButtonShown())
            button(document, tools, translate("dlc_manager.config")) { open { Minecraft.getInstance().setScreen(DlcConfigScreen(this)) } }
        for (tool in tools.children) tool.setAttribute("class", "button nav-button")
        adjustSidebarWidth(document)
        sidebarCompleteButton?.setEnabled(!DlcInlineRemoteDownloader.hasActiveDownloads())
    }

    private fun renderBatchActions(document: Document) {
        val batch = document.getElementById("batch-actions")
        clearUiContent(batch)
        if (DlcConfig.isComplementModeSeparate() && hasMissingRemoteEntries) {
            button(document, batch, translate("dlc_manager.remote.complete")) { openRemoteCompletionPage() }
        }
        enableAllButton = if (DlcConfig.isEnableAllButtonShown()) button(document, batch, "") { handleBatchToggle(true) } else null
        disableAllButton = button(document, batch, "") { handleBatchToggle(false) }
    }

    private fun openRemoteCompletionPage() {
        if (DlcConfig.isComplementModeUnified() && DlcInlineRemoteDownloader.hasActiveDownloads()) {
            return
        }
        open {
            val missing = DlcRemoteManager.collectMissing()
            if (missing.isNotEmpty()) Minecraft.getInstance().setScreen(DlcRemoteDownloadScreen(this, missing))
        }
    }

    private fun hasNoticeContent(): Boolean {
        val notice = DlcNoticeConfig.load()
        return notice.isNoticeEnabled() && notice.hasContent(DlcPlatformServices.languageCode())
    }

    private var searchMatches = emptySet<String>()
    override fun onManagerSearch(document: Document, query: String?) {
        onManagerSearch(document, query, true)
    }

    private fun onManagerSearch(document: Document, query: String?, resetScroll: Boolean) {
        searchQuery = query.orEmpty()
        searchMatches = emptySet()
        if (resetScroll) savedScrollOffset = 0.0
        val list = document.getElementById("manager-list")
        if (resetScroll) list.setScrollTop(0.0)
        list.getStyle().setProperty("pointer-events", "none"); list.setAttribute("aria-busy", "true")
        searchClearButton?.setEnabled(searchQuery.isNotBlank())
        val apply: (Set<String>) -> Unit = { matches ->
            searchMatches = matches; list.getStyle().removeProperty("pointer-events"); list.removeAttribute("aria-busy")
            renderRows(document); updateHeaderButtonsState()
            if (!resetScroll) restoreListScroll()
        }
        if (searchQuery.isBlank()) {
            filterAsync("", emptyList(), apply)
            return
        }
        val language = DlcPlatformServices.languageCode()
        val entries = searchEntries(language) {
            buildList {
                for (item in allItems) {
                    add(DlcUiAsyncSearch.Entry("item:" + item.getId(), plain(DlcDisplayNameUtil.resolveDisplayName(item)), item.getIdentifier(), item.getSourcePath()?.toString()))
                }
                for (remote in allRemoteEntries) {
                    add(DlcUiAsyncSearch.Entry("remote:" + DlcInlineRemoteDownloader.keyFor(remote), plain(remote.resolveDisplayName()), remote.dlcIdentifier, remote.fileNameHint))
                }
                for (row in rows.filterIsInstance<DlcListRow.RedirectItem>()) row.entry?.let { redirect ->
                    val label = plain(redirect.resolveDisplayName(language))
                    val url = redirect.getRedirectUrl()
                    add(DlcUiAsyncSearch.Entry("redirect:$label\n$url", label, url))
                }
            }
        }
        updateHeaderButtonsState()
        filterAsync(searchQuery, entries, apply)
    }
    private fun redirectSearchKey(redirect: DlcRedirectEntry): String = "redirect:" + plain(redirect.resolveDisplayName(DlcPlatformServices.languageCode())) + "\n" + redirect.getRedirectUrl()
    private fun matchesItem(item: DlcItem): Boolean = searchQuery.isBlank() || "item:" + item.getId() in searchMatches
    private fun matchesRemote(remote: DlcRemoteEntry?): Boolean = remote != null && (searchQuery.isBlank() || "remote:" + DlcInlineRemoteDownloader.keyFor(remote) in searchMatches)
    private fun matchesRedirect(redirect: DlcRedirectEntry?): Boolean = redirect != null && (searchQuery.isBlank() || redirectSearchKey(redirect) in searchMatches)

    private fun matchesRow(row: DlcListRow): Boolean = when (row) {
        is DlcListRow.Item -> row.item?.let { matchesItem(it) } ?: false
        is DlcListRow.RemoteItem -> matchesRemote(row.entry)
        is DlcListRow.PathHeader -> row.items.orEmpty().any { matchesItem(it) } || row.remoteEntries.any { matchesRemote(it) }
        is DlcListRow.GroupHeader -> items.any { it.getType() == row.groupType && matchesItem(it) } ||
            remoteEntries.any { effectiveRemoteType(it) == row.groupType && matchesRemote(it) }
        is DlcListRow.RedirectItem -> matchesRedirect(row.entry)
        is DlcListRow.RedirectHeader -> rows.filterIsInstance<DlcListRow.RedirectItem>().any { matchesRedirect(it.entry) }
    }

    private fun effectiveRemoteType(remote: DlcRemoteEntry?): DlcType = remote?.type ?: DlcType.MOD

    private fun updatePendingStatus(document: Document) {
        val count = allItems.count { DlcRuntimeState.isBaselineDifferent(it.getId(), it.isEnabled()) }
        val other = hasPresetChanges() || DlcRequiredRuntimeState.hasPendingChanges() || DlcPresetRuntimeState.hasPendingFileConflictChanges()
        val status = document.getElementById("pending-status")
        status.setTextContent(translate(if (count > 0) "dlc_manager.ui.pending" else if (other) "dlc_manager.ui.pending_other" else "dlc_manager.ui.clean", count))
        status.setAttribute("class", if (count > 0 || other) "pending" else "")
    }

    private inline fun open(action: () -> Unit) {
        rememberListScroll()
        action()
    }

    private fun renderFilters(document: Document) {
        val filters = document.getElementById("manager-filters")
        clearUiContent(filters)
        addFilter(document, filters, null)
        for (type in DlcType.values()) {
            if (type == DlcType.DLC_PACK || (type == DlcType.TACZ_PACK && !hasTaczMod)) continue
            addFilter(document, filters, type)
        }
    }

    private fun addFilter(document: Document, filters: Element, type: DlcType?) {
        val label = translate(type?.getDisplayKey() ?: "dlc_manager.filter.all")
        val filter = button(document, filters, label) { setFilter(type) }
        filter.getElement().setAttribute("class", if (type == activeFilter) "button filter active" else "button filter")
        filter.getElement().setAttribute("aria-pressed", (type == activeFilter).toString())
        filter.getElement().setAttribute("aria-selected", (type == activeFilter).toString())
    }

    private fun setFilter(type: DlcType?) {
        if (activeFilter == type) return
        linkedDocument?.let { captureUiChange(it.getElementById("manager-list")) }
        syncVisibleItemOverrides()
        activeFilter = type
        savedScrollOffset = 0.0
        savedScrollFilter = type
        rebuildRows()
        linkedDocument?.let {
            renderFilters(it)
            renderRows(it)
            restoreListScroll()
        }
        updateModeAvailability()
        updateHeaderButtonsState()
    }

    private fun toggleDlcApplyMode() {
        if (hasModChanges) return
        applyMode = if (applyMode == DlcApplyMode.RESTART_ONLY) DlcApplyMode.TRY_HOT_RELOAD else DlcApplyMode.RESTART_ONLY
        userSelectedDlcApplyMode = true
        updateModeAvailability()
    }

    private fun renderRows(document: Document) {
        tooltip?.hide()
        inlineDownloadBindings.clear()
        val list = document.getElementById("manager-list")
        val scroll = list.targetScrollTop
        clearUiContent(list)
        clearManagerGroups()
        var rowParent = list
        var renderedRows = 0
        var renderedDlcCount = 0
        var enabledDlcCount = 0
        for (row in rows) {
            if (!matchesRow(row)) continue
            renderedRows++
            if (row !is DlcListRow.Item && row !is DlcListRow.RemoteItem) rowParent = list
            val entry = rowParent.appendChild(document.createElement("div"))
            when (row) {
                is DlcListRow.GroupHeader -> {
                    entry.setAttribute("class", "group-heading")
                    entry.setTextContent(row.groupType?.let { translate(it.getDisplayKey()) } ?: "")
                }
                is DlcListRow.RedirectHeader -> {
                    entry.setAttribute("class", "group-heading")
                    entry.setTextContent(plain(row.label))
                }
                is DlcListRow.PathHeader -> {
                    entry.setAttribute("class", "path-heading")
                    managerText(document, entry, "span", row.label, "path-label")
                    val groupItems = row.items.orEmpty().filter { matchesItem(it) }
                    val groupRemotes = row.remoteEntries.filter { matchesRemote(it) }
                    if (!row.isRootPath && DlcItemActions.canToggleGroup(groupItems))
                        button(document, entry, DlcItemActions.groupToggleLabel(groupItems)) {
                            rememberListScroll()
                            DlcItemActions.toggleGroup(groupItems)
                            refreshAfterStateChange()
                        }
                    val headerType = row.groupType ?: groupItems.firstOrNull()?.getType() ?: DlcType.MOD
                    val key = headerType.name + ":" + row.pathKey
                    rowParent = addManagerGroup(document, list, entry, key, groupItems.size + groupRemotes.size)
                }
                is DlcListRow.RedirectItem -> {
                    val redirect = row.entry ?: continue
                    entry.setAttribute("class", "dlc-row redirect-row")
                    managerText(document, entry, "span", redirect.resolveDisplayName(DlcPlatformServices.languageCode()), "item-name")
                    button(document, entry, translate("dlc_manager.redirect.open")) { open {
                        Minecraft.getInstance().setScreen(DlcRedirectConfirmScreen(this, redirect.getRedirectUrl(), redirect.resolveNotice(DlcPlatformServices.languageCode())))
                    } }
                }
                is DlcListRow.Item -> {
                    val item = row.item ?: continue
                    renderedDlcCount++
                    if (item.isEnabled()) enabledDlcCount++
                    val dirty = DlcRuntimeState.isBaselineDifferent(item.getId(), item.isEnabled())
                    val name = styleManagerRow(document, entry, DlcDisplayNameUtil.resolveDisplayName(item), item.isEnabled(), dirty)
                    tooltip?.bind(entry) { itemTooltip(item) }
                    if (!item.getRedirectUrl().isNullOrBlank()) {
                        val generation = document.refreshGeneration
                        name.addEventListener("dblclick") {
                            if (Minecraft.getInstance().screen === this && document.isCurrentGeneration(generation))
                                open { Minecraft.getInstance().setScreen(DlcRedirectConfirmScreen(this, item.getRedirectUrl()!!, "")) }
                        }
                    }
                    if (dirty) managerText(document, entry, "span", getPendingSuffix(item), "pending-label")
                    val toggle = managerToggle(document, entry, item.isEnabled()) {
                        rememberListScroll()
                        DlcItemActions.toggle(item)
                        refreshAfterStateChange()
                    }
                    toggle.setEnabled(!DlcPresetRuntimeState.isDlcBlocked(item.getIdentifier()) && (item.isEnabled() || !DlcRuntimeState.hasMissingDependencies(item)))
                }
                is DlcListRow.RemoteItem -> {
                    val remote = row.entry ?: continue
                    renderedDlcCount++
                    entry.setAttribute("class", "dlc-row remote-dlc-row")
                    val name = managerText(document, entry, "span", remote.resolveDisplayName(), "item-name")
                    tooltip?.bind(entry) { remoteItemTooltip(remote) }
                    if (!remote.redirectUrl.isNullOrBlank()) {
                        val generation = document.refreshGeneration
                        name.addEventListener("dblclick") {
                            if (Minecraft.getInstance().screen === this && document.isCurrentGeneration(generation))
                                open { Minecraft.getInstance().setScreen(DlcRedirectConfirmScreen(this, remote.redirectUrl!!, "")) }
                        }
                    }
                    val errorTag = managerText(document, entry, "span", translate("dlc_manager.remote.inline_failed"), "inline-download-error")
                    errorTag.setAttribute("style", "display:none")
                    val meter = entry.appendChild(document.createElement("div"))
                    meter.setAttribute("class", "inline-download-progress")
                    meter.setAttribute("style", "display:none")
                    val percentText = managerText(document, meter, "span", "0%", "inline-download-percent")
                    val track = meter.appendChild(document.createElement("div"))
                    track.setAttribute("class", "progress-track")
                    track.setAttribute("role", "progressbar")
                    track.setAttribute("aria-valuemin", "0")
                    track.setAttribute("aria-valuemax", "100")
                    val fill = track.appendChild(document.createElement("div"))
                    fill.setAttribute("class", "progress-fill")
                    val actionBtn = button(document, entry, translate("dlc_manager.remote.download")) { handleInlineDownloadClick(remote) }
                    val binding = createInlineDownloadBinding(remote, errorTag, meter, percentText, track, fill, actionBtn)
                    inlineDownloadBindings.add(binding)
                    binding.run()
                }
            }
        }
        if (renderedRows == 0) managerText(document, list, "p", translate(if (searchQuery.isBlank()) "dlc_manager.ui.empty" else "dlc_manager.ui.no_results"), "empty-state")
        document.getElementById("manager-summary").setTextContent(translate("dlc_manager.ui.summary", renderedDlcCount, enabledDlcCount))
        updatePendingStatus(document)
        updateAnimations(document, System.nanoTime())
        list.setScrollTop(scroll)
    }

    private fun handleInlineDownloadClick(remote: DlcRemoteEntry?) {
        if (remote == null) return
        val status = DlcInlineRemoteDownloader.status(remote)
        if (status.getPhase() == DlcInlineRemoteDownloader.Phase.QUEUED || status.getPhase() == DlcInlineRemoteDownloader.Phase.DOWNLOADING) {
            DlcInlineRemoteDownloader.cancel(remote)
        } else if (!status.isActive()) {
            DlcInlineRemoteDownloader.start(remote)
        }
        syncInlineDownloads(linkedDocument, false)
    }

    private fun createInlineDownloadBinding(
        remote: DlcRemoteEntry,
        errorTag: Element,
        meter: Element,
        percentText: Element,
        track: Element,
        fill: Element,
        actionBtn: DlcUiButton,
    ): Runnable {
        var lastPhase: DlcInlineRemoteDownloader.Phase? = null
        var lastPercent = -1
        return Runnable {
            val status = DlcInlineRemoteDownloader.status(remote)
            val phase = status.getPhase()
            val percent = Math.round(status.getProgress().coerceIn(0.0, 1.0) * 100.0).toInt()
            if (phase == lastPhase && percent == lastPercent) return@Runnable
            lastPhase = phase
            lastPercent = percent
            when (phase) {
                DlcInlineRemoteDownloader.Phase.QUEUED, DlcInlineRemoteDownloader.Phase.DOWNLOADING -> {
                    errorTag.setAttribute("style", "display:none")
                    meter.setAttribute("style", "")
                    DlcUiText.set(percentText, "$percent%")
                    fill.setAttribute("style", "width:$percent%")
                    track.setAttribute("aria-valuenow", percent.toString())
                    actionBtn.setDisplayString(translate("dlc_manager.remote.cancel"))
                    actionBtn.getElement().setAttribute("class", "button toggle downloading")
                    actionBtn.setEnabled(true)
                }
                DlcInlineRemoteDownloader.Phase.CANCELING -> {
                    errorTag.setAttribute("style", "display:none")
                    meter.setAttribute("style", "")
                    DlcUiText.set(percentText, "$percent%")
                    fill.setAttribute("style", "width:$percent%")
                    track.setAttribute("aria-valuenow", percent.toString())
                    actionBtn.setDisplayString(translate("dlc_manager.remote.canceling"))
                    actionBtn.getElement().setAttribute("class", "button toggle downloading")
                    actionBtn.setEnabled(false)
                }
                DlcInlineRemoteDownloader.Phase.FAILED -> {
                    meter.setAttribute("style", "display:none")
                    errorTag.setAttribute("style", "")
                    actionBtn.setDisplayString(translate("dlc_manager.remote.download"))
                    actionBtn.getElement().setAttribute("class", "button toggle download")
                    actionBtn.setEnabled(true)
                }
                DlcInlineRemoteDownloader.Phase.IDLE -> {
                    meter.setAttribute("style", "display:none")
                    errorTag.setAttribute("style", "display:none")
                    actionBtn.setDisplayString(translate("dlc_manager.remote.download"))
                    actionBtn.getElement().setAttribute("class", "button toggle download")
                    actionBtn.setEnabled(true)
                }
            }
        }
    }

    private fun syncInlineDownloads(document: Document?, checkCompletion: Boolean) {
        if (checkCompletion) {
            val rev = DlcInlineRemoteDownloader.getCompletionRevision()
            if (rev != observedInlineDownloadRevision) {
                observedInlineDownloadRevision = rev
                rememberListScroll()
                syncVisibleItemOverrides()
                val hadMissing = hasMissingRemoteEntries
                rebuildRows()
                if (document != null && document.isActive && Minecraft.getInstance().screen === this) {
                    if (hadMissing != hasMissingRemoteEntries) {
                        Document.runWithContext(document) {
                            renderSidebarTools(document)
                            renderBatchActions(document)
                        }
                    }
                    if (searchQuery.isNotBlank()) {
                        onManagerSearch(document, searchQuery, false)
                    } else {
                        Document.runWithContext(document) {
                            renderRows(document)
                            restoreListScroll()
                        }
                    }
                }
                updateModeAvailability()
                updateHeaderButtonsState()
                return
            }
        }
        if (document != null && document.isActive) {
            Document.runWithContext(document) {
                inlineDownloadBindings.forEach(Runnable::run)
                sidebarCompleteButton?.setEnabled(!DlcInlineRemoteDownloader.hasActiveDownloads())
            }
        }
    }

    private fun remoteItemTooltip(remote: DlcRemoteEntry): DlcUiTooltip.Content {
        val details = ArrayList<DlcUiTooltip.Detail>()
        val status = DlcInlineRemoteDownloader.status(remote)
        val error = status.getError()
        if (status.isFailed() && !error.isNullOrBlank()) {
            details.add(DlcUiTooltip.Detail(translate("dlc_manager.remote.inline_failed"), error, true))
        }
        val tips = remote.getTips()
        val description = if (tips.isEmpty()) "" else tips[DlcPlatformServices.languageCode()] ?: tips["en_us"] ?: tips.values.first()
        val dependencies = remote.getResolvedDependencyNames()
        if (dependencies.isNotEmpty()) details.add(DlcUiTooltip.Detail(translate("dlc_manager.tooltip.dependencies"),
            dependencies.joinToString("&r, ") { DlcDisplayNameUtil.resolveDisplayName(it) }, false))
        val conflicts = remote.getConflictNames()
        if (conflicts.isNotEmpty()) details.add(DlcUiTooltip.Detail(translate("dlc_manager.tooltip.conflicts"),
            conflicts.joinToString("&r, ") { DlcDisplayNameUtil.resolveDisplayName(it) }, true))
        val hint = if (!remote.redirectUrl.isNullOrBlank()) translate("dlc_manager.tooltip.double_click_redirect") else ""
        return DlcUiTooltip.Content(remote.resolveDisplayName(), description, details, hint)
    }

    private fun itemTooltip(item: DlcItem): DlcUiTooltip.Content {
        val details = ArrayList<DlcUiTooltip.Detail>()
        val tips = item.getTooltips()
        val description = if (tips.isEmpty()) "" else tips[DlcPlatformServices.languageCode()] ?: tips["en_us"] ?: tips.values.first()
        val missing = DlcRuntimeState.collectMissingDependencyIdentifiers(item)
        if (missing.isNotEmpty()) details.add(DlcUiTooltip.Detail(translate("dlc_manager.tooltip.dependencies_missing"),
            missing.joinToString("&r, ") { DlcDisplayNameUtil.resolveDisplayName(it) }, true))
        val dependencies = DlcItemActions.dependencyNames(item)
        if (dependencies.isNotEmpty()) details.add(DlcUiTooltip.Detail(translate("dlc_manager.tooltip.dependencies"),
            dependencies.joinToString("&r, ") { DlcDisplayNameUtil.resolveDisplayName(it) }, false))
        if (item.getConflicts().isNotEmpty()) details.add(DlcUiTooltip.Detail(translate("dlc_manager.tooltip.conflicts"),
            item.getConflicts().joinToString("&r, ") { DlcDisplayNameUtil.resolveDisplayName(it) }, true))
        val hint = if (!item.getRedirectUrl().isNullOrBlank()) translate("dlc_manager.tooltip.double_click_redirect") else ""
        return DlcUiTooltip.Content(DlcDisplayNameUtil.resolveDisplayName(item), description, details, hint)
    }

    fun refreshAfterStateChange() {
        for (item in allItems) {
            DlcRuntimeState.getOverride(item.getId())?.let { item.setEnabled(it) }
            item.setDirty(isItemModified(item))
        }
        linkedDocument?.let { if (Minecraft.getInstance().screen === this) renderRows(it) }
        updateHeaderButtonsState()
        updateModeAvailability()
    }

    override fun rememberReturnPosition() { rememberListScroll() }

    override fun getTitle(): Component = DlcTextCompat.translatable("dlc_manager.title")

    override fun tick() {
        super.tick()
        rememberListScroll()
        syncInlineDownloads(linkedDocument, true)
        updateHeaderButtonsState()
        updateModeAvailability()
    }

    //? if <26.1 {
    override fun resize(minecraft: Minecraft, width: Int, height: Int) {
        rememberListScroll()
        super.resize(minecraft, width, height)
    }
    //?}

    //? if >=26.1 {
    /*override fun resize(width: Int, height: Int) {
        rememberListScroll()
        super.resize(width, height)
    }
    *///?}

    fun rememberListScroll() {
        val document = linkedDocument ?: return
        if (pendingScrollRestore) return
        savedScrollOffset = document.getElementById("manager-list").targetScrollTop
        savedScrollFilter = activeFilter
    }

    private fun restoreListScroll() {
        pendingScrollRestore = savedScrollFilter == activeFilter
    }

    override fun isUiContentReady(): Boolean = !pendingScrollRestore

    //? if >=1.20.1 <26.1 {
    override fun render(graphics: GuiGraphics, mouseX: Int, mouseY: Int, partialTick: Float) {
        super.render(graphics, mouseX, mouseY, partialTick)
        val document = linkedDocument ?: return
        if (!pendingScrollRestore || document.getLayout().needsInitialFullCommit() || document.getLayout().isInitialCommitSlicing()) return
        val list = document.getElementById("manager-list")
        if (list.clientHeight > 0 && list.computedStyle.overflowY in setOf("auto", "scroll")) {
            Document.runWithContext(document) { list.setScrollTop(savedScrollOffset) }
        }
        pendingScrollRestore = false
    }
    //?}

    //? if <1.20.1 {
    /*override fun render(graphics: PoseStack, mouseX: Int, mouseY: Int, partialTick: Float) {
        super.render(graphics, mouseX, mouseY, partialTick)
        val document = linkedDocument ?: return
        if (!pendingScrollRestore || document.getLayout().needsInitialFullCommit() || document.getLayout().isInitialCommitSlicing()) return
        val list = document.getElementById("manager-list")
        if (list.clientHeight > 0 && list.computedStyle.overflowY in setOf("auto", "scroll")) {
            Document.runWithContext(document) { list.setScrollTop(savedScrollOffset) }
        }
        pendingScrollRestore = false
    }
    *///?}

    //? if >=26.1 {
    /*override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick)
        val document = linkedDocument ?: return
        if (!pendingScrollRestore || document.getLayout().needsInitialFullCommit() || document.getLayout().isInitialCommitSlicing()) return
        val list = document.getElementById("manager-list")
        if (list.clientHeight > 0 && list.computedStyle.overflowY in setOf("auto", "scroll")) {
            Document.runWithContext(document) { list.setScrollTop(savedScrollOffset) }
        }
        pendingScrollRestore = false
    }
    *///?}

    override fun onClose() {
        tooltip?.hide()
        if (hasPresetChanges()) DlcPresetRuntimeState.restoreEnabledPresets(presetSnapshot)
        DlcRuntimeState.clearOverrides()
        super.onClose()
        Minecraft.getInstance().setScreen(parent)
    }
    private fun showRequiredRestartPrompt() {
        val minecraft = Minecraft.getInstance()
        minecraft.setScreen(
            DlcConfirmScreen(
                { accepted -> if (accepted) minecraft.stop() else minecraft.setScreen(parent) },
                DlcTextCompat.translatable("dlc_manager.title"),
                DlcTextCompat.translatable("dlc_manager.required.restart_prompt"),
                DlcTextCompat.translatable("dlc_manager.restart_now"),
                DlcTextCompat.translatable("dlc_manager.restart_later"),
            )
        )
    }
}
