package com.cozooo.dlc_manager.core.control;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class DlcControlModels {
    private DlcControlModels() {
    }

    public static final class DlcItemView {
        private final String id;
        private final String identifier;
        private final String name;
        private final String displayName;
        private final String type;
        private final boolean enabled;
        private final boolean active;
        private final boolean pending;
        private final boolean pendingRestart;
        private final boolean pendingReload;
        private final boolean hidden;
        private final boolean configType;
        private final boolean alarm;
        private final boolean allowEnableByAll;
        private final boolean blocked;
        private final List<String> dependencies;
        private final List<String> conflicts;
        private final List<String> missingDependencies;
        private final List<String> dependents;
        private final String sourcePath;
        private final String target;
        private final Map<String, String> displayNames;
        private final Map<String, String> tooltips;

        public DlcItemView(
            String id,
            String identifier,
            String name,
            String displayName,
            String type,
            boolean enabled,
            boolean active,
            boolean pending,
            boolean pendingRestart,
            boolean pendingReload,
            boolean hidden,
            boolean configType,
            boolean alarm,
            boolean allowEnableByAll,
            boolean blocked,
            List<String> dependencies,
            List<String> conflicts,
            List<String> missingDependencies,
            List<String> dependents,
            String sourcePath,
            String target,
            Map<String, String> displayNames,
            Map<String, String> tooltips
        ) {
            this.id = nonNull(id);
            this.identifier = nonNull(identifier);
            this.name = nonNull(name);
            this.displayName = nonNull(displayName);
            this.type = nonNull(type);
            this.enabled = enabled;
            this.active = active;
            this.pending = pending;
            this.pendingRestart = pendingRestart;
            this.pendingReload = pendingReload;
            this.hidden = hidden;
            this.configType = configType;
            this.alarm = alarm;
            this.allowEnableByAll = allowEnableByAll;
            this.blocked = blocked;
            this.dependencies = immutableList(dependencies);
            this.conflicts = immutableList(conflicts);
            this.missingDependencies = immutableList(missingDependencies);
            this.dependents = immutableList(dependents);
            this.sourcePath = nonNull(sourcePath);
            this.target = nonNull(target);
            this.displayNames = immutableMap(displayNames);
            this.tooltips = immutableMap(tooltips);
        }

        public String getId() { return id; }
        public String getIdentifier() { return identifier; }
        public String getName() { return name; }
        public String getDisplayName() { return displayName; }
        public String getType() { return type; }
        public boolean isEnabled() { return enabled; }
        public boolean isActive() { return active; }
        public boolean isPending() { return pending; }
        public boolean isPendingRestart() { return pendingRestart; }
        public boolean isPendingReload() { return pendingReload; }
        public boolean isHidden() { return hidden; }
        public boolean isConfigType() { return configType; }
        public boolean isAlarm() { return alarm; }
        public boolean isAllowEnableByAll() { return allowEnableByAll; }
        public boolean isBlocked() { return blocked; }
        public List<String> getDependencies() { return dependencies; }
        public List<String> getConflicts() { return conflicts; }
        public List<String> getMissingDependencies() { return missingDependencies; }
        public List<String> getDependents() { return dependents; }
        public String getSourcePath() { return sourcePath; }
        public String getTarget() { return target; }
        public Map<String, String> getDisplayNames() { return displayNames; }
        public Map<String, String> getTooltips() { return tooltips; }
    }

    public static final class DlcPresetView {
        private final String id;
        private final String name;
        private final String status;
        private final boolean enabled;
        private final boolean blocked;
        private final List<String> blockers;
        private final boolean alarm;
        private final List<String> enableIdentifiers;
        private final List<String> disableIdentifiers;
        private final List<String> conflictPresets;

        public DlcPresetView(
            String id,
            String name,
            String status,
            boolean enabled,
            boolean blocked,
            List<String> blockers,
            boolean alarm,
            List<String> enableIdentifiers,
            List<String> disableIdentifiers,
            List<String> conflictPresets
        ) {
            this.id = nonNull(id);
            this.name = nonNull(name);
            this.status = nonNull(status);
            this.enabled = enabled;
            this.blocked = blocked;
            this.blockers = immutableList(blockers);
            this.alarm = alarm;
            this.enableIdentifiers = immutableList(enableIdentifiers);
            this.disableIdentifiers = immutableList(disableIdentifiers);
            this.conflictPresets = immutableList(conflictPresets);
        }

        public String getId() { return id; }
        public String getName() { return name; }
        public String getStatus() { return status; }
        public boolean isEnabled() { return enabled; }
        public boolean isBlocked() { return blocked; }
        public List<String> getBlockers() { return blockers; }
        public boolean isAlarm() { return alarm; }
        public List<String> getEnableIdentifiers() { return enableIdentifiers; }
        public List<String> getDisableIdentifiers() { return disableIdentifiers; }
        public List<String> getConflictPresets() { return conflictPresets; }
    }

    public static final class DlcVersionView {
        private final String base;
        private final String version;
        private final String dlc;
        private final String label;
        private final String modVersion;
        private final String mcVersion;
        private final String loader;

        public DlcVersionView(String base, String version, String dlc, String label, String modVersion, String mcVersion, String loader) {
            this.base = nonNull(base);
            this.version = nonNull(version);
            this.dlc = nonNull(dlc);
            this.label = nonNull(label);
            this.modVersion = nonNull(modVersion);
            this.mcVersion = nonNull(mcVersion);
            this.loader = nonNull(loader);
        }

        public String getBase() { return base; }
        public String getVersion() { return version; }
        public String getDlc() { return dlc; }
        public String getLabel() { return label; }
        public String getModVersion() { return modVersion; }
        public String getMcVersion() { return mcVersion; }
        public String getLoader() { return loader; }
    }

    public static final class DlcSummaryView {
        private final int total;
        private final int enabled;
        private final int disabled;
        private final int pending;
        private final int pendingRestart;
        private final int pendingReload;
        private final boolean requiresRestart;
        private final Map<String, Integer> countsByType;
        private final boolean dedicatedServer;
        private final boolean client;
        private final boolean hasKubeJs;
        private final boolean hasTacz;

        public DlcSummaryView(
            int total,
            int enabled,
            int disabled,
            int pending,
            int pendingRestart,
            int pendingReload,
            boolean requiresRestart,
            Map<String, Integer> countsByType,
            boolean dedicatedServer,
            boolean client,
            boolean hasKubeJs,
            boolean hasTacz
        ) {
            this.total = total;
            this.enabled = enabled;
            this.disabled = disabled;
            this.pending = pending;
            this.pendingRestart = pendingRestart;
            this.pendingReload = pendingReload;
            this.requiresRestart = requiresRestart;
            this.countsByType = countsByType == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(countsByType));
            this.dedicatedServer = dedicatedServer;
            this.client = client;
            this.hasKubeJs = hasKubeJs;
            this.hasTacz = hasTacz;
        }

        public int getTotal() { return total; }
        public int getEnabled() { return enabled; }
        public int getDisabled() { return disabled; }
        public int getPending() { return pending; }
        public int getPendingRestart() { return pendingRestart; }
        public int getPendingReload() { return pendingReload; }
        public boolean isRequiresRestart() { return requiresRestart; }
        public Map<String, Integer> getCountsByType() { return countsByType; }
        public boolean isDedicatedServer() { return dedicatedServer; }
        public boolean isClient() { return client; }
        public boolean isHasKubeJs() { return hasKubeJs; }
        public boolean hasKubeJs() { return hasKubeJs; }
        public boolean isHasTacz() { return hasTacz; }
        public boolean hasTacz() { return hasTacz; }
    }

    public static final class DlcConfigView {
        private final String dlcRoot;
        private final List<String> dlcRoots;
        private final boolean presetEnabled;
        private final boolean packEnabled;
        private final boolean noticeEnabled;
        private final boolean updateEnabled;
        private final boolean apiEnabled;
        private final boolean serverSupportEnabled;

        public DlcConfigView(
            String dlcRoot,
            List<String> dlcRoots,
            boolean presetEnabled,
            boolean packEnabled,
            boolean noticeEnabled,
            boolean updateEnabled,
            boolean apiEnabled,
            boolean serverSupportEnabled
        ) {
            this.dlcRoot = nonNull(dlcRoot);
            this.dlcRoots = immutableList(dlcRoots);
            this.presetEnabled = presetEnabled;
            this.packEnabled = packEnabled;
            this.noticeEnabled = noticeEnabled;
            this.updateEnabled = updateEnabled;
            this.apiEnabled = apiEnabled;
            this.serverSupportEnabled = serverSupportEnabled;
        }

        public String getDlcRoot() { return dlcRoot; }
        public List<String> getDlcRoots() { return dlcRoots; }
        public boolean isPresetEnabled() { return presetEnabled; }
        public boolean isPackEnabled() { return packEnabled; }
        public boolean isNoticeEnabled() { return noticeEnabled; }
        public boolean isUpdateEnabled() { return updateEnabled; }
        public boolean isApiEnabled() { return apiEnabled; }
        public boolean isServerSupportEnabled() { return serverSupportEnabled; }
    }

    public static final class DlcConflictView {
        private final String leftId;
        private final String leftIdentifier;
        private final String leftName;
        private final String rightId;
        private final String rightIdentifier;
        private final String rightName;

        public DlcConflictView(String leftId, String leftIdentifier, String leftName, String rightId, String rightIdentifier, String rightName) {
            this.leftId = nonNull(leftId);
            this.leftIdentifier = nonNull(leftIdentifier);
            this.leftName = nonNull(leftName);
            this.rightId = nonNull(rightId);
            this.rightIdentifier = nonNull(rightIdentifier);
            this.rightName = nonNull(rightName);
        }

        public String getLeftId() { return leftId; }
        public String getLeftIdentifier() { return leftIdentifier; }
        public String getLeftName() { return leftName; }
        public String getRightId() { return rightId; }
        public String getRightIdentifier() { return rightIdentifier; }
        public String getRightName() { return rightName; }
    }

    public static final class DlcChangeView {
        private final String id;
        private final String identifier;
        private final String name;
        private final boolean enabled;
        private final boolean pending;
        private final boolean linked;

        public DlcChangeView(String id, String identifier, String name, boolean enabled, boolean pending, boolean linked) {
            this.id = nonNull(id);
            this.identifier = nonNull(identifier);
            this.name = nonNull(name);
            this.enabled = enabled;
            this.pending = pending;
            this.linked = linked;
        }

        public String getId() { return id; }
        public String getIdentifier() { return identifier; }
        public String getName() { return name; }
        public boolean isEnabled() { return enabled; }
        public boolean isPending() { return pending; }
        public boolean isLinked() { return linked; }
    }

    public static final class DlcApplyOptions {
        private final String mode;
        private final String prompt;
        private final boolean autoReload;
        private final boolean includeDependencies;
        private final boolean force;
        private final String message;
        private final String source;

        public DlcApplyOptions(
            String mode,
            String prompt,
            boolean autoReload,
            boolean includeDependencies,
            boolean force,
            String message,
            String source
        ) {
            this.mode = normalizeMode(mode);
            this.prompt = normalizePrompt(prompt);
            this.autoReload = autoReload;
            this.includeDependencies = includeDependencies;
            this.force = force;
            this.message = nonNull(message);
            this.source = source == null || source.isBlank() ? "api" : source.trim();
        }

        public static DlcApplyOptions defaults(String source) {
            return new DlcApplyOptions("auto", "auto", true, true, false, "", source);
        }

        public static DlcApplyOptions fromMap(Map<?, ?> map, String defaultSource) {
            DlcApplyOptions base = defaults(defaultSource);
            if (map == null || map.isEmpty()) {
                return base;
            }
            String mode = readString(map, "mode", base.mode);
            String prompt = readString(map, "prompt", base.prompt);
            boolean autoReload = readBoolean(map, "autoReload", readBoolean(map, "reload", base.autoReload));
            boolean includeDeps = readBoolean(map, "includeDependencies", readBoolean(map, "dependencies", base.includeDependencies));
            boolean force = readBoolean(map, "force", base.force);
            String message = readString(map, "message", base.message);
            String source = readString(map, "source", base.source);
            return new DlcApplyOptions(mode, prompt, autoReload, includeDeps, force, message, source);
        }

        public DlcApplyOptions withMode(String mode) {
            return new DlcApplyOptions(mode, prompt, autoReload, includeDependencies, force, message, source);
        }

        public DlcApplyOptions withPrompt(String prompt) {
            return new DlcApplyOptions(mode, prompt, autoReload, includeDependencies, force, message, source);
        }

        public DlcApplyOptions withAutoReload(boolean autoReload) {
            return new DlcApplyOptions(mode, prompt, autoReload, includeDependencies, force, message, source);
        }

        public DlcApplyOptions withIncludeDependencies(boolean includeDependencies) {
            return new DlcApplyOptions(mode, prompt, autoReload, includeDependencies, force, message, source);
        }

        public DlcApplyOptions withForce(boolean force) {
            return new DlcApplyOptions(mode, prompt, autoReload, includeDependencies, force, message, source);
        }

        public DlcApplyOptions withMessage(String message) {
            return new DlcApplyOptions(mode, prompt, autoReload, includeDependencies, force, message, source);
        }

        public DlcApplyOptions withSource(String source) {
            return new DlcApplyOptions(mode, prompt, autoReload, includeDependencies, force, message, source);
        }

        public String getMode() { return mode; }
        public String getPrompt() { return prompt; }
        public boolean isAutoReload() { return autoReload; }
        public boolean isIncludeDependencies() { return includeDependencies; }
        public boolean isForce() { return force; }
        public String getMessage() { return message; }
        public String getSource() { return source; }

        public static String normalizeMode(String raw) {
            if (raw == null || raw.isBlank()) {
                return "auto";
            }
            String value = raw.trim().toLowerCase(Locale.ROOT);
            if ("reload".equals(value) || "restart".equals(value) || "auto".equals(value)) {
                return value;
            }
            return value;
        }

        public static String normalizePrompt(String raw) {
            if (raw == null || raw.isBlank()) {
                return "auto";
            }
            String value = raw.trim().toLowerCase(Locale.ROOT);
            if ("auto".equals(value) || "toast".equals(value) || "chat".equals(value) || "dialog".equals(value) || "none".equals(value)) {
                return value;
            }
            return value;
        }

        private static String readString(Map<?, ?> map, String key, String fallback) {
            if (!map.containsKey(key) || map.get(key) == null) {
                return fallback;
            }
            return String.valueOf(map.get(key));
        }

        private static boolean readBoolean(Map<?, ?> map, String key, boolean fallback) {
            if (!map.containsKey(key) || map.get(key) == null) {
                return fallback;
            }
            Object raw = map.get(key);
            if (raw instanceof Boolean b) {
                return b;
            }
            String s = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
            if ("true".equals(s) || "1".equals(s) || "yes".equals(s)) {
                return true;
            }
            if ("false".equals(s) || "0".equals(s) || "no".equals(s)) {
                return false;
            }
            return fallback;
        }
    }

    public static final class DlcApplyReport {
        private final boolean ok;
        private final String code;
        private final String message;
        private final String mode;
        private final int changedCount;
        private final List<DlcChangeView> appliedChanges;
        private final boolean requiresRestart;
        private final boolean requiresReload;
        private final boolean hotReloaded;
        private final boolean helperScheduled;
        private final boolean prompted;
        private final String promptStyle;
        private final List<String> messages;

        public DlcApplyReport(
            boolean ok,
            String code,
            String message,
            String mode,
            int changedCount,
            List<DlcChangeView> appliedChanges,
            boolean requiresRestart,
            boolean requiresReload,
            boolean hotReloaded,
            boolean helperScheduled,
            boolean prompted,
            String promptStyle,
            List<String> messages
        ) {
            this.ok = ok;
            this.code = nonNull(code);
            this.message = nonNull(message);
            this.mode = nonNull(mode);
            this.changedCount = changedCount;
            this.appliedChanges = immutableList(appliedChanges);
            this.requiresRestart = requiresRestart;
            this.requiresReload = requiresReload;
            this.hotReloaded = hotReloaded;
            this.helperScheduled = helperScheduled;
            this.prompted = prompted;
            this.promptStyle = nonNull(promptStyle);
            this.messages = immutableList(messages);
        }

        public boolean isOk() { return ok; }
        public String getCode() { return code; }
        public String getMessage() { return message; }
        public String getMode() { return mode; }
        public int getChangedCount() { return changedCount; }
        public List<DlcChangeView> getAppliedChanges() { return appliedChanges; }
        public boolean isRequiresRestart() { return requiresRestart; }
        public boolean isRequiresReload() { return requiresReload; }
        public boolean isHotReloaded() { return hotReloaded; }
        public boolean isHelperScheduled() { return helperScheduled; }
        public boolean isPrompted() { return prompted; }
        public String getPromptStyle() { return promptStyle; }
        public List<String> getMessages() { return messages; }
    }

    public static final class DlcActionResult {
        private final boolean ok;
        private final String code;
        private final String message;
        private final boolean enabled;
        private final List<DlcChangeView> changes;
        private final List<DlcChangeView> linkedChanges;
        private final List<DlcConflictView> conflicts;
        private final List<String> missingDependencies;
        private final List<String> unknownTargets;
        private final List<String> ambiguousTargets;
        private final DlcApplyReport applyReport;

        public DlcActionResult(
            boolean ok,
            String code,
            String message,
            boolean enabled,
            List<DlcChangeView> changes,
            List<DlcChangeView> linkedChanges,
            List<DlcConflictView> conflicts,
            List<String> missingDependencies,
            List<String> unknownTargets,
            List<String> ambiguousTargets,
            DlcApplyReport applyReport
        ) {
            this.ok = ok;
            this.code = nonNull(code);
            this.message = nonNull(message);
            this.enabled = enabled;
            this.changes = immutableList(changes);
            this.linkedChanges = immutableList(linkedChanges);
            this.conflicts = immutableList(conflicts);
            this.missingDependencies = immutableList(missingDependencies);
            this.unknownTargets = immutableList(unknownTargets);
            this.ambiguousTargets = immutableList(ambiguousTargets);
            this.applyReport = applyReport;
        }

        public DlcActionResult withApplyReport(DlcApplyReport report) {
            if (report == null) {
                return this;
            }
            boolean mergedOk = ok && report.isOk();
            String mergedCode = mergedOk ? code : report.getCode();
            String mergedMsg = mergedOk ? message : report.getMessage();
            return new DlcActionResult(
                mergedOk,
                mergedCode,
                mergedMsg,
                enabled,
                changes,
                linkedChanges,
                conflicts,
                missingDependencies,
                unknownTargets,
                ambiguousTargets,
                report
            );
        }

        public boolean isOk() { return ok; }
        public String getCode() { return code; }
        public String getMessage() { return message; }
        public boolean isEnabled() { return enabled; }
        public List<DlcChangeView> getChanges() { return changes; }
        public List<DlcChangeView> getLinkedChanges() { return linkedChanges; }
        public List<DlcConflictView> getConflicts() { return conflicts; }
        public List<String> getMissingDependencies() { return missingDependencies; }
        public List<String> getUnknownTargets() { return unknownTargets; }
        public List<String> getAmbiguousTargets() { return ambiguousTargets; }
        public DlcApplyReport getApplyReport() { return applyReport; }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }

    private static <T> List<T> immutableList(List<T> values) {
        return values == null ? List.of() : List.copyOf(values);
    }

    private static Map<String, String> immutableMap(Map<String, String> values) {
        return values == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }
}
