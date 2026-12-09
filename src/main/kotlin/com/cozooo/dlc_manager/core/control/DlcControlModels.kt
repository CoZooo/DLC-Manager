package com.cozooo.dlc_manager.core.control

import java.util.Collections
import java.util.LinkedHashMap
import java.util.Locale

object DlcControlModels {
    class DlcItemView(
        id: String?,
        identifier: String?,
        name: String?,
        displayName: String?,
        type: String?,
        private val enabledValue: Boolean,
        private val activeValue: Boolean,
        private val pendingValue: Boolean,
        private val pendingRestartValue: Boolean,
        private val pendingReloadValue: Boolean,
        private val hiddenValue: Boolean,
        private val configTypeValue: Boolean,
        private val alarmValue: Boolean,
        private val allowEnableByAllValue: Boolean,
        private val blockedValue: Boolean,
        dependencies: List<String>?,
        conflicts: List<String>?,
        missingDependencies: List<String>?,
        dependents: List<String>?,
        sourcePath: String?,
        target: String?,
        displayNames: Map<String, String>?,
        tooltips: Map<String, String>?,
    ) {
        private val idValue = nonNull(id)
        private val identifierValue = nonNull(identifier)
        private val nameValue = nonNull(name)
        private val displayNameValue = nonNull(displayName)
        private val typeValue = nonNull(type)
        private val dependenciesValue = immutableList(dependencies)
        private val conflictsValue = immutableList(conflicts)
        private val missingDependenciesValue = immutableList(missingDependencies)
        private val dependentsValue = immutableList(dependents)
        private val sourcePathValue = nonNull(sourcePath)
        private val targetValue = nonNull(target)
        private val displayNamesValue = immutableMap(displayNames)
        private val tooltipsValue = immutableMap(tooltips)

        fun getId(): String = idValue
        fun getIdentifier(): String = identifierValue
        fun getName(): String = nameValue
        fun getDisplayName(): String = displayNameValue
        fun getType(): String = typeValue
        fun isEnabled(): Boolean = enabledValue
        fun isActive(): Boolean = activeValue
        fun isPending(): Boolean = pendingValue
        fun isPendingRestart(): Boolean = pendingRestartValue
        fun isPendingReload(): Boolean = pendingReloadValue
        fun isHidden(): Boolean = hiddenValue
        fun isConfigType(): Boolean = configTypeValue
        fun isAlarm(): Boolean = alarmValue
        fun isAllowEnableByAll(): Boolean = allowEnableByAllValue
        fun isBlocked(): Boolean = blockedValue
        fun getDependencies(): List<String> = dependenciesValue
        fun getConflicts(): List<String> = conflictsValue
        fun getMissingDependencies(): List<String> = missingDependenciesValue
        fun getDependents(): List<String> = dependentsValue
        fun getSourcePath(): String = sourcePathValue
        fun getTarget(): String = targetValue
        fun getDisplayNames(): Map<String, String> = displayNamesValue
        fun getTooltips(): Map<String, String> = tooltipsValue
    }

    class DlcPresetView(
        id: String?,
        name: String?,
        status: String?,
        private val enabledValue: Boolean,
        private val blockedValue: Boolean,
        blockers: List<String>?,
        private val alarmValue: Boolean,
        enableIdentifiers: List<String>?,
        disableIdentifiers: List<String>?,
        conflictPresets: List<String>?,
    ) {
        private val idValue = nonNull(id)
        private val nameValue = nonNull(name)
        private val statusValue = nonNull(status)
        private val blockersValue = immutableList(blockers)
        private val enableIdentifiersValue = immutableList(enableIdentifiers)
        private val disableIdentifiersValue = immutableList(disableIdentifiers)
        private val conflictPresetsValue = immutableList(conflictPresets)

        fun getId(): String = idValue
        fun getName(): String = nameValue
        fun getStatus(): String = statusValue
        fun isEnabled(): Boolean = enabledValue
        fun isBlocked(): Boolean = blockedValue
        fun getBlockers(): List<String> = blockersValue
        fun isAlarm(): Boolean = alarmValue
        fun getEnableIdentifiers(): List<String> = enableIdentifiersValue
        fun getDisableIdentifiers(): List<String> = disableIdentifiersValue
        fun getConflictPresets(): List<String> = conflictPresetsValue
    }

