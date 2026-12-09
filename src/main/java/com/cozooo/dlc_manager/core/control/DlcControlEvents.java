package com.cozooo.dlc_manager.core.control;

import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView;
import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;

public final class DlcControlEvents {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private DlcControlEvents() {
    }

    public static void register(Listener listener) {
        if (listener != null) {
            LISTENERS.addIfAbsent(listener);
        }
    }

    public static void unregister(Listener listener) {
        if (listener != null) {
            LISTENERS.remove(listener);
        }
    }

    public static void clear() {
        LISTENERS.clear();
    }

    public static BeforeStateChangeEvent fireBeforeStateChange(
        boolean enabled,
        List<String> targets,
        List<DlcItemView> items,
        List<DlcItemView> linkedItems,
        String source
    ) {
        BeforeStateChangeEvent event = new BeforeStateChangeEvent(enabled, targets, items, linkedItems, source);
        for (Listener listener : LISTENERS) {
            try {
                listener.onBeforeStateChange(event);
                if (event.isCancelled()) {
                    break;
                }
            } catch (Throwable error) {
                LOGGER.warn("[dlc-manager] listener failed on BeforeStateChangeEvent", error);
            }
        }
        return event;
    }

    public static void fireStateChanged(
        boolean enabled,
        List<DlcChangeView> changes,
        List<DlcChangeView> linkedChanges,
        String source
    ) {
        StateChangedEvent event = new StateChangedEvent(enabled, changes, linkedChanges, source);
        for (Listener listener : LISTENERS) {
            try {
                listener.onStateChanged(event);
            } catch (Throwable error) {
                LOGGER.warn("[dlc-manager] listener failed on StateChangedEvent", error);
            }
        }
    }

    public static BeforeApplyEvent fireBeforeApply(
        String mode,
        List<DlcItemView> pendingItems,
        boolean requiresRestart,
        String source
    ) {
        BeforeApplyEvent event = new BeforeApplyEvent(mode, pendingItems, requiresRestart, source);
        for (Listener listener : LISTENERS) {
            try {
                listener.onBeforeApply(event);
                if (event.isCancelled()) {
                    break;
                }
            } catch (Throwable error) {
                LOGGER.warn("[dlc-manager] listener failed on BeforeApplyEvent", error);
            }
        }
        return event;
    }

    public static void fireApplied(
        String mode,
        int changedCount,
        List<DlcChangeView> appliedChanges,
        boolean requiresRestart,
        boolean requiresReload,
        boolean hotReloaded,
        boolean helperScheduled,
        List<String> messages,
        String source
    ) {
        AppliedEvent event = new AppliedEvent(
            mode,
            changedCount,
            appliedChanges,
            requiresRestart,
            requiresReload,
            hotReloaded,
            helperScheduled,
            messages,
            source
        );
        for (Listener listener : LISTENERS) {
            try {
                listener.onApplied(event);
            } catch (Throwable error) {
                LOGGER.warn("[dlc-manager] listener failed on AppliedEvent", error);
            }
        }
    }

    public static void firePresetChanged(String presetId, String presetName, boolean enabled, String status, String source) {
        PresetChangedEvent event = new PresetChangedEvent(presetId, presetName, enabled, status, source);
        for (Listener listener : LISTENERS) {
            try {
                listener.onPresetChanged(event);
            } catch (Throwable error) {
                LOGGER.warn("[dlc-manager] listener failed on PresetChangedEvent", error);
            }
        }
    }

    public static void fireReloadTriggered(String kind, String phase, String source) {
        ReloadTriggeredEvent event = new ReloadTriggeredEvent(kind, phase, source);
        for (Listener listener : LISTENERS) {
            try {
                listener.onReloadTriggered(event);
            } catch (Throwable error) {
                LOGGER.warn("[dlc-manager] listener failed on ReloadTriggeredEvent", error);
            }
        }
    }

