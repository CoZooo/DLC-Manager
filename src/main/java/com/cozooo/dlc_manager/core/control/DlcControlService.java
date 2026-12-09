package com.cozooo.dlc_manager.core.control;

import com.cozooo.dlc_manager.client.notice.DlcNoticeRuntime;
import com.cozooo.dlc_manager.client.preset.DlcPresetEntry;
import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState;
import com.cozooo.dlc_manager.client.preset.DlcPresetStatus;
import com.cozooo.dlc_manager.client.update.DlcUpdateVersion;
import com.cozooo.dlc_manager.core.DlcApplier;
import com.cozooo.dlc_manager.core.DlcApplyMode;
import com.cozooo.dlc_manager.core.DlcConfig;
import com.cozooo.dlc_manager.core.DlcConfigTypeSupport;
import com.cozooo.dlc_manager.core.DlcItem;
import com.cozooo.dlc_manager.core.DlcRuntimeState;
import com.cozooo.dlc_manager.core.DlcScanner;
import com.cozooo.dlc_manager.core.DlcStateConfig;
import com.cozooo.dlc_manager.core.DlcType;
import com.cozooo.dlc_manager.core.control.DlcControlEvents.BeforeApplyEvent;
import com.cozooo.dlc_manager.core.control.DlcControlEvents.BeforeStateChangeEvent;
import com.cozooo.dlc_manager.core.control.DlcControlEvents.RestartPromptedEvent;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcActionResult;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyOptions;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyReport;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcConfigView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcConflictView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcPresetView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcSummaryView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcVersionView;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.cozooo.dlc_manager.platform.DlcPlatformServicesProvider;
import com.cozooo.dlc_manager.platform.DlcTextCompat;
import com.cozooo.dlc_manager.server.DlcServerApi;
import com.cozooo.dlc_manager.server.DlcServerService;
import com.cozooo.dlc_manager.world.DlcWorldSync;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.MinecraftServer;

public final class DlcControlService {
    private static volatile boolean presetsInitialized = false;

    private DlcControlService() {
    }

    public static synchronized void ensureInitialized() {
        if (!DlcPlatformServices.hasProvider()) {
            try {
                DlcPlatformServicesProvider.init();
            } catch (Throwable ignored) {
            }
        }
        DlcConfig.ensureLoaded();
        DlcStateConfig.ensureLoaded();
        if (!presetsInitialized) {
            if (DlcConfig.isPresetFuncOn() && DlcPresetRuntimeState.getPresets().isEmpty()) {
                List<DlcItem> allItems = scanItemsRaw();
                DlcRuntimeState.updateItemIndex(allItems);
                DlcPresetRuntimeState.reload();
                DlcPresetRuntimeState.applyOverridesToRuntime();
            }
            presetsInitialized = true;
        }
    }

    public static void resetForTest() {
        presetsInitialized = false;
    }

    public static List<DlcItemView> refresh() {
        ensureInitialized();
        List<DlcItem> items = scanItemsRaw();
        DlcRuntimeState.updateItemIndex(items);
        if (DlcConfig.isPresetFuncOn()) {
            DlcPresetRuntimeState.reload();
            DlcPresetRuntimeState.applyOverridesToRuntime();
        } else {
            DlcPresetRuntimeState.clearAll();
        }
        presetsInitialized = true;
        items = scanItemsRaw();
        DlcRuntimeState.updateItemIndex(items);
        DlcClientBridge.refreshOpenScreen();
        DlcServerApi.notifyClientStateChanged();
        return toItemViews(items);
    }

    public static List<DlcItemView> list() {
        ensureInitialized();
        return toItemViews(scanItemsForControl());
    }

    public static List<DlcItemView> listEnabled() {
        return list().stream().filter(DlcItemView::isEnabled).toList();
    }

    public static List<DlcItemView> listDisabled() {
        return list().stream().filter(item -> !item.isEnabled()).toList();
    }

    public static List<DlcItemView> listPending() {
        return list().stream().filter(DlcItemView::isPending).toList();
    }

    public static List<DlcItemView> listByType(String rawType) {
        DlcType resolved = parseDlcType(rawType);
        if (resolved == null) {
            return List.of();
        }
        String typeKey = resolved.name().toLowerCase(Locale.ROOT);
        return list().stream().filter(item -> typeKey.equals(item.getType())).toList();
    }

    public static DlcItemView get(String target) {
        ensureInitialized();
        if (target == null || target.isBlank()) {
            return null;
        }
        List<DlcItem> all = scanItemsForControl();
        DlcItem match = findUniqueItem(all, target.trim());
        return match == null ? null : toItemView(match);
    }

    public static boolean has(String target) {
        return get(target) != null;
    }

    public static boolean isEnabled(String target) {
        DlcItemView item = get(target);
        return item != null && item.isEnabled();
    }

    public static boolean isActive(String target) {
        DlcItemView item = get(target);
        return item != null && item.isActive();
    }

    public static boolean isPending(String target) {
        DlcItemView item = get(target);
        return item != null && item.isPending();
    }

    public static List<String> getMissingDependencies(String target) {
        DlcItemView item = get(target);
        return item == null ? List.of() : item.getMissingDependencies();
    }

    public static List<String> getConflicts(String target) {
        DlcItemView item = get(target);
        return item == null ? List.of() : item.getConflicts();
    }

    public static List<String> getDependents(String target) {
        DlcItemView item = get(target);
        return item == null ? List.of() : item.getDependents();
    }

    public static DlcVersionView getVersion() {
        ensureInitialized();
        Path dlcRoot = DlcConfig.getDlcRoot();
        DlcUpdateVersion version = DlcUpdateVersion.load(dlcRoot);
        String base = version == null ? "" : blank(version.getBase());
        String ver = version == null ? "" : blank(version.getVersion());
        String dlc = version == null ? "" : blank(version.getDlc());
        String label = blank(DlcServerService.getServerVersionLabel());
        String modVersion = blank(DlcPlatformServices.modVersion("dlc_manager"));
        String mcVersion = blank(DlcPlatformServices.mcVersion());
        String loader = blank(DlcPlatformServices.loaderName());
        return new DlcVersionView(base, ver, dlc, label, modVersion, mcVersion, loader);
    }