    class DlcVersionView(
        base: String?,
        version: String?,
        dlc: String?,
        label: String?,
        modVersion: String?,
        mcVersion: String?,
        loader: String?,
    ) {
        private val baseValue = nonNull(base)
        private val versionValue = nonNull(version)
        private val dlcValue = nonNull(dlc)
        private val labelValue = nonNull(label)
        private val modVersionValue = nonNull(modVersion)
        private val mcVersionValue = nonNull(mcVersion)
        private val loaderValue = nonNull(loader)

        fun getBase(): String = baseValue
        fun getVersion(): String = versionValue
        fun getDlc(): String = dlcValue
        fun getLabel(): String = labelValue
        fun getModVersion(): String = modVersionValue
        fun getMcVersion(): String = mcVersionValue
        fun getLoader(): String = loaderValue
    }

    class DlcSummaryView(
        private val totalValue: Int,
        private val enabledValue: Int,
        private val disabledValue: Int,
        private val pendingValue: Int,
        private val pendingRestartValue: Int,
        private val pendingReloadValue: Int,
        private val requiresRestartValue: Boolean,
        countsByType: Map<String, Int>?,
        private val dedicatedServerValue: Boolean,
        private val clientValue: Boolean,
        private val hasKubeJsValue: Boolean,
        private val hasTaczValue: Boolean,
    ) {
        private val countsByTypeValue: Map<String, Int> =
            if (countsByType == null) emptyMap() else Collections.unmodifiableMap(LinkedHashMap(countsByType))

        fun getTotal(): Int = totalValue
        fun getEnabled(): Int = enabledValue
        fun getDisabled(): Int = disabledValue
        fun getPending(): Int = pendingValue
        fun getPendingRestart(): Int = pendingRestartValue
        fun getPendingReload(): Int = pendingReloadValue
        fun isRequiresRestart(): Boolean = requiresRestartValue
        fun getCountsByType(): Map<String, Int> = countsByTypeValue
        fun isDedicatedServer(): Boolean = dedicatedServerValue
        fun isClient(): Boolean = clientValue
        fun isHasKubeJs(): Boolean = hasKubeJsValue
        fun hasKubeJs(): Boolean = hasKubeJsValue
        fun isHasTacz(): Boolean = hasTaczValue
        fun hasTacz(): Boolean = hasTaczValue
    }

    class DlcConfigView(
        dlcRoot: String?,
        dlcRoots: List<String>?,
        private val presetEnabledValue: Boolean,
        private val packEnabledValue: Boolean,
        private val noticeEnabledValue: Boolean,
        private val updateEnabledValue: Boolean,
        private val apiEnabledValue: Boolean,
        private val serverSupportEnabledValue: Boolean,
    ) {
        private val dlcRootValue = nonNull(dlcRoot)
        private val dlcRootsValue = immutableList(dlcRoots)

        fun getDlcRoot(): String = dlcRootValue
        fun getDlcRoots(): List<String> = dlcRootsValue
        fun isPresetEnabled(): Boolean = presetEnabledValue
        fun isPackEnabled(): Boolean = packEnabledValue
        fun isNoticeEnabled(): Boolean = noticeEnabledValue
        fun isUpdateEnabled(): Boolean = updateEnabledValue
        fun isApiEnabled(): Boolean = apiEnabledValue
        fun isServerSupportEnabled(): Boolean = serverSupportEnabledValue
    }

    class DlcConflictView(
        leftId: String?,
        leftIdentifier: String?,
        leftName: String?,
        rightId: String?,
        rightIdentifier: String?,
        rightName: String?,
    ) {
        private val leftIdValue = nonNull(leftId)
        private val leftIdentifierValue = nonNull(leftIdentifier)
        private val leftNameValue = nonNull(leftName)
        private val rightIdValue = nonNull(rightId)
        private val rightIdentifierValue = nonNull(rightIdentifier)
        private val rightNameValue = nonNull(rightName)

        fun getLeftId(): String = leftIdValue
        fun getLeftIdentifier(): String = leftIdentifierValue
        fun getLeftName(): String = leftNameValue
        fun getRightId(): String = rightIdValue
        fun getRightIdentifier(): String = rightIdentifierValue
        fun getRightName(): String = rightNameValue
    }