    public static RestartPromptedEvent fireRestartPrompted(
        String style,
        String message,
        List<String> pendingRestartIds,
        String source
    ) {
        RestartPromptedEvent event = new RestartPromptedEvent(style, message, pendingRestartIds, source);
        for (Listener listener : LISTENERS) {
            try {
                listener.onRestartPrompted(event);
                if (event.isCancelled()) {
                    break;
                }
            } catch (Throwable error) {
                LOGGER.warn("[dlc-manager] listener failed on RestartPromptedEvent", error);
            }
        }
        return event;
    }

    public static class Listener {
        public void onBeforeStateChange(BeforeStateChangeEvent event) {
        }

        public void onStateChanged(StateChangedEvent event) {
        }

        public void onBeforeApply(BeforeApplyEvent event) {
        }

        public void onApplied(AppliedEvent event) {
        }

        public void onPresetChanged(PresetChangedEvent event) {
        }

        public void onReloadTriggered(ReloadTriggeredEvent event) {
        }

        public void onRestartPrompted(RestartPromptedEvent event) {
        }
    }

    public static final class BeforeStateChangeEvent {
        private final boolean enabled;
        private final List<String> targets;
        private final List<DlcItemView> items;
        private final List<DlcItemView> linkedItems;
        private final String source;
        private boolean cancelled;
        private String cancelReason = "";

        public BeforeStateChangeEvent(
            boolean enabled,
            List<String> targets,
            List<DlcItemView> items,
            List<DlcItemView> linkedItems,
            String source
        ) {
            this.enabled = enabled;
            this.targets = targets == null ? List.of() : List.copyOf(targets);
            this.items = items == null ? List.of() : List.copyOf(items);
            this.linkedItems = linkedItems == null ? List.of() : List.copyOf(linkedItems);
            this.source = source == null ? "" : source;
        }

        public boolean isEnabled() { return enabled; }
        public List<String> getTargets() { return targets; }
        public List<DlcItemView> getItems() { return items; }
        public List<DlcItemView> getLinkedItems() { return linkedItems; }
        public String getSource() { return source; }
        public boolean isCancelled() { return cancelled; }
        public String getCancelReason() { return cancelReason; }

        public void cancel() {
            cancel("");
        }

        public void cancel(String reason) {
            this.cancelled = true;
            this.cancelReason = reason == null ? "" : reason;
        }
    }

    public static final class StateChangedEvent {
        private final boolean enabled;
        private final List<DlcChangeView> changes;
        private final List<DlcChangeView> linkedChanges;
        private final String source;

        public StateChangedEvent(boolean enabled, List<DlcChangeView> changes, List<DlcChangeView> linkedChanges, String source) {
            this.enabled = enabled;
            this.changes = changes == null ? List.of() : List.copyOf(changes);
            this.linkedChanges = linkedChanges == null ? List.of() : List.copyOf(linkedChanges);
            this.source = source == null ? "" : source;
        }

        public boolean isEnabled() { return enabled; }
        public List<DlcChangeView> getChanges() { return changes; }
        public List<DlcChangeView> getLinkedChanges() { return linkedChanges; }
        public String getSource() { return source; }
    }

    public static final class BeforeApplyEvent {
        private final String mode;
        private final List<DlcItemView> pendingItems;
        private final boolean requiresRestart;
        private final String source;
        private boolean cancelled;
        private String cancelReason = "";

        public BeforeApplyEvent(String mode, List<DlcItemView> pendingItems, boolean requiresRestart, String source) {
            this.mode = mode == null ? "" : mode;
            this.pendingItems = pendingItems == null ? List.of() : List.copyOf(pendingItems);
            this.requiresRestart = requiresRestart;
            this.source = source == null ? "" : source;
        }

        public String getMode() { return mode; }
        public List<DlcItemView> getPendingItems() { return pendingItems; }
        public boolean isRequiresRestart() { return requiresRestart; }
        public String getSource() { return source; }
        public boolean isCancelled() { return cancelled; }
        public String getCancelReason() { return cancelReason; }

