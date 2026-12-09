package com.cozooo.dlc_manager.core.control

import com.cozooo.dlc_manager.client.notice.DlcNoticeRuntime
import com.cozooo.dlc_manager.client.preset.DlcPresetEntry
import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState
import com.cozooo.dlc_manager.client.update.DlcUpdateVersion
import com.cozooo.dlc_manager.core.DlcApplier
import com.cozooo.dlc_manager.core.DlcApplyMode
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcConfigTypeSupport
import com.cozooo.dlc_manager.core.DlcItem
import com.cozooo.dlc_manager.core.DlcRuntimeState
import com.cozooo.dlc_manager.core.DlcScanner
import com.cozooo.dlc_manager.core.DlcStateConfig
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcActionResult
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyOptions
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyReport
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcConfigView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcConflictView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcPresetView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcSummaryView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcVersionView
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.cozooo.dlc_manager.platform.DlcPlatformServicesProvider
import com.cozooo.dlc_manager.platform.DlcTextCompat
import com.cozooo.dlc_manager.server.DlcServerApi
import com.cozooo.dlc_manager.server.DlcServerService
import com.cozooo.dlc_manager.world.DlcWorldSync
import java.util.Locale

object DlcControlService {
    @Volatile
    private var presetsInitialized = false

    @JvmStatic
    @Synchronized
    fun ensureInitialized() {
        if (!DlcPlatformServices.hasProvider()) {
            try {
                DlcPlatformServicesProvider.init()
            } catch (_: Throwable) {
            }
        }
        DlcConfig.ensureLoaded()
        DlcStateConfig.ensureLoaded()
        if (!presetsInitialized) {
            if (DlcConfig.isPresetFuncOn() && DlcPresetRuntimeState.getPresets().isEmpty()) {
                val allItems = scanItemsRaw()
                DlcRuntimeState.updateItemIndex(allItems)
                DlcPresetRuntimeState.reload()
                DlcPresetRuntimeState.applyOverridesToRuntime()
            }
            presetsInitialized = true
        }
    }

    @JvmStatic
    fun resetForTest() {
        presetsInitialized = false
    }

    @JvmStatic
    fun refresh(): List<DlcItemView> {
        ensureInitialized()
        var items = scanItemsRaw()
        DlcRuntimeState.updateItemIndex(items)
        if (DlcConfig.isPresetFuncOn()) {
            DlcPresetRuntimeState.reload()
            DlcPresetRuntimeState.applyOverridesToRuntime()
        } else {
            DlcPresetRuntimeState.clearAll()
        }
        presetsInitialized = true
        items = scanItemsRaw()
        DlcRuntimeState.updateItemIndex(items)
        DlcClientBridge.refreshOpenScreen()
        DlcServerApi.notifyClientStateChanged()
        return toItemViews(items)
    }

    @JvmStatic
    fun list(): List<DlcItemView> {
        ensureInitialized()
        return toItemViews(scanItemsForControl())
    }

    @JvmStatic
    fun listEnabled(): List<DlcItemView> = list().filter { it.isEnabled() }

    @JvmStatic
    fun listDisabled(): List<DlcItemView> = list().filter { !it.isEnabled() }

    @JvmStatic
    fun listPending(): List<DlcItemView> = list().filter { it.isPending() }

    @JvmStatic
    fun listByType(rawType: String?): List<DlcItemView> {
        val resolved = parseDlcType(rawType) ?: return emptyList()
        val typeKey = resolved.name.lowercase(Locale.ROOT)
        return list().filter { it.getType() == typeKey }
    }

    @JvmStatic
    fun get(target: String?): DlcItemView? {
        ensureInitialized()
        if (target.isNullOrBlank()) {
            return null
        }
        val all = scanItemsForControl()
        val match = findUniqueItem(all, target.trim())
        return if (match == null) null else toItemView(match)
    }

    @JvmStatic
    fun has(target: String?): Boolean = get(target) != null

    @JvmStatic
    fun isEnabled(target: String?): Boolean = get(target)?.isEnabled() == true

    @JvmStatic
    fun isActive(target: String?): Boolean = get(target)?.isActive() == true

    @JvmStatic
    fun isPending(target: String?): Boolean = get(target)?.isPending() == true

    @JvmStatic
    fun getMissingDependencies(target: String?): List<String> = get(target)?.getMissingDependencies() ?: emptyList()

    @JvmStatic
    fun getConflicts(target: String?): List<String> = get(target)?.getConflicts() ?: emptyList()

    @JvmStatic
    fun getDependents(target: String?): List<String> = get(target)?.getDependents() ?: emptyList()

    @JvmStatic
    fun getVersion(): DlcVersionView {
        ensureInitialized()
        val dlcRoot = DlcConfig.getDlcRoot()
        val version = DlcUpdateVersion.load(dlcRoot)
        return DlcVersionView(
            blank(version?.getBase()),
            blank(version?.getVersion()),
            blank(version?.getDlc()),
            blank(DlcServerService.getServerVersionLabel()),
            blank(DlcPlatformServices.modVersion("dlc_manager")),
            blank(DlcPlatformServices.mcVersion()),
            blank(DlcPlatformServices.loaderName()),
        )
    }