    public static DlcSummaryView getSummary() {
        ensureInitialized();
        List<DlcItemView> items = list();
        int total = items.size();
        int enabled = 0;
        int disabled = 0;
        int pending = 0;
        int pendingRestart = 0;
        int pendingReload = 0;
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (DlcType type : DlcType.values()) {
            counts.put(type.name().toLowerCase(Locale.ROOT), 0);
        }
        for (DlcItemView item : items) {
            counts.put(item.getType(), counts.getOrDefault(item.getType(), 0) + 1);
            if (item.isEnabled()) {
                enabled++;
            } else {
                disabled++;
            }
            if (item.isPending()) {
                pending++;
            }
            if (item.isPendingRestart()) {
                pendingRestart++;
            }
            if (item.isPendingReload()) {
                pendingReload++;
            }
        }
        boolean dedicated = DlcPlatformServices.isDedicatedServer();
        return new DlcSummaryView(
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
            DlcPlatformServices.isModLoaded("tacz")
        );
    }

    public static DlcConfigView getConfig() {
        ensureInitialized();
        Path root = DlcConfig.getDlcRoot();
        List<String> roots = new ArrayList<>();
        for (Path entry : DlcConfig.getDlcRoots()) {
            if (entry != null) {
                roots.add(entry.toString());
            }
        }
        return new DlcConfigView(
            root == null ? "" : root.toString(),
            roots,
            DlcConfig.isPresetFuncOn(),
            DlcConfig.isPackFuncOn(),
            DlcNoticeRuntime.isNoticeEnabled(),
            DlcConfig.isUpdateManagerOn(),
            DlcConfig.isApiEnabled(),
            DlcConfig.isServerSupportOn()
        );
    }

    public static List<DlcPresetView> listPresets() {
        ensureInitialized();
        if (!DlcConfig.isPresetFuncOn()) {
            return List.of();
        }
        List<DlcPresetView> views = new ArrayList<>();
        String lang = DlcPlatformServices.languageCode();
        for (DlcPresetEntry entry : DlcPresetRuntimeState.getPresets()) {
            if (entry != null && entry.getId() != null && !entry.getId().isBlank()) {
                views.add(toPresetView(entry, lang));
            }
        }
        return views;
    }

    public static DlcPresetView getPreset(String ref) {
        ensureInitialized();
        if (!DlcConfig.isPresetFuncOn() || ref == null || ref.isBlank()) {
            return null;
        }
        DlcPresetEntry entry = resolvePresetEntry(ref.trim());
        return entry == null ? null : toPresetView(entry, DlcPlatformServices.languageCode());
    }

    public static boolean isPresetEnabled(String ref) {
        DlcPresetView preset = getPreset(ref);
        return preset != null && preset.isEnabled();
    }

    public static String getPresetStatus(String ref) {
        DlcPresetView preset = getPreset(ref);
        return preset == null ? "off" : preset.getStatus();
    }

    public static List<String> getEnabledPresets() {
        ensureInitialized();
        if (!DlcConfig.isPresetFuncOn()) {
            return List.of();
        }
        return List.copyOf(DlcPresetRuntimeState.getEnabledPresetIds());
    }

    public static List<String> suggestTargets() {
        ensureInitialized();
        List<DlcItem> all = scanItemsForControl();
        Map<String, Integer> identifierCounts = new LinkedHashMap<>();
        for (DlcItem item : all) {
            if (item == null) {
                continue;
            }
            String identifier = blank(item.getIdentifier());
            if (!identifier.isBlank()) {
                identifierCounts.put(identifier, identifierCounts.getOrDefault(identifier, 0) + 1);
            }
        }
        Set<String> suggestions = new LinkedHashSet<>();
        for (DlcItem item : all) {
            if (item == null) {
                continue;
            }
            String identifier = blank(item.getIdentifier());
            if (!identifier.isBlank() && identifierCounts.getOrDefault(identifier, 0) == 1) {
                suggestions.add(identifier);
            } else if (item.getId() != null && !item.getId().isBlank()) {
                suggestions.add(item.getId());
            }
        }
        return List.copyOf(suggestions);
    }

    public static List<String> suggestPresets() {
        ensureInitialized();
        if (!DlcConfig.isPresetFuncOn()) {
            return List.of();
        }
        Set<String> suggestions = new LinkedHashSet<>();
        for (DlcPresetEntry entry : DlcPresetRuntimeState.getPresets()) {
            if (entry == null) {
                continue;
            }
            if (entry.getId() != null && !entry.getId().isBlank()) {
                suggestions.add(entry.getId());
            } else if (entry.getFileName() != null && !entry.getFileName().isBlank()) {
                suggestions.add(entry.getFileName());
            }
        }
        return List.copyOf(suggestions);
    }

