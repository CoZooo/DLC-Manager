package com.cozooo.dlc_manager.compat.kubejs;

//? if <1.19.2 {
/*import com.cozooo.dlc_manager.core.control.DlcControlEvents;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView;
import com.cozooo.dlc_manager.platform.DlcPlatformServices;
import com.mojang.logging.LogUtils;
import dev.latvian.mods.kubejs.event.EventJS;
import dev.latvian.mods.kubejs.script.ScriptManager;
import dev.latvian.mods.kubejs.script.ScriptType;
import dev.latvian.mods.kubejs.server.ServerScriptManager;
import java.util.List;
import org.slf4j.Logger;

public final class DlcKubeJsEvents {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final String BEFORE_STATE_CHANGE = "dlc_manager.before_state_change";
    public static final String STATE_CHANGED = "dlc_manager.state_changed";
    public static final String BEFORE_APPLY = "dlc_manager.before_apply";
    public static final String APPLIED = "dlc_manager.applied";
    public static final String PRESET_CHANGED = "dlc_manager.preset_changed";
    public static final String RELOAD_TRIGGERED = "dlc_manager.reload_triggered";
    public static final String RESTART_PROMPTED = "dlc_manager.restart_prompted";

    private DlcKubeJsEvents() {
    }

    public static DlcControlEvents.Listener createListener() {
        return new DlcControlEvents.Listener() {
            @Override
            public void onBeforeStateChange(DlcControlEvents.BeforeStateChangeEvent event) {
                BeforeStateChangeEventJS jsEvent = new BeforeStateChangeEventJS(event);
                postAll(BEFORE_STATE_CHANGE, jsEvent);
                if (jsEvent.isCancelled()) {
                    event.cancel(jsEvent.getCancelReason());
                }
            }

            @Override
            public void onStateChanged(DlcControlEvents.StateChangedEvent event) {
                postAll(STATE_CHANGED, new StateChangedEventJS(event));
            }

            @Override
            public void onBeforeApply(DlcControlEvents.BeforeApplyEvent event) {
                BeforeApplyEventJS jsEvent = new BeforeApplyEventJS(event);
                postAll(BEFORE_APPLY, jsEvent);
                if (jsEvent.isCancelled()) {
                    event.cancel(jsEvent.getCancelReason());
                }
            }

            @Override
            public void onApplied(DlcControlEvents.AppliedEvent event) {
                postAll(APPLIED, new AppliedEventJS(event));
            }

            @Override
            public void onPresetChanged(DlcControlEvents.PresetChangedEvent event) {
                postAll(PRESET_CHANGED, new PresetChangedEventJS(event));
            }

            @Override
            public void onReloadTriggered(DlcControlEvents.ReloadTriggeredEvent event) {
                postAll(RELOAD_TRIGGERED, new ReloadTriggeredEventJS(event));
            }

            @Override
            public void onRestartPrompted(DlcControlEvents.RestartPromptedEvent event) {
                RestartPromptedEventJS jsEvent = new RestartPromptedEventJS(event);
                postAll(RESTART_PROMPTED, jsEvent);
                if (jsEvent.isCancelled()) {
                    event.cancel(jsEvent.getCancelReason());
                }
            }
        };
    }

    private static void postAll(String id, EventJS event) {
        try {
            postToType(ScriptType.STARTUP, id, event);
            if (event.canCancel() && event.isCancelled()) {
                return;
            }
            postToType(ScriptType.SERVER, id, event);
            if (event.canCancel() && event.isCancelled()) {
                return;
            }
            postToType(ScriptType.CLIENT, id, event);
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to dispatch KubeJS event {}", id, error);
        }
    }

    private static void postToType(ScriptType type, String id, EventJS event) {
        if (type == ScriptType.SERVER && ServerScriptManager.instance == null) {
            return;
        }
        if (type == ScriptType.CLIENT && DlcPlatformServices.isDedicatedServer()) {
            return;
        }
        try {
            ScriptManager manager = type.manager.get();
            if (manager == null || manager.events == null) {
                return;
            }
            manager.events.postToHandlers(id, manager.events.handlers(id), event);
        } catch (Throwable ignored) {
        }
    }

    public static final class BeforeStateChangeEventJS extends EventJS {
        private final DlcControlEvents.BeforeStateChangeEvent delegate;
        private String cancelReason = "";

        public BeforeStateChangeEventJS(DlcControlEvents.BeforeStateChangeEvent delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean canCancel() {
            return true;
        }

        public void cancel(String reason) {
            this.cancelReason = reason == null ? "" : reason;
            cancel();
        }

        public String getCancelReason() {
            return cancelReason;
        }

        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        public List<String> getTargets() {
            return delegate.getTargets();
        }

        public List<DlcItemView> getItems() {
            return delegate.getItems();
        }

        public List<DlcItemView> getLinkedItems() {
            return delegate.getLinkedItems();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class StateChangedEventJS extends EventJS {
        private final DlcControlEvents.StateChangedEvent delegate;

        public StateChangedEventJS(DlcControlEvents.StateChangedEvent delegate) {
            this.delegate = delegate;
        }

        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        public List<DlcChangeView> getChanges() {
            return delegate.getChanges();
        }

        public List<DlcChangeView> getLinkedChanges() {
            return delegate.getLinkedChanges();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class BeforeApplyEventJS extends EventJS {
        private final DlcControlEvents.BeforeApplyEvent delegate;
        private String cancelReason = "";

        public BeforeApplyEventJS(DlcControlEvents.BeforeApplyEvent delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean canCancel() {
            return true;
        }

        public void cancel(String reason) {
            this.cancelReason = reason == null ? "" : reason;
            cancel();
        }

        public String getCancelReason() {
            return cancelReason;
        }

        public String getMode() {
            return delegate.getMode();
        }

        public List<DlcItemView> getPendingItems() {
            return delegate.getPendingItems();
        }

        public boolean isRequiresRestart() {
            return delegate.isRequiresRestart();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class AppliedEventJS extends EventJS {
        private final DlcControlEvents.AppliedEvent delegate;

        public AppliedEventJS(DlcControlEvents.AppliedEvent delegate) {
            this.delegate = delegate;
        }

        public String getMode() {
            return delegate.getMode();
        }

        public int getChangedCount() {
            return delegate.getChangedCount();
        }

        public List<DlcChangeView> getAppliedChanges() {
            return delegate.getAppliedChanges();
        }

        public boolean isRequiresRestart() {
            return delegate.isRequiresRestart();
        }

        public boolean isRequiresReload() {
            return delegate.isRequiresReload();
        }

        public boolean isHotReloaded() {
            return delegate.isHotReloaded();
        }

        public boolean isHelperScheduled() {
            return delegate.isHelperScheduled();
        }

        public List<String> getMessages() {
            return delegate.getMessages();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class PresetChangedEventJS extends EventJS {
        private final DlcControlEvents.PresetChangedEvent delegate;

        public PresetChangedEventJS(DlcControlEvents.PresetChangedEvent delegate) {
            this.delegate = delegate;
        }

        public String getPresetId() {
            return delegate.getPresetId();
        }

        public String getPresetName() {
            return delegate.getPresetName();
        }

        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        public String getStatus() {
            return delegate.getStatus();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class ReloadTriggeredEventJS extends EventJS {
        private final DlcControlEvents.ReloadTriggeredEvent delegate;

        public ReloadTriggeredEventJS(DlcControlEvents.ReloadTriggeredEvent delegate) {
            this.delegate = delegate;
        }

        public String getKind() {
            return delegate.getKind();
        }

        public String getPhase() {
            return delegate.getPhase();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class RestartPromptedEventJS extends EventJS {
        private final DlcControlEvents.RestartPromptedEvent delegate;
        private String cancelReason = "";

        public RestartPromptedEventJS(DlcControlEvents.RestartPromptedEvent delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean canCancel() {
            return true;
        }

        public void cancel(String reason) {
            this.cancelReason = reason == null ? "" : reason;
            cancel();
        }

        public String getCancelReason() {
            return cancelReason;
        }

        public String getStyle() {
            return delegate.getStyle();
        }

        public String getMessage() {
            return delegate.getMessage();
        }

        public List<String> getPendingRestartIds() {
            return delegate.getPendingRestartIds();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }
}
*///?} else if >=1.19.2 <1.21.1 {
import com.cozooo.dlc_manager.core.control.DlcControlEvents;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView;
import com.mojang.logging.LogUtils;
import dev.latvian.mods.kubejs.event.EventExit;
import dev.latvian.mods.kubejs.event.EventGroup;
import dev.latvian.mods.kubejs.event.EventHandler;
import dev.latvian.mods.kubejs.event.EventHandlerContainer;
import dev.latvian.mods.kubejs.event.EventJS;
import dev.latvian.mods.kubejs.event.EventResult;
import dev.latvian.mods.kubejs.script.ScriptType;
import dev.latvian.mods.kubejs.script.ScriptTypePredicate;
import java.util.List;
import org.slf4j.Logger;

