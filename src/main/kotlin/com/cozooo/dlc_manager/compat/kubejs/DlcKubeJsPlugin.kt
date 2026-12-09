package com.cozooo.dlc_manager.compat.kubejs

//? if <1.19.2 {
/*import com.cozooo.dlc_manager.core.control.DlcControlEvents
import com.cozooo.dlc_manager.core.control.DlcControlModels
import com.mojang.logging.LogUtils
import dev.latvian.mods.kubejs.KubeJSPlugin
import dev.latvian.mods.kubejs.script.BindingsEvent
import dev.latvian.mods.kubejs.script.ScriptType
import dev.latvian.mods.kubejs.util.ClassFilter
import java.util.concurrent.atomic.AtomicBoolean

class DlcKubeJsPlugin : KubeJSPlugin() {
    companion object {
        private val LOGGER = LogUtils.getLogger()
        private val LISTENER_REGISTERED = AtomicBoolean(false)
    }

    override fun init() {
        try {
            if (LISTENER_REGISTERED.compareAndSet(false, true)) {
                DlcControlEvents.register(DlcKubeJsEvents.createListener())
            }
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to initialize optional KubeJS plugin listener", error)
        }
    }

    override fun addBindings(event: BindingsEvent) {
        try {
            event.add("DlcManager", DlcKubeJsApi)
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to register optional KubeJS DlcManager binding", error)
        }
    }

    override fun addClasses(type: ScriptType, filter: ClassFilter) {
        try {
            filter.allow("com.cozooo.dlc_manager.compat.kubejs")
            filter.allow("com.cozooo.dlc_manager.core.control")
            filter.allow(DlcKubeJsApi::class.java)
            filter.allow(DlcControlModels.DlcItemView::class.java)
            filter.allow(DlcControlModels.DlcPresetView::class.java)
            filter.allow(DlcControlModels.DlcVersionView::class.java)
            filter.allow(DlcControlModels.DlcSummaryView::class.java)
            filter.allow(DlcControlModels.DlcConfigView::class.java)
            filter.allow(DlcControlModels.DlcConflictView::class.java)
            filter.allow(DlcControlModels.DlcChangeView::class.java)
            filter.allow(DlcControlModels.DlcApplyOptions::class.java)
            filter.allow(DlcControlModels.DlcApplyReport::class.java)
            filter.allow(DlcControlModels.DlcActionResult::class.java)
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to register optional KubeJS class filter entries", error)
        }
    }
}
*///?} else if >=1.19.2 <1.21.1 {
import com.cozooo.dlc_manager.core.control.DlcControlEvents
import com.cozooo.dlc_manager.core.control.DlcControlModels
import com.mojang.logging.LogUtils
import dev.latvian.mods.kubejs.KubeJSPlugin
import dev.latvian.mods.kubejs.script.BindingsEvent
import dev.latvian.mods.kubejs.script.ScriptType
import dev.latvian.mods.kubejs.util.ClassFilter
import java.util.concurrent.atomic.AtomicBoolean

class DlcKubeJsPlugin : KubeJSPlugin() {
    companion object {
        private val LOGGER = LogUtils.getLogger()
        private val LISTENER_REGISTERED = AtomicBoolean(false)
    }

    override fun init() {
        try {
            if (LISTENER_REGISTERED.compareAndSet(false, true)) {
                DlcControlEvents.register(DlcKubeJsEvents.createListener())
            }
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to initialize optional KubeJS plugin listener", error)
        }
    }

    override fun registerEvents() {
        DlcKubeJsEvents.registerGroup()
    }

    override fun registerBindings(event: BindingsEvent) {
        try {
            event.add("DlcManager", DlcKubeJsApi)
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to register optional KubeJS DlcManager binding", error)
        }
    }

    override fun registerClasses(type: ScriptType, filter: ClassFilter) {
        try {
            filter.allow("com.cozooo.dlc_manager.compat.kubejs")
            filter.allow("com.cozooo.dlc_manager.core.control")
            filter.allow(DlcKubeJsApi::class.java)
            filter.allow(DlcControlModels.DlcItemView::class.java)
            filter.allow(DlcControlModels.DlcPresetView::class.java)
            filter.allow(DlcControlModels.DlcVersionView::class.java)
            filter.allow(DlcControlModels.DlcSummaryView::class.java)
            filter.allow(DlcControlModels.DlcConfigView::class.java)
            filter.allow(DlcControlModels.DlcConflictView::class.java)
            filter.allow(DlcControlModels.DlcChangeView::class.java)
            filter.allow(DlcControlModels.DlcApplyOptions::class.java)
            filter.allow(DlcControlModels.DlcApplyReport::class.java)
            filter.allow(DlcControlModels.DlcActionResult::class.java)
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to register optional KubeJS class filter entries", error)
        }
    }
}
//?} else if neoforge {
/*import com.cozooo.dlc_manager.core.control.DlcControlEvents
import com.cozooo.dlc_manager.core.control.DlcControlModels
import com.mojang.logging.LogUtils
import dev.latvian.mods.kubejs.event.EventGroupRegistry
import dev.latvian.mods.kubejs.plugin.ClassFilter
import dev.latvian.mods.kubejs.plugin.KubeJSPlugin
import dev.latvian.mods.kubejs.script.BindingRegistry
import java.util.concurrent.atomic.AtomicBoolean

class DlcKubeJsPlugin : KubeJSPlugin {
    companion object {
        private val LOGGER = LogUtils.getLogger()
        private val LISTENER_REGISTERED = AtomicBoolean(false)
    }

    override fun init() {
        try {
            if (LISTENER_REGISTERED.compareAndSet(false, true)) {
                DlcControlEvents.register(DlcKubeJsEvents.createListener())
            }
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to initialize optional KubeJS plugin listener", error)
        }
    }

    override fun registerEvents(registry: EventGroupRegistry) {
        DlcKubeJsEvents.registerGroup(registry)
    }

    override fun registerBindings(bindings: BindingRegistry) {
        try {
            bindings.add("DlcManager", DlcKubeJsApi)
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to register optional KubeJS DlcManager binding", error)
        }
    }

    override fun registerClasses(filter: ClassFilter) {
        try {
            filter.allow("com.cozooo.dlc_manager.compat.kubejs")
            filter.allow("com.cozooo.dlc_manager.core.control")
            filter.allow(DlcKubeJsApi::class.java)
            filter.allow(DlcControlModels.DlcItemView::class.java)
            filter.allow(DlcControlModels.DlcPresetView::class.java)
            filter.allow(DlcControlModels.DlcVersionView::class.java)
            filter.allow(DlcControlModels.DlcSummaryView::class.java)
            filter.allow(DlcControlModels.DlcConfigView::class.java)
            filter.allow(DlcControlModels.DlcConflictView::class.java)
            filter.allow(DlcControlModels.DlcChangeView::class.java)
            filter.allow(DlcControlModels.DlcApplyOptions::class.java)
            filter.allow(DlcControlModels.DlcApplyReport::class.java)
            filter.allow(DlcControlModels.DlcActionResult::class.java)
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to register optional KubeJS class filter entries", error)
        }
    }
}
*///?}
