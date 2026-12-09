package com.cozooo.dlc_manager.compat.ftbquests

import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState
import com.cozooo.dlc_manager.core.control.DlcClientBridge
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcActionResult
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyOptions
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyReport
import com.cozooo.dlc_manager.core.control.DlcControlService
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object DlcFtbQuestsLogic {
    const val SOURCE = "ftbquests"
    private val PLAYER_SNAPSHOTS = ConcurrentHashMap<UUID, ClientDlcSnapshot>()

    enum class TargetType(
        val id: String,
    ) {
        DLC("dlc"),
        PRESET("preset");

        companion object {
            @JvmStatic
            fun fromId(raw: String?): TargetType {
                if (raw != null && PRESET.id.equals(raw.trim(), ignoreCase = true)) {
                    return PRESET
                }
                return DLC
            }
        }
    }

    enum class ExpectedState(
        val id: String,
    ) {
        ACTIVE("active"),
        ENABLED("enabled"),
        DISABLED("disabled");

        companion object {
            @JvmStatic
            fun fromId(raw: String?): ExpectedState {
                if (raw.isNullOrBlank()) {
                    return ACTIVE
                }
                val normalized = raw.trim().lowercase(Locale.ROOT)
                return values().firstOrNull { it.id == normalized } ?: ACTIVE
            }
        }
    }

    enum class StatusScope(
        val id: String,
    ) {
        AUTO("auto"),
        CLIENT("client"),
        SERVER("server");

        companion object {
            @JvmStatic
            fun fromId(raw: String?): StatusScope {
                if (raw.isNullOrBlank()) {
                    return AUTO
                }
                val normalized = raw.trim().lowercase(Locale.ROOT)
                return values().firstOrNull { it.id == normalized } ?: AUTO
            }
        }
    }

    enum class RewardAction(
        val id: String,
    ) {
        ENABLE("enable"),
        DISABLE("disable"),
        TOGGLE("toggle"),
        ENABLE_PRESET("enable_preset"),
        DISABLE_PRESET("disable_preset"),
        TOGGLE_PRESET("toggle_preset"),
        RELOAD("reload"),
        PROMPT_RESTART("prompt_restart"),
        PROMPT_RELOAD("prompt_reload"),
        OPEN_UI("open_ui");

        companion object {
            @JvmStatic
            fun fromId(raw: String?): RewardAction {
                if (raw.isNullOrBlank()) {
                    return ENABLE
                }
                val normalized = raw.trim().lowercase(Locale.ROOT)
                return values().firstOrNull { it.id == normalized } ?: ENABLE
            }
        }
    }

    enum class ApplyModeOption(
        val id: String,
    ) {
        AUTO("auto"),
        RELOAD("reload"),
        RESTART("restart");

        companion object {
            @JvmStatic
            fun fromId(raw: String?): ApplyModeOption {
                if (raw.isNullOrBlank()) {
                    return AUTO
                }
                val normalized = raw.trim().lowercase(Locale.ROOT)
                return values().firstOrNull { it.id == normalized } ?: AUTO
            }
        }
    }

    enum class PromptStyleOption(
        val id: String,
    ) {
        AUTO("auto"),
        DIALOG("dialog"),
        TOAST("toast"),
        CHAT("chat"),
        NONE("none");

        companion object {
            @JvmStatic
            fun fromId(raw: String?): PromptStyleOption {
                if (raw.isNullOrBlank()) {
                    return AUTO
                }
                val normalized = raw.trim().lowercase(Locale.ROOT)
                return values().firstOrNull { it.id == normalized } ?: AUTO
            }
        }
    }

    enum class RewardScope(
        val id: String,
    ) {
        CLIENT("client"),
        SERVER("server"),
        BOTH("both");

        companion object {
            @JvmStatic
            fun fromId(raw: String?): RewardScope {
                if (raw.isNullOrBlank()) {
                    return CLIENT
                }
                val normalized = raw.trim().lowercase(Locale.ROOT)
                return values().firstOrNull { it.id == normalized } ?: CLIENT
            }
        }
    }

    class ClientDlcSnapshot(
        knownIds: Set<String>?,
        knownIdentifiers: Set<String>?,
        identifierToId: Map<String, String>?,
        enabledIds: Set<String>?,
        activeIds: Set<String>?,
        knownPresetIds: Set<String>?,
        presetAliasToId: Map<String, String>?,
        enabledPresetIds: Set<String>?,
        activePresetIds: Set<String>?,
    ) {
        private val knownIds: Set<String> = immutableSet(knownIds)
        private val knownIdentifiers: Set<String> = immutableSet(knownIdentifiers)
        private val identifierToId: Map<String, String> = immutableMap(identifierToId)
        private val enabledIds: Set<String> = immutableSet(enabledIds)
        private val activeIds: Set<String> = immutableSet(activeIds)
        private val knownPresetIds: Set<String> = immutableSet(knownPresetIds)
        private val presetAliasToId: Map<String, String> = immutableMap(presetAliasToId)
        private val enabledPresetIds: Set<String> = immutableSet(enabledPresetIds)
        private val activePresetIds: Set<String> = immutableSet(activePresetIds)

        fun getKnownIds(): Set<String> = knownIds

        fun getKnownIdentifiers(): Set<String> = knownIdentifiers

        fun getIdentifierToId(): Map<String, String> = identifierToId

        fun getEnabledIds(): Set<String> = enabledIds

        fun getActiveIds(): Set<String> = activeIds

        fun getKnownPresetIds(): Set<String> = knownPresetIds

        fun getPresetAliasToId(): Map<String, String> = presetAliasToId

        fun getEnabledPresetIds(): Set<String> = enabledPresetIds

        fun getActivePresetIds(): Set<String> = activePresetIds

        fun containsDlc(target: String?): Boolean = resolveDlcId(target) != null

        fun resolveDlcId(target: String?): String? {
            if (target.isNullOrBlank()) {
                return null
            }
            val trimmed = target.trim()
            if (knownIds.contains(trimmed)) {
                return trimmed
            }
            return identifierToId[trimmed]
        }

        fun containsPreset(target: String?): Boolean = resolvePresetId(target) != null

        fun resolvePresetId(target: String?): String? {
            if (target.isNullOrBlank()) {
                return null
            }
            val trimmed = target.trim()
            if (knownPresetIds.contains(trimmed)) {
                return trimmed
            }
            return presetAliasToId[trimmed.lowercase(Locale.ROOT)]
        }

        fun matches(targetType: TargetType?, target: String?, expectedState: ExpectedState?): Boolean {
            if (target.isNullOrBlank()) {
                return false
            }
            val resolvedType = targetType ?: TargetType.DLC
            val resolvedState = expectedState ?: ExpectedState.ACTIVE
            if (resolvedType == TargetType.PRESET) {
                val presetId = resolvePresetId(target) ?: return false
                return when (resolvedState) {
                    ExpectedState.ACTIVE -> activePresetIds.contains(presetId)
                    ExpectedState.ENABLED -> enabledPresetIds.contains(presetId)
                    ExpectedState.DISABLED -> !enabledPresetIds.contains(presetId)
                }
            }
            val dlcId = resolveDlcId(target) ?: return false
            return when (resolvedState) {
                ExpectedState.ACTIVE -> activeIds.contains(dlcId)
                ExpectedState.ENABLED -> enabledIds.contains(dlcId)
                ExpectedState.DISABLED -> !enabledIds.contains(dlcId)
            }
        }
    }

    class RewardRequest(
        action: RewardAction?,
        targets: List<String>?,
        mode: ApplyModeOption?,
        prompt: PromptStyleOption?,
        val isAutoReload: Boolean,
        val isIncludeDependencies: Boolean,
        message: String?,
    ) {
        val action: RewardAction = action ?: RewardAction.ENABLE
        val targets: List<String> = normalizeTargets(targets)
        val mode: ApplyModeOption = mode ?: ApplyModeOption.AUTO
        val prompt: PromptStyleOption = prompt ?: PromptStyleOption.AUTO
        val message: String = message ?: ""
    }

    class RewardExecutionResult(
        val isOk: Boolean,
        code: String?,
        message: String?,
    ) {
        val code: String = code ?: ""
        val message: String = message ?: ""
    }

    @JvmStatic
    fun updateSnapshot(playerId: UUID?, snapshot: ClientDlcSnapshot?) {
        if (playerId == null) {
            return
        }
        if (snapshot == null) {
            PLAYER_SNAPSHOTS.remove(playerId)
        } else {
            PLAYER_SNAPSHOTS[playerId] = snapshot
        }
    }

    @JvmStatic
    fun getSnapshot(playerId: UUID?): ClientDlcSnapshot? = if (playerId == null) null else PLAYER_SNAPSHOTS[playerId]

    @JvmStatic
    fun removeSnapshot(playerId: UUID?) {
        if (playerId != null) {
            PLAYER_SNAPSHOTS.remove(playerId)
        }
    }

    @JvmStatic
    fun clearSnapshots() {
        PLAYER_SNAPSHOTS.clear()
    }

    @JvmStatic
    fun captureLocalSnapshot(): ClientDlcSnapshot {
        val items = DlcControlService.list()
        val identifierCounts = LinkedHashMap<String, Int>()
        val activeEnabledByIdentifier = LinkedHashMap<String, Boolean>()
        for (item in items) {
            val identifier = item.getIdentifier()
            if (identifier.isNotBlank()) {
                identifierCounts[identifier] = (identifierCounts[identifier] ?: 0) + 1
                val itemReady = item.isEnabled() && item.isActive()
                val existing = activeEnabledByIdentifier[identifier]
                activeEnabledByIdentifier[identifier] = if (existing == null) itemReady else (existing && itemReady)
            }
        }

        val knownIds = LinkedHashSet<String>()
        val knownIdentifiers = LinkedHashSet<String>()
        val identifierToId = LinkedHashMap<String, String>()
        val enabledIds = LinkedHashSet<String>()
        val activeIds = LinkedHashSet<String>()
        for (item in items) {
            val id = item.getId()
            if (id.isBlank()) {
                continue
            }
            knownIds.add(id)
            if (item.isEnabled()) {
                enabledIds.add(id)
            }
            if (item.isActive()) {
                activeIds.add(id)
            }
            val identifier = item.getIdentifier()
            if (identifier.isNotBlank() && identifierCounts[identifier] == 1) {
                knownIdentifiers.add(identifier)
                identifierToId[identifier] = id
            }
        }

        val presets = DlcControlService.listPresets()
        val knownPresetIds = LinkedHashSet<String>()
        val presetAliasToId = LinkedHashMap<String, String>()
        val enabledPresetIds = LinkedHashSet<String>()
        val activePresetIds = LinkedHashSet<String>()

        for (preset in presets) {
            val presetId = preset.getId()
            if (presetId.isBlank()) {
                continue
            }
            knownPresetIds.add(presetId)
            putAliasIfPresent(presetAliasToId, presetId, presetId)
            if (preset.isEnabled()) {
                enabledPresetIds.add(presetId)
                if ("on".equals(preset.getStatus(), ignoreCase = true)) {
                    var allActive = true
                    for (enableRef in preset.getEnableIdentifiers()) {
                        if (enableRef.isBlank()) {
                            continue
                        }
                        if (activeEnabledByIdentifier[enableRef] != true) {
                            allActive = false
                            break
                        }
                    }
                    if (allActive) {
                        activePresetIds.add(presetId)
                    }
                }
            }
        }

        for (preset in presets) {
            val presetId = preset.getId()
            if (presetId.isBlank()) {
                continue
            }
            putAliasIfPresent(presetAliasToId, preset.getName(), presetId)
            val rawEntry = DlcPresetRuntimeState.getPresetById(presetId)
            if (rawEntry != null) {
                putAliasIfPresent(presetAliasToId, rawEntry.getFileName(), presetId)
                val fileName = rawEntry.getFileName()
                if (!fileName.isNullOrBlank()) {
                    putAliasIfPresent(presetAliasToId, "$fileName.dc", presetId)
                }
                for (localized in rawEntry.getDisplayNames().values) {
                    putAliasIfPresent(presetAliasToId, localized, presetId)
                }
            }
        }

        return ClientDlcSnapshot(
            knownIds,
            knownIdentifiers,
            identifierToId,
            enabledIds,
            activeIds,
            knownPresetIds,
            presetAliasToId,
            enabledPresetIds,
            activePresetIds,
        )
    }

    @JvmStatic
    fun evaluateLocalStatus(targetType: TargetType?, target: String?, expectedState: ExpectedState?): Boolean {
        if (target.isNullOrBlank()) {
            return false
        }
        return captureLocalSnapshot().matches(targetType, target, expectedState)
    }

    @JvmStatic
    fun evaluatePlayerStatus(
        targetType: TargetType?,
        target: String?,
        expectedState: ExpectedState?,
        scope: StatusScope?,
        playerId: UUID?,
        isLocalClientPlayer: Boolean,
    ): Boolean {
        if (target.isNullOrBlank()) {
            return false
        }
        if (isLocalClientPlayer) {
            return evaluateLocalStatus(targetType, target, expectedState)
        }
        val resolvedType = targetType ?: TargetType.DLC
        val resolvedScope = scope ?: StatusScope.AUTO
        if (resolvedScope == StatusScope.SERVER) {
            return evaluateLocalStatus(resolvedType, target, expectedState)
        }
        val snapshot = getSnapshot(playerId)
        if (resolvedScope == StatusScope.CLIENT) {
            return snapshot != null && snapshot.matches(resolvedType, target, expectedState)
        }
        if (snapshot != null) {
            val inSnapshot = if (resolvedType == TargetType.PRESET) {
                snapshot.containsPreset(target)
            } else {
                snapshot.containsDlc(target)
            }
            if (inSnapshot) {
                return snapshot.matches(resolvedType, target, expectedState)
            }
        }
        return evaluateLocalStatus(resolvedType, target, expectedState)
    }

    @JvmStatic
    fun isLocalClientPlayer(playerUuid: UUID?, dedicatedServer: Boolean): Boolean {
        if (dedicatedServer || playerUuid == null || !DlcClientBridge.isAvailable()) {
            return false
        }
        val localUuid = normalizeUuid(DlcPlatformServices.playerUuid())
        if (localUuid.isEmpty()) {
            return false
        }
        return localUuid == normalizeUuid(playerUuid.toString())
    }

    @JvmStatic
    fun executeRewardLocally(request: RewardRequest?): RewardExecutionResult {
        val safeRequest = request ?: RewardRequest(RewardAction.ENABLE, emptyList(), ApplyModeOption.AUTO, PromptStyleOption.AUTO, true, true, "")
        val targets = safeRequest.targets
        val options = DlcApplyOptions(
            safeRequest.mode.id,
            safeRequest.prompt.id,
            safeRequest.isAutoReload,
            safeRequest.isIncludeDependencies,
            false,
            safeRequest.message,
            SOURCE,
        )

        return when (safeRequest.action) {
            RewardAction.ENABLE -> fromActionResult(DlcControlService.setEnabledNow(targets, true, options))
            RewardAction.DISABLE -> fromActionResult(DlcControlService.setEnabledNow(targets, false, options))
            RewardAction.TOGGLE -> executeToggleTargets(targets, options)
            RewardAction.ENABLE_PRESET -> executePresetTargets(targets, enabled = true, toggle = false, options = options)
            RewardAction.DISABLE_PRESET -> executePresetTargets(targets, enabled = false, toggle = false, options = options)
            RewardAction.TOGGLE_PRESET -> executePresetTargets(targets, enabled = true, toggle = true, options = options)
            RewardAction.RELOAD -> {
                val kind = if (targets.isEmpty()) "all" else targets[0]
                val ok = DlcControlService.reloadResources(kind, SOURCE)
                if (ok) {
                    RewardExecutionResult(true, "ok", "")
                } else {
                    RewardExecutionResult(false, "reload_unavailable", "No active target available to reload: $kind")
                }
            }
            RewardAction.PROMPT_RESTART -> {
                val ok = DlcControlService.promptRestart(safeRequest.prompt.id, safeRequest.message, SOURCE)
                if (ok) {
                    RewardExecutionResult(true, "ok", "")
                } else {
                    RewardExecutionResult(false, "prompt_unavailable", "Restart prompt was skipped or unavailable.")
                }
            }
            RewardAction.PROMPT_RELOAD -> {
                val ok = DlcControlService.promptReload(safeRequest.prompt.id, safeRequest.message, SOURCE)
                if (ok) {
                    RewardExecutionResult(true, "ok", "")
                } else {
                    RewardExecutionResult(false, "prompt_unavailable", "Reload prompt was skipped or unavailable.")
                }
            }
            RewardAction.OPEN_UI -> {
                val page = if (targets.isEmpty()) "manager" else targets[0]
                val ok = DlcControlService.openScreen(page)
                if (ok) {
                    RewardExecutionResult(true, "ok", "")
                } else {
                    RewardExecutionResult(false, "client_unavailable", "DLC Manager client UI is unavailable.")
                }
            }
        }
    }

    @JvmStatic
    fun normalizeTargets(raw: List<String>?): List<String> {
        if (raw.isNullOrEmpty()) {
            return emptyList()
        }
        val normalized = ArrayList<String>()
        for (value in raw) {
            val trimmed = value.trim()
            if (trimmed.isNotEmpty()) {
                normalized.add(trimmed)
            }
        }
        return normalized.toList()
    }

    @JvmStatic
    fun resolveUiPageForTask(targetType: TargetType?): String =
        if (targetType == TargetType.PRESET) "presets" else "manager"

    @JvmStatic
    fun shouldOpenUiOnTaskClick(
        targetType: TargetType?,
        target: String?,
        expectedState: ExpectedState?,
        scope: StatusScope?,
        openUiOnClick: Boolean,
        hasLocalServer: Boolean,
    ): Boolean {
        if (!openUiOnClick) {
            return false
        }
        val resolvedScope = scope ?: StatusScope.AUTO
        if (resolvedScope == StatusScope.SERVER && !hasLocalServer) {
            return false
        }
        return !evaluateLocalStatus(targetType, target, expectedState)
    }

    private fun executeToggleTargets(targets: List<String>, options: DlcApplyOptions): RewardExecutionResult {
        if (targets.isEmpty()) {
            return RewardExecutionResult(false, "targets_empty", "No DLC id or identifier was provided.")
        }
        for (target in targets) {
            val step = DlcControlService.toggle(target, options)
            if (!step.isOk()) {
                return fromActionResult(step)
            }
        }
        return fromApplyReport(DlcControlService.apply(options))
    }

    private fun executePresetTargets(
        targets: List<String>,
        enabled: Boolean,
        toggle: Boolean,
        options: DlcApplyOptions,
    ): RewardExecutionResult {
        if (targets.isEmpty()) {
            return RewardExecutionResult(false, "targets_empty", "No preset id or name was provided.")
        }
        for (target in targets) {
            val step = if (toggle) {
                DlcControlService.togglePreset(target, SOURCE)
            } else {
                DlcControlService.setPresetEnabled(target, enabled, SOURCE)
            }
            if (!step.isOk()) {
                return fromActionResult(step)
            }
        }
        return fromApplyReport(DlcControlService.apply(options))
    }

    private fun fromActionResult(result: DlcActionResult?): RewardExecutionResult {
        if (result == null) {
            return RewardExecutionResult(false, "unknown_error", "DLC control action failed.")
        }
        return RewardExecutionResult(result.isOk(), result.getCode(), result.getMessage())
    }

    private fun fromApplyReport(report: DlcApplyReport?): RewardExecutionResult {
        if (report == null) {
            return RewardExecutionResult(false, "apply_failed", "Failed to apply DLC changes.")
        }
        return RewardExecutionResult(report.isOk(), report.getCode(), report.getMessage())
    }

    private fun putAliasIfPresent(targetMap: MutableMap<String, String>, alias: String?, presetId: String) {
        if (alias.isNullOrBlank() || presetId.isBlank()) {
            return
        }
        targetMap.putIfAbsent(alias.trim().lowercase(Locale.ROOT), presetId)
    }

    private fun normalizeUuid(raw: String?): String {
        if (raw.isNullOrBlank()) {
            return ""
        }
        return raw.replace("-", "").trim().lowercase(Locale.ROOT)
    }

    private fun immutableSet(values: Set<String>?): Set<String> =
        if (values.isNullOrEmpty()) emptySet() else Collections.unmodifiableSet(LinkedHashSet(values))

    private fun immutableMap(values: Map<String, String>?): Map<String, String> =
        if (values.isNullOrEmpty()) emptyMap() else Collections.unmodifiableMap(LinkedHashMap(values))
}