public final class DlcKubeJsEvents {
    private static final Logger LOGGER = LogUtils.getLogger();

    private DlcKubeJsEvents() {
    }

    public static void registerGroup() {
        try {
            ModernEvents.registerGroup();
        } catch (LinkageError error) {
            LOGGER.warn("[dlc-manager] Skipping optional KubeJS DlcEvents registration on incompatible legacy KubeJS version; DlcManager bindings remain available", error);
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to register KubeJS DlcEvents group", error);
        }
    }

    public static DlcControlEvents.Listener createListener() {
        try {
            return ModernEvents.createListener();
        } catch (LinkageError error) {
            LOGGER.warn("[dlc-manager] Skipping optional KubeJS DlcEvents listener on incompatible legacy KubeJS version", error);
            return new DlcControlEvents.Listener() {};
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to initialize KubeJS DlcEvents listener", error);
            return new DlcControlEvents.Listener() {};
        }
    }

    private static final class ModernEvents {
        private static final EventGroup GROUP = EventGroup.of("DlcEvents");
        private static final EventHandler BEFORE_STATE_CHANGE = GROUP.add("beforeStateChange", ScriptTypePredicate.ALL, () -> BeforeStateChangeEventJS.class).hasResult();
        private static final EventHandler STATE_CHANGED = GROUP.add("stateChanged", ScriptTypePredicate.ALL, () -> StateChangedEventJS.class);
        private static final EventHandler BEFORE_APPLY = GROUP.add("beforeApply", ScriptTypePredicate.ALL, () -> BeforeApplyEventJS.class).hasResult();
        private static final EventHandler APPLIED = GROUP.add("applied", ScriptTypePredicate.ALL, () -> AppliedEventJS.class);
        private static final EventHandler PRESET_CHANGED = GROUP.add("presetChanged", ScriptTypePredicate.ALL, () -> PresetChangedEventJS.class);
        private static final EventHandler RELOAD_TRIGGERED = GROUP.add("reloadTriggered", ScriptTypePredicate.ALL, () -> ReloadTriggeredEventJS.class);
        private static final EventHandler RESTART_PROMPTED = GROUP.add("restartPrompted", ScriptTypePredicate.ALL, () -> RestartPromptedEventJS.class).hasResult();