    class DlcChangeView(
        id: String?,
        identifier: String?,
        name: String?,
        private val enabledValue: Boolean,
        private val pendingValue: Boolean,
        private val linkedValue: Boolean,
    ) {
        private val idValue = nonNull(id)
        private val identifierValue = nonNull(identifier)
        private val nameValue = nonNull(name)

        fun getId(): String = idValue
        fun getIdentifier(): String = identifierValue
        fun getName(): String = nameValue
        fun isEnabled(): Boolean = enabledValue
        fun isPending(): Boolean = pendingValue
        fun isLinked(): Boolean = linkedValue
    }

    class DlcApplyOptions(
        mode: String?,
        prompt: String?,
        private val autoReloadValue: Boolean,
        private val includeDependenciesValue: Boolean,
        private val forceValue: Boolean,
        message: String?,
        source: String?,
    ) {
        private val modeValue = normalizeMode(mode)
        private val promptValue = normalizePrompt(prompt)
        private val messageValue = nonNull(message)
        private val sourceValue = if (source.isNullOrBlank()) "api" else source.trim()

        fun withMode(mode: String?): DlcApplyOptions =
            DlcApplyOptions(mode, promptValue, autoReloadValue, includeDependenciesValue, forceValue, messageValue, sourceValue)

        fun withPrompt(prompt: String?): DlcApplyOptions =
            DlcApplyOptions(modeValue, prompt, autoReloadValue, includeDependenciesValue, forceValue, messageValue, sourceValue)

        fun withAutoReload(autoReload: Boolean): DlcApplyOptions =
            DlcApplyOptions(modeValue, promptValue, autoReload, includeDependenciesValue, forceValue, messageValue, sourceValue)

        fun withIncludeDependencies(includeDependencies: Boolean): DlcApplyOptions =
            DlcApplyOptions(modeValue, promptValue, autoReloadValue, includeDependencies, forceValue, messageValue, sourceValue)

        fun withForce(force: Boolean): DlcApplyOptions =
            DlcApplyOptions(modeValue, promptValue, autoReloadValue, includeDependenciesValue, force, messageValue, sourceValue)

        fun withMessage(message: String?): DlcApplyOptions =
            DlcApplyOptions(modeValue, promptValue, autoReloadValue, includeDependenciesValue, forceValue, message, sourceValue)

        fun withSource(source: String?): DlcApplyOptions =
            DlcApplyOptions(modeValue, promptValue, autoReloadValue, includeDependenciesValue, forceValue, messageValue, source)

        fun getMode(): String = modeValue
        fun getPrompt(): String = promptValue
        fun isAutoReload(): Boolean = autoReloadValue
        fun isIncludeDependencies(): Boolean = includeDependenciesValue
        fun isForce(): Boolean = forceValue
        fun getMessage(): String = messageValue
        fun getSource(): String = sourceValue

        companion object {
            @JvmStatic
            fun defaults(source: String?): DlcApplyOptions =
                DlcApplyOptions("auto", "auto", true, true, false, "", source)

            @JvmStatic
            fun fromMap(map: Map<*, *>?, defaultSource: String?): DlcApplyOptions {
                val base = defaults(defaultSource)
                if (map.isNullOrEmpty()) {
                    return base
                }
                val mode = readString(map, "mode", base.modeValue)
                val prompt = readString(map, "prompt", base.promptValue)
                val autoReload = readBoolean(map, "autoReload", readBoolean(map, "reload", base.autoReloadValue))
                val includeDeps = readBoolean(map, "includeDependencies", readBoolean(map, "dependencies", base.includeDependenciesValue))
                val force = readBoolean(map, "force", base.forceValue)
                val message = readString(map, "message", base.messageValue)
                val source = readString(map, "source", base.sourceValue)
                return DlcApplyOptions(mode, prompt, autoReload, includeDeps, force, message, source)
            }

            @JvmStatic
            fun normalizeMode(raw: String?): String {
                if (raw.isNullOrBlank()) {
                    return "auto"
                }
                val value = raw.trim().lowercase(Locale.ROOT)
                return when (value) {
                    "reload", "restart", "auto" -> value
                    else -> value
                }
            }

            @JvmStatic
            fun normalizePrompt(raw: String?): String {
                if (raw.isNullOrBlank()) {
                    return "auto"
                }
                val value = raw.trim().lowercase(Locale.ROOT)
                return when (value) {
                    "auto", "toast", "chat", "dialog", "none" -> value
                    else -> value
                }
            }

            private fun readString(map: Map<*, *>, key: String, fallback: String): String {
                val value = map[key] ?: return fallback
                return value.toString()
            }

            private fun readBoolean(map: Map<*, *>, key: String, fallback: Boolean): Boolean {
                val raw = map[key] ?: return fallback
                if (raw is Boolean) {
                    return raw
                }
                val s = raw.toString().trim().lowercase(Locale.ROOT)
                return when (s) {
                    "true", "1", "yes" -> true
                    "false", "0", "no" -> false
                    else -> fallback
                }
            }
        }
    }

