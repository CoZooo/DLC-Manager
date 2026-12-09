package com.cozooo.dlc_manager.compat.kubejs;

//? if <1.19.2 {
/*import com.cozooo.dlc_manager.core.control.DlcControlEvents;
import com.cozooo.dlc_manager.core.control.DlcControlModels;
import com.mojang.logging.LogUtils;
import dev.latvian.mods.kubejs.KubeJSPlugin;
import dev.latvian.mods.kubejs.script.BindingsEvent;
import dev.latvian.mods.kubejs.script.ScriptType;
import dev.latvian.mods.kubejs.util.ClassFilter;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;

public class DlcKubeJsPlugin extends KubeJSPlugin {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicBoolean LISTENER_REGISTERED = new AtomicBoolean(false);

    @Override
    public void init() {
        try {
            if (LISTENER_REGISTERED.compareAndSet(false, true)) {
                DlcControlEvents.register(DlcKubeJsEvents.createListener());
            }
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to initialize optional KubeJS plugin listener", error);
        }
    }

    @Override
    public void addBindings(BindingsEvent event) {
        try {
            event.add("DlcManager", DlcKubeJsApi.INSTANCE);
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to register optional KubeJS DlcManager binding", error);
        }
    }

    @Override
    public void addClasses(ScriptType type, ClassFilter filter) {
        try {
            filter.allow("com.cozooo.dlc_manager.compat.kubejs");
            filter.allow("com.cozooo.dlc_manager.core.control");
            filter.allow(DlcKubeJsApi.class);
            filter.allow(DlcControlModels.DlcItemView.class);
            filter.allow(DlcControlModels.DlcPresetView.class);
            filter.allow(DlcControlModels.DlcVersionView.class);
            filter.allow(DlcControlModels.DlcSummaryView.class);
            filter.allow(DlcControlModels.DlcConfigView.class);
            filter.allow(DlcControlModels.DlcConflictView.class);
            filter.allow(DlcControlModels.DlcChangeView.class);
            filter.allow(DlcControlModels.DlcApplyOptions.class);
            filter.allow(DlcControlModels.DlcApplyReport.class);
            filter.allow(DlcControlModels.DlcActionResult.class);
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to register optional KubeJS class filter entries", error);
        }
    }
}
*///?} else if >=1.19.2 <1.21.1 {
import com.cozooo.dlc_manager.core.control.DlcControlEvents;
import com.cozooo.dlc_manager.core.control.DlcControlModels;
import com.mojang.logging.LogUtils;
import dev.latvian.mods.kubejs.KubeJSPlugin;
import dev.latvian.mods.kubejs.script.BindingsEvent;
import dev.latvian.mods.kubejs.script.ScriptType;
import dev.latvian.mods.kubejs.util.ClassFilter;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;

public class DlcKubeJsPlugin extends KubeJSPlugin {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicBoolean LISTENER_REGISTERED = new AtomicBoolean(false);

    @Override
    public void init() {
        try {
            if (LISTENER_REGISTERED.compareAndSet(false, true)) {
                DlcControlEvents.register(DlcKubeJsEvents.createListener());
            }
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to initialize optional KubeJS plugin listener", error);
        }
    }

    @Override
    public void registerEvents() {
        DlcKubeJsEvents.registerGroup();
    }

    @Override
    public void registerBindings(BindingsEvent event) {
        try {
            event.add("DlcManager", DlcKubeJsApi.INSTANCE);
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to register optional KubeJS DlcManager binding", error);
        }
    }

    @Override
    public void registerClasses(ScriptType type, ClassFilter filter) {
        try {
            filter.allow("com.cozooo.dlc_manager.compat.kubejs");
            filter.allow("com.cozooo.dlc_manager.core.control");
            filter.allow(DlcKubeJsApi.class);
            filter.allow(DlcControlModels.DlcItemView.class);
            filter.allow(DlcControlModels.DlcPresetView.class);
            filter.allow(DlcControlModels.DlcVersionView.class);
            filter.allow(DlcControlModels.DlcSummaryView.class);
            filter.allow(DlcControlModels.DlcConfigView.class);
            filter.allow(DlcControlModels.DlcConflictView.class);
            filter.allow(DlcControlModels.DlcChangeView.class);
            filter.allow(DlcControlModels.DlcApplyOptions.class);
            filter.allow(DlcControlModels.DlcApplyReport.class);
            filter.allow(DlcControlModels.DlcActionResult.class);
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to register optional KubeJS class filter entries", error);
        }
    }
}
//?} else if neoforge {
/*import com.cozooo.dlc_manager.core.control.DlcControlEvents;
import com.cozooo.dlc_manager.core.control.DlcControlModels;
import com.mojang.logging.LogUtils;
import dev.latvian.mods.kubejs.event.EventGroupRegistry;
import dev.latvian.mods.kubejs.plugin.ClassFilter;
import dev.latvian.mods.kubejs.plugin.KubeJSPlugin;
import dev.latvian.mods.kubejs.script.BindingRegistry;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;

public class DlcKubeJsPlugin implements KubeJSPlugin {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicBoolean LISTENER_REGISTERED = new AtomicBoolean(false);

    @Override
    public void init() {
        try {
            if (LISTENER_REGISTERED.compareAndSet(false, true)) {
                DlcControlEvents.register(DlcKubeJsEvents.createListener());
            }
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to initialize optional KubeJS plugin listener", error);
        }
    }

    @Override
    public void registerEvents(EventGroupRegistry registry) {
        DlcKubeJsEvents.registerGroup(registry);
    }

    @Override
    public void registerBindings(BindingRegistry bindings) {
        try {
            bindings.add("DlcManager", DlcKubeJsApi.INSTANCE);
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to register optional KubeJS DlcManager binding", error);
        }
    }

    @Override
    public void registerClasses(ClassFilter filter) {
        try {
            filter.allow("com.cozooo.dlc_manager.compat.kubejs");
            filter.allow("com.cozooo.dlc_manager.core.control");
            filter.allow(DlcKubeJsApi.class);
            filter.allow(DlcControlModels.DlcItemView.class);
            filter.allow(DlcControlModels.DlcPresetView.class);
            filter.allow(DlcControlModels.DlcVersionView.class);
            filter.allow(DlcControlModels.DlcSummaryView.class);
            filter.allow(DlcControlModels.DlcConfigView.class);
            filter.allow(DlcControlModels.DlcConflictView.class);
            filter.allow(DlcControlModels.DlcChangeView.class);
            filter.allow(DlcControlModels.DlcApplyOptions.class);
            filter.allow(DlcControlModels.DlcApplyReport.class);
            filter.allow(DlcControlModels.DlcActionResult.class);
        } catch (Throwable error) {
            LOGGER.warn("[dlc-manager] Failed to register optional KubeJS class filter entries", error);
        }
    }
}
*///?}
