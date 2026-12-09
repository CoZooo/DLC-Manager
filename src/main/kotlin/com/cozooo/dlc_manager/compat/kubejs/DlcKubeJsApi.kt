package com.cozooo.dlc_manager.compat.kubejs

import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcActionResult
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyOptions
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyReport
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcConfigView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcPresetView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcSummaryView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcVersionView
import com.cozooo.dlc_manager.core.control.DlcControlService
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.util.Locale

object DlcKubeJsApi {
    private const val SOURCE = "kubejs"

    fun isAvailable(): Boolean = true

    fun isClient(): Boolean = !DlcPlatformServices.isDedicatedServer()

    fun isDedicatedServer(): Boolean = DlcPlatformServices.isDedicatedServer()

    fun hasKubeJs(): Boolean = DlcPlatformServices.isModLoaded("kubejs")

    fun hasTacz(): Boolean = DlcPlatformServices.isModLoaded("tacz")

    fun list(): List<DlcItemView> = DlcControlService.list()

    fun listEnabled(): List<DlcItemView> = DlcControlService.listEnabled()

    fun listDisabled(): List<DlcItemView> = DlcControlService.listDisabled()

    fun listPending(): List<DlcItemView> = DlcControlService.listPending()

    fun listByType(type: String?): List<DlcItemView> = DlcControlService.listByType(type)

    fun get(target: String?): DlcItemView? = DlcControlService.get(target)

    fun has(target: String?): Boolean = DlcControlService.has(target)

    fun isEnabled(target: String?): Boolean = DlcControlService.isEnabled(target)

    fun isActive(target: String?): Boolean = DlcControlService.isActive(target)

    fun isPending(target: String?): Boolean = DlcControlService.isPending(target)

    fun requiresRestart(): Boolean = DlcControlService.getSummary().isRequiresRestart()

    fun requiresReload(): Boolean = DlcControlService.getSummary().getPendingReload() > 0

    fun getMissingDependencies(target: String?): List<String> = DlcControlService.getMissingDependencies(target)

    fun getConflicts(target: String?): List<String> = DlcControlService.getConflicts(target)

    fun getDependents(target: String?): List<String> = DlcControlService.getDependents(target)

    fun getVersion(): DlcVersionView = DlcControlService.getVersion()

    fun getSummary(): DlcSummaryView = DlcControlService.getSummary()

    fun getConfig(): DlcConfigView = DlcControlService.getConfig()

    fun refresh(): List<DlcItemView> = DlcControlService.refresh()

    fun listPresets(): List<DlcPresetView> = DlcControlService.listPresets()

    fun getPreset(ref: String?): DlcPresetView? = DlcControlService.getPreset(ref)

    fun isPresetEnabled(ref: String?): Boolean = DlcControlService.isPresetEnabled(ref)

    fun getPresetStatus(ref: String?): String = DlcControlService.getPresetStatus(ref)

    fun getEnabledPresets(): List<String> = DlcControlService.getEnabledPresets()

    fun enablePreset(ref: String?): DlcActionResult = DlcControlService.setPresetEnabled(ref, true, SOURCE)

    fun disablePreset(ref: String?): DlcActionResult = DlcControlService.setPresetEnabled(ref, false, SOURCE)

    fun togglePreset(ref: String?): DlcActionResult = DlcControlService.togglePreset(ref, SOURCE)

    fun applyPreset(ref: String?): DlcActionResult = applyPreset(ref, true, null)

    fun applyPreset(ref: String?, enabled: Boolean): DlcActionResult = applyPreset(ref, enabled, null)

    fun applyPreset(ref: String?, enabled: Boolean, options: Map<*, *>?): DlcActionResult =
        DlcControlService.applyPreset(ref, enabled, toOptions(options))

    fun enablePresetNow(ref: String?): DlcActionResult = applyPreset(ref, true, null)

    fun enablePresetNow(ref: String?, options: Map<*, *>?): DlcActionResult = applyPreset(ref, true, options)

    fun disablePresetNow(ref: String?): DlcActionResult = applyPreset(ref, false, null)

    fun disablePresetNow(ref: String?, options: Map<*, *>?): DlcActionResult = applyPreset(ref, false, options)

    fun enable(targets: Any?): DlcActionResult = setEnabled(targets, true, null)

    fun enable(targets: Any?, options: Map<*, *>?): DlcActionResult = setEnabled(targets, true, options)

    fun disable(targets: Any?): DlcActionResult = setEnabled(targets, false, null)

    fun disable(targets: Any?, options: Map<*, *>?): DlcActionResult = setEnabled(targets, false, options)

    fun setEnabled(targets: Any?, enabled: Boolean): DlcActionResult = setEnabled(targets, enabled, null)

    fun setEnabled(targets: Any?, enabled: Boolean, options: Map<*, *>?): DlcActionResult =
        DlcControlService.setEnabled(normalizeTargets(targets), enabled, toOptions(options))

    fun toggle(target: String?): DlcActionResult = toggle(target, null)

