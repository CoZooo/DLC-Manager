package com.cozooo.dlc_manager.server;

import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService;
import com.cozooo.dlc_manager.client.update.DlcUpdateService;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcActionResult;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyOptions;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyReport;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcConflictView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcPresetView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcSummaryView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcVersionView;
import com.cozooo.dlc_manager.core.control.DlcControlService;
import com.cozooo.dlc_manager.platform.DlcTextCompat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

public final class DlcServerCommandHandlers {
    private DlcServerCommandHandlers() {
    }

    public static int handleHelp(CommandSourceStack source) {
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.help.header"));
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.help.query"));
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.help.control"));
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.help.stage"));
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.help.preset"));
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.help.reload_notify"));
        return 1;
    }

    public static int handleStatus(CommandSourceStack source) {
        DlcSummaryView summary = DlcControlService.getSummary();
        sendSuccess(
            source,
            DlcTextCompat.translatable(
                "dlc_manager.command.status",
                summary.getTotal(),
                summary.getEnabled(),
                summary.getDisabled(),
                summary.getPending(),
                summary.getPendingRestart(),
                summary.getPendingReload()
            )
        );
        return 1;
    }

    public static int handleVersion(CommandSourceStack source) {
        DlcVersionView version = DlcControlService.getVersion();
        sendSuccess(
            source,
            DlcTextCompat.translatable(
                "dlc_manager.command.version",
                version.getVersion(),
                version.getDlc(),
                version.getModVersion(),
                version.getMcVersion(),
                version.getLoader()
            )
        );
        return 1;
    }

    public static int handlePending(CommandSourceStack source) {
        List<DlcItemView> pending = DlcControlService.listPending();
        if (pending.isEmpty()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.pending.empty"));
            return 1;
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.pending.header", pending.size()));
        for (DlcItemView item : pending) {
            String kind = item.isPendingRestart() ? "restart" : "reload";
            sendSuccess(
                source,
                DlcTextCompat.translatable(
                    "dlc_manager.command.pending.entry",
                    item.getDisplayName(),
                    item.getIdentifier().isBlank() ? item.getId() : item.getIdentifier(),
                    item.isEnabled() ? "ON" : "OFF",
                    kind
                )
            );
        }
        return pending.size();
    }

    public static int handleList(CommandSourceStack source, String filter) {
        String normalized = filter == null || filter.isBlank() ? "all" : filter.trim().toLowerCase(Locale.ROOT);
        List<DlcItemView> items;
        switch (normalized) {
            case "all" -> items = DlcControlService.list();
            case "enabled" -> items = DlcControlService.listEnabled();
            case "disabled" -> items = DlcControlService.listDisabled();
            case "pending" -> items = DlcControlService.listPending();
            default -> {
                items = DlcControlService.listByType(normalized);
                if (items.isEmpty() && !isValidTypeFilter(normalized)) {
                    sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.list.invalid_filter", normalized));
                    return 0;
                }
            }
        }
        if (items.isEmpty()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.list.empty", normalized));
            return 1;
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.list.header", normalized, items.size()));
        for (DlcItemView item : items) {
            String stateTag = item.isEnabled() ? "ON" : "OFF";
            String pendingTag = item.isPending() ? "*" : "";
            String ref = item.getIdentifier().isBlank() ? item.getId() : item.getIdentifier();
            sendSuccess(
                source,
                DlcTextCompat.translatable(
                    "dlc_manager.command.list.entry",
                    stateTag + pendingTag,
                    item.getDisplayName(),
                    ref,
                    item.getType()
                )
            );
        }
        return items.size();
    }

    public static int handleInfo(CommandSourceStack source, String target) {
        DlcItemView item = DlcControlService.get(target);
        if (item == null) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.target_not_found", target));
            return 0;
        }
        sendSuccess(
            source,
            DlcTextCompat.translatable(
                "dlc_manager.command.info.summary",
                item.getDisplayName(),
                item.getIdentifier().isBlank() ? item.getId() : item.getIdentifier(),
                item.getType(),
                item.isEnabled() ? "ON" : "OFF",
                item.isActive() ? "ON" : "OFF",
                item.isPending() ? "YES" : "NO"
            )
        );
        if (!item.getDependencies().isEmpty() || !item.getConflicts().isEmpty() || !item.getMissingDependencies().isEmpty()) {
            sendSuccess(
                source,
                DlcTextCompat.translatable(
                    "dlc_manager.command.info.relations",
                    String.join(", ", item.getDependencies()),
                    String.join(", ", item.getMissingDependencies()),
                    String.join(", ", item.getConflicts())
                )
            );
        }
        return 1;
    }

    public static int handleCheck(CommandSourceStack source, String target) {
        DlcItemView item = DlcControlService.get(target);
        if (item == null) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.target_not_found", target));
            return 0;
        }
        sendSuccess(
            source,
            DlcTextCompat.translatable(
                item.isEnabled() ? "dlc_manager.command.check.enabled" : "dlc_manager.command.check.disabled",
                item.getDisplayName(),
                item.getIdentifier().isBlank() ? item.getId() : item.getIdentifier()
            )
        );
        return item.isEnabled() ? 1 : 0;
    }