        static void registerGroup() {
            GROUP.register();
        }

        static DlcControlEvents.Listener createListener() {
            return new DlcControlEvents.Listener() {
                @Override
                public void onBeforeStateChange(DlcControlEvents.BeforeStateChangeEvent event) {
                    EventResult result = postAll(BEFORE_STATE_CHANGE, new BeforeStateChangeEventJS(event));
                    if (result.interruptFalse()) {
                        event.cancel(extractReason(result));
                    }
                }

                @Override
                public void onStateChanged(DlcControlEvents.StateChangedEvent event) {
                    postAll(STATE_CHANGED, new StateChangedEventJS(event));
                }

                @Override
                public void onBeforeApply(DlcControlEvents.BeforeApplyEvent event) {
                    EventResult result = postAll(BEFORE_APPLY, new BeforeApplyEventJS(event));
                    if (result.interruptFalse()) {
                        event.cancel(extractReason(result));
                    }
                }

                @Override
                public void onApplied(DlcControlEvents.AppliedEvent event) {
                    postAll(APPLIED, new AppliedEventJS(event));
                }

                @Override
                public void onPresetChanged(DlcControlEvents.PresetChangedEvent event) {
                    postAll(PRESET_CHANGED, new PresetChangedEventJS(event));
                }

                @Override
                public void onReloadTriggered(DlcControlEvents.ReloadTriggeredEvent event) {
                    postAll(RELOAD_TRIGGERED, new ReloadTriggeredEventJS(event));
                }

                @Override
                public void onRestartPrompted(DlcControlEvents.RestartPromptedEvent event) {
                    EventResult result = postAll(RESTART_PROMPTED, new RestartPromptedEventJS(event));
                    if (result.interruptFalse()) {
                        event.cancel(extractReason(result));
                    }
                }
            };
        }