    class DlcApplyReport(
        private val okValue: Boolean,
        code: String?,
        message: String?,
        mode: String?,
        private val changedCountValue: Int,
        appliedChanges: List<DlcChangeView>?,
        private val requiresRestartValue: Boolean,
        private val requiresReloadValue: Boolean,
        private val hotReloadedValue: Boolean,
        private val helperScheduledValue: Boolean,
        private val promptedValue: Boolean,
        promptStyle: String?,
        messages: List<String>?,
    ) {
        private val codeValue = nonNull(code)
        private val messageValue = nonNull(message)
        private val modeValue = nonNull(mode)
        private val appliedChangesValue = immutableList(appliedChanges)
        private val promptStyleValue = nonNull(promptStyle)
        private val messagesValue = immutableList(messages)

        fun isOk(): Boolean = okValue
        fun getCode(): String = codeValue
        fun getMessage(): String = messageValue
        fun getMode(): String = modeValue
        fun getChangedCount(): Int = changedCountValue
        fun getAppliedChanges(): List<DlcChangeView> = appliedChangesValue
        fun isRequiresRestart(): Boolean = requiresRestartValue
        fun isRequiresReload(): Boolean = requiresReloadValue
        fun isHotReloaded(): Boolean = hotReloadedValue
        fun isHelperScheduled(): Boolean = helperScheduledValue
        fun isPrompted(): Boolean = promptedValue
        fun getPromptStyle(): String = promptStyleValue
        fun getMessages(): List<String> = messagesValue
    }

    class DlcActionResult(
        private val okValue: Boolean,
        code: String?,
        message: String?,
        private val enabledValue: Boolean,
        changes: List<DlcChangeView>?,
        linkedChanges: List<DlcChangeView>?,
        conflicts: List<DlcConflictView>?,
        missingDependencies: List<String>?,
        unknownTargets: List<String>?,
        ambiguousTargets: List<String>?,
        private val applyReportValue: DlcApplyReport?,
    ) {
        private val codeValue = nonNull(code)
        private val messageValue = nonNull(message)
        private val changesValue = immutableList(changes)
        private val linkedChangesValue = immutableList(linkedChanges)
        private val conflictsValue = immutableList(conflicts)
        private val missingDependenciesValue = immutableList(missingDependencies)
        private val unknownTargetsValue = immutableList(unknownTargets)
        private val ambiguousTargetsValue = immutableList(ambiguousTargets)

        fun withApplyReport(report: DlcApplyReport?): DlcActionResult {
            if (report == null) {
                return this
            }
            val mergedOk = okValue && report.isOk()
            val mergedCode = if (mergedOk) codeValue else report.getCode()
            val mergedMsg = if (mergedOk) messageValue else report.getMessage()
            return DlcActionResult(
                mergedOk,
                mergedCode,
                mergedMsg,
                enabledValue,
                changesValue,
                linkedChangesValue,
                conflictsValue,
                missingDependenciesValue,
                unknownTargetsValue,
                ambiguousTargetsValue,
                report,
            )
        }

        fun isOk(): Boolean = okValue
        fun getCode(): String = codeValue
        fun getMessage(): String = messageValue
        fun isEnabled(): Boolean = enabledValue
        fun getChanges(): List<DlcChangeView> = changesValue
        fun getLinkedChanges(): List<DlcChangeView> = linkedChangesValue
        fun getConflicts(): List<DlcConflictView> = conflictsValue
        fun getMissingDependencies(): List<String> = missingDependenciesValue
        fun getUnknownTargets(): List<String> = unknownTargetsValue
        fun getAmbiguousTargets(): List<String> = ambiguousTargetsValue
        fun getApplyReport(): DlcApplyReport? = applyReportValue
    }

    private fun nonNull(value: String?): String = value ?: ""

    private fun <T> immutableList(values: List<T>?): List<T> = values?.toList() ?: emptyList()

    private fun immutableMap(values: Map<String, String>?): Map<String, String> =
        if (values == null) emptyMap() else Collections.unmodifiableMap(LinkedHashMap(values))
}