        public void cancel() {
            cancel("");
        }

        public void cancel(String reason) {
            this.cancelled = true;
            this.cancelReason = reason == null ? "" : reason;
        }
    }

    public static final class AppliedEvent {
        private final String mode;
        private final int changedCount;
        private final List<DlcChangeView> appliedChanges;
        private final boolean requiresRestart;
        private final boolean requiresReload;
        private final boolean hotReloaded;
        private final boolean helperScheduled;
        private final List<String> messages;
        private final String source;

        public AppliedEvent(
            String mode,
            int changedCount,
            List<DlcChangeView> appliedChanges,
            boolean requiresRestart,
            boolean requiresReload,
            boolean hotReloaded,
            boolean helperScheduled,
            List<String> messages,
            String source
        ) {
            this.mode = mode == null ? "" : mode;
            this.changedCount = changedCount;
            this.appliedChanges = appliedChanges == null ? List.of() : List.copyOf(appliedChanges);
            this.requiresRestart = requiresRestart;
            this.requiresReload = requiresReload;
            this.hotReloaded = hotReloaded;
            this.helperScheduled = helperScheduled;
            this.messages = messages == null ? List.of() : List.copyOf(messages);
            this.source = source == null ? "" : source;
        }

        public String getMode() { return mode; }
        public int getChangedCount() { return changedCount; }
        public List<DlcChangeView> getAppliedChanges() { return appliedChanges; }
        public boolean isRequiresRestart() { return requiresRestart; }
        public boolean isRequiresReload() { return requiresReload; }
        public boolean isHotReloaded() { return hotReloaded; }
        public boolean isHelperScheduled() { return helperScheduled; }
        public List<String> getMessages() { return messages; }
        public String getSource() { return source; }
    }

    public static final class PresetChangedEvent {
        private final String presetId;
        private final String presetName;
        private final boolean enabled;
        private final String status;
        private final String source;

        public PresetChangedEvent(String presetId, String presetName, boolean enabled, String status, String source) {
            this.presetId = presetId == null ? "" : presetId;
            this.presetName = presetName == null ? "" : presetName;
            this.enabled = enabled;
            this.status = status == null ? "" : status;
            this.source = source == null ? "" : source;
        }

        public String getPresetId() { return presetId; }
        public String getPresetName() { return presetName; }
        public boolean isEnabled() { return enabled; }
        public String getStatus() { return status; }
        public String getSource() { return source; }
    }

    public static final class ReloadTriggeredEvent {
        private final String kind;
        private final String phase;
        private final String source;

        public ReloadTriggeredEvent(String kind, String phase, String source) {
            this.kind = kind == null ? "" : kind;
            this.phase = phase == null ? "" : phase;
            this.source = source == null ? "" : source;
        }

        public String getKind() { return kind; }
        public String getPhase() { return phase; }
        public String getSource() { return source; }
    }

    public static final class RestartPromptedEvent {
        private final String style;
        private final String message;
        private final List<String> pendingRestartIds;
        private final String source;
        private boolean cancelled;
        private String cancelReason = "";

        public RestartPromptedEvent(String style, String message, List<String> pendingRestartIds, String source) {
            this.style = style == null ? "" : style;
            this.message = message == null ? "" : message;
            this.pendingRestartIds = pendingRestartIds == null ? List.of() : List.copyOf(pendingRestartIds);
            this.source = source == null ? "" : source;
        }

        public String getStyle() { return style; }
        public String getMessage() { return message; }
        public List<String> getPendingRestartIds() { return pendingRestartIds; }
        public String getSource() { return source; }
        public boolean isCancelled() { return cancelled; }
        public String getCancelReason() { return cancelReason; }

        public void cancel() {
            cancel("");
        }

        public void cancel(String reason) {
            this.cancelled = true;
            this.cancelReason = reason == null ? "" : reason;
        }
    }
}