        private static String extractReason(EventResult result) {
            Object value = result == null ? null : result.value();
            return value == null ? "" : String.valueOf(value);
        }

        private static EventResult postAll(EventHandler handler, EventJS event) {
            try {
                if (!handler.hasListeners()) {
                    return EventResult.PASS;
                }
                EventHandlerContainer startupHead;
                EventHandlerContainer serverHead;
                EventHandlerContainer clientHead;
                try {
                    startupHead = findHead(handler, ScriptType.STARTUP);
                    serverHead = findHead(handler, ScriptType.SERVER);
                    clientHead = findHead(handler, ScriptType.CLIENT);
                } catch (LinkageError error) {
                    return fallbackPost(handler, event);
                }
                if (serverHead != null && clientHead == null) {
                    return handler.post(ScriptType.SERVER, event);
                }
                if (clientHead != null && serverHead == null) {
                    return handler.post(ScriptType.CLIENT, event);
                }
                if (serverHead == null && clientHead == null) {
                    return startupHead == null ? EventResult.PASS : handler.post(ScriptType.STARTUP, event);
                }
                if (startupHead == null) {
                    EventResult serverResult = handler.post(ScriptType.SERVER, event);
                    if (isInterrupted(serverResult)) {
                        return serverResult;
                    }
                    return handler.post(ScriptType.CLIENT, event);
                }
                EventResult startupResult = handler.post(ScriptType.STARTUP, event);
                if (isInterrupted(startupResult)) {
                    return startupResult;
                }
                EventResult serverResult = runHead(ScriptType.SERVER, handler, serverHead, event);
                if (isInterrupted(serverResult)) {
                    return serverResult;
                }
                return runHead(ScriptType.CLIENT, handler, clientHead, event);
            } catch (Throwable error) {
                LOGGER.warn("[dlc-manager] Failed to dispatch KubeJS event on {}", handler, error);
                return EventResult.PASS;
            }
        }

        private static EventResult fallbackPost(EventHandler handler, EventJS event) {
            EventResult serverResult = handler.post(ScriptType.SERVER, event);
            if (isInterrupted(serverResult)) {
                return serverResult;
            }
            return handler.post(ScriptType.CLIENT, event);
        }

        private static EventHandlerContainer findHead(EventHandler handler, ScriptType type) {
            EventHandlerContainer[] holder = new EventHandlerContainer[1];
            handler.forEachListener(type, container -> {
                if (holder[0] == null) {
                    holder[0] = container;
                }
            });
            return holder[0];
        }