    fun toggle(target: String?, options: Map<*, *>?): DlcActionResult =
        DlcControlService.toggle(target, toOptions(options))

    fun discard(): Int = DlcControlService.discard(SOURCE)

    fun apply(): DlcApplyReport = apply(null)

    fun apply(options: Map<*, *>?): DlcApplyReport = DlcControlService.apply(toOptions(options))

    fun applyMode(mode: String?): DlcApplyReport =
        DlcControlService.apply(DlcApplyOptions.defaults(SOURCE).withMode(mode))

    fun enableNow(targets: Any?): DlcActionResult = setEnabledNow(targets, true, null)

    fun enableNow(targets: Any?, options: Map<*, *>?): DlcActionResult = setEnabledNow(targets, true, options)

    fun disableNow(targets: Any?): DlcActionResult = setEnabledNow(targets, false, null)

    fun disableNow(targets: Any?, options: Map<*, *>?): DlcActionResult = setEnabledNow(targets, false, options)

    fun setEnabledNow(targets: Any?, enabled: Boolean): DlcActionResult = setEnabledNow(targets, enabled, null)

    fun setEnabledNow(targets: Any?, enabled: Boolean, options: Map<*, *>?): DlcActionResult =
        DlcControlService.setEnabledNow(normalizeTargets(targets), enabled, toOptions(options))

    fun toggleNow(target: String?): DlcActionResult = toggleNow(target, null)

    fun toggleNow(target: String?, options: Map<*, *>?): DlcActionResult =
        DlcControlService.toggleNow(target, toOptions(options))

    fun reloadResources(): Boolean = reloadResources("all")

    fun reloadResources(kind: String?): Boolean = DlcControlService.reloadResources(kind, SOURCE)

    fun syncResourcePacks(): Boolean = syncResourcePacks(true)

    fun syncResourcePacks(triggerReload: Boolean): Boolean = DlcControlService.syncResourcePacks(triggerReload, SOURCE)

    fun syncDatapacks(): Boolean = syncDatapacks(true)

    fun syncDatapacks(triggerReload: Boolean): Boolean = DlcControlService.syncDatapacks(triggerReload, SOURCE)

    fun promptRestart(): Boolean = promptRestart("auto", "")

    fun promptRestart(messageOrStyle: String?): Boolean =
        if (isPromptStyle(messageOrStyle)) {
            promptRestart(messageOrStyle, "")
        } else {
            promptRestart("auto", messageOrStyle)
        }

    fun promptRestart(style: String?, message: String?): Boolean =
        DlcControlService.promptRestart(style, message, SOURCE)

    fun promptReload(): Boolean = promptReload("auto", "")

    fun promptReload(messageOrStyle: String?): Boolean =
        if (isPromptStyle(messageOrStyle)) {
            promptReload(messageOrStyle, "")
        } else {
            promptReload("auto", messageOrStyle)
        }

    fun promptReload(style: String?, message: String?): Boolean =
        DlcControlService.promptReload(style, message, SOURCE)

    fun notify(message: String?): Boolean = notify("", message)

    fun notify(title: String?, message: String?): Boolean = DlcControlService.notify(title, message, SOURCE)

    fun openScreen(): Boolean = openScreen("manager")

    fun openScreen(page: String?): Boolean = DlcControlService.openScreen(page)

    fun openManager(): Boolean = openScreen("manager")

    fun openPresets(): Boolean = openScreen("presets")

    fun openPacks(): Boolean = openScreen("packs")

    fun openNotice(): Boolean = openScreen("notice")

    fun openUpdate(): Boolean = openScreen("update")

    fun openUpdateManager(): Boolean = openScreen("updatemanager")

    fun openSelfUpdate(): Boolean = openScreen("selfupdate")

    fun openServer(): Boolean = openScreen("server")

    fun openSettings(): Boolean = openScreen("settings")

    private fun toOptions(raw: Map<*, *>?): DlcApplyOptions = DlcApplyOptions.fromMap(raw, SOURCE)

    private fun normalizeTargets(raw: Any?): List<String> {
        val targets = ArrayList<String>()
        collectTargets(raw, targets)
        return targets
    }

    private fun collectTargets(raw: Any?, out: MutableList<String>) {
        if (raw == null) {
            return
        }
        when (raw) {
            is CharSequence -> {
                val value = raw.toString().trim()
                if (value.isNotEmpty()) {
                    out.add(value)
                }
            }
            is Array<*> -> {
                for (entry in raw) {
                    collectTargets(entry, out)
                }
            }
            is Iterable<*> -> {
                for (entry in raw) {
                    collectTargets(entry, out)
                }
            }
            else -> {
                val fallback = raw.toString().trim()
                if (fallback.isNotEmpty()) {
                    out.add(fallback)
                }
            }
        }
    }

    private fun isPromptStyle(raw: String?): Boolean {
        if (raw == null) {
            return false
        }
        return when (raw.trim().lowercase(Locale.ROOT)) {
            "auto", "toast", "chat", "dialog", "none" -> true
            else -> false
        }
    }
}