    public static DlcActionResult setEnabled(Collection<String> targets, boolean enabled, DlcApplyOptions rawOptions) {
        ensureInitialized();
        DlcApplyOptions options = rawOptions == null ? DlcApplyOptions.defaults("api") : rawOptions;
        List<String> normalizedTargets = new ArrayList<>();
        if (targets != null) {
            for (String target : targets) {
                if (target != null && !target.isBlank()) {
                    normalizedTargets.add(target.trim());
                }
            }
        }
        if (normalizedTargets.isEmpty()) {
            return errorAction("targets_empty", "No DLC id or identifier was provided.", enabled, List.of(), List.of(), List.of(), List.of());
        }

        List<DlcItem> allItems = scanItemsForControl();
        Map<String, DlcItem> itemById = new LinkedHashMap<>();
        Map<String, List<DlcItem>> itemsByIdentifier = new LinkedHashMap<>();
        for (DlcItem item : allItems) {
            if (item == null) {
                continue;
            }
            if (item.getId() != null && !item.getId().isBlank()) {
                itemById.put(item.getId(), item);
            }
            String identifier = blank(item.getIdentifier());
            if (!identifier.isBlank()) {
                itemsByIdentifier.computeIfAbsent(identifier, key -> new ArrayList<>()).add(item);
            }
        }

        Map<String, DlcItem> requestedItems = new LinkedHashMap<>();
        List<String> unknownTargets = new ArrayList<>();
        List<String> ambiguousTargets = new ArrayList<>();
        for (String target : normalizedTargets) {
            DlcItem byId = itemById.get(target);
            if (byId != null) {
                requestedItems.putIfAbsent(byId.getId(), byId);
                continue;
            }
            List<DlcItem> matches = itemsByIdentifier.get(target);
            if (matches == null || matches.isEmpty()) {
                unknownTargets.add(target);
            } else if (matches.size() > 1) {
                ambiguousTargets.add(target);
            } else {
                DlcItem item = matches.get(0);
                if (item.getId() != null) {
                    requestedItems.putIfAbsent(item.getId(), item);
                }
            }
        }

        if (!ambiguousTargets.isEmpty()) {
            return errorAction(
                "ambiguous_identifier",
                "Ambiguous DLC identifier: " + String.join(", ", ambiguousTargets),
                enabled,
                List.of(),
                List.of(),
                unknownTargets,
                ambiguousTargets
            );
        }
        if (!unknownTargets.isEmpty() || requestedItems.isEmpty()) {
            return errorAction(
                "unknown_target",
                "Unknown DLC target: " + String.join(", ", unknownTargets),
                enabled,
                List.of(),
                List.of(),
                unknownTargets,
                ambiguousTargets
            );
        }

        if (!options.isForce()) {
            for (DlcItem item : requestedItems.values()) {
                if (item.isEnabled() != enabled && DlcPresetRuntimeState.isDlcBlocked(item.getIdentifier())) {
                    List<String> blockers = DlcPresetRuntimeState.getDlcBlockerNames(item.getIdentifier(), DlcPlatformServices.languageCode());
                    String blockerText = blockers.isEmpty() ? item.getIdentifier() : String.join(", ", blockers);
                    return errorAction(
                        "preset_blocked",
                        "DLC '" + resolveDisplayName(item) + "' is locked by active preset(s): " + blockerText,
                        enabled,
                        List.of(),
                        List.of(),
                        unknownTargets,
                        ambiguousTargets
                    );
                }
            }
        }

        Map<String, DlcItem> linkedItems = new LinkedHashMap<>();
        if (enabled) {
            if (!options.isForce()) {
                Set<String> missingDeps = new LinkedHashSet<>();
                for (DlcItem item : requestedItems.values()) {
                    missingDeps.addAll(DlcRuntimeState.collectMissingDependencyIdentifiers(item));
                }
                if (!missingDeps.isEmpty()) {
                    return errorAction(
                        "missing_dependencies",
                        "Missing required dependencies: " + String.join(", ", missingDeps),
                        true,
                        List.of(),
                        List.copyOf(missingDeps),
                        unknownTargets,
                        ambiguousTargets
                    );
                }
            }

            if (options.isIncludeDependencies()) {
                DlcRuntimeState.DependencyBatchResult dependencyResult = DlcRuntimeState.collectMissingDependencies(requestedItems.values());
                for (DlcItem dep : dependencyResult.getItemsToEnable()) {
                    if (dep != null && dep.getId() != null && !requestedItems.containsKey(dep.getId())) {
                        linkedItems.putIfAbsent(dep.getId(), dep);
                    }
                }
            }

            if (!options.isForce()) {
                Map<String, DlcItem> plannedItems = new LinkedHashMap<>(requestedItems);
                plannedItems.putAll(linkedItems);
                DlcRuntimeState.ConflictBatchResult conflictResult = DlcRuntimeState.collectConflicts(plannedItems.values());
                if (!conflictResult.getLines().isEmpty()) {
                    List<DlcConflictView> conflicts = new ArrayList<>();
                    for (DlcRuntimeState.ConflictLine line : conflictResult.getLines()) {
                        DlcItem left = DlcRuntimeState.getItemByIdentifier(line.getLeftName());
                        DlcItem right = DlcRuntimeState.getItemByIdentifier(line.getRightName());
                        conflicts.add(new DlcConflictView(
                            left == null ? "" : blank(left.getId()),
                            left == null ? blank(line.getLeftName()) : blank(left.getIdentifier()),
                            left == null ? blank(line.getLeftName()) : resolveDisplayName(left),
                            right == null ? "" : blank(right.getId()),
                            right == null ? blank(line.getRightName()) : blank(right.getIdentifier()),
                            right == null ? blank(line.getRightName()) : resolveDisplayName(right)
                        ));
                    }
                    return errorAction(
                        "conflicts_detected",
                        "One or more DLC conflicts prevent enabling the requested items.",
                        true,
                        conflicts,
                        List.of(),
                        unknownTargets,
                        ambiguousTargets
                    );
                }
            }
        } else {
            if (options.isIncludeDependencies()) {
                Map<String, DlcItem> disabledPool = new LinkedHashMap<>(requestedItems);
                for (DlcItem item : requestedItems.values()) {
                    for (DlcItem dependent : DlcRuntimeState.collectDependentsRecursive(item)) {
                        if (dependent != null && dependent.getId() != null) {
                            disabledPool.putIfAbsent(dependent.getId(), dependent);
                            if (!requestedItems.containsKey(dependent.getId())) {
                                linkedItems.putIfAbsent(dependent.getId(), dependent);
                            }
                        }
                    }
                }
                for (DlcItem hiddenDep : DlcRuntimeState.collectHiddenDependenciesToDisable(disabledPool.values())) {
                    if (hiddenDep != null && hiddenDep.getId() != null && !requestedItems.containsKey(hiddenDep.getId())) {
                        linkedItems.putIfAbsent(hiddenDep.getId(), hiddenDep);
                    }
                }
            }
            if (!options.isForce()) {
                for (DlcItem item : linkedItems.values()) {
                    if (item.isEnabled() && DlcPresetRuntimeState.isDlcBlocked(item.getIdentifier())) {
                        List<String> blockers = DlcPresetRuntimeState.getDlcBlockerNames(item.getIdentifier(), DlcPlatformServices.languageCode());
                        String blockerText = blockers.isEmpty() ? item.getIdentifier() : String.join(", ", blockers);
                        return errorAction(
                            "preset_blocked",
                            "Linked DLC '" + resolveDisplayName(item) + "' is locked by active preset(s): " + blockerText,
                            false,
                            List.of(),
                            List.of(),
                            unknownTargets,
                            ambiguousTargets
                        );
                    }
                }
            }
        }

        List<DlcItemView> requestedViews = new ArrayList<>();
        for (DlcItem item : requestedItems.values()) {
            requestedViews.add(toItemView(item));
        }
        List<DlcItemView> linkedViews = new ArrayList<>();
        for (DlcItem item : linkedItems.values()) {
            linkedViews.add(toItemView(item));
        }
        BeforeStateChangeEvent before = DlcControlEvents.fireBeforeStateChange(
            enabled,
            normalizedTargets,
            requestedViews,
            linkedViews,
            options.getSource()
        );
        if (before.isCancelled()) {
            String reason = before.getCancelReason().isBlank() ? "Cancelled by event listener." : before.getCancelReason();
            return errorAction("cancelled", reason, enabled, List.of(), List.of(), unknownTargets, ambiguousTargets);
        }

        List<DlcChangeView> changes = new ArrayList<>();
        for (DlcItem item : requestedItems.values()) {
            applyOverrideState(item, enabled);
            changes.add(toChangeView(item, enabled, false));
        }
        List<DlcChangeView> linkedChanges = new ArrayList<>();
        for (DlcItem item : linkedItems.values()) {
            applyOverrideState(item, enabled);
            linkedChanges.add(toChangeView(item, enabled, true));
        }

        DlcControlEvents.fireStateChanged(enabled, changes, linkedChanges, options.getSource());
        DlcClientBridge.refreshOpenScreen();
        DlcServerApi.notifyClientStateChanged();
        return new DlcActionResult(
            true,
            "ok",
            "",
            enabled,
            changes,
            linkedChanges,
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            null
        );
    }