        private static boolean isInterrupted(EventResult result) {
            return result != null && (result.interruptFalse() || result.interruptTrue() || result.interruptDefault());
        }

        private static EventResult runHead(ScriptType type, EventHandler handler, EventHandlerContainer head, EventJS event) {
            try {
                return head.handle(event, null);
            } catch (EventExit exit) {
                if (exit.result != null && exit.result.error() && exit.result.value() instanceof Throwable error) {
                    LOGGER.warn("[dlc-manager] KubeJS event listener failed on {}", handler, error);
                    return EventResult.PASS;
                }
                return exit.result == null ? EventResult.PASS : exit.result;
            } catch (LinkageError error) {
                return handler.post(type, event);
            } catch (Throwable error) {
                LOGGER.warn("[dlc-manager] KubeJS event listener failed on {}", handler, error);
                return EventResult.PASS;
            }
        }
    }

    public static final class BeforeStateChangeEventJS extends EventJS {
        private final DlcControlEvents.BeforeStateChangeEvent delegate;

        public BeforeStateChangeEventJS(DlcControlEvents.BeforeStateChangeEvent delegate) {
            this.delegate = delegate;
        }

        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        public List<String> getTargets() {
            return delegate.getTargets();
        }

        public List<DlcItemView> getItems() {
            return delegate.getItems();
        }