    @JvmStatic
    fun getSummary(): DlcSummaryView {
        ensureInitialized()
        val items = list()
        val total = items.size
        var enabled = 0
        var disabled = 0
        var pending = 0
        var pendingRestart = 0
        var pendingReload = 0
        val counts = LinkedHashMap<String, Int>()
        for (type in DlcType.values()) {
            counts[type.name.lowercase(Locale.ROOT)] = 0
        }
        for (item in items) {
            counts[item.getType()] = (counts[item.getType()] ?: 0) + 1
            if (item.isEnabled()) enabled++ else disabled++
            if (item.isPending()) pending++
            if (item.isPendingRestart()) pendingRestart++
            if (item.isPendingReload()) pendingReload++
        }
        val dedicated = DlcPlatformServices.isDedicatedServer()
        return DlcSummaryView(
            total,
            enabled,
            disabled,
            pending,
            pendingRestart,
            pendingReload,
            pendingRestart > 0,
            counts,
            dedicated,
            !dedicated,
            DlcPlatformServices.isModLoaded("kubejs"),
            DlcPlatformServices.isModLoaded("tacz"),
        )
    }

    @JvmStatic
    fun getConfig(): DlcConfigView {
        ensureInitialized()
        val root = DlcConfig.getDlcRoot()
        val roots = DlcConfig.getDlcRoots().mapNotNull { it?.toString() }
        return DlcConfigView(
            root?.toString() ?: "",
            roots,
            DlcConfig.isPresetFuncOn(),
            DlcConfig.isPackFuncOn(),
            DlcNoticeRuntime.isNoticeEnabled(),
            DlcConfig.isUpdateManagerOn(),
            DlcConfig.isApiEnabled(),
            DlcConfig.isServerSupportOn(),
        )
    }

    @JvmStatic
    fun listPresets(): List<DlcPresetView> {
        ensureInitialized()
        if (!DlcConfig.isPresetFuncOn()) {
            return emptyList()
        }
        val lang = DlcPlatformServices.languageCode()
        return DlcPresetRuntimeState.getPresets()
            .filterNotNull()
            .filter { !it.getId().isNullOrBlank() }
            .map { toPresetView(it, lang) }
    }

    @JvmStatic
    fun getPreset(ref: String?): DlcPresetView? {
        ensureInitialized()
        if (!DlcConfig.isPresetFuncOn() || ref.isNullOrBlank()) {
            return null
        }
        val entry = resolvePresetEntry(ref.trim()) ?: return null
        return toPresetView(entry, DlcPlatformServices.languageCode())
    }

    @JvmStatic
    fun isPresetEnabled(ref: String?): Boolean = getPreset(ref)?.isEnabled() == true

    @JvmStatic
    fun getPresetStatus(ref: String?): String = getPreset(ref)?.getStatus() ?: "off"

    @JvmStatic
    fun getEnabledPresets(): List<String> {
        ensureInitialized()
        if (!DlcConfig.isPresetFuncOn()) {
            return emptyList()
        }
        return DlcPresetRuntimeState.getEnabledPresetIds().toList()
    }

    @JvmStatic
    fun suggestTargets(): List<String> {
        ensureInitialized()
        val all = scanItemsForControl()
        val identifierCounts = LinkedHashMap<String, Int>()
        for (item in all) {
            val identifier = blank(item.getIdentifier())
            if (identifier.isNotBlank()) {
                identifierCounts[identifier] = (identifierCounts[identifier] ?: 0) + 1
            }
        }
        val suggestions = LinkedHashSet<String>()
        for (item in all) {
            val identifier = blank(item.getIdentifier())
            val itemId = blank(item.getId())
            if (identifier.isNotBlank() && identifierCounts[identifier] == 1) {
                suggestions.add(identifier)
            } else if (itemId.isNotBlank()) {
                suggestions.add(itemId)
            }
        }
        return suggestions.toList()
    }

    @JvmStatic
    fun suggestPresets(): List<String> {
        ensureInitialized()
        if (!DlcConfig.isPresetFuncOn()) {
            return emptyList()
        }
        val suggestions = LinkedHashSet<String>()
        for (entry in DlcPresetRuntimeState.getPresets()) {
            val entryId = blank(entry.getId())
            val fileName = blank(entry.getFileName())
            if (entryId.isNotBlank()) {
                suggestions.add(entryId)
            } else if (fileName.isNotBlank()) {
                suggestions.add(fileName)
            }
        }
        return suggestions.toList()
    }