    public static DlcActionResult toggle(String target, DlcApplyOptions rawOptions) {
        ensureInitialized();
        DlcItemView current = get(target);
        if (current == null) {
            return setEnabled(target == null ? List.of() : List.of(target), true, rawOptions);
        }
        return setEnabled(List.of(target), !current.isEnabled(), rawOptions);
    }

    public static int discard(String source) {
        ensureInitialized();
        List<DlcItem> before = scanItemsForControl();
        int count = 0;
        for (DlcItem item : before) {
            if (item != null && DlcRuntimeState.getOverride(item.getId()) != null) {
                count++;
            }
        }
        DlcRuntimeState.clearOverrides();
        if (DlcConfig.isPresetFuncOn()) {
            DlcPresetRuntimeState.clearAll();
            List<DlcItem> all = scanItemsRaw();
            DlcRuntimeState.updateItemIndex(all);
            DlcPresetRuntimeState.reload();
            DlcRuntimeState.clearOverrides();
        }
        DlcClientBridge.refreshOpenScreen();
        DlcServerApi.notifyClientStateChanged();
        return count;
    }

    public static DlcApplyReport apply(DlcApplyOptions rawOptions) {
        ensureInitialized();
        DlcApplyOptions options = rawOptions == null ? DlcApplyOptions.defaults("api") : rawOptions;
        String requestedMode = options.getMode();
        if (!"auto".equals(requestedMode) && !"reload".equals(requestedMode) && !"restart".equals(requestedMode)) {
            return new DlcApplyReport(
                false,
                "invalid_mode",
                "mode must be 'auto', 'reload', or 'restart'.",
                requestedMode,
                0,
                List.of(),
                false,
                false,
                false,
                false,
                false,
                "none",
                List.of()
            );
        }

        List<DlcItem> allItems = scanItemsForControl();
        List<DlcItemView> pendingViews = new ArrayList<>();
        List<DlcChangeView> appliedChanges = new ArrayList<>();
        boolean applyNeeded = DlcConfig.isPresetFuncOn() && DlcPresetRuntimeState.hasPendingFileConflictChanges();
        boolean modRestartNeeded = DlcConfig.isPresetFuncOn() && DlcPresetRuntimeState.hasPendingFileConflictChanges();
        boolean nonModReloadNeeded = false;
        boolean hasResourcePackChanges = false;
        boolean hasDataPackChanges = false;

        for (DlcItem item : allItems) {
            if (item == null || item.getId() == null || item.getId().isBlank()) {
                continue;
            }
            boolean diskDiff = hasPendingApplyChange(item);
            boolean baselineDiff = DlcRuntimeState.isBaselineDifferent(item.getId(), item.isEnabled());
            boolean alreadyRestart = DlcRuntimeState.isPendingRestart(item.getId());
            boolean alreadyReload = DlcRuntimeState.isPendingReload(item.getId());
            if (diskDiff) {
                applyNeeded = true;
                appliedChanges.add(toChangeView(item, item.isEnabled(), false));
            }
            if (diskDiff || baselineDiff || alreadyRestart || alreadyReload) {
                pendingViews.add(toItemView(item));
                if (DlcApplier.requiresRestartOnToggle(item)) {
                    modRestartNeeded = true;
                } else {
                    nonModReloadNeeded = true;
                    if (item.getType() == DlcType.RESOURCE_PACK) {
                        hasResourcePackChanges = true;
                    } else if (item.getType() == DlcType.DATA_PACK) {
                        hasDataPackChanges = true;
                    }
                }
            }
        }

        boolean onlyPendingReload = !applyNeeded && nonModReloadNeeded && !DlcRuntimeState.getPendingReloadIds().isEmpty();
        if (!applyNeeded && !onlyPendingReload) {
            return new DlcApplyReport(
                true,
                "no_changes",
                "No pending DLC changes.",
                requestedMode,
                0,
                List.of(),
                !DlcRuntimeState.getPendingRestartIds().isEmpty(),
                false,
                false,
                false,
                false,
                "none",
                List.of()
            );
        }

        DlcApplyMode applyMode;
        String resolvedMode;
        if ("restart".equals(requestedMode)) {
            applyMode = DlcApplyMode.RESTART_ONLY;
            resolvedMode = "restart";
        } else if ("reload".equals(requestedMode)) {
            applyMode = DlcApplyMode.TRY_HOT_RELOAD;
            resolvedMode = "reload";
        } else {
            applyMode = modRestartNeeded ? DlcApplyMode.RESTART_ONLY : DlcApplyMode.TRY_HOT_RELOAD;
            resolvedMode = modRestartNeeded ? "restart" : "reload";
        }

        BeforeApplyEvent before = DlcControlEvents.fireBeforeApply(resolvedMode, pendingViews, modRestartNeeded, options.getSource());
        if (before.isCancelled()) {
            String reason = before.getCancelReason().isBlank() ? "Cancelled by event listener." : before.getCancelReason();
            return new DlcApplyReport(false, "cancelled", reason, resolvedMode, 0, List.of(), false, false, false, false, false, "none", List.of());
        }

        DlcApplier.ApplyResult result = null;
        List<String> messages = new ArrayList<>();
        if (applyNeeded) {
            result = DlcApplier.apply(allItems, applyMode);
            if (result != null && result.messages() != null) {
                messages.addAll(result.messages());
            }
            if (hasFailureMessage(result)) {
                return new DlcApplyReport(
                    false,
                    "apply_failed",
                    joinFailureMessages(result),
                    resolvedMode,
                    0,
                    List.of(),
                    false,
                    false,
                    false,
                    result != null && result.helperScheduled(),
                    false,
                    "none",
                    messages
                );
            }
        }

        if (DlcConfig.isPresetFuncOn()) {
            DlcPresetRuntimeState.syncStatusFromRuntime();
        }

        boolean helperScheduled = result != null && result.helperScheduled();
        boolean requiresRestart = modRestartNeeded
            || (result != null && (result.requiresRestart() || result.helperScheduled()))
            || ("restart".equals(requestedMode) && (!appliedChanges.isEmpty() || modRestartNeeded));
        boolean requiresReload = !requiresRestart && nonModReloadNeeded;

        for (DlcItem item : allItems) {
            if (item == null || item.getId() == null || item.getId().isBlank()) {
                continue;
            }
            DlcRuntimeState.clearOverride(item.getId());
            if (DlcRuntimeState.isBaselineDifferent(item.getId(), item.isEnabled())) {
                if (DlcApplier.requiresRestartOnToggle(item) || helperScheduled || "restart".equals(resolvedMode)) {
                    DlcRuntimeState.markPendingRestart(List.of(item));
                    DlcRuntimeState.clearPendingReload(item.getId());
                } else {
                    DlcRuntimeState.markPendingReload(List.of(item));
                    DlcRuntimeState.clearPendingRestart(item.getId());
                }
            } else {
                DlcRuntimeState.clearPendingRestart(item.getId());
                DlcRuntimeState.clearPendingReload(item.getId());
            }
        }

        boolean shouldHotReload = !requiresRestart && applyMode == DlcApplyMode.TRY_HOT_RELOAD && options.isAutoReload();
        boolean hotReloaded = false;
        if (hasResourcePackChanges && DlcClientBridge.isAvailable()) {
            boolean synced = DlcClientBridge.syncResourcePacks(shouldHotReload, options.getSource());
            if (shouldHotReload && synced) {
                hotReloaded = true;
            }
        }
        if (hasDataPackChanges) {
            MinecraftServer server = DlcWorldSync.currentServer();
            if (server != null) {
                boolean synced = DlcWorldSync.syncDatapacks(server, shouldHotReload, options.getSource());
                if (shouldHotReload && synced) {
                    hotReloaded = true;
                }
            }
        }

        if (appliedChanges.isEmpty() && hotReloaded) {
            for (DlcItemView pendingView : pendingViews) {
                DlcItem matched = findUniqueItem(allItems, pendingView.getId());
                if (matched != null && !DlcApplier.requiresRestartOnToggle(matched)) {
                    appliedChanges.add(new DlcChangeView(
                        pendingView.getId(),
                        pendingView.getIdentifier(),
                        pendingView.getDisplayName(),
                        pendingView.isEnabled(),
                        false,
                        false
                    ));
                }
            }
        }

        DlcClientBridge.refreshOpenScreen();
        DlcServerApi.notifyClientStateChanged();
        DlcControlEvents.fireApplied(
            resolvedMode,
            appliedChanges.size(),
            appliedChanges,
            requiresRestart,
            requiresReload,
            hotReloaded,
            helperScheduled,
            messages,
            options.getSource()
        );

        boolean prompted = false;
        String promptStyle = options.getPrompt();
        if (!"none".equals(promptStyle)) {
            if (requiresRestart) {
                String fallback = helperScheduled
                    ? DlcTextCompat.translatable("dlc_manager.apply.deferred_restart").getString()
                    : DlcTextCompat.translatable("dlc_manager.message.restart").getString();
                String text = options.getMessage().isBlank() ? fallback : options.getMessage();
                prompted = promptRestart(promptStyle, text, options.getSource());
            } else if (requiresReload && !hotReloaded) {
                String text = options.getMessage().isBlank()
                    ? DlcTextCompat.translatable("dlc_manager.message.reload_prompt").getString()
                    : options.getMessage();
                prompted = promptReload(promptStyle, text, options.getSource());
            } else if (hotReloaded) {
                if (!options.getMessage().isBlank()) {
                    if ("chat".equals(promptStyle)) {
                        prompted = sendChatPrompt(options.getMessage());
                    } else {
                        prompted = notify(DlcTextCompat.translatable("dlc_manager.title").getString(), options.getMessage(), options.getSource());
                    }
                } else {
                    if ("chat".equals(promptStyle)) {
                        prompted = sendChatPrompt(DlcTextCompat.translatable("dlc_manager.message.reloaded").getString());
                    } else if (DlcClientBridge.isAvailable()) {
                        prompted = true;
                    } else {
                        prompted = notify(
                            DlcTextCompat.translatable("dlc_manager.title").getString(),
                            DlcTextCompat.translatable("dlc_manager.message.reloaded").getString(),
                            options.getSource()
                        );
                    }
                }
            }
        }

        return new DlcApplyReport(
            true,
            "ok",
            "",
            resolvedMode,
            appliedChanges.size(),
            appliedChanges,
            requiresRestart,
            requiresReload,
            hotReloaded,
            helperScheduled,
            prompted,
            prompted ? promptStyle : "none",
            messages
        );
    }

