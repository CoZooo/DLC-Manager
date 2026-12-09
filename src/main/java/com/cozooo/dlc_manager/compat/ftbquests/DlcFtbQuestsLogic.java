package com.cozooo.dlc_manager.compat.ftbquests;

import com.cozooo.dlc_manager.client.preset.DlcPresetEntry;
import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState;
import com.cozooo.dlc_manager.core.control.DlcClientBridge;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcActionResult;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyOptions;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcApplyReport;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcPresetView;
import com.cozooo.dlc_manager.core.control.DlcControlService;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class DlcFtbQuestsLogic {
    public static final String SOURCE = "ftbquests";
    private static final ConcurrentHashMap<UUID, ClientDlcSnapshot> PLAYER_SNAPSHOTS = new ConcurrentHashMap<>();

    private DlcFtbQuestsLogic() {
    }

    public enum TargetType {
        DLC("dlc"),
        PRESET("preset");

        private final String id;

        TargetType(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }

        public static TargetType fromId(String raw) {
            if (raw != null && PRESET.id.equalsIgnoreCase(raw.trim())) {
                return PRESET;
            }
            return DLC;
        }
    }

    public enum ExpectedState {
        ACTIVE("active"),
        ENABLED("enabled"),
        DISABLED("disabled");

        private final String id;

        ExpectedState(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }

        public static ExpectedState fromId(String raw) {
            if (raw == null || raw.isBlank()) {
                return ACTIVE;
            }
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (ExpectedState value : values()) {
                if (value.id.equals(normalized)) {
                    return value;
                }
            }
            return ACTIVE;
        }
    }

    public enum StatusScope {
        AUTO("auto"),
        CLIENT("client"),
        SERVER("server");

        private final String id;

        StatusScope(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }

        public static StatusScope fromId(String raw) {
            if (raw == null || raw.isBlank()) {
                return AUTO;
            }
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (StatusScope value : values()) {
                if (value.id.equals(normalized)) {
                    return value;
                }
            }
            return AUTO;
        }
    }

    public enum RewardAction {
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

        private final String id;

        RewardAction(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }

        public static RewardAction fromId(String raw) {
            if (raw == null || raw.isBlank()) {
                return ENABLE;
            }
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (RewardAction value : values()) {
                if (value.id.equals(normalized)) {
                    return value;
                }
            }
            return ENABLE;
        }
    }

    public enum ApplyModeOption {
        AUTO("auto"),
        RELOAD("reload"),
        RESTART("restart");

        private final String id;

        ApplyModeOption(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }

        public static ApplyModeOption fromId(String raw) {
            if (raw == null || raw.isBlank()) {
                return AUTO;
            }
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (ApplyModeOption value : values()) {
                if (value.id.equals(normalized)) {
                    return value;
                }
            }
            return AUTO;
        }
    }

    public enum PromptStyleOption {
        AUTO("auto"),
        DIALOG("dialog"),
        TOAST("toast"),
        CHAT("chat"),
        NONE("none");

        private final String id;

        PromptStyleOption(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }

        public static PromptStyleOption fromId(String raw) {
            if (raw == null || raw.isBlank()) {
                return AUTO;
            }
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (PromptStyleOption value : values()) {
                if (value.id.equals(normalized)) {
                    return value;
                }
            }
            return AUTO;
        }
    }

    public enum RewardScope {
        CLIENT("client"),
        SERVER("server"),
        BOTH("both");

        private final String id;

        RewardScope(String id) {
            this.id = id;
        }

        public String getId() {
            return id;
        }

        public static RewardScope fromId(String raw) {
            if (raw == null || raw.isBlank()) {
                return CLIENT;
            }
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (RewardScope value : values()) {
                if (value.id.equals(normalized)) {
                    return value;
                }
            }
            return CLIENT;
        }
    }

    public static final class ClientDlcSnapshot {
        private final Set<String> knownIds;
        private final Set<String> knownIdentifiers;
        private final Map<String, String> identifierToId;
        private final Set<String> enabledIds;
        private final Set<String> activeIds;
        private final Set<String> knownPresetIds;
        private final Map<String, String> presetAliasToId;
        private final Set<String> enabledPresetIds;
        private final Set<String> activePresetIds;

        public ClientDlcSnapshot(
            Set<String> knownIds,
            Set<String> knownIdentifiers,
            Map<String, String> identifierToId,
            Set<String> enabledIds,
            Set<String> activeIds,
            Set<String> knownPresetIds,
            Map<String, String> presetAliasToId,
            Set<String> enabledPresetIds,
            Set<String> activePresetIds
        ) {
            this.knownIds = immutableSet(knownIds);
            this.knownIdentifiers = immutableSet(knownIdentifiers);
            this.identifierToId = immutableMap(identifierToId);
            this.enabledIds = immutableSet(enabledIds);
            this.activeIds = immutableSet(activeIds);
            this.knownPresetIds = immutableSet(knownPresetIds);
            this.presetAliasToId = immutableMap(presetAliasToId);
            this.enabledPresetIds = immutableSet(enabledPresetIds);
            this.activePresetIds = immutableSet(activePresetIds);
        }

        public Set<String> getKnownIds() {
            return knownIds;
        }

        public Set<String> getKnownIdentifiers() {
            return knownIdentifiers;
        }

        public Map<String, String> getIdentifierToId() {
            return identifierToId;
        }

        public Set<String> getEnabledIds() {
            return enabledIds;
        }

        public Set<String> getActiveIds() {
            return activeIds;
        }

        public Set<String> getKnownPresetIds() {
            return knownPresetIds;
        }

        public Map<String, String> getPresetAliasToId() {
            return presetAliasToId;
        }

        public Set<String> getEnabledPresetIds() {
            return enabledPresetIds;
        }

        public Set<String> getActivePresetIds() {
            return activePresetIds;
        }

        public boolean containsDlc(String target) {
            return resolveDlcId(target) != null;
        }

        public String resolveDlcId(String target) {
            if (target == null || target.isBlank()) {
                return null;
            }
            String trimmed = target.trim();
            if (knownIds.contains(trimmed)) {
                return trimmed;
            }
            return identifierToId.get(trimmed);
        }

        public boolean containsPreset(String target) {
            return resolvePresetId(target) != null;
        }

        public String resolvePresetId(String target) {
            if (target == null || target.isBlank()) {
                return null;
            }
            String trimmed = target.trim();
            if (knownPresetIds.contains(trimmed)) {
                return trimmed;
            }
            return presetAliasToId.get(trimmed.toLowerCase(Locale.ROOT));
        }

        public boolean matches(TargetType targetType, String target, ExpectedState expectedState) {
            if (target == null || target.isBlank()) {
                return false;
            }
            TargetType resolvedType = targetType == null ? TargetType.DLC : targetType;
            ExpectedState resolvedState = expectedState == null ? ExpectedState.ACTIVE : expectedState;
            if (resolvedType == TargetType.PRESET) {
                String presetId = resolvePresetId(target);
                if (presetId == null) {
                    return false;
                }
                return switch (resolvedState) {
                    case ACTIVE -> activePresetIds.contains(presetId);
                    case ENABLED -> enabledPresetIds.contains(presetId);
                    case DISABLED -> !enabledPresetIds.contains(presetId);
                };
            }
            String dlcId = resolveDlcId(target);
            if (dlcId == null) {
                return false;
            }
            return switch (resolvedState) {
                case ACTIVE -> activeIds.contains(dlcId);
                case ENABLED -> enabledIds.contains(dlcId);
                case DISABLED -> !enabledIds.contains(dlcId);
            };
        }
    }

    public static final class RewardRequest {
        private final RewardAction action;
        private final List<String> targets;
        private final ApplyModeOption mode;
        private final PromptStyleOption prompt;
        private final boolean autoReload;
        private final boolean includeDependencies;
        private final String message;

        public RewardRequest(
            RewardAction action,
            List<String> targets,
            ApplyModeOption mode,
            PromptStyleOption prompt,
            boolean autoReload,
            boolean includeDependencies,
            String message
        ) {
            this.action = action == null ? RewardAction.ENABLE : action;
            this.targets = normalizeTargets(targets);
            this.mode = mode == null ? ApplyModeOption.AUTO : mode;
            this.prompt = prompt == null ? PromptStyleOption.AUTO : prompt;
            this.autoReload = autoReload;
            this.includeDependencies = includeDependencies;
            this.message = message == null ? "" : message;
        }

        public RewardAction getAction() {
            return action;
        }

        public List<String> getTargets() {
            return targets;
        }

        public ApplyModeOption getMode() {
            return mode;
        }

        public PromptStyleOption getPrompt() {
            return prompt;
        }

        public boolean isAutoReload() {
            return autoReload;
        }

        public boolean isIncludeDependencies() {
            return includeDependencies;
        }

        public String getMessage() {
            return message;
        }
    }

    public static final class RewardExecutionResult {
        private final boolean ok;
        private final String code;
        private final String message;

        public RewardExecutionResult(boolean ok, String code, String message) {
            this.ok = ok;
            this.code = code == null ? "" : code;
            this.message = message == null ? "" : message;
        }

        public boolean isOk() {
            return ok;
        }

        public String getCode() {
            return code;
        }

        public String getMessage() {
            return message;
        }
    }

    public static void updateSnapshot(UUID playerId, ClientDlcSnapshot snapshot) {
        if (playerId == null) {
            return;
        }
        if (snapshot == null) {
            PLAYER_SNAPSHOTS.remove(playerId);
        } else {
            PLAYER_SNAPSHOTS.put(playerId, snapshot);
        }
    }

    public static ClientDlcSnapshot getSnapshot(UUID playerId) {
        return playerId == null ? null : PLAYER_SNAPSHOTS.get(playerId);
    }

    public static void removeSnapshot(UUID playerId) {
        if (playerId != null) {
            PLAYER_SNAPSHOTS.remove(playerId);
        }
    }

    public static void clearSnapshots() {
        PLAYER_SNAPSHOTS.clear();
    }

    public static ClientDlcSnapshot captureLocalSnapshot() {
        List<DlcItemView> items = DlcControlService.list();
        Map<String, Integer> identifierCounts = new LinkedHashMap<>();
        Map<String, Boolean> activeEnabledByIdentifier = new LinkedHashMap<>();
        for (DlcItemView item : items) {
            if (item == null) {
                continue;
            }
            String identifier = item.getIdentifier();
            if (identifier != null && !identifier.isBlank()) {
                identifierCounts.put(identifier, identifierCounts.getOrDefault(identifier, 0) + 1);
                boolean itemReady = item.isEnabled() && item.isActive();
                activeEnabledByIdentifier.merge(identifier, itemReady, Boolean::logicalAnd);
            }
        }

        Set<String> knownIds = new LinkedHashSet<>();
        Set<String> knownIdentifiers = new LinkedHashSet<>();
        Map<String, String> identifierToId = new LinkedHashMap<>();
        Set<String> enabledIds = new LinkedHashSet<>();
        Set<String> activeIds = new LinkedHashSet<>();
        for (DlcItemView item : items) {
            if (item == null || item.getId().isBlank()) {
                continue;
            }
            String id = item.getId();
            knownIds.add(id);
            if (item.isEnabled()) {
                enabledIds.add(id);
            }
            if (item.isActive()) {
                activeIds.add(id);
            }
            String identifier = item.getIdentifier();
            if (!identifier.isBlank() && identifierCounts.getOrDefault(identifier, 0) == 1) {
                knownIdentifiers.add(identifier);
                identifierToId.put(identifier, id);
            }
        }

        List<DlcPresetView> presets = DlcControlService.listPresets();
        Set<String> knownPresetIds = new LinkedHashSet<>();
        Map<String, String> presetAliasToId = new LinkedHashMap<>();
        Set<String> enabledPresetIds = new LinkedHashSet<>();
        Set<String> activePresetIds = new LinkedHashSet<>();

        for (DlcPresetView preset : presets) {
            if (preset == null || preset.getId().isBlank()) {
                continue;
            }
            String presetId = preset.getId();
            knownPresetIds.add(presetId);
            putAliasIfPresent(presetAliasToId, presetId, presetId);
            if (preset.isEnabled()) {
                enabledPresetIds.add(presetId);
                if ("on".equalsIgnoreCase(preset.getStatus())) {
                    boolean allActive = true;
                    for (String enableRef : preset.getEnableIdentifiers()) {
                        if (enableRef == null || enableRef.isBlank()) {
                            continue;
                        }
                        if (!Boolean.TRUE.equals(activeEnabledByIdentifier.get(enableRef))) {
                            allActive = false;
                            break;
                        }
                    }
                    if (allActive) {
                        activePresetIds.add(presetId);
                    }
                }
            }
        }

        for (DlcPresetView preset : presets) {
            if (preset == null || preset.getId().isBlank()) {
                continue;
            }
            String presetId = preset.getId();
            putAliasIfPresent(presetAliasToId, preset.getName(), presetId);
            DlcPresetEntry rawEntry = DlcPresetRuntimeState.getPresetById(presetId);
            if (rawEntry != null) {
                putAliasIfPresent(presetAliasToId, rawEntry.getFileName(), presetId);
                if (rawEntry.getFileName() != null && !rawEntry.getFileName().isBlank()) {
                    putAliasIfPresent(presetAliasToId, rawEntry.getFileName() + ".dc", presetId);
                }
                for (String localized : rawEntry.getDisplayNames().values()) {
                    putAliasIfPresent(presetAliasToId, localized, presetId);
                }
            }
        }

        return new ClientDlcSnapshot(
            knownIds,
            knownIdentifiers,
            identifierToId,
            enabledIds,
            activeIds,
            knownPresetIds,
            presetAliasToId,
            enabledPresetIds,
            activePresetIds
        );
    }

    public static boolean evaluateLocalStatus(TargetType targetType, String target, ExpectedState expectedState) {
        if (target == null || target.isBlank()) {
            return false;
        }
        return captureLocalSnapshot().matches(targetType, target, expectedState);
    }

    public static boolean evaluatePlayerStatus(
        TargetType targetType,
        String target,
        ExpectedState expectedState,
        StatusScope scope,
        UUID playerId,
        boolean isLocalClientPlayer
    ) {
        if (target == null || target.isBlank()) {
            return false;
        }
        if (isLocalClientPlayer) {
            return evaluateLocalStatus(targetType, target, expectedState);
        }
        TargetType resolvedType = targetType == null ? TargetType.DLC : targetType;
        StatusScope resolvedScope = scope == null ? StatusScope.AUTO : scope;
        if (resolvedScope == StatusScope.SERVER) {
            return evaluateLocalStatus(resolvedType, target, expectedState);
        }
        ClientDlcSnapshot snapshot = getSnapshot(playerId);
        if (resolvedScope == StatusScope.CLIENT) {
            return snapshot != null && snapshot.matches(resolvedType, target, expectedState);
        }
        if (snapshot != null) {
            boolean inSnapshot = resolvedType == TargetType.PRESET
                ? snapshot.containsPreset(target)
                : snapshot.containsDlc(target);
            if (inSnapshot) {
                return snapshot.matches(resolvedType, target, expectedState);
            }
        }
        return evaluateLocalStatus(resolvedType, target, expectedState);
    }

    public static boolean isLocalClientPlayer(UUID playerUuid, boolean dedicatedServer) {
        if (dedicatedServer || playerUuid == null || !DlcClientBridge.isAvailable()) {
            return false;
        }
        String localUuid = normalizeUuid(DlcPlatformServices.playerUuid());
        if (localUuid.isEmpty()) {
            return false;
        }
        return localUuid.equals(normalizeUuid(playerUuid.toString()));
    }

    public static RewardExecutionResult executeRewardLocally(RewardRequest request) {
        RewardRequest safeRequest = request == null
            ? new RewardRequest(RewardAction.ENABLE, List.of(), ApplyModeOption.AUTO, PromptStyleOption.AUTO, true, true, "")
            : request;
        List<String> targets = safeRequest.getTargets();
        DlcApplyOptions options = new DlcApplyOptions(
            safeRequest.getMode().getId(),
            safeRequest.getPrompt().getId(),
            safeRequest.isAutoReload(),
            safeRequest.isIncludeDependencies(),
            false,
            safeRequest.getMessage(),
            SOURCE
        );

        return switch (safeRequest.getAction()) {
            case ENABLE -> fromActionResult(DlcControlService.setEnabledNow(targets, true, options));
            case DISABLE -> fromActionResult(DlcControlService.setEnabledNow(targets, false, options));
            case TOGGLE -> executeToggleTargets(targets, options);
            case ENABLE_PRESET -> executePresetTargets(targets, true, false, options);
            case DISABLE_PRESET -> executePresetTargets(targets, false, false, options);
            case TOGGLE_PRESET -> executePresetTargets(targets, true, true, options);
            case RELOAD -> {
                String kind = targets.isEmpty() ? "all" : targets.get(0);
                boolean ok = DlcControlService.reloadResources(kind, SOURCE);
                yield ok
                    ? new RewardExecutionResult(true, "ok", "")
                    : new RewardExecutionResult(false, "reload_unavailable", "No active target available to reload: " + kind);
            }
            case PROMPT_RESTART -> {
                boolean ok = DlcControlService.promptRestart(safeRequest.getPrompt().getId(), safeRequest.getMessage(), SOURCE);
                yield ok
                    ? new RewardExecutionResult(true, "ok", "")
                    : new RewardExecutionResult(false, "prompt_unavailable", "Restart prompt was skipped or unavailable.");
            }
            case PROMPT_RELOAD -> {
                boolean ok = DlcControlService.promptReload(safeRequest.getPrompt().getId(), safeRequest.getMessage(), SOURCE);
                yield ok
                    ? new RewardExecutionResult(true, "ok", "")
                    : new RewardExecutionResult(false, "prompt_unavailable", "Reload prompt was skipped or unavailable.");
            }
            case OPEN_UI -> {
                String page = targets.isEmpty() ? "manager" : targets.get(0);
                boolean ok = DlcControlService.openScreen(page);
                yield ok
                    ? new RewardExecutionResult(true, "ok", "")
                    : new RewardExecutionResult(false, "client_unavailable", "DLC Manager client UI is unavailable.");
            }
        };
    }

    public static List<String> normalizeTargets(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> normalized = new ArrayList<>();
        for (String value : raw) {
            if (value != null) {
                String trimmed = value.trim();
                if (!trimmed.isEmpty()) {
                    normalized.add(trimmed);
                }
            }
        }
        return List.copyOf(normalized);
    }

    public static String resolveUiPageForTask(TargetType targetType) {
        return targetType == TargetType.PRESET ? "presets" : "manager";
    }

    public static boolean shouldOpenUiOnTaskClick(
        TargetType targetType,
        String target,
        ExpectedState expectedState,
        StatusScope scope,
        boolean openUiOnClick,
        boolean hasLocalServer
    ) {
        if (!openUiOnClick) {
            return false;
        }
        StatusScope resolvedScope = scope == null ? StatusScope.AUTO : scope;
        if (resolvedScope == StatusScope.SERVER && !hasLocalServer) {
            return false;
        }
        return !evaluateLocalStatus(targetType, target, expectedState);
    }

    private static RewardExecutionResult executeToggleTargets(List<String> targets, DlcApplyOptions options) {
        if (targets.isEmpty()) {
            return new RewardExecutionResult(false, "targets_empty", "No DLC id or identifier was provided.");
        }
        for (String target : targets) {
            DlcActionResult step = DlcControlService.toggle(target, options);
            if (!step.isOk()) {
                return fromActionResult(step);
            }
        }
        return fromApplyReport(DlcControlService.apply(options));
    }

    private static RewardExecutionResult executePresetTargets(
        List<String> targets,
        boolean enabled,
        boolean toggle,
        DlcApplyOptions options
    ) {
        if (targets.isEmpty()) {
            return new RewardExecutionResult(false, "targets_empty", "No preset id or name was provided.");
        }
        for (String target : targets) {
            DlcActionResult step = toggle
                ? DlcControlService.togglePreset(target, SOURCE)
                : DlcControlService.setPresetEnabled(target, enabled, SOURCE);
            if (!step.isOk()) {
                return fromActionResult(step);
            }
        }
        return fromApplyReport(DlcControlService.apply(options));
    }

    private static RewardExecutionResult fromActionResult(DlcActionResult result) {
        if (result == null) {
            return new RewardExecutionResult(false, "unknown_error", "DLC control action failed.");
        }
        return new RewardExecutionResult(result.isOk(), result.getCode(), result.getMessage());
    }

    private static RewardExecutionResult fromApplyReport(DlcApplyReport report) {
        if (report == null) {
            return new RewardExecutionResult(false, "apply_failed", "Failed to apply DLC changes.");
        }
        return new RewardExecutionResult(report.isOk(), report.getCode(), report.getMessage());
    }

    private static void putAliasIfPresent(Map<String, String> targetMap, String alias, String presetId) {
        if (alias == null || alias.isBlank() || presetId == null || presetId.isBlank()) {
            return;
        }
        targetMap.putIfAbsent(alias.trim().toLowerCase(Locale.ROOT), presetId);
    }

    private static String normalizeUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.replace("-", "").trim().toLowerCase(Locale.ROOT);
    }

    private static Set<String> immutableSet(Set<String> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(values));
    }

    private static Map<String, String> immutableMap(Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return Map.of();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }
}