    @JvmStatic
    fun setEnabled(targets: Collection<String>?, enabled: Boolean, rawOptions: DlcApplyOptions?): DlcActionResult {
        ensureInitialized()
        val options = rawOptions ?: DlcApplyOptions.defaults("api")
        val normalizedTargets = ArrayList<String>()
        if (targets != null) {
            for (target in targets) {
                if (!target.isNullOrBlank()) {
                    normalizedTargets.add(target.trim())
                }
            }
        }
        if (normalizedTargets.isEmpty()) {
            return errorAction("targets_empty", "No DLC id or identifier was provided.", enabled, emptyList(), emptyList(), emptyList(), emptyList())
        }

        val allItems = scanItemsForControl()
        val itemById = LinkedHashMap<String, DlcItem>()
        val itemsByIdentifier = LinkedHashMap<String, MutableList<DlcItem>>()
        for (item in allItems) {
            val id = item.getId()
            if (!id.isNullOrBlank()) {
                itemById[id] = item
            }
            val identifier = blank(item.getIdentifier())
            if (identifier.isNotBlank()) {
                itemsByIdentifier.computeIfAbsent(identifier) { ArrayList() }.add(item)
            }
        }

        val requestedItems = LinkedHashMap<String, DlcItem>()
        val unknownTargets = ArrayList<String>()
        val ambiguousTargets = ArrayList<String>()
        for (target in normalizedTargets) {
            val byId = itemById[target]
            if (byId != null) {
                byId.getId()?.let { requestedItems.putIfAbsent(it, byId) }
                continue
            }
            val matches = itemsByIdentifier[target]
            if (matches.isNullOrEmpty()) {
                unknownTargets.add(target)
            } else if (matches.size > 1) {
                ambiguousTargets.add(target)
            } else {
                val item = matches[0]
                item.getId()?.let { requestedItems.putIfAbsent(it, item) }
            }
        }

        if (ambiguousTargets.isNotEmpty()) {
            return errorAction(
                "ambiguous_identifier",
                "Ambiguous DLC identifier: ${ambiguousTargets.joinToString(", ")}",
                enabled,
                emptyList(),
                emptyList(),
                unknownTargets,
                ambiguousTargets,
            )
        }
        if (unknownTargets.isNotEmpty() || requestedItems.isEmpty()) {
            return errorAction(
                "unknown_target",
                "Unknown DLC target: ${unknownTargets.joinToString(", ")}",
                enabled,
                emptyList(),
                emptyList(),
                unknownTargets,
                ambiguousTargets,
            )
        }

        if (!options.isForce()) {
            for (item in requestedItems.values) {
                if (item.isEnabled() != enabled && DlcPresetRuntimeState.isDlcBlocked(item.getIdentifier())) {
                    val blockers = DlcPresetRuntimeState.getDlcBlockerNames(item.getIdentifier(), DlcPlatformServices.languageCode())
                    val blockerText = if (blockers.isEmpty()) blank(item.getIdentifier()) else blockers.joinToString(", ")
                    return errorAction(
                        "preset_blocked",
                        "DLC '${resolveDisplayName(item)}' is locked by active preset(s): $blockerText",
                        enabled,
                        emptyList(),
                        emptyList(),
                        unknownTargets,
                        ambiguousTargets,
                    )
                }
            }
        }

        val linkedItems = LinkedHashMap<String, DlcItem>()
        if (enabled) {
            if (!options.isForce()) {
                val missingDeps = LinkedHashSet<String>()
                for (item in requestedItems.values) {
                    missingDeps.addAll(DlcRuntimeState.collectMissingDependencyIdentifiers(item))
                }
                if (missingDeps.isNotEmpty()) {
                    return errorAction(
                        "missing_dependencies",
                        "Missing required dependencies: ${missingDeps.joinToString(", ")}",
                        true,
                        emptyList(),
                        missingDeps.toList(),
                        unknownTargets,
                        ambiguousTargets,
                    )
                }
            }

            if (options.isIncludeDependencies()) {
                val dependencyResult = DlcRuntimeState.collectMissingDependencies(requestedItems.values)
                for (dep in dependencyResult.getItemsToEnable()) {
                    val depId = dep?.getId()
                    if (depId != null && !requestedItems.containsKey(depId)) {
                        linkedItems.putIfAbsent(depId, dep)
                    }
                }
            }

            if (!options.isForce()) {
                val plannedItems = LinkedHashMap(requestedItems)
                plannedItems.putAll(linkedItems)
                val conflictResult = DlcRuntimeState.collectConflicts(plannedItems.values)
                if (conflictResult.getLines().isNotEmpty()) {
                    val conflicts = ArrayList<DlcConflictView>()
                    for (line in conflictResult.getLines()) {
                        val left = DlcRuntimeState.getItemByIdentifier(line.getLeftName())
                        val right = DlcRuntimeState.getItemByIdentifier(line.getRightName())
                        conflicts.add(
                            DlcConflictView(
                                left?.getId() ?: "",
                                if (left == null) blank(line.getLeftName()) else blank(left.getIdentifier()),
                                if (left == null) blank(line.getLeftName()) else resolveDisplayName(left),
                                right?.getId() ?: "",
                                if (right == null) blank(line.getRightName()) else blank(right.getIdentifier()),
                                if (right == null) blank(line.getRightName()) else resolveDisplayName(right),
                            )
                        )
                    }
                    return errorAction(
                        "conflicts_detected",
                        "One or more DLC conflicts prevent enabling the requested items.",
                        true,
                        conflicts,
                        emptyList(),
                        unknownTargets,
                        ambiguousTargets,
                    )
                }
            }
        } else {
            if (options.isIncludeDependencies()) {
                val disabledPool = LinkedHashMap(requestedItems)
                for (item in requestedItems.values) {
                    for (dependent in DlcRuntimeState.collectDependentsRecursive(item)) {
                        val id = dependent?.getId() ?: continue
                        disabledPool.putIfAbsent(id, dependent)
                        if (!requestedItems.containsKey(id)) {
                            linkedItems.putIfAbsent(id, dependent)
                        }
                    }
                }
                for (hiddenDep in DlcRuntimeState.collectHiddenDependenciesToDisable(disabledPool.values)) {
                    val id = hiddenDep?.getId() ?: continue
                    if (!requestedItems.containsKey(id)) {
                        linkedItems.putIfAbsent(id, hiddenDep)
                    }
                }
            }
            if (!options.isForce()) {
                for (item in linkedItems.values) {
                    if (item.isEnabled() && DlcPresetRuntimeState.isDlcBlocked(item.getIdentifier())) {
                        val blockers = DlcPresetRuntimeState.getDlcBlockerNames(item.getIdentifier(), DlcPlatformServices.languageCode())
                        val blockerText = if (blockers.isEmpty()) blank(item.getIdentifier()) else blockers.joinToString(", ")
                        return errorAction(
                            "preset_blocked",
                            "Linked DLC '${resolveDisplayName(item)}' is locked by active preset(s): $blockerText",
                            false,
                            emptyList(),
                            emptyList(),
                            unknownTargets,
                            ambiguousTargets,
                        )
                    }
                }
            }
        }

        val requestedViews = requestedItems.values.map { toItemView(it) }
        val linkedViews = linkedItems.values.map { toItemView(it) }
        val before = DlcControlEvents.fireBeforeStateChange(
            enabled,
            normalizedTargets,
            requestedViews,
            linkedViews,
            options.getSource(),
        )
        if (before.isCancelled()) {
            val reason = before.getCancelReason().ifBlank { "Cancelled by event listener." }
            return errorAction("cancelled", reason, enabled, emptyList(), emptyList(), unknownTargets, ambiguousTargets)
        }

        val changes = ArrayList<DlcChangeView>()
        for (item in requestedItems.values) {
            applyOverrideState(item, enabled)
            changes.add(toChangeView(item, enabled, false))
        }
        val linkedChanges = ArrayList<DlcChangeView>()
        for (item in linkedItems.values) {
            applyOverrideState(item, enabled)
            linkedChanges.add(toChangeView(item, enabled, true))
        }

        DlcControlEvents.fireStateChanged(enabled, changes, linkedChanges, options.getSource())
        DlcClientBridge.refreshOpenScreen()
        DlcServerApi.notifyClientStateChanged()
        return DlcActionResult(
            true,
            "ok",
            "",
            enabled,
            changes,
            linkedChanges,
            emptyList(),
            emptyList(),
            emptyList(),
            emptyList(),
            null,
        )
    }

