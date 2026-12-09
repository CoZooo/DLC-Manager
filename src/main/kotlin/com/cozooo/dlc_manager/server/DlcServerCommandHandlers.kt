package com.cozooo.dlc_manager.server

import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcActionResult
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyOptions
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyReport
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView
import com.cozooo.dlc_manager.core.control.DlcControlService
import com.cozooo.dlc_manager.platform.DlcTextCompat
import net.minecraft.commands.CommandSourceStack
import net.minecraft.network.chat.Component
import java.util.Locale
import java.util.concurrent.CompletableFuture

object DlcServerCommandHandlers {
    @JvmStatic
    fun handleHelp(source: CommandSourceStack): Int {
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.help.header"))
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.help.query"))
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.help.control"))
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.help.stage"))
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.help.preset"))
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.help.reload_notify"))
        return 1
    }

    @JvmStatic
    fun handleStatus(source: CommandSourceStack): Int {
        val summary = DlcControlService.getSummary()
        sendSuccess(
            source,
            DlcTextCompat.translatable(
                "dlc_manager.command.status",
                summary.getTotal(),
                summary.getEnabled(),
                summary.getDisabled(),
                summary.getPending(),
                summary.getPendingRestart(),
                summary.getPendingReload(),
            ),
        )
        return 1
    }

    @JvmStatic
    fun handleVersion(source: CommandSourceStack): Int {
        val version = DlcControlService.getVersion()
        sendSuccess(
            source,
            DlcTextCompat.translatable(
                "dlc_manager.command.version",
                version.getVersion(),
                version.getDlc(),
                version.getModVersion(),
                version.getMcVersion(),
                version.getLoader(),
            ),
        )
        return 1
    }

    @JvmStatic
    fun handlePending(source: CommandSourceStack): Int {
        val pending = DlcControlService.listPending()
        if (pending.isEmpty()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.pending.empty"))
            return 1
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.pending.header", pending.size))
        for (item in pending) {
            val kind = if (item.isPendingRestart()) "restart" else "reload"
            sendSuccess(
                source,
                DlcTextCompat.translatable(
                    "dlc_manager.command.pending.entry",
                    item.getDisplayName(),
                    item.getIdentifier().ifBlank { item.getId() },
                    if (item.isEnabled()) "ON" else "OFF",
                    kind,
                ),
            )
        }
        return pending.size
    }

    @JvmStatic
    fun handleList(source: CommandSourceStack, filter: String?): Int {
        val normalized = if (filter.isNullOrBlank()) "all" else filter.trim().lowercase(Locale.ROOT)
        val items: List<DlcItemView> = when (normalized) {
            "all" -> DlcControlService.list()
            "enabled" -> DlcControlService.listEnabled()
            "disabled" -> DlcControlService.listDisabled()
            "pending" -> DlcControlService.listPending()
            else -> {
                val filtered = DlcControlService.listByType(normalized)
                if (filtered.isEmpty() && !isValidTypeFilter(normalized)) {
                    sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.list.invalid_filter", normalized))
                    return 0
                }
                filtered
            }
        }
        if (items.isEmpty()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.list.empty", normalized))
            return 1
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.list.header", normalized, items.size))
        for (item in items) {
            val stateTag = if (item.isEnabled()) "ON" else "OFF"
            val pendingTag = if (item.isPending()) "*" else ""
            val ref = item.getIdentifier().ifBlank { item.getId() }
            sendSuccess(
                source,
                DlcTextCompat.translatable(
                    "dlc_manager.command.list.entry",
                    stateTag + pendingTag,
                    item.getDisplayName(),
                    ref,
                    item.getType(),
                ),
            )
        }
        return items.size
    }

    @JvmStatic
    fun handleInfo(source: CommandSourceStack, target: String): Int {
        val item = DlcControlService.get(target)
        if (item == null) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.target_not_found", target))
            return 0
        }
        sendSuccess(
            source,
            DlcTextCompat.translatable(
                "dlc_manager.command.info.summary",
                item.getDisplayName(),
                item.getIdentifier().ifBlank { item.getId() },
                item.getType(),
                if (item.isEnabled()) "ON" else "OFF",
                if (item.isActive()) "ON" else "OFF",
                if (item.isPending()) "YES" else "NO",
            ),
        )
        if (item.getDependencies().isNotEmpty() || item.getConflicts().isNotEmpty() || item.getMissingDependencies().isNotEmpty()) {
            sendSuccess(
                source,
                DlcTextCompat.translatable(
                    "dlc_manager.command.info.relations",
                    item.getDependencies().joinToString(", "),
                    item.getMissingDependencies().joinToString(", "),
                    item.getConflicts().joinToString(", "),
                ),
            )
        }
        return 1
    }

    @JvmStatic
    fun handleCheck(source: CommandSourceStack, target: String): Int {
        val item = DlcControlService.get(target)
        if (item == null) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.target_not_found", target))
            return 0
        }
        sendSuccess(
            source,
            DlcTextCompat.translatable(
                if (item.isEnabled()) "dlc_manager.command.check.enabled" else "dlc_manager.command.check.disabled",
                item.getDisplayName(),
                item.getIdentifier().ifBlank { item.getId() },
            ),
        )
        return if (item.isEnabled()) 1 else 0
    }