    public static DlcActionResult setEnabledNow(Collection<String> targets, boolean enabled, DlcApplyOptions rawOptions) {
        DlcActionResult staged = setEnabled(targets, enabled, rawOptions);
        if (!staged.isOk()) {
            return staged;
        }
        DlcApplyReport report = apply(rawOptions);
        return staged.withApplyReport(report);
    }

    public static DlcActionResult toggleNow(String target, DlcApplyOptions rawOptions) {
        DlcActionResult staged = toggle(target, rawOptions);
        if (!staged.isOk()) {
            return staged;
        }
        DlcApplyReport report = apply(rawOptions);
        return staged.withApplyReport(report);
    }

    public static DlcActionResult setPresetEnabled(String ref, boolean enabled, String source) {
        ensureInitialized();
        String eventSource = source == null || source.isBlank() ? "api" : source.trim();
        if (!DlcConfig.isPresetFuncOn()) {
            return errorAction("preset_disabled", "Preset feature is disabled in configuration.", enabled, List.of(), List.of(), List.of(), List.of());
        }
        DlcPresetEntry entry = resolvePresetEntry(ref == null ? "" : ref.trim());
        if (entry == null) {
            return errorAction("unknown_preset", "Unknown DLC preset: " + blank(ref), enabled, List.of(), List.of(), List.of(blank(ref)), List.of());
        }
        if (enabled && DlcPresetRuntimeState.isPresetBlocked(entry.getId())) {
            List<String> blockers = DlcPresetRuntimeState.getPresetBlockerNames(entry.getId(), DlcPlatformServices.languageCode());
            return errorAction(
                "preset_blocked",
                "Preset '" + entry.resolveDisplayName(DlcPlatformServices.languageCode()) + "' is blocked by: " + String.join(", ", blockers),
                true,
                List.of(),
                List.of(),
                List.of(),
                List.of()
            );
        }
        scanItemsForControl();
        boolean changed = DlcPresetRuntimeState.setPresetEnabled(entry.getId(), enabled);
        if (!changed) {
            return errorAction("preset_failed", "Failed to change preset state.", enabled, List.of(), List.of(), List.of(), List.of());
        }
        DlcPresetStatus status = DlcPresetRuntimeState.getPresetStatus(entry.getId());
        DlcControlEvents.firePresetChanged(
            entry.getId(),
            blank(entry.resolveDisplayName(DlcPlatformServices.languageCode())),
            enabled,
            status.name().toLowerCase(Locale.ROOT),
            eventSource
        );
        DlcClientBridge.refreshOpenScreen();
        DlcServerApi.notifyClientStateChanged();
        DlcChangeView change = new DlcChangeView(
            blank(entry.getId()),
            blank(entry.getId()),
            blank(entry.resolveDisplayName(DlcPlatformServices.languageCode())),
            enabled,
            true,
            false
        );
        return new DlcActionResult(true, "ok", "", enabled, List.of(change), List.of(), List.of(), List.of(), List.of(), List.of(), null);
    }