    @JvmStatic
    fun toggle(target: String?, rawOptions: DlcApplyOptions?): DlcActionResult {
        ensureInitialized()
        val current = get(target) ?: return setEnabled(if (target == null) emptyList() else listOf(target), true, rawOptions)
        return setEnabled(listOf(target!!), !current.isEnabled(), rawOptions)
    }

    @JvmStatic
    fun discard(source: String?): Int {
        ensureInitialized()
        val before = scanItemsForControl()
        var count = 0
        for (item in before) {
            if (DlcRuntimeState.getOverride(item.getId()) != null) {
                count++
            }
        }
        DlcRuntimeState.clearOverrides()
        if (DlcConfig.isPresetFuncOn()) {
            DlcPresetRuntimeState.clearAll()
            val all = scanItemsRaw()
            DlcRuntimeState.updateItemIndex(all)
            DlcPresetRuntimeState.reload()
            DlcRuntimeState.clearOverrides()
        }
        DlcClientBridge.refreshOpenScreen()
        DlcServerApi.notifyClientStateChanged()
        return count
    }

    @JvmStatic
    fun apply(rawOptions: DlcApplyOptions?): DlcApplyReport {
        ensureInitialized()
        val options = rawOptions ?: DlcApplyOptions.defaults("api")
        val requestedMode = options.getMode()
        if (requestedMode != "auto" && requestedMode != "reload" && requestedMode != "restart") {
            return DlcApplyReport(
                false,
                "invalid_mode",
                "mode must be 'auto', 'reload', or 'restart'.",
                requestedMode,
                0,
                emptyList(),
                false,
                false,
                false,
                false,
                false,
                "none",
                emptyList(),
            )
        }

        val allItems = scanItemsForControl()
        val pendingViews = ArrayList<DlcItemView>()
        val appliedChanges = ArrayList<DlcChangeView>()
        var applyNeeded = DlcConfig.isPresetFuncOn() && DlcPresetRuntimeState.hasPendingFileConflictChanges()
        var modRestartNeeded = DlcConfig.isPresetFuncOn() && DlcPresetRuntimeState.hasPendingFileConflictChanges()
        var nonModReloadNeeded = false
        var hasResourcePackChanges = false
        var hasDataPackChanges = false

        for (item in allItems) {
            val id = item.getId()
            if (id.isNullOrBlank()) {
                continue
            }
            val diskDiff = hasPendingApplyChange(item)
            val baselineDiff = DlcRuntimeState.isBaselineDifferent(id, item.isEnabled())
            val alreadyRestart = DlcRuntimeState.isPendingRestart(id)
            val alreadyReload = DlcRuntimeState.isPendingReload(id)
            if (diskDiff) {
                applyNeeded = true
                appliedChanges.add(toChangeView(item, item.isEnabled(), false))
            }
            if (diskDiff || baselineDiff || alreadyRestart || alreadyReload) {
                pendingViews.add(toItemView(item))
                if (DlcApplier.requiresRestartOnToggle(item)) {
                    modRestartNeeded = true
                } else {
                    nonModReloadNeeded = true
                    if (item.getType() == DlcType.RESOURCE_PACK) {
                        hasResourcePackChanges = true
                    } else if (item.getType() == DlcType.DATA_PACK) {
                        hasDataPackChanges = true
                    }
                }
            }
        }

        val onlyPendingReload = !applyNeeded && nonModReloadNeeded && DlcRuntimeState.getPendingReloadIds().isNotEmpty()
        if (!applyNeeded && !onlyPendingReload) {
            return DlcApplyReport(
                true,
                "no_changes",
                "No pending DLC changes.",
                requestedMode,
                0,
                emptyList(),
                DlcRuntimeState.getPendingRestartIds().isNotEmpty(),
                false,
                false,
                false,
                false,
                "none",
                emptyList(),
            )
        }

        val applyMode: DlcApplyMode
        val resolvedMode: String
        when (requestedMode) {
            "restart" -> {
                applyMode = DlcApplyMode.RESTART_ONLY
                resolvedMode = "restart"
            }
            "reload" -> {
                applyMode = DlcApplyMode.TRY_HOT_RELOAD
                resolvedMode = "reload"
            }
            else -> {
                applyMode = if (modRestartNeeded) DlcApplyMode.RESTART_ONLY else DlcApplyMode.TRY_HOT_RELOAD
                resolvedMode = if (modRestartNeeded) "restart" else "reload"
            }
        }

        val before = DlcControlEvents.fireBeforeApply(resolvedMode, pendingViews, modRestartNeeded, options.getSource())
        if (before.isCancelled()) {
            val reason = before.getCancelReason().ifBlank { "Cancelled by event listener." }
            return DlcApplyReport(false, "cancelled", reason, resolvedMode, 0, emptyList(), false, false, false, false, false, "none", emptyList())
        }

        var result: DlcApplier.ApplyResult? = null
        val messages = ArrayList<String>()
        if (applyNeeded) {
            result = DlcApplier.apply(allItems, applyMode)
            result.messages()?.let(messages::addAll)
            if (hasFailureMessage(result)) {
                return DlcApplyReport(
                    false,
                    "apply_failed",
                    joinFailureMessages(result),
                    resolvedMode,
                    0,
                    emptyList(),
                    false,
                    false,
                    false,
                    result.helperScheduled(),
                    false,
                    "none",
                    messages,
                )
            }
        }

        if (DlcConfig.isPresetFuncOn()) {
            DlcPresetRuntimeState.syncStatusFromRuntime()
        }

        val helperScheduled = result?.helperScheduled() == true
        val requiresRestart = modRestartNeeded ||
            (result != null && (result.requiresRestart() || result.helperScheduled())) ||
            (requestedMode == "restart" && (appliedChanges.isNotEmpty() || modRestartNeeded))
        val requiresReload = !requiresRestart && nonModReloadNeeded

        for (item in allItems) {
            val id = item.getId()
            if (id.isNullOrBlank()) {
                continue
            }
            DlcRuntimeState.clearOverride(id)
            if (DlcRuntimeState.isBaselineDifferent(id, item.isEnabled())) {
                if (DlcApplier.requiresRestartOnToggle(item) || helperScheduled || resolvedMode == "restart") {
                    DlcRuntimeState.markPendingRestart(listOf(item))
                    DlcRuntimeState.clearPendingReload(id)
                } else {
                    DlcRuntimeState.markPendingReload(listOf(item))
                    DlcRuntimeState.clearPendingRestart(id)
                }
            } else {
                DlcRuntimeState.clearPendingRestart(id)
                DlcRuntimeState.clearPendingReload(id)
            }
        }

        val shouldHotReload = !requiresRestart && applyMode == DlcApplyMode.TRY_HOT_RELOAD && options.isAutoReload()
        var hotReloaded = false
        if (hasResourcePackChanges && DlcClientBridge.isAvailable()) {
            val synced = DlcClientBridge.syncResourcePacks(shouldHotReload, options.getSource())
            if (shouldHotReload && synced) {
                hotReloaded = true
            }
        }
        if (hasDataPackChanges) {
            val server = DlcWorldSync.currentServer()
            if (server != null) {
                val synced = DlcWorldSync.syncDatapacks(server, shouldHotReload, options.getSource())
                if (shouldHotReload && synced) {
                    hotReloaded = true
                }
            }
        }

        if (appliedChanges.isEmpty() && hotReloaded) {
            for (pendingView in pendingViews) {
                val matched = findUniqueItem(allItems, pendingView.getId())
                if (matched != null && !DlcApplier.requiresRestartOnToggle(matched)) {
                    appliedChanges.add(
                        DlcChangeView(
                            pendingView.getId(),
                            pendingView.getIdentifier(),
                            pendingView.getDisplayName(),
                            pendingView.isEnabled(),
                            false,
                            false,
                        )
                    )
                }
            }
        }

        DlcClientBridge.refreshOpenScreen()
        DlcServerApi.notifyClientStateChanged()
        DlcControlEvents.fireApplied(
            resolvedMode,
            appliedChanges.size,
            appliedChanges,
            requiresRestart,
            requiresReload,
            hotReloaded,
            helperScheduled,
            messages,
            options.getSource(),
        )

        var prompted = false
        val promptStyle = options.getPrompt()
        if (promptStyle != "none") {
            if (requiresRestart) {
                val fallback = if (helperScheduled) {
                    DlcTextCompat.translatable("dlc_manager.apply.deferred_restart").string
                } else {
                    DlcTextCompat.translatable("dlc_manager.message.restart").string
                }
                val text = options.getMessage().ifBlank { fallback }
                prompted = promptRestart(promptStyle, text, options.getSource())
            } else if (requiresReload && !hotReloaded) {
                val text = options.getMessage().ifBlank { DlcTextCompat.translatable("dlc_manager.message.reload_prompt").string }
                prompted = promptReload(promptStyle, text, options.getSource())
            } else if (hotReloaded) {
                if (options.getMessage().isNotBlank()) {
                    prompted = if (promptStyle == "chat") {
                        sendChatPrompt(options.getMessage())
                    } else {
                        notify(DlcTextCompat.translatable("dlc_manager.title").string, options.getMessage(), options.getSource())
                    }
                } else {
                    prompted = when {
                        promptStyle == "chat" -> sendChatPrompt(DlcTextCompat.translatable("dlc_manager.message.reloaded").string)
                        DlcClientBridge.isAvailable() -> true
                        else -> notify(
                            DlcTextCompat.translatable("dlc_manager.title").string,
                            DlcTextCompat.translatable("dlc_manager.message.reloaded").string,
                            options.getSource(),
                        )
                    }
                }
            }
        }

        return DlcApplyReport(
            true,
            "ok",
            "",
            resolvedMode,
            appliedChanges.size,
            appliedChanges,
            requiresRestart,
            requiresReload,
            hotReloaded,
            helperScheduled,
            prompted,
            if (prompted) promptStyle else "none",
            messages,
        )
    }