    @JvmStatic
    fun handleSetEnabledNow(source: CommandSourceStack, target: String, enabled: Boolean, mode: String): Int {
        val options = DlcApplyOptions.defaults("command").withMode(mode)
        val result = DlcControlService.setEnabledNow(listOf(target), enabled, options)
        return reportActionResult(source, result, true)
    }

    @JvmStatic
    fun handleToggleNow(source: CommandSourceStack, target: String, mode: String): Int {
        val options = DlcApplyOptions.defaults("command").withMode(mode)
        val result = DlcControlService.toggleNow(target, options)
        return reportActionResult(source, result, true)
    }

    @JvmStatic
    fun handleStageSetEnabled(source: CommandSourceStack, target: String, enabled: Boolean): Int {
        val options = DlcApplyOptions.defaults("command")
        val result = DlcControlService.setEnabled(listOf(target), enabled, options)
        return reportActionResult(source, result, false)
    }

    @JvmStatic
    fun handleStageToggle(source: CommandSourceStack, target: String): Int {
        val options = DlcApplyOptions.defaults("command")
        val result = DlcControlService.toggle(target, options)
        return reportActionResult(source, result, false)
    }

    @JvmStatic
    fun handleStageDiscard(source: CommandSourceStack): Int {
        val count = DlcControlService.discard("command")
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.stage.discarded", count))
        return 1
    }

    @JvmStatic
    fun handleApply(source: CommandSourceStack, mode: String, prompt: String): Int {
        val options = DlcApplyOptions.defaults("command").withMode(mode).withPrompt(prompt)
        val report = DlcControlService.apply(options)
        return reportApplyReport(source, report)
    }

    @JvmStatic
    fun handlePresetList(source: CommandSourceStack): Int {
        if (!DlcConfig.isPresetFuncOn()) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.preset.disabled"))
            return 0
        }
        val presets = DlcControlService.listPresets()
        if (presets.isEmpty()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.preset.empty"))
            return 1
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.preset.header", presets.size))
        for (preset in presets) {
            val blockedTag = if (preset.isBlocked()) " [BLOCKED]" else ""
            sendSuccess(
                source,
                DlcTextCompat.translatable(
                    "dlc_manager.command.preset.entry",
                    preset.getStatus().uppercase(Locale.ROOT) + blockedTag,
                    preset.getName(),
                    preset.getId(),
                ),
            )
        }
        return presets.size
    }