    public static int handleSetEnabledNow(CommandSourceStack source, String target, boolean enabled, String mode) {
        DlcApplyOptions options = DlcApplyOptions.defaults("command").withMode(mode);
        DlcActionResult result = DlcControlService.setEnabledNow(List.of(target), enabled, options);
        return reportActionResult(source, result, true);
    }

    public static int handleToggleNow(CommandSourceStack source, String target, String mode) {
        DlcApplyOptions options = DlcApplyOptions.defaults("command").withMode(mode);
        DlcActionResult result = DlcControlService.toggleNow(target, options);
        return reportActionResult(source, result, true);
    }

    public static int handleStageSetEnabled(CommandSourceStack source, String target, boolean enabled) {
        DlcApplyOptions options = DlcApplyOptions.defaults("command");
        DlcActionResult result = DlcControlService.setEnabled(List.of(target), enabled, options);
        return reportActionResult(source, result, false);
    }

    public static int handleStageToggle(CommandSourceStack source, String target) {
        DlcApplyOptions options = DlcApplyOptions.defaults("command");
        DlcActionResult result = DlcControlService.toggle(target, options);
        return reportActionResult(source, result, false);
    }

    public static int handleStageDiscard(CommandSourceStack source) {
        int count = DlcControlService.discard("command");
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.stage.discarded", count));
        return 1;
    }

    public static int handleApply(CommandSourceStack source, String mode, String prompt) {
        DlcApplyOptions options = DlcApplyOptions.defaults("command").withMode(mode).withPrompt(prompt);
        DlcApplyReport report = DlcControlService.apply(options);
        return reportApplyReport(source, report);
    }

    public static int handlePresetList(CommandSourceStack source) {
        if (!DlcConfig.isPresetFuncOn()) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.preset.disabled"));
            return 0;
        }
        List<DlcPresetView> presets = DlcControlService.listPresets();
        if (presets.isEmpty()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.preset.empty"));
            return 1;
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.preset.header", presets.size()));
        for (DlcPresetView preset : presets) {
            String blockedTag = preset.isBlocked() ? " [BLOCKED]" : "";
            sendSuccess(
                source,
                DlcTextCompat.translatable(
                    "dlc_manager.command.preset.entry",
                    preset.getStatus().toUpperCase(Locale.ROOT) + blockedTag,
                    preset.getName(),
                    preset.getId()
                )
            );
        }
        return presets.size();
    }