    public static DlcActionResult togglePreset(String ref, String source) {
        ensureInitialized();
        if (!DlcConfig.isPresetFuncOn()) {
            return errorAction("preset_disabled", "Preset feature is disabled in configuration.", true, List.of(), List.of(), List.of(), List.of());
        }
        DlcPresetEntry entry = resolvePresetEntry(ref == null ? "" : ref.trim());
        if (entry == null) {
            return errorAction("unknown_preset", "Unknown DLC preset: " + blank(ref), true, List.of(), List.of(), List.of(blank(ref)), List.of());
        }
        boolean next = !DlcPresetRuntimeState.isPresetEnabled(entry.getId());
        return setPresetEnabled(entry.getId(), next, source);
    }

    public static DlcActionResult applyPreset(String ref, boolean enabled, DlcApplyOptions rawOptions) {
        DlcApplyOptions options = rawOptions == null ? DlcApplyOptions.defaults("api") : rawOptions;
        DlcActionResult staged = setPresetEnabled(ref, enabled, options.getSource());
        if (!staged.isOk()) {
            return staged;
        }
        DlcApplyReport report = apply(options);
        return staged.withApplyReport(report);
    }

    public static boolean reloadResources(String kind, String source) {
        ensureInitialized();
        String eventSource = source == null || source.isBlank() ? "api" : source.trim();
        String normalized = kind == null || kind.isBlank() ? "all" : kind.trim().toLowerCase(Locale.ROOT);
        boolean didAny = false;
        if ("all".equals(normalized) || "both".equals(normalized) || "resources".equals(normalized) || "resource_pack".equals(normalized) || "resourcepacks".equals(normalized)) {
            didAny |= DlcClientBridge.syncResourcePacks(true, eventSource);
        }
        if ("all".equals(normalized) || "both".equals(normalized) || "datapacks".equals(normalized) || "data_pack".equals(normalized) || "data".equals(normalized)) {
            MinecraftServer server = DlcWorldSync.currentServer();
            if (server != null) {
                didAny |= DlcWorldSync.syncDatapacks(server, true, eventSource);
            }
        }
        return didAny;
    }

    public static boolean syncResourcePacks(boolean triggerReload, String source) {
        ensureInitialized();
        return DlcClientBridge.syncResourcePacks(triggerReload, source == null || source.isBlank() ? "api" : source.trim());
    }

    public static boolean syncDatapacks(boolean triggerReload, String source) {
        ensureInitialized();
        MinecraftServer server = DlcWorldSync.currentServer();
        return server != null && DlcWorldSync.syncDatapacks(server, triggerReload, source == null || source.isBlank() ? "api" : source.trim());
    }