    @JvmStatic
    fun setEnabledNow(targets: Collection<String>?, enabled: Boolean, rawOptions: DlcApplyOptions?): DlcActionResult {
        val staged = setEnabled(targets, enabled, rawOptions)
        if (!staged.isOk()) {
            return staged
        }
        val report = apply(rawOptions)
        return staged.withApplyReport(report)
    }

    @JvmStatic
    fun toggleNow(target: String?, rawOptions: DlcApplyOptions?): DlcActionResult {
        val staged = toggle(target, rawOptions)
        if (!staged.isOk()) {
            return staged
        }
        val report = apply(rawOptions)
        return staged.withApplyReport(report)
    }

    @JvmStatic
    fun setPresetEnabled(ref: String?, enabled: Boolean, source: String?): DlcActionResult {
        ensureInitialized()
        val eventSource = if (source.isNullOrBlank()) "api" else source.trim()
        if (!DlcConfig.isPresetFuncOn()) {
            return errorAction("preset_disabled", "Preset feature is disabled in configuration.", enabled, emptyList(), emptyList(), emptyList(), emptyList())
        }
        val entry = resolvePresetEntry(ref?.trim() ?: "")
            ?: return errorAction("unknown_preset", "Unknown DLC preset: ${blank(ref)}", enabled, emptyList(), emptyList(), listOf(blank(ref)), emptyList())
        if (enabled && DlcPresetRuntimeState.isPresetBlocked(entry.getId())) {
            val blockers = DlcPresetRuntimeState.getPresetBlockerNames(entry.getId(), DlcPlatformServices.languageCode())
            return errorAction(
                "preset_blocked",
                "Preset '${entry.resolveDisplayName(DlcPlatformServices.languageCode())}' is blocked by: ${blockers.joinToString(", ")}",
                true,
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
            )
        }
        scanItemsForControl()
        val changed = DlcPresetRuntimeState.setPresetEnabled(entry.getId(), enabled)
        if (!changed) {
            return errorAction("preset_failed", "Failed to change preset state.", enabled, emptyList(), emptyList(), emptyList(), emptyList())
        }
        val status = DlcPresetRuntimeState.getPresetStatus(entry.getId())
        val displayName = blank(entry.resolveDisplayName(DlcPlatformServices.languageCode()))
        DlcControlEvents.firePresetChanged(
            entry.getId(),
            displayName,
            enabled,
            status.name.lowercase(Locale.ROOT),
            eventSource,
        )
        DlcClientBridge.refreshOpenScreen()
        DlcServerApi.notifyClientStateChanged()
        val change = DlcChangeView(blank(entry.getId()), blank(entry.getId()), displayName, enabled, true, false)
        return DlcActionResult(true, "ok", "", enabled, listOf(change), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), null)
    }

    @JvmStatic
    fun togglePreset(ref: String?, source: String?): DlcActionResult {
        ensureInitialized()
        if (!DlcConfig.isPresetFuncOn()) {
            return errorAction("preset_disabled", "Preset feature is disabled in configuration.", true, emptyList(), emptyList(), emptyList(), emptyList())
        }
        val entry = resolvePresetEntry(ref?.trim() ?: "")
            ?: return errorAction("unknown_preset", "Unknown DLC preset: ${blank(ref)}", true, emptyList(), emptyList(), listOf(blank(ref)), emptyList())
        val next = !DlcPresetRuntimeState.isPresetEnabled(entry.getId())
        return setPresetEnabled(entry.getId(), next, source)
    }

    @JvmStatic
    fun applyPreset(ref: String?, enabled: Boolean, rawOptions: DlcApplyOptions?): DlcActionResult {
        val options = rawOptions ?: DlcApplyOptions.defaults("api")
        val staged = setPresetEnabled(ref, enabled, options.getSource())
        if (!staged.isOk()) {
            return staged
        }
        val report = apply(options)
        return staged.withApplyReport(report)
    }

    @JvmStatic
    fun reloadResources(kind: String?, source: String?): Boolean {
        ensureInitialized()
        val eventSource = if (source.isNullOrBlank()) "api" else source.trim()
        val normalized = if (kind.isNullOrBlank()) "all" else kind.trim().lowercase(Locale.ROOT)
        var didAny = false
        if (normalized == "all" || normalized == "both" || normalized == "resources" || normalized == "resource_pack" || normalized == "resourcepacks") {
            didAny = didAny or DlcClientBridge.syncResourcePacks(true, eventSource)
        }
        if (normalized == "all" || normalized == "both" || normalized == "datapacks" || normalized == "data_pack" || normalized == "data") {
            val server = DlcWorldSync.currentServer()
            if (server != null) {
                didAny = didAny or DlcWorldSync.syncDatapacks(server, true, eventSource)
            }
        }
        return didAny
    }

    @JvmStatic
    fun syncResourcePacks(triggerReload: Boolean, source: String?): Boolean {
        ensureInitialized()
        return DlcClientBridge.syncResourcePacks(triggerReload, if (source.isNullOrBlank()) "api" else source.trim())
    }

    @JvmStatic
    fun syncDatapacks(triggerReload: Boolean, source: String?): Boolean {
        ensureInitialized()
        val server = DlcWorldSync.currentServer() ?: return false
        return DlcWorldSync.syncDatapacks(server, triggerReload, if (source.isNullOrBlank()) "api" else source.trim())
    }

    @JvmStatic
    fun promptRestart(style: String?, customMessage: String?, source: String?): Boolean {
        ensureInitialized()
        val normalizedStyle = DlcApplyOptions.normalizePrompt(style)
        if (normalizedStyle == "none") {
            return false
        }
        val eventSource = if (source.isNullOrBlank()) "api" else source.trim()
        val text = if (customMessage.isNullOrBlank()) DlcTextCompat.translatable("dlc_manager.message.restart").string else customMessage
        val pendingRestartIds = DlcRuntimeState.getPendingRestartIds().toList()
        val event = DlcControlEvents.fireRestartPrompted(normalizedStyle, text, pendingRestartIds, eventSource)
        if (event.isCancelled()) {
            return false
        }
        val title = DlcTextCompat.translatable("dlc_manager.title").string
        if (normalizedStyle == "dialog" && DlcClientBridge.isAvailable()) {
            return DlcClientBridge.showRestartDialog(text)
        }
        if (normalizedStyle == "chat") {
            return sendChatPrompt(text)
        }
        if (DlcClientBridge.isAvailable()) {
            return DlcClientBridge.showToast(title, text)
        }
        return broadcastServerMessage(text)
    }

    @JvmStatic
    fun promptReload(style: String?, customMessage: String?, source: String?): Boolean {
        ensureInitialized()
        val normalizedStyle = DlcApplyOptions.normalizePrompt(style)
        if (normalizedStyle == "none") {
            return false
        }
        val text = if (customMessage.isNullOrBlank()) DlcTextCompat.translatable("dlc_manager.message.reload_prompt").string else customMessage
        val title = DlcTextCompat.translatable("dlc_manager.title").string
        val eventSource = if (source.isNullOrBlank()) "dialog" else source
        if (normalizedStyle == "dialog" && DlcClientBridge.isAvailable()) {
            return DlcClientBridge.showReloadDialog(text) {
                val server = DlcWorldSync.currentServer()
                if (server != null) {
                    DlcWorldSync.syncDatapacks(server, true, eventSource)
                }
            }
        }
        if (normalizedStyle == "chat") {
            return sendChatPrompt(text)
        }
        if (DlcClientBridge.isAvailable()) {
            return DlcClientBridge.showToast(title, text)
        }
        return broadcastServerMessage(text)
    }

    @JvmStatic
    fun notify(title: String?, message: String?, source: String?): Boolean {
        ensureInitialized()
        val resolvedTitle = if (title.isNullOrBlank()) DlcTextCompat.translatable("dlc_manager.title").string else title
        val resolvedMessage = message ?: ""
        if (DlcClientBridge.isAvailable()) {
            return DlcClientBridge.showToast(resolvedTitle, resolvedMessage)
        }
        val combined = if (resolvedMessage.isBlank()) resolvedTitle else "[$resolvedTitle] $resolvedMessage"
        return broadcastServerMessage(combined)
    }

    @JvmStatic
    fun openScreen(page: String?): Boolean {
        ensureInitialized()
        return DlcClientBridge.openScreen(if (page.isNullOrBlank()) "manager" else page.trim())
    }

    private fun sendChatPrompt(message: String): Boolean {
        if (DlcClientBridge.isAvailable() && DlcClientBridge.sendLocalChat(message)) {
            return true
        }
        return broadcastServerMessage(message)
    }

    private fun broadcastServerMessage(message: String?): Boolean {
        val server = DlcWorldSync.currentServer()
        if (server == null || message.isNullOrBlank()) {
            return false
        }
        return DlcWorldSync.broadcastSystemMessage(server, DlcTextCompat.literal(message), true)
    }

    private fun scanItemsRaw(): List<DlcItem> {
        val grouped = DlcScanner().scan()
        val all = ArrayList<DlcItem>()
        for (type in DlcType.values()) {
            val group = grouped[type] ?: continue
            for (item in group) {
                if (item == null) continue
                DlcRuntimeState.ensureBaseline(item.getId(), item.isEnabled())
                val override = DlcRuntimeState.getOverride(item.getId())
                if (override != null) {
                    item.setEnabled(override)
                }
                all.add(item)
            }
        }
        return all
    }

    private fun scanItemsForControl(): List<DlcItem> {
        val all = scanItemsRaw()
        DlcRuntimeState.updateItemIndex(all)
        return all
    }

    private fun findUniqueItem(items: List<DlcItem>, target: String?): DlcItem? {
        if (target.isNullOrBlank()) {
            return null
        }
        for (item in items) {
            if (target == item.getId()) {
                return item
            }
        }
        var match: DlcItem? = null
        for (item in items) {
            if (target == item.getIdentifier()) {
                if (match != null) {
                    return null
                }
                match = item
            }
        }
        return match
    }

    private fun resolvePresetEntry(ref: String): DlcPresetEntry? {
        if (ref.isBlank()) {
            return null
        }
        val presetId = DlcPresetRuntimeState.findPresetId(ref)
        if (presetId != null) {
            return DlcPresetRuntimeState.getPresetById(presetId)
        }
        val lang = DlcPlatformServices.languageCode()
        for (entry in DlcPresetRuntimeState.getPresets()) {
            val displayName = entry.resolveDisplayName(lang)
            if (displayName != null && displayName.equals(ref, ignoreCase = true)) {
                return entry
            }
        }
        return null
    }

    private fun toItemViews(items: List<DlcItem>): List<DlcItemView> = items.map { toItemView(it) }

    private fun toItemView(item: DlcItem): DlcItemView {
        val id = blank(item.getId())
        val identifier = blank(item.getIdentifier())
        val baseline = DlcRuntimeState.getBaselineEnabled(id)
        val active = baseline ?: item.isEnabled()
        val staged = hasPendingApplyChange(item)
        val baselineDiff = DlcRuntimeState.isBaselineDifferent(id, item.isEnabled())
        val pendingRestart = DlcRuntimeState.isPendingRestart(id) ||
            ((staged || baselineDiff) && DlcApplier.requiresRestartOnToggle(item))
        val pendingReload = DlcRuntimeState.isPendingReload(id) ||
            ((staged || baselineDiff) && !DlcApplier.requiresRestartOnToggle(item))
        val pending = staged || baselineDiff || pendingRestart || pendingReload
        val missingDeps = DlcRuntimeState.collectMissingDependencyIdentifiers(item).toList()
        val dependents = ArrayList<String>()
        if (identifier.isNotBlank()) {
            for (dependent in DlcRuntimeState.getDependents(identifier)) {
                val depId = blank(dependent?.getIdentifier())
                if (depId.isNotBlank()) {
                    dependents.add(depId)
                }
            }
        }
        val blocked = DlcConfig.isPresetFuncOn() && DlcPresetRuntimeState.isDlcBlocked(identifier)
        return DlcItemView(
            id,
            identifier,
            blank(item.getName()),
            resolveDisplayName(item),
            item.getType()?.name?.lowercase(Locale.ROOT) ?: "unknown",
            item.isEnabled(),
            active,
            pending,
            pendingRestart,
            pendingReload,
            item.isHidden(),
            DlcConfigTypeSupport.isConfigType(item),
            item.isAlarm(),
            item.AllowEnableByAll(),
            blocked,
            item.getDependencies(),
            item.getConflicts(),
            missingDeps,
            dependents,
            item.getSourcePath()?.toString() ?: "",
            blank(item.getAppliedTargetRaw()),
            item.getDisplayNames(),
            item.getTooltips(),
        )
    }

    private fun toPresetView(entry: DlcPresetEntry, lang: String): DlcPresetView {
        val id = blank(entry.getId())
        val status = DlcPresetRuntimeState.getPresetStatus(id)
        val enabled = DlcPresetRuntimeState.isPresetEnabled(id)
        val blocked = DlcPresetRuntimeState.isPresetBlocked(id)
        val blockers = DlcPresetRuntimeState.getPresetBlockerNames(id, lang)
        val enableIds = DlcPresetRuntimeState.resolveEffectiveEnableIdentifiers(id).toList()
        val disableIds = DlcPresetRuntimeState.resolveEffectiveConflictIdentifiers(id).toList()
        return DlcPresetView(
            id,
            blank(entry.resolveDisplayName(lang)),
            status.name.lowercase(Locale.ROOT),
            enabled,
            blocked,
            blockers,
            entry.isAlarm(),
            enableIds,
            disableIds,
            entry.getConflicts(),
        )
    }

    private fun toChangeView(item: DlcItem, enabled: Boolean, linked: Boolean): DlcChangeView =
        DlcChangeView(
            blank(item.getId()),
            blank(item.getIdentifier()),
            resolveDisplayName(item),
            enabled,
            hasPendingApplyChange(item) || DlcRuntimeState.isBaselineDifferent(item.getId(), enabled),
            linked,
        )

    private fun hasPendingApplyChange(item: DlcItem?): Boolean {
        val id = item?.getId()
        if (id.isNullOrBlank()) {
            return false
        }
        val state = DlcStateConfig.getState(id)
        val appliedEnabled = state != null && state.enabled
        return appliedEnabled != item.isEnabled()
    }

    private fun applyOverrideState(item: DlcItem?, enabled: Boolean) {
        val id = item?.getId()
        if (id.isNullOrBlank()) {
            return
        }
        val state = DlcStateConfig.getState(id)
        val appliedEnabled = state != null && state.enabled
        if (appliedEnabled == enabled) {
            DlcRuntimeState.clearOverride(id)
        } else {
            DlcRuntimeState.setOverride(id, enabled)
        }
    }

    private fun hasFailureMessage(result: DlcApplier.ApplyResult?): Boolean {
        val messages = result?.messages() ?: return false
        return messages.any { it != null && it.startsWith("Failed to ") }
    }

    private fun joinFailureMessages(result: DlcApplier.ApplyResult?): String {
        val messages = result?.messages() ?: return ""
        return messages.filter { it != null && it.startsWith("Failed to ") }.joinToString("\n")
    }

    private fun errorAction(
        code: String,
        message: String,
        enabled: Boolean,
        conflicts: List<DlcConflictView>,
        missingDependencies: List<String>,
        unknownTargets: List<String>,
        ambiguousTargets: List<String>,
    ): DlcActionResult = DlcActionResult(
        false,
        code,
        message,
        enabled,
        emptyList(),
        emptyList(),
        conflicts,
        missingDependencies,
        unknownTargets,
        ambiguousTargets,
        null,
    )

    private fun parseDlcType(raw: String?): DlcType? {
        if (raw.isNullOrBlank()) {
            return null
        }
        return when (raw.trim().lowercase(Locale.ROOT)) {
            "mod", "mods" -> DlcType.MOD
            "resource_pack", "resourcepack", "resourcepacks", "resource" -> DlcType.RESOURCE_PACK
            "data_pack", "datapack", "datapacks", "data" -> DlcType.DATA_PACK
            "tacz_pack", "taczpack", "tacz" -> DlcType.TACZ_PACK
            "dlc_pack", "dlcpack", "dlc" -> DlcType.DLC_PACK
            "collection", "collections" -> DlcType.COLLECTION
            "unknown", "other" -> DlcType.UNKNOWN
            else -> null
        }
    }

    private fun resolveDisplayName(item: DlcItem?): String {
        if (item == null) {
            return ""
        }
        val displayNames = item.getDisplayNames()
        if (displayNames.isNotEmpty()) {
            val lang = DlcPlatformServices.languageCode()
            val localized = blank(displayNames[lang])
            if (localized.isNotBlank()) {
                return localized
            }
            val english = blank(displayNames["en_us"])
            if (english.isNotBlank()) {
                return english
            }
            for (value in displayNames.values) {
                if (!value.isNullOrBlank()) {
                    return value
                }
            }
        }
        val name = blank(item.getName())
        return if (name.isBlank()) blank(item.getIdentifier()) else name
    }

    private fun blank(value: String?): String = value ?: ""
}