        public List<DlcItemView> getLinkedItems() {
            return delegate.getLinkedItems();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class StateChangedEventJS extends EventJS {
        private final DlcControlEvents.StateChangedEvent delegate;

        public StateChangedEventJS(DlcControlEvents.StateChangedEvent delegate) {
            this.delegate = delegate;
        }

        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        public List<DlcChangeView> getChanges() {
            return delegate.getChanges();
        }

        public List<DlcChangeView> getLinkedChanges() {
            return delegate.getLinkedChanges();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class BeforeApplyEventJS extends EventJS {
        private final DlcControlEvents.BeforeApplyEvent delegate;

        public BeforeApplyEventJS(DlcControlEvents.BeforeApplyEvent delegate) {
            this.delegate = delegate;
        }

        public String getMode() {
            return delegate.getMode();
        }

        public List<DlcItemView> getPendingItems() {
            return delegate.getPendingItems();
        }

        public boolean isRequiresRestart() {
            return delegate.isRequiresRestart();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class AppliedEventJS extends EventJS {
        private final DlcControlEvents.AppliedEvent delegate;

        public AppliedEventJS(DlcControlEvents.AppliedEvent delegate) {
            this.delegate = delegate;
        }

        public String getMode() {
            return delegate.getMode();
        }

        public int getChangedCount() {
            return delegate.getChangedCount();
        }

        public List<DlcChangeView> getAppliedChanges() {
            return delegate.getAppliedChanges();
        }

        public boolean isRequiresRestart() {
            return delegate.isRequiresRestart();
        }

        public boolean isRequiresReload() {
            return delegate.isRequiresReload();
        }

        public boolean isHotReloaded() {
            return delegate.isHotReloaded();
        }

        public boolean isHelperScheduled() {
            return delegate.isHelperScheduled();
        }

        public List<String> getMessages() {
            return delegate.getMessages();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class PresetChangedEventJS extends EventJS {
        private final DlcControlEvents.PresetChangedEvent delegate;

        public PresetChangedEventJS(DlcControlEvents.PresetChangedEvent delegate) {
            this.delegate = delegate;
        }

        public String getPresetId() {
            return delegate.getPresetId();
        }

        public String getPresetName() {
            return delegate.getPresetName();
        }

        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        public String getStatus() {
            return delegate.getStatus();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class ReloadTriggeredEventJS extends EventJS {
        private final DlcControlEvents.ReloadTriggeredEvent delegate;

        public ReloadTriggeredEventJS(DlcControlEvents.ReloadTriggeredEvent delegate) {
            this.delegate = delegate;
        }

        public String getKind() {
            return delegate.getKind();
        }

        public String getPhase() {
            return delegate.getPhase();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class RestartPromptedEventJS extends EventJS {
        private final DlcControlEvents.RestartPromptedEvent delegate;

        public RestartPromptedEventJS(DlcControlEvents.RestartPromptedEvent delegate) {
            this.delegate = delegate;
        }

        public String getStyle() {
            return delegate.getStyle();
        }

        public String getMessage() {
            return delegate.getMessage();
        }

        public List<String> getPendingRestartIds() {
            return delegate.getPendingRestartIds();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }
}
//?} else if neoforge {
/*import com.cozooo.dlc_manager.core.control.DlcControlEvents;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView;
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView;
import com.mojang.logging.LogUtils;
import dev.latvian.mods.kubejs.event.EventExit;
import dev.latvian.mods.kubejs.event.EventGroup;
import dev.latvian.mods.kubejs.event.EventGroupRegistry;
import dev.latvian.mods.kubejs.event.EventHandler;
import dev.latvian.mods.kubejs.event.EventHandlerContainer;
import dev.latvian.mods.kubejs.event.EventResult;
import dev.latvian.mods.kubejs.event.KubeEvent;
import dev.latvian.mods.kubejs.script.ScriptType;
import dev.latvian.mods.kubejs.script.ScriptTypePredicate;
import java.util.List;
import org.slf4j.Logger;

public final class DlcKubeJsEvents {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final EventGroup GROUP = EventGroup.of("DlcEvents");
    public static final EventHandler BEFORE_STATE_CHANGE = GROUP.add("beforeStateChange", ScriptTypePredicate.ALL, () -> BeforeStateChangeEventJS.class).hasResult();
    public static final EventHandler STATE_CHANGED = GROUP.add("stateChanged", ScriptTypePredicate.ALL, () -> StateChangedEventJS.class);
    public static final EventHandler BEFORE_APPLY = GROUP.add("beforeApply", ScriptTypePredicate.ALL, () -> BeforeApplyEventJS.class).hasResult();
    public static final EventHandler APPLIED = GROUP.add("applied", ScriptTypePredicate.ALL, () -> AppliedEventJS.class);
    public static final EventHandler PRESET_CHANGED = GROUP.add("presetChanged", ScriptTypePredicate.ALL, () -> PresetChangedEventJS.class);
    public static final EventHandler RELOAD_TRIGGERED = GROUP.add("reloadTriggered", ScriptTypePredicate.ALL, () -> ReloadTriggeredEventJS.class);
    public static final EventHandler RESTART_PROMPTED = GROUP.add("restartPrompted", ScriptTypePredicate.ALL, () -> RestartPromptedEventJS.class).hasResult();

    private DlcKubeJsEvents() {
    }

    public static void registerGroup(EventGroupRegistry registry) {
        try {
            registry.register(GROUP);
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to register KubeJS DlcEvents group", error);
        }
    }

    public static DlcControlEvents.Listener createListener() {
        return new DlcControlEvents.Listener() {
            @Override
            public void onBeforeStateChange(DlcControlEvents.BeforeStateChangeEvent event) {
                EventResult result = postAll(BEFORE_STATE_CHANGE, new BeforeStateChangeEventJS(event));
                if (result.interruptFalse()) {
                    event.cancel(extractReason(result));
                }
            }

            @Override
            public void onStateChanged(DlcControlEvents.StateChangedEvent event) {
                postAll(STATE_CHANGED, new StateChangedEventJS(event));
            }

            @Override
            public void onBeforeApply(DlcControlEvents.BeforeApplyEvent event) {
                EventResult result = postAll(BEFORE_APPLY, new BeforeApplyEventJS(event));
                if (result.interruptFalse()) {
                    event.cancel(extractReason(result));
                }
            }

            @Override
            public void onApplied(DlcControlEvents.AppliedEvent event) {
                postAll(APPLIED, new AppliedEventJS(event));
            }

            @Override
            public void onPresetChanged(DlcControlEvents.PresetChangedEvent event) {
                postAll(PRESET_CHANGED, new PresetChangedEventJS(event));
            }

            @Override
            public void onReloadTriggered(DlcControlEvents.ReloadTriggeredEvent event) {
                postAll(RELOAD_TRIGGERED, new ReloadTriggeredEventJS(event));
            }

            @Override
            public void onRestartPrompted(DlcControlEvents.RestartPromptedEvent event) {
                EventResult result = postAll(RESTART_PROMPTED, new RestartPromptedEventJS(event));
                if (result.interruptFalse()) {
                    event.cancel(extractReason(result));
                }
            }
        };
    }

    private static String extractReason(EventResult result) {
        Object value = result == null ? null : result.value();
        return value == null ? "" : String.valueOf(value);
    }

    private static EventResult postAll(EventHandler handler, KubeEvent event) {
        try {
            if (!handler.hasListeners()) {
                return EventResult.PASS;
            }
            EventHandlerContainer startupHead;
            EventHandlerContainer serverHead;
            EventHandlerContainer clientHead;
            try {
                startupHead = findHead(handler, ScriptType.STARTUP);
                serverHead = findHead(handler, ScriptType.SERVER);
                clientHead = findHead(handler, ScriptType.CLIENT);
            } catch (LinkageError error) {
                return fallbackPost(handler, event);
            }
            if (serverHead != null && clientHead == null) {
                return handler.post(ScriptType.SERVER, event);
            }
            if (clientHead != null && serverHead == null) {
                return handler.post(ScriptType.CLIENT, event);
            }
            if (serverHead == null && clientHead == null) {
                return startupHead == null ? EventResult.PASS : handler.post(ScriptType.STARTUP, event);
            }
            if (startupHead == null) {
                EventResult serverResult = handler.post(ScriptType.SERVER, event);
                if (isInterrupted(serverResult)) {
                    return serverResult;
                }
                return handler.post(ScriptType.CLIENT, event);
            }
            EventResult startupResult = handler.post(ScriptType.STARTUP, event);
            if (isInterrupted(startupResult)) {
                return startupResult;
            }
            EventResult serverResult = runHead(ScriptType.SERVER, handler, serverHead, event);
            if (isInterrupted(serverResult)) {
                return serverResult;
            }
            return runHead(ScriptType.CLIENT, handler, clientHead, event);
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to dispatch KubeJS event on {}", handler, error);
            return EventResult.PASS;
        }
    }

    private static EventResult fallbackPost(EventHandler handler, KubeEvent event) {
        EventResult serverResult = handler.post(ScriptType.SERVER, event);
        if (isInterrupted(serverResult)) {
            return serverResult;
        }
        return handler.post(ScriptType.CLIENT, event);
    }

    private static EventHandlerContainer findHead(EventHandler handler, ScriptType type) {
        EventHandlerContainer[] holder = new EventHandlerContainer[1];
        handler.forEachListener(type, container -> {
            if (holder[0] == null) {
                holder[0] = container;
            }
        });
        return holder[0];
    }

    private static boolean isInterrupted(EventResult result) {
        return result != null && (result.interruptFalse() || result.interruptTrue() || result.interruptDefault());
    }

    private static EventResult runHead(ScriptType type, EventHandler handler, EventHandlerContainer head, KubeEvent event) {
        try {
            return head.handle(type.console, handler, event);
        } catch (EventExit exit) {
            if (exit.result != null && exit.result.value() instanceof Throwable error) {
                LOGGER.warn("[dlc-manager] KubeJS event listener failed on {}", handler, error);
                return EventResult.PASS;
            }
            return exit.result == null ? EventResult.PASS : exit.result;
        } catch (LinkageError error) {
            return handler.post(type, event);
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] KubeJS event listener failed on {}", handler, error);
            return EventResult.PASS;
        }
    }

    public static final class BeforeStateChangeEventJS implements KubeEvent {
        private final DlcControlEvents.BeforeStateChangeEvent delegate;

        public BeforeStateChangeEventJS(DlcControlEvents.BeforeStateChangeEvent delegate) {
            this.delegate = delegate;
        }

        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        public List<String> getTargets() {
            return delegate.getTargets();
        }

        public List<DlcItemView> getItems() {
            return delegate.getItems();
        }

        public List<DlcItemView> getLinkedItems() {
            return delegate.getLinkedItems();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class StateChangedEventJS implements KubeEvent {
        private final DlcControlEvents.StateChangedEvent delegate;

        public StateChangedEventJS(DlcControlEvents.StateChangedEvent delegate) {
            this.delegate = delegate;
        }

        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        public List<DlcChangeView> getChanges() {
            return delegate.getChanges();
        }

        public List<DlcChangeView> getLinkedChanges() {
            return delegate.getLinkedChanges();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class BeforeApplyEventJS implements KubeEvent {
        private final DlcControlEvents.BeforeApplyEvent delegate;

        public BeforeApplyEventJS(DlcControlEvents.BeforeApplyEvent delegate) {
            this.delegate = delegate;
        }

        public String getMode() {
            return delegate.getMode();
        }

        public List<DlcItemView> getPendingItems() {
            return delegate.getPendingItems();
        }

        public boolean isRequiresRestart() {
            return delegate.isRequiresRestart();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class AppliedEventJS implements KubeEvent {
        private final DlcControlEvents.AppliedEvent delegate;

        public AppliedEventJS(DlcControlEvents.AppliedEvent delegate) {
            this.delegate = delegate;
        }

        public String getMode() {
            return delegate.getMode();
        }

        public int getChangedCount() {
            return delegate.getChangedCount();
        }

        public List<DlcChangeView> getAppliedChanges() {
            return delegate.getAppliedChanges();
        }

        public boolean isRequiresRestart() {
            return delegate.isRequiresRestart();
        }

        public boolean isRequiresReload() {
            return delegate.isRequiresReload();
        }

        public boolean isHotReloaded() {
            return delegate.isHotReloaded();
        }

        public boolean isHelperScheduled() {
            return delegate.isHelperScheduled();
        }

        public List<String> getMessages() {
            return delegate.getMessages();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class PresetChangedEventJS implements KubeEvent {
        private final DlcControlEvents.PresetChangedEvent delegate;

        public PresetChangedEventJS(DlcControlEvents.PresetChangedEvent delegate) {
            this.delegate = delegate;
        }

        public String getPresetId() {
            return delegate.getPresetId();
        }

        public String getPresetName() {
            return delegate.getPresetName();
        }

        public boolean isEnabled() {
            return delegate.isEnabled();
        }

        public String getStatus() {
            return delegate.getStatus();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class ReloadTriggeredEventJS implements KubeEvent {
        private final DlcControlEvents.ReloadTriggeredEvent delegate;

        public ReloadTriggeredEventJS(DlcControlEvents.ReloadTriggeredEvent delegate) {
            this.delegate = delegate;
        }

        public String getKind() {
            return delegate.getKind();
        }

        public String getPhase() {
            return delegate.getPhase();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }

    public static final class RestartPromptedEventJS implements KubeEvent {
        private final DlcControlEvents.RestartPromptedEvent delegate;

        public RestartPromptedEventJS(DlcControlEvents.RestartPromptedEvent delegate) {
            this.delegate = delegate;
        }

        public String getStyle() {
            return delegate.getStyle();
        }

        public String getMessage() {
            return delegate.getMessage();
        }

        public List<String> getPendingRestartIds() {
            return delegate.getPendingRestartIds();
        }

        public String getSource() {
            return delegate.getSource();
        }
    }
}
*///?}