    public static boolean promptRestart(String style, String customMessage, String source) {
        ensureInitialized();
        String normalizedStyle = DlcApplyOptions.normalizePrompt(style);
        if ("none".equals(normalizedStyle)) {
            return false;
        }
        String eventSource = source == null || source.isBlank() ? "api" : source.trim();
        String text = customMessage == null || customMessage.isBlank()
            ? DlcTextCompat.translatable("dlc_manager.message.restart").getString()
            : customMessage;
        List<String> pendingRestartIds = List.copyOf(DlcRuntimeState.getPendingRestartIds());
        RestartPromptedEvent event = DlcControlEvents.fireRestartPrompted(normalizedStyle, text, pendingRestartIds, eventSource);
        if (event.isCancelled()) {
            return false;
        }
        String title = DlcTextCompat.translatable("dlc_manager.title").getString();
        if ("dialog".equals(normalizedStyle) && DlcClientBridge.isAvailable()) {
            return DlcClientBridge.showRestartDialog(text);
        }
        if ("chat".equals(normalizedStyle)) {
            return sendChatPrompt(text);
        }
        if (DlcClientBridge.isAvailable()) {
            return DlcClientBridge.showToast(title, text);
        }
        return broadcastServerMessage(text);
    }

    public static boolean promptReload(String style, String customMessage, String source) {
        ensureInitialized();
        String normalizedStyle = DlcApplyOptions.normalizePrompt(style);
        if ("none".equals(normalizedStyle)) {
            return false;
        }
        String text = customMessage == null || customMessage.isBlank()
            ? DlcTextCompat.translatable("dlc_manager.message.reload_prompt").getString()
            : customMessage;
        String title = DlcTextCompat.translatable("dlc_manager.title").getString();
        if ("dialog".equals(normalizedStyle) && DlcClientBridge.isAvailable()) {
            return DlcClientBridge.showReloadDialog(text, () -> {
                MinecraftServer server = DlcWorldSync.currentServer();
                if (server != null) {
                    DlcWorldSync.syncDatapacks(server, true, source == null || source.isBlank() ? "dialog" : source);
                }
            });
        }
        if ("chat".equals(normalizedStyle)) {
            return sendChatPrompt(text);
        }
        if (DlcClientBridge.isAvailable()) {
            return DlcClientBridge.showToast(title, text);
        }
        return broadcastServerMessage(text);
    }

    public static boolean notify(String title, String message, String source) {
        ensureInitialized();
        String resolvedTitle = title == null || title.isBlank() ? DlcTextCompat.translatable("dlc_manager.title").getString() : title;
        String resolvedMessage = message == null ? "" : message;
        if (DlcClientBridge.isAvailable()) {
            return DlcClientBridge.showToast(resolvedTitle, resolvedMessage);
        }
        String combined = resolvedMessage.isBlank() ? resolvedTitle : "[" + resolvedTitle + "] " + resolvedMessage;
        return broadcastServerMessage(combined);
    }

    public static boolean openScreen(String page) {
        ensureInitialized();
        return DlcClientBridge.openScreen(page == null || page.isBlank() ? "manager" : page.trim());
    }

    private static boolean sendChatPrompt(String message) {
        if (DlcClientBridge.isAvailable() && DlcClientBridge.sendLocalChat(message)) {
            return true;
        }
        return broadcastServerMessage(message);
    }

    private static boolean broadcastServerMessage(String message) {
        MinecraftServer server = DlcWorldSync.currentServer();
        if (server == null || message == null || message.isBlank()) {
            return false;
        }
        return DlcWorldSync.broadcastSystemMessage(server, DlcTextCompat.literal(message), true);
    }

    private static List<DlcItem> scanItemsRaw() {
        Map<DlcType, List<DlcItem>> grouped = new DlcScanner().scan();
        List<DlcItem> all = new ArrayList<>();
        for (DlcType type : DlcType.values()) {
            List<DlcItem> group = grouped.get(type);
            if (group == null) {
                continue;
            }
            for (DlcItem item : group) {
                if (item == null) {
                    continue;
                }
                DlcRuntimeState.ensureBaseline(item.getId(), item.isEnabled());
                Boolean override = DlcRuntimeState.getOverride(item.getId());
                if (override != null) {
                    item.setEnabled(override);
                }
                all.add(item);
            }
        }
        return all;
    }

    private static List<DlcItem> scanItemsForControl() {
        List<DlcItem> all = scanItemsRaw();
        DlcRuntimeState.updateItemIndex(all);
        return all;
    }

    private static DlcItem findUniqueItem(List<DlcItem> items, String target) {
        if (items == null || target == null || target.isBlank()) {
            return null;
        }
        for (DlcItem item : items) {
            if (item != null && target.equals(item.getId())) {
                return item;
            }
        }
        DlcItem match = null;
        for (DlcItem item : items) {
            if (item != null && target.equals(item.getIdentifier())) {
                if (match != null) {
                    return null;
                }
                match = item;
            }
        }
        return match;
    }