    @JvmStatic
    fun handlePresetInfo(source: CommandSourceStack, ref: String): Int {
        if (!DlcConfig.isPresetFuncOn()) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.preset.disabled"))
            return 0
        }
        val preset = DlcControlService.getPreset(ref)
        if (preset == null) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.preset.not_found", ref))
            return 0
        }
        sendSuccess(
            source,
            DlcTextCompat.translatable(
                "dlc_manager.command.preset.info",
                preset.getName(),
                preset.getId(),
                preset.getStatus().uppercase(Locale.ROOT),
                preset.getEnableIdentifiers().joinToString(", "),
                preset.getDisableIdentifiers().joinToString(", "),
            ),
        )
        return 1
    }

    @JvmStatic
    fun handlePresetCheck(source: CommandSourceStack, ref: String): Int {
        if (!DlcConfig.isPresetFuncOn()) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.preset.disabled"))
            return 0
        }
        val preset = DlcControlService.getPreset(ref)
        if (preset == null) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.preset.not_found", ref))
            return 0
        }
        sendSuccess(
            source,
            DlcTextCompat.translatable(
                if (preset.isEnabled()) "dlc_manager.command.preset.check.enabled" else "dlc_manager.command.preset.check.disabled",
                preset.getName(),
                preset.getId(),
                preset.getStatus().uppercase(Locale.ROOT),
            ),
        )
        return if (preset.isEnabled()) 1 else 0
    }

    @JvmStatic
    fun handlePresetSetEnabledNow(source: CommandSourceStack, ref: String, enabled: Boolean, mode: String): Int {
        val options = DlcApplyOptions.defaults("command").withMode(mode)
        val result = DlcControlService.applyPreset(ref, enabled, options)
        return reportActionResult(source, result, true)
    }

    @JvmStatic
    fun handlePresetToggleNow(source: CommandSourceStack, ref: String, mode: String): Int {
        val current = DlcControlService.getPreset(ref)
        val next = current == null || !current.isEnabled()
        return handlePresetSetEnabledNow(source, ref, next, mode)
    }

    @JvmStatic
    fun handleReload(source: CommandSourceStack, kind: String?): Int {
        val normalized = if (kind.isNullOrBlank()) "all" else kind.trim().lowercase(Locale.ROOT)
        if (normalized != "all" && normalized != "both" &&
            normalized != "resources" && normalized != "resource_pack" && normalized != "resourcepacks" &&
            normalized != "datapacks" && normalized != "data_pack" && normalized != "data"
        ) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.reload.invalid_kind", normalized))
            return 0
        }
        val did = DlcControlService.reloadResources(normalized, "command")
        if (did) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.reload.triggered", normalized))
            return 1
        }
        sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.reload.unavailable", normalized))
        return 0
    }

    @JvmStatic
    fun handleRefresh(source: CommandSourceStack): Int {
        val items = DlcControlService.refresh()
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.refresh.done", items.size))
        return 1
    }

    @JvmStatic
    fun handleNotify(source: CommandSourceStack, targetKind: String, style: String?, message: String?): Int {
        val normalizedStyle = DlcApplyOptions.normalizePrompt(style)
        if (normalizedStyle != "auto" && normalizedStyle != "toast" &&
            normalizedStyle != "chat" && normalizedStyle != "dialog" && normalizedStyle != "none"
        ) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.notify.invalid_style", style ?: ""))
            return 0
        }
        val sent = if (targetKind.equals("reload", ignoreCase = true)) {
            DlcControlService.promptReload(normalizedStyle, message, "command")
        } else {
            DlcControlService.promptRestart(normalizedStyle, message, "command")
        }
        if (sent) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.notify.sent", targetKind, normalizedStyle))
            return 1
        }
        sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.notify.skipped", targetKind))
        return 0
    }

    @JvmStatic
    fun handleServerManager(source: CommandSourceStack): Int {
        if (!isDedicatedServer(source)) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_dedicated_only"))
            return 0
        }
        if (!isServerSupportEnabled(source)) {
            return 0
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.server.command_open_hint"))
        return 1
    }

    @JvmStatic
    fun handleServerUpdate(source: CommandSourceStack): Int {
        if (!isDedicatedServer(source)) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_dedicated_only"))
            return 0
        }
        if (!isServerSupportEnabled(source)) {
            return 0
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.update.applying"))
        CompletableFuture.runAsync {
            val check = DlcUpdateService.checkForUpdates()
            if (!check.hasUpdates()) {
                execute(source) { sendSuccess(source, DlcTextCompat.translatable("dlc_manager.update.no_updates")) }
                return@runAsync
            }
            val result = DlcUpdateService.applyUpdates(check.updates, false)
            if (result?.isSuccess == true) {
                execute(source) {
                    sendSuccess(source, DlcTextCompat.translatable("dlc_manager.update.success"))
                    sendSuccess(source, DlcTextCompat.translatable("dlc_manager.update.restart"))
                }
            } else if (result?.isMissing == true) {
                execute(source) { sendFailure(source, DlcTextCompat.translatable("dlc_manager.update.missing_title")) }
            } else {
                execute(source) { sendFailure(source, DlcTextCompat.translatable("dlc_manager.update.failed")) }
            }
        }
        return 1
    }

    @JvmStatic
    fun handleServerUpdateManager(source: CommandSourceStack): Int {
        if (!isDedicatedServer(source)) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_dedicated_only"))
            return 0
        }
        if (!isServerSupportEnabled(source)) {
            return 0
        }
        if (!DlcConfig.isUpdateManagerOn()) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.update.no_updates"))
            return 0
        }
        val check = DlcUpdateService.checkForUpdates()
        if (!check.hasUpdates()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.update.no_updates"))
            return 0
        }
        val count = check.updates.size
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.server.command_update_list", count))
        return 1
    }

    @JvmStatic
    fun handleServerSelfUpdate(source: CommandSourceStack): Int {
        if (!isDedicatedServer(source)) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_dedicated_only"))
            return 0
        }
        if (!isServerSupportEnabled(source)) {
            return 0
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.self_update.checking"))
        CompletableFuture.runAsync {
            val result = DlcSelfUpdateService.checkForUpdate()
            if (!result.hasUpdate) {
                execute(source) { sendSuccess(source, DlcTextCompat.translatable("dlc_manager.self_update.none")) }
                return@runAsync
            }
            val download = DlcSelfUpdateService.downloadUpdate(result)
            if (download.success) {
                execute(source) { sendSuccess(source, DlcTextCompat.translatable("dlc_manager.self_update.restart")) }
            } else {
                execute(source) { sendFailure(source, DlcTextCompat.translatable("dlc_manager.self_update.failed")) }
            }
        }
        return 1
    }

    @JvmStatic
    fun handleServerPush(source: CommandSourceStack): Int {
        if (!isDedicatedServer(source)) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_dedicated_only"))
            return 0
        }
        if (!isServerSupportEnabled(source)) {
            return 0
        }
        sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_push_unavailable"))
        return 0
    }

    private fun reportActionResult(source: CommandSourceStack, result: DlcActionResult?, applied: Boolean): Int {
        if (result == null) {
            return 0
        }
        if (!result.isOk()) {
            if (result.getCode() == "conflicts_detected" && result.getConflicts().isNotEmpty()) {
                for (conflict in result.getConflicts()) {
                    sendFailure(
                        source,
                        DlcTextCompat.translatable(
                            "dlc_manager.command.error.conflict",
                            conflict.getLeftName(),
                            conflict.getRightName(),
                        ),
                    )
                }
                return 0
            }
            sendFailure(source, DlcTextCompat.literal(result.getMessage()))
            return 0
        }
        for (change in result.getChanges()) {
            val key = if (applied) {
                if (change.isEnabled()) "dlc_manager.command.enabled_now" else "dlc_manager.command.disabled_now"
            } else {
                if (change.isEnabled()) "dlc_manager.command.stage.enabled" else "dlc_manager.command.stage.disabled"
            }
            sendSuccess(
                source,
                DlcTextCompat.translatable(
                    key,
                    change.getName(),
                    change.getIdentifier().ifBlank { change.getId() },
                ),
            )
        }
        if (result.getLinkedChanges().isNotEmpty()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.linked_count", result.getLinkedChanges().size))
        }
        if (applied && result.getApplyReport() != null) {
            return reportApplyReport(source, result.getApplyReport())
        }
        return 1
    }

    private fun reportApplyReport(source: CommandSourceStack, report: DlcApplyReport?): Int {
        if (report == null) {
            return 0
        }
        if (!report.isOk()) {
            sendFailure(source, DlcTextCompat.literal(report.getMessage()))
            return 0
        }
        if (report.getCode() == "no_changes") {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.apply.no_changes"))
            return 1
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.apply.success", report.getChangedCount(), report.getMode()))
        if (report.isRequiresRestart()) {
            sendSuccess(
                source,
                DlcTextCompat.translatable(if (report.isHelperScheduled()) "dlc_manager.apply.deferred_restart" else "dlc_manager.message.restart"),
            )
        } else if (report.isHotReloaded()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.message.reloaded"))
        } else if (report.isRequiresReload()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.message.reopen_world"))
        }
        return 1
    }

    private fun isValidTypeFilter(normalized: String): Boolean = when (normalized) {
        "mod", "mods",
        "resource_pack", "resourcepack", "resourcepacks", "resource",
        "data_pack", "datapack", "datapacks", "data",
        "tacz_pack", "taczpack", "tacz",
        "dlc_pack", "dlcpack", "dlc",
        "collection", "collections",
        "unknown", "other" -> true
        else -> false
    }

    private fun isDedicatedServer(source: CommandSourceStack?): Boolean {
        if (source == null) {
            return false
        }
        //? if >=26.1 {
        /*val server = try {
            source.server
        } catch (_: NullPointerException) {
            null
        }
        return server != null && server.isDedicatedServer
        *///?} else {
        val server = source.server
        return server != null && server.isDedicatedServer
        //?}
    }

    private fun isServerSupportEnabled(source: CommandSourceStack): Boolean {
        if (!DlcConfig.isServerSupportOnServer()) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_disabled"))
            return false
        }
        return true
    }

    private fun execute(source: CommandSourceStack, runnable: Runnable) {
        //? if >=26.1 {
        /*val server = try {
            source.server
        } catch (_: NullPointerException) {
            null
        }
        if (server != null) {
            server.execute(runnable)
        } else {
            runnable.run()
        }
        *///?} else {
        val server = source.server
        if (server != null) {
            server.execute(runnable)
        } else {
            runnable.run()
        }
        //?}
    }

    private fun sendSuccess(source: CommandSourceStack, message: Component) {
        //? if >=1.20.1 {
        source.sendSuccess({ message }, false)
        //?} else {
        /*source.sendSuccess(message, false)
        *///?}
    }

    private fun sendFailure(source: CommandSourceStack, message: Component) {
        source.sendFailure(message)
    }
}