    public static int handlePresetInfo(CommandSourceStack source, String ref) {
        if (!DlcConfig.isPresetFuncOn()) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.preset.disabled"));
            return 0;
        }
        DlcPresetView preset = DlcControlService.getPreset(ref);
        if (preset == null) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.preset.not_found", ref));
            return 0;
        }
        sendSuccess(
            source,
            DlcTextCompat.translatable(
                "dlc_manager.command.preset.info",
                preset.getName(),
                preset.getId(),
                preset.getStatus().toUpperCase(Locale.ROOT),
                String.join(", ", preset.getEnableIdentifiers()),
                String.join(", ", preset.getDisableIdentifiers())
            )
        );
        return 1;
    }

    public static int handlePresetCheck(CommandSourceStack source, String ref) {
        if (!DlcConfig.isPresetFuncOn()) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.preset.disabled"));
            return 0;
        }
        DlcPresetView preset = DlcControlService.getPreset(ref);
        if (preset == null) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.preset.not_found", ref));
            return 0;
        }
        sendSuccess(
            source,
            DlcTextCompat.translatable(
                preset.isEnabled() ? "dlc_manager.command.preset.check.enabled" : "dlc_manager.command.preset.check.disabled",
                preset.getName(),
                preset.getId(),
                preset.getStatus().toUpperCase(Locale.ROOT)
            )
        );
        return preset.isEnabled() ? 1 : 0;
    }

    public static int handlePresetSetEnabledNow(CommandSourceStack source, String ref, boolean enabled, String mode) {
        DlcApplyOptions options = DlcApplyOptions.defaults("command").withMode(mode);
        DlcActionResult result = DlcControlService.applyPreset(ref, enabled, options);
        return reportActionResult(source, result, true);
    }

    public static int handlePresetToggleNow(CommandSourceStack source, String ref, String mode) {
        DlcPresetView current = DlcControlService.getPreset(ref);
        boolean next = current == null || !current.isEnabled();
        return handlePresetSetEnabledNow(source, ref, next, mode);
    }

    public static int handleReload(CommandSourceStack source, String kind) {
        String normalized = kind == null || kind.isBlank() ? "all" : kind.trim().toLowerCase(Locale.ROOT);
        if (!"all".equals(normalized) && !"both".equals(normalized)
            && !"resources".equals(normalized) && !"resource_pack".equals(normalized) && !"resourcepacks".equals(normalized)
            && !"datapacks".equals(normalized) && !"data_pack".equals(normalized) && !"data".equals(normalized)) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.reload.invalid_kind", normalized));
            return 0;
        }
        boolean did = DlcControlService.reloadResources(normalized, "command");
        if (did) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.reload.triggered", normalized));
            return 1;
        }
        sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.reload.unavailable", normalized));
        return 0;
    }

    public static int handleRefresh(CommandSourceStack source) {
        List<DlcItemView> items = DlcControlService.refresh();
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.refresh.done", items.size()));
        return 1;
    }

    public static int handleNotify(CommandSourceStack source, String targetKind, String style, String message) {
        String normalizedStyle = DlcApplyOptions.normalizePrompt(style);
        if (!"auto".equals(normalizedStyle) && !"toast".equals(normalizedStyle)
            && !"chat".equals(normalizedStyle) && !"dialog".equals(normalizedStyle) && !"none".equals(normalizedStyle)) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.notify.invalid_style", style));
            return 0;
        }
        boolean sent = "reload".equalsIgnoreCase(targetKind)
            ? DlcControlService.promptReload(normalizedStyle, message, "command")
            : DlcControlService.promptRestart(normalizedStyle, message, "command");
        if (sent) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.notify.sent", targetKind, normalizedStyle));
            return 1;
        }
        sendFailure(source, DlcTextCompat.translatable("dlc_manager.command.notify.skipped", targetKind));
        return 0;
    }

    public static int handleServerManager(CommandSourceStack source) {
        if (!isDedicatedServer(source)) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_dedicated_only"));
            return 0;
        }
        if (!isServerSupportEnabled(source)) {
            return 0;
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.server.command_open_hint"));
        return 1;
    }

    public static int handleServerUpdate(CommandSourceStack source) {
        if (!isDedicatedServer(source)) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_dedicated_only"));
            return 0;
        }
        if (!isServerSupportEnabled(source)) {
            return 0;
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.update.applying"));
        CompletableFuture.runAsync(() -> {
            DlcUpdateService.UpdateCheckResult check = DlcUpdateService.checkForUpdates();
            boolean hasUpdate = check != null && check.hasUpdates();
            if (!hasUpdate) {
                execute(source, () -> sendSuccess(source, DlcTextCompat.translatable("dlc_manager.update.no_updates")));
                return;
            }
            DlcUpdateService.UpdateApplyResult result = DlcUpdateService.applyUpdates(check.getUpdates(), false);
            if (result != null && result.isSuccess()) {
                execute(source, () -> {
                    sendSuccess(source, DlcTextCompat.translatable("dlc_manager.update.success"));
                    sendSuccess(source, DlcTextCompat.translatable("dlc_manager.update.restart"));
                });
            } else if (result != null && result.isMissing()) {
                execute(source, () -> sendFailure(source, DlcTextCompat.translatable("dlc_manager.update.missing_title")));
            } else {
                execute(source, () -> sendFailure(source, DlcTextCompat.translatable("dlc_manager.update.failed")));
            }
        });
        return 1;
    }

    public static int handleServerUpdateManager(CommandSourceStack source) {
        if (!isDedicatedServer(source)) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_dedicated_only"));
            return 0;
        }
        if (!isServerSupportEnabled(source)) {
            return 0;
        }
        if (!DlcConfig.isUpdateManagerOn()) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.update.no_updates"));
            return 0;
        }
        DlcUpdateService.UpdateCheckResult check = DlcUpdateService.checkForUpdates();
        if (check == null || !check.hasUpdates()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.update.no_updates"));
            return 0;
        }
        int count = check.getUpdates() == null ? 0 : check.getUpdates().size();
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.server.command_update_list", count));
        return 1;
    }

    public static int handleServerSelfUpdate(CommandSourceStack source) {
        if (!isDedicatedServer(source)) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_dedicated_only"));
            return 0;
        }
        if (!isServerSupportEnabled(source)) {
            return 0;
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.self_update.checking"));
        CompletableFuture.runAsync(() -> {
            DlcSelfUpdateService.SelfUpdateResult result = DlcSelfUpdateService.checkForUpdate();
            if (result == null || !result.hasUpdate) {
                execute(source, () -> sendSuccess(source, DlcTextCompat.translatable("dlc_manager.self_update.none")));
                return;
            }
            DlcSelfUpdateService.DownloadResult download = DlcSelfUpdateService.downloadUpdate(result);
            if (download.success) {
                execute(source, () -> sendSuccess(source, DlcTextCompat.translatable("dlc_manager.self_update.restart")));
            } else {
                execute(source, () -> sendFailure(source, DlcTextCompat.translatable("dlc_manager.self_update.failed")));
            }
        });
        return 1;
    }

    public static int handleServerPush(CommandSourceStack source) {
        if (!isDedicatedServer(source)) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_dedicated_only"));
            return 0;
        }
        if (!isServerSupportEnabled(source)) {
            return 0;
        }
        sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_push_unavailable"));
        return 0;
    }

    private static int reportActionResult(CommandSourceStack source, DlcActionResult result, boolean applied) {
        if (result == null) {
            return 0;
        }
        if (!result.isOk()) {
            if ("conflicts_detected".equals(result.getCode()) && !result.getConflicts().isEmpty()) {
                for (DlcConflictView conflict : result.getConflicts()) {
                    sendFailure(
                        source,
                        DlcTextCompat.translatable(
                            "dlc_manager.command.error.conflict",
                            conflict.getLeftName(),
                            conflict.getRightName()
                        )
                    );
                }
                return 0;
            }
            sendFailure(source, DlcTextCompat.literal(result.getMessage()));
            return 0;
        }
        for (DlcChangeView change : result.getChanges()) {
            sendSuccess(
                source,
                DlcTextCompat.translatable(
                    applied
                        ? (change.isEnabled() ? "dlc_manager.command.enabled_now" : "dlc_manager.command.disabled_now")
                        : (change.isEnabled() ? "dlc_manager.command.stage.enabled" : "dlc_manager.command.stage.disabled"),
                    change.getName(),
                    change.getIdentifier().isBlank() ? change.getId() : change.getIdentifier()
                )
            );
        }
        if (!result.getLinkedChanges().isEmpty()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.linked_count", result.getLinkedChanges().size()));
        }
        if (applied && result.getApplyReport() != null) {
            return reportApplyReport(source, result.getApplyReport());
        }
        return 1;
    }

    private static int reportApplyReport(CommandSourceStack source, DlcApplyReport report) {
        if (report == null) {
            return 0;
        }
        if (!report.isOk()) {
            sendFailure(source, DlcTextCompat.literal(report.getMessage()));
            return 0;
        }
        if ("no_changes".equals(report.getCode())) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.apply.no_changes"));
            return 1;
        }
        sendSuccess(source, DlcTextCompat.translatable("dlc_manager.command.apply.success", report.getChangedCount(), report.getMode()));
        if (report.isRequiresRestart()) {
            sendSuccess(
                source,
                DlcTextCompat.translatable(report.isHelperScheduled() ? "dlc_manager.apply.deferred_restart" : "dlc_manager.message.restart")
            );
        } else if (report.isHotReloaded()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.message.reloaded"));
        } else if (report.isRequiresReload()) {
            sendSuccess(source, DlcTextCompat.translatable("dlc_manager.message.reopen_world"));
        }
        return 1;
    }

    private static boolean isValidTypeFilter(String normalized) {
        return switch (normalized) {
            case "mod", "mods",
                "resource_pack", "resourcepack", "resourcepacks", "resource",
                "data_pack", "datapack", "datapacks", "data",
                "tacz_pack", "taczpack", "tacz",
                "dlc_pack", "dlcpack", "dlc",
                "collection", "collections",
                "unknown", "other" -> true;
            default -> false;
        };
    }

    private static boolean isDedicatedServer(CommandSourceStack source) {
        if (source == null) {
            return false;
        }
        MinecraftServer server = source.getServer();
        return server != null && server.isDedicatedServer();
    }

    private static boolean isServerSupportEnabled(CommandSourceStack source) {
        if (!DlcConfig.isServerSupportOnServer()) {
            sendFailure(source, DlcTextCompat.translatable("dlc_manager.server.command_disabled"));
            return false;
        }
        return true;
    }

    private static void execute(CommandSourceStack source, Runnable runnable) {
        MinecraftServer server = source.getServer();
        if (server != null) {
            server.execute(runnable);
        } else {
            runnable.run();
        }
    }

    private static void sendSuccess(CommandSourceStack source, Component message) {
        //? if >=1.20.1 {
        source.sendSuccess(() -> message, false);
        //?} else {
        /*source.sendSuccess(message, false);
        *///?}
    }

    private static void sendFailure(CommandSourceStack source, Component message) {
        source.sendFailure(message);
    }
}