    private static DlcPresetEntry resolvePresetEntry(String ref) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        String presetId = DlcPresetRuntimeState.findPresetId(ref);
        if (presetId != null) {
            return DlcPresetRuntimeState.getPresetById(presetId);
        }
        String lang = DlcPlatformServices.languageCode();
        for (DlcPresetEntry entry : DlcPresetRuntimeState.getPresets()) {
            if (entry == null) {
                continue;
            }
            String displayName = entry.resolveDisplayName(lang);
            if (displayName != null && displayName.equalsIgnoreCase(ref)) {
                return entry;
            }
        }
        return null;
    }

    private static List<DlcItemView> toItemViews(List<DlcItem> items) {
        List<DlcItemView> views = new ArrayList<>();
        if (items == null) {
            return views;
        }
        for (DlcItem item : items) {
            if (item != null) {
                views.add(toItemView(item));
            }
        }
        return views;
    }

    private static DlcItemView toItemView(DlcItem item) {
        String id = blank(item.getId());
        String identifier = blank(item.getIdentifier());
        Boolean baseline = DlcRuntimeState.getBaselineEnabled(id);
        boolean active = baseline != null ? baseline : item.isEnabled();
        boolean staged = hasPendingApplyChange(item);
        boolean baselineDiff = DlcRuntimeState.isBaselineDifferent(id, item.isEnabled());
        boolean pendingRestart = DlcRuntimeState.isPendingRestart(id)
            || ((staged || baselineDiff) && DlcApplier.requiresRestartOnToggle(item));
        boolean pendingReload = DlcRuntimeState.isPendingReload(id)
            || ((staged || baselineDiff) && !DlcApplier.requiresRestartOnToggle(item));
        boolean pending = staged || baselineDiff || pendingRestart || pendingReload;
        List<String> missingDeps = List.copyOf(DlcRuntimeState.collectMissingDependencyIdentifiers(item));
        List<String> dependents = new ArrayList<>();
        if (!identifier.isBlank()) {
            for (DlcItem dependent : DlcRuntimeState.getDependents(identifier)) {
                if (dependent != null && !blank(dependent.getIdentifier()).isBlank()) {
                    dependents.add(dependent.getIdentifier());
                }
            }
        }
        boolean blocked = DlcConfig.isPresetFuncOn() && DlcPresetRuntimeState.isDlcBlocked(identifier);
        return new DlcItemView(
            id,
            identifier,
            blank(item.getName()),
            resolveDisplayName(item),
            item.getType() == null ? "unknown" : item.getType().name().toLowerCase(Locale.ROOT),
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
            item.getSourcePath() == null ? "" : item.getSourcePath().toString(),
            blank(item.getAppliedTargetRaw()),
            item.getDisplayNames(),
            item.getTooltips()
        );
    }

    private static DlcPresetView toPresetView(DlcPresetEntry entry, String lang) {
        String id = blank(entry.getId());
        DlcPresetStatus status = DlcPresetRuntimeState.getPresetStatus(id);
        boolean enabled = DlcPresetRuntimeState.isPresetEnabled(id);
        boolean blocked = DlcPresetRuntimeState.isPresetBlocked(id);
        List<String> blockers = DlcPresetRuntimeState.getPresetBlockerNames(id, lang);
        List<String> enableIds = List.copyOf(DlcPresetRuntimeState.resolveEffectiveEnableIdentifiers(id));
        List<String> disableIds = List.copyOf(DlcPresetRuntimeState.resolveEffectiveConflictIdentifiers(id));
        return new DlcPresetView(
            id,
            blank(entry.resolveDisplayName(lang)),
            status.name().toLowerCase(Locale.ROOT),
            enabled,
            blocked,
            blockers,
            entry.isAlarm(),
            enableIds,
            disableIds,
            entry.getConflicts()
        );
    }

    private static DlcChangeView toChangeView(DlcItem item, boolean enabled, boolean linked) {
        return new DlcChangeView(
            blank(item.getId()),
            blank(item.getIdentifier()),
            resolveDisplayName(item),
            enabled,
            hasPendingApplyChange(item) || DlcRuntimeState.isBaselineDifferent(item.getId(), enabled),
            linked
        );
    }

    private static boolean hasPendingApplyChange(DlcItem item) {
        if (item == null || item.getId() == null || item.getId().isBlank()) {
            return false;
        }
        DlcStateConfig.DlcState state = DlcStateConfig.getState(item.getId());
        boolean appliedEnabled = state != null && state.enabled;
        return appliedEnabled != item.isEnabled();
    }

    private static void applyOverrideState(DlcItem item, boolean enabled) {
        if (item == null || item.getId() == null || item.getId().isBlank()) {
            return;
        }
        DlcStateConfig.DlcState state = DlcStateConfig.getState(item.getId());
        boolean appliedEnabled = state != null && state.enabled;
        if (appliedEnabled == enabled) {
            DlcRuntimeState.clearOverride(item.getId());
        } else {
            DlcRuntimeState.setOverride(item.getId(), enabled);
        }
    }

    private static boolean hasFailureMessage(DlcApplier.ApplyResult result) {
        if (result == null || result.messages() == null) {
            return false;
        }
        for (String message : result.messages()) {
            if (message != null && message.startsWith("Failed to ")) {
                return true;
            }
        }
        return false;
    }

    private static String joinFailureMessages(DlcApplier.ApplyResult result) {
        if (result == null || result.messages() == null) {
            return "";
        }
        List<String> failures = new ArrayList<>();
        for (String message : result.messages()) {
            if (message != null && message.startsWith("Failed to ")) {
                failures.add(message);
            }
        }
        return String.join("\n", failures);
    }

    private static DlcActionResult errorAction(
        String code,
        String message,
        boolean enabled,
        List<DlcConflictView> conflicts,
        List<String> missingDependencies,
        List<String> unknownTargets,
        List<String> ambiguousTargets
    ) {
        return new DlcActionResult(
            false,
            code,
            message,
            enabled,
            List.of(),
            List.of(),
            conflicts,
            missingDependencies,
            unknownTargets,
            ambiguousTargets,
            null
        );
    }

    private static DlcType parseDlcType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "mod", "mods" -> DlcType.MOD;
            case "resource_pack", "resourcepack", "resourcepacks", "resource" -> DlcType.RESOURCE_PACK;
            case "data_pack", "datapack", "datapacks", "data" -> DlcType.DATA_PACK;
            case "tacz_pack", "taczpack", "tacz" -> DlcType.TACZ_PACK;
            case "dlc_pack", "dlcpack", "dlc" -> DlcType.DLC_PACK;
            case "collection", "collections" -> DlcType.COLLECTION;
            case "unknown", "other" -> DlcType.UNKNOWN;
            default -> null;
        };
    }

    private static String resolveDisplayName(DlcItem item) {
        if (item == null) {
            return "";
        }
        Map<String, String> displayNames = item.getDisplayNames();
        if (displayNames != null && !displayNames.isEmpty()) {
            String lang = DlcPlatformServices.languageCode();
            if (lang != null && displayNames.containsKey(lang)) {
                String value = blank(displayNames.get(lang));
                if (!value.isBlank()) {
                    return value;
                }
            }
            String english = blank(displayNames.get("en_us"));
            if (!english.isBlank()) {
                return english;
            }
            for (String value : displayNames.values()) {
                if (value != null && !value.isBlank()) {
                    return value;
                }
            }
        }
        String name = blank(item.getName());
        return name.isBlank() ? blank(item.getIdentifier()) : name;
    }

    private static String blank(String value) {
        return value == null ? "" : value;
    }
}
