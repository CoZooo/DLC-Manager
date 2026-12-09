package com.cozooo.dlc_manager.compat.kubejs;

import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcActionResult;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyOptions;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyReport;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcConfigView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcPresetView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcSummaryView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcVersionView;
import com.cozooo.dlc_manager.core.control.DlcControlService;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class DlcKubeJsApi {
    private static final String SOURCE = "kubejs";
    public static final DlcKubeJsApi INSTANCE = new DlcKubeJsApi();

    private DlcKubeJsApi() {
    }

    public boolean isAvailable() {
        return true;
    }

    public boolean isClient() {
        return !DlcPlatformServices.isDedicatedServer();
    }

    public boolean isDedicatedServer() {
        return DlcPlatformServices.isDedicatedServer();
    }

    public boolean hasKubeJs() {
        return DlcPlatformServices.isModLoaded("kubejs");
    }

    public boolean hasTacz() {
        return DlcPlatformServices.isModLoaded("tacz");
    }

    public List<DlcItemView> list() {
        return DlcControlService.list();
    }

    public List<DlcItemView> listEnabled() {
        return DlcControlService.listEnabled();
    }

    public List<DlcItemView> listDisabled() {
        return DlcControlService.listDisabled();
    }

    public List<DlcItemView> listPending() {
        return DlcControlService.listPending();
    }

    public List<DlcItemView> listByType(String type) {
        return DlcControlService.listByType(type);
    }

    public DlcItemView get(String target) {
        return DlcControlService.get(target);
    }

    public boolean has(String target) {
        return DlcControlService.has(target);
    }

    public boolean isEnabled(String target) {
        return DlcControlService.isEnabled(target);
    }

    public boolean isActive(String target) {
        return DlcControlService.isActive(target);
    }

    public boolean isPending(String target) {
        return DlcControlService.isPending(target);
    }

    public boolean requiresRestart() {
        return DlcControlService.getSummary().isRequiresRestart();
    }

    public boolean requiresReload() {
        return DlcControlService.getSummary().getPendingReload() > 0;
    }

    public List<String> getMissingDependencies(String target) {
        return DlcControlService.getMissingDependencies(target);
    }

    public List<String> getConflicts(String target) {
        return DlcControlService.getConflicts(target);
    }

    public List<String> getDependents(String target) {
        return DlcControlService.getDependents(target);
    }

    public DlcVersionView getVersion() {
        return DlcControlService.getVersion();
    }

    public DlcSummaryView getSummary() {
        return DlcControlService.getSummary();
    }

    public DlcConfigView getConfig() {
        return DlcControlService.getConfig();
    }

    public List<DlcItemView> refresh() {
        return DlcControlService.refresh();
    }

    public List<DlcPresetView> listPresets() {
        return DlcControlService.listPresets();
    }

    public DlcPresetView getPreset(String ref) {
        return DlcControlService.getPreset(ref);
    }

    public boolean isPresetEnabled(String ref) {
        return DlcControlService.isPresetEnabled(ref);
    }

    public String getPresetStatus(String ref) {
        return DlcControlService.getPresetStatus(ref);
    }

    public List<String> getEnabledPresets() {
        return DlcControlService.getEnabledPresets();
    }

    public DlcActionResult enablePreset(String ref) {
        return DlcControlService.setPresetEnabled(ref, true, SOURCE);
    }

    public DlcActionResult disablePreset(String ref) {
        return DlcControlService.setPresetEnabled(ref, false, SOURCE);
    }

    public DlcActionResult togglePreset(String ref) {
        return DlcControlService.togglePreset(ref, SOURCE);
    }

    public DlcActionResult applyPreset(String ref) {
        return applyPreset(ref, true, null);
    }

    public DlcActionResult applyPreset(String ref, boolean enabled) {
        return applyPreset(ref, enabled, null);
    }

    public DlcActionResult applyPreset(String ref, boolean enabled, Map<?, ?> options) {
        return DlcControlService.applyPreset(ref, enabled, toOptions(options));
    }

    public DlcActionResult enablePresetNow(String ref) {
        return applyPreset(ref, true, null);
    }

    public DlcActionResult enablePresetNow(String ref, Map<?, ?> options) {
        return applyPreset(ref, true, options);
    }

    public DlcActionResult disablePresetNow(String ref) {
        return applyPreset(ref, false, null);
    }

    public DlcActionResult disablePresetNow(String ref, Map<?, ?> options) {
        return applyPreset(ref, false, options);
    }

    public DlcActionResult enable(Object targets) {
        return setEnabled(targets, true, null);
    }

    public DlcActionResult enable(Object targets, Map<?, ?> options) {
        return setEnabled(targets, true, options);
    }

    public DlcActionResult disable(Object targets) {
        return setEnabled(targets, false, null);
    }

    public DlcActionResult disable(Object targets, Map<?, ?> options) {
        return setEnabled(targets, false, options);
    }

    public DlcActionResult setEnabled(Object targets, boolean enabled) {
        return setEnabled(targets, enabled, null);
    }

    public DlcActionResult setEnabled(Object targets, boolean enabled, Map<?, ?> options) {
        return DlcControlService.setEnabled(normalizeTargets(targets), enabled, toOptions(options));
    }

    public DlcActionResult toggle(String target) {
        return toggle(target, null);
    }

    public DlcActionResult toggle(String target, Map<?, ?> options) {
        return DlcControlService.toggle(target, toOptions(options));
    }

    public int discard() {
        return DlcControlService.discard(SOURCE);
    }

    public DlcApplyReport apply() {
        return apply(null);
    }

    public DlcApplyReport apply(Map<?, ?> options) {
        return DlcControlService.apply(toOptions(options));
    }

    public DlcApplyReport applyMode(String mode) {
        return DlcControlService.apply(DlcApplyOptions.defaults(SOURCE).withMode(mode));
    }

    public DlcActionResult enableNow(Object targets) {
        return setEnabledNow(targets, true, null);
    }

    public DlcActionResult enableNow(Object targets, Map<?, ?> options) {
        return setEnabledNow(targets, true, options);
    }

    public DlcActionResult disableNow(Object targets) {
        return setEnabledNow(targets, false, null);
    }

    public DlcActionResult disableNow(Object targets, Map<?, ?> options) {
        return setEnabledNow(targets, false, options);
    }

    public DlcActionResult setEnabledNow(Object targets, boolean enabled) {
        return setEnabledNow(targets, enabled, null);
    }

    public DlcActionResult setEnabledNow(Object targets, boolean enabled, Map<?, ?> options) {
        return DlcControlService.setEnabledNow(normalizeTargets(targets), enabled, toOptions(options));
    }

    public DlcActionResult toggleNow(String target) {
        return toggleNow(target, null);
    }

    public DlcActionResult toggleNow(String target, Map<?, ?> options) {
        return DlcControlService.toggleNow(target, toOptions(options));
    }

    public boolean reloadResources() {
        return reloadResources("all");
    }

    public boolean reloadResources(String kind) {
        return DlcControlService.reloadResources(kind, SOURCE);
    }

    public boolean syncResourcePacks() {
        return syncResourcePacks(true);
    }

    public boolean syncResourcePacks(boolean triggerReload) {
        return DlcControlService.syncResourcePacks(triggerReload, SOURCE);
    }

    public boolean syncDatapacks() {
        return syncDatapacks(true);
    }

    public boolean syncDatapacks(boolean triggerReload) {
        return DlcControlService.syncDatapacks(triggerReload, SOURCE);
    }

    public boolean promptRestart() {
        return promptRestart("auto", "");
    }

    public boolean promptRestart(String messageOrStyle) {
        if (isPromptStyle(messageOrStyle)) {
            return promptRestart(messageOrStyle, "");
        }
        return promptRestart("auto", messageOrStyle);
    }

    public boolean promptRestart(String style, String message) {
        return DlcControlService.promptRestart(style, message, SOURCE);
    }

    public boolean promptReload() {
        return promptReload("auto", "");
    }

    public boolean promptReload(String messageOrStyle) {
        if (isPromptStyle(messageOrStyle)) {
            return promptReload(messageOrStyle, "");
        }
        return promptReload("auto", messageOrStyle);
    }

    public boolean promptReload(String style, String message) {
        return DlcControlService.promptReload(style, message, SOURCE);
    }

    public boolean notify(String message) {
        return notify("", message);
    }

    public boolean notify(String title, String message) {
        return DlcControlService.notify(title, message, SOURCE);
    }

    public boolean openScreen() {
        return openScreen("manager");
    }

    public boolean openScreen(String page) {
        return DlcControlService.openScreen(page);
    }

    public boolean openManager() {
        return openScreen("manager");
    }

    public boolean openPresets() {
        return openScreen("presets");
    }

    public boolean openPacks() {
        return openScreen("packs");
    }

    public boolean openNotice() {
        return openScreen("notice");
    }

    public boolean openUpdate() {
        return openScreen("update");
    }

    public boolean openUpdateManager() {
        return openScreen("updatemanager");
    }

    public boolean openSelfUpdate() {
        return openScreen("selfupdate");
    }

    public boolean openServer() {
        return openScreen("server");
    }

    public boolean openSettings() {
        return openScreen("settings");
    }

    private static DlcApplyOptions toOptions(Map<?, ?> raw) {
        return DlcApplyOptions.fromMap(raw, SOURCE);
    }

    private static List<String> normalizeTargets(Object raw) {
        List<String> targets = new ArrayList<>();
        collectTargets(raw, targets);
        return targets;
    }

    private static void collectTargets(Object raw, List<String> out) {
        if (raw == null) {
            return;
        }
        if (raw instanceof CharSequence seq) {
            String value = seq.toString().trim();
            if (!value.isEmpty()) {
                out.add(value);
            }
            return;
        }
        if (raw instanceof Object[] array) {
            for (Object entry : array) {
                collectTargets(entry, out);
            }
            return;
        }
        if (raw instanceof Iterable<?> iterable) {
            for (Object entry : iterable) {
                collectTargets(entry, out);
            }
            return;
        }
        String fallback = String.valueOf(raw).trim();
        if (!fallback.isEmpty()) {
            out.add(fallback);
        }
    }

    private static boolean isPromptStyle(String raw) {
        if (raw == null) {
            return false;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "auto", "toast", "chat", "dialog", "none" -> true;
            default -> false;
        };
    }
}
