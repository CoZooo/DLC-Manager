package com.cozooo.dlc_manager.compat.kubejs

//? if <1.19.2 {
/*import com.cozooo.dlc_manager.core.control.DlcControlEvents
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.mojang.logging.LogUtils
import dev.latvian.mods.kubejs.event.EventJS
import dev.latvian.mods.kubejs.script.ScriptManager
import dev.latvian.mods.kubejs.script.ScriptType
import dev.latvian.mods.kubejs.server.ServerScriptManager

object DlcKubeJsEvents {
    private val LOGGER = LogUtils.getLogger()
    private val HANDLERS_METHOD by lazy {
        dev.latvian.mods.kubejs.event.EventsJS::class.java.getMethod("handlers", String::class.java)
    }
    private val POST_TO_HANDLERS_METHOD by lazy {
        dev.latvian.mods.kubejs.event.EventsJS::class.java.getMethod(
            "postToHandlers",
            String::class.java,
            List::class.java,
            EventJS::class.java,
        )
    }
    const val BEFORE_STATE_CHANGE = "dlc_manager.before_state_change"
    const val STATE_CHANGED = "dlc_manager.state_changed"
    const val BEFORE_APPLY = "dlc_manager.before_apply"
    const val APPLIED = "dlc_manager.applied"
    const val PRESET_CHANGED = "dlc_manager.preset_changed"
    const val RELOAD_TRIGGERED = "dlc_manager.reload_triggered"
    const val RESTART_PROMPTED = "dlc_manager.restart_prompted"

    @JvmStatic
    fun createListener(): DlcControlEvents.Listener = object : DlcControlEvents.Listener() {
        override fun onBeforeStateChange(event: DlcControlEvents.BeforeStateChangeEvent) {
            val jsEvent = BeforeStateChangeEventJS(event)
            postAll(BEFORE_STATE_CHANGE, jsEvent)
            if (jsEvent.isCancelled) {
                event.cancel(jsEvent.getCancelReason())
            }
        }

        override fun onStateChanged(event: DlcControlEvents.StateChangedEvent) {
            postAll(STATE_CHANGED, StateChangedEventJS(event))
        }

        override fun onBeforeApply(event: DlcControlEvents.BeforeApplyEvent) {
            val jsEvent = BeforeApplyEventJS(event)
            postAll(BEFORE_APPLY, jsEvent)
            if (jsEvent.isCancelled) {
                event.cancel(jsEvent.getCancelReason())
            }
        }

        override fun onApplied(event: DlcControlEvents.AppliedEvent) {
            postAll(APPLIED, AppliedEventJS(event))
        }

        override fun onPresetChanged(event: DlcControlEvents.PresetChangedEvent) {
            postAll(PRESET_CHANGED, PresetChangedEventJS(event))
        }

        override fun onReloadTriggered(event: DlcControlEvents.ReloadTriggeredEvent) {
            postAll(RELOAD_TRIGGERED, ReloadTriggeredEventJS(event))
        }

        override fun onRestartPrompted(event: DlcControlEvents.RestartPromptedEvent) {
            val jsEvent = RestartPromptedEventJS(event)
            postAll(RESTART_PROMPTED, jsEvent)
            if (jsEvent.isCancelled) {
                event.cancel(jsEvent.getCancelReason())
            }
        }
    }

    private fun postAll(id: String, event: EventJS) {
        try {
            postToType(ScriptType.STARTUP, id, event)
            if (event.canCancel() && event.isCancelled) {
                return
            }
            postToType(ScriptType.SERVER, id, event)
            if (event.canCancel() && event.isCancelled) {
                return
            }
            postToType(ScriptType.CLIENT, id, event)
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to dispatch KubeJS event {}", id, error)
        }
    }

    private fun postToType(type: ScriptType, id: String, event: EventJS) {
        if (type == ScriptType.SERVER && ServerScriptManager.instance == null) {
            return
        }
        if (type == ScriptType.CLIENT && DlcPlatformServices.isDedicatedServer()) {
            return
        }
        try {
            val manager: ScriptManager? = type.manager.get()
            if (manager == null || manager.events == null) {
                return
            }
            val handlers = HANDLERS_METHOD.invoke(manager.events, id) as? List<*> ?: return
            POST_TO_HANDLERS_METHOD.invoke(manager.events, id, handlers, event)
        } catch (_: Throwable) {
        }
    }

    class BeforeStateChangeEventJS(
        private val delegate: DlcControlEvents.BeforeStateChangeEvent,
    ) : EventJS() {
        private var cancelReason = ""

        override fun canCancel(): Boolean = true

        fun cancel(reason: String?) {
            cancelReason = reason ?: ""
            cancel()
        }

        fun getCancelReason(): String = cancelReason
        fun isEnabled(): Boolean = delegate.isEnabled()
        fun getTargets(): List<String> = delegate.getTargets()
        fun getItems(): List<DlcItemView> = delegate.getItems()
        fun getLinkedItems(): List<DlcItemView> = delegate.getLinkedItems()
        fun getSource(): String = delegate.getSource()
    }

    class StateChangedEventJS(
        private val delegate: DlcControlEvents.StateChangedEvent,
    ) : EventJS() {
        fun isEnabled(): Boolean = delegate.isEnabled()
        fun getChanges(): List<DlcChangeView> = delegate.getChanges()
        fun getLinkedChanges(): List<DlcChangeView> = delegate.getLinkedChanges()
        fun getSource(): String = delegate.getSource()
    }

    class BeforeApplyEventJS(
        private val delegate: DlcControlEvents.BeforeApplyEvent,
    ) : EventJS() {
        private var cancelReason = ""

        override fun canCancel(): Boolean = true

        fun cancel(reason: String?) {
            cancelReason = reason ?: ""
            cancel()
        }

        fun getCancelReason(): String = cancelReason
        fun getMode(): String = delegate.getMode()
        fun getPendingItems(): List<DlcItemView> = delegate.getPendingItems()
        fun isRequiresRestart(): Boolean = delegate.isRequiresRestart()
        fun getSource(): String = delegate.getSource()
    }

    class AppliedEventJS(
        private val delegate: DlcControlEvents.AppliedEvent,
    ) : EventJS() {
        fun getMode(): String = delegate.getMode()
        fun getChangedCount(): Int = delegate.getChangedCount()
        fun getAppliedChanges(): List<DlcChangeView> = delegate.getAppliedChanges()
        fun isRequiresRestart(): Boolean = delegate.isRequiresRestart()
        fun isRequiresReload(): Boolean = delegate.isRequiresReload()
        fun isHotReloaded(): Boolean = delegate.isHotReloaded()
        fun isHelperScheduled(): Boolean = delegate.isHelperScheduled()
        fun getMessages(): List<String> = delegate.getMessages()
        fun getSource(): String = delegate.getSource()
    }

    class PresetChangedEventJS(
        private val delegate: DlcControlEvents.PresetChangedEvent,
    ) : EventJS() {
        fun getPresetId(): String = delegate.getPresetId()
        fun getPresetName(): String = delegate.getPresetName()
        fun isEnabled(): Boolean = delegate.isEnabled()
        fun getStatus(): String = delegate.getStatus()
        fun getSource(): String = delegate.getSource()
    }

    class ReloadTriggeredEventJS(
        private val delegate: DlcControlEvents.ReloadTriggeredEvent,
    ) : EventJS() {
        fun getKind(): String = delegate.getKind()
        fun getPhase(): String = delegate.getPhase()
        fun getSource(): String = delegate.getSource()
    }

    class RestartPromptedEventJS(
        private val delegate: DlcControlEvents.RestartPromptedEvent,
    ) : EventJS() {
        private var cancelReason = ""

        override fun canCancel(): Boolean = true

        fun cancel(reason: String?) {
            cancelReason = reason ?: ""
            cancel()
        }

        fun getCancelReason(): String = cancelReason
        fun getStyle(): String = delegate.getStyle()
        fun getMessage(): String = delegate.getMessage()
        fun getPendingRestartIds(): List<String> = delegate.getPendingRestartIds()
        fun getSource(): String = delegate.getSource()
    }
}
*///?} else if >=1.19.2 <1.21.1 {
import com.cozooo.dlc_manager.core.control.DlcControlEvents
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView
import com.mojang.logging.LogUtils
import dev.latvian.mods.kubejs.event.EventExit
import dev.latvian.mods.kubejs.event.EventGroup
import dev.latvian.mods.kubejs.event.EventHandler
import dev.latvian.mods.kubejs.event.EventHandlerContainer
import dev.latvian.mods.kubejs.event.EventJS
import dev.latvian.mods.kubejs.event.EventResult
import dev.latvian.mods.kubejs.script.ScriptType
import dev.latvian.mods.kubejs.script.ScriptTypePredicate

object DlcKubeJsEvents {
    private val LOGGER = LogUtils.getLogger()

    @JvmStatic
    fun registerGroup() {
        try {
            ModernEvents.registerGroup()
        } catch (error: LinkageError) {
            LOGGER.warn("[dlc-manager] Skipping optional KubeJS DlcEvents registration on incompatible legacy KubeJS version; DlcManager bindings remain available", error)
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to register KubeJS DlcEvents group", error)
        }
    }

    @JvmStatic
    fun createListener(): DlcControlEvents.Listener =
        try {
            ModernEvents.createListener()
        } catch (error: LinkageError) {
            LOGGER.warn("[dlc-manager] Skipping optional KubeJS DlcEvents listener on incompatible legacy KubeJS version", error)
            object : DlcControlEvents.Listener() {}
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to initialize KubeJS DlcEvents listener", error)
            object : DlcControlEvents.Listener() {}
        }

    private object ModernEvents {
        private val GROUP: EventGroup = EventGroup.of("DlcEvents")
        private val BEFORE_STATE_CHANGE: EventHandler = GROUP.add("beforeStateChange", ScriptTypePredicate.ALL) { BeforeStateChangeEventJS::class.java }.hasResult()
        private val STATE_CHANGED: EventHandler = GROUP.add("stateChanged", ScriptTypePredicate.ALL) { StateChangedEventJS::class.java }
        private val BEFORE_APPLY: EventHandler = GROUP.add("beforeApply", ScriptTypePredicate.ALL) { BeforeApplyEventJS::class.java }.hasResult()
        private val APPLIED: EventHandler = GROUP.add("applied", ScriptTypePredicate.ALL) { AppliedEventJS::class.java }
        private val PRESET_CHANGED: EventHandler = GROUP.add("presetChanged", ScriptTypePredicate.ALL) { PresetChangedEventJS::class.java }
        private val RELOAD_TRIGGERED: EventHandler = GROUP.add("reloadTriggered", ScriptTypePredicate.ALL) { ReloadTriggeredEventJS::class.java }
        private val RESTART_PROMPTED: EventHandler = GROUP.add("restartPrompted", ScriptTypePredicate.ALL) { RestartPromptedEventJS::class.java }.hasResult()

        fun registerGroup() {
            GROUP.register()
        }

        fun createListener(): DlcControlEvents.Listener = object : DlcControlEvents.Listener() {
            override fun onBeforeStateChange(event: DlcControlEvents.BeforeStateChangeEvent) {
                val result = postAll(BEFORE_STATE_CHANGE, BeforeStateChangeEventJS(event))
                if (result.interruptFalse()) {
                    event.cancel(extractReason(result))
                }
            }

            override fun onStateChanged(event: DlcControlEvents.StateChangedEvent) {
                postAll(STATE_CHANGED, StateChangedEventJS(event))
            }

            override fun onBeforeApply(event: DlcControlEvents.BeforeApplyEvent) {
                val result = postAll(BEFORE_APPLY, BeforeApplyEventJS(event))
                if (result.interruptFalse()) {
                    event.cancel(extractReason(result))
                }
            }

            override fun onApplied(event: DlcControlEvents.AppliedEvent) {
                postAll(APPLIED, AppliedEventJS(event))
            }

            override fun onPresetChanged(event: DlcControlEvents.PresetChangedEvent) {
                postAll(PRESET_CHANGED, PresetChangedEventJS(event))
            }

            override fun onReloadTriggered(event: DlcControlEvents.ReloadTriggeredEvent) {
                postAll(RELOAD_TRIGGERED, ReloadTriggeredEventJS(event))
            }

            override fun onRestartPrompted(event: DlcControlEvents.RestartPromptedEvent) {
                val result = postAll(RESTART_PROMPTED, RestartPromptedEventJS(event))
                if (result.interruptFalse()) {
                    event.cancel(extractReason(result))
                }
            }
        }

        private fun extractReason(result: EventResult?): String {
            val value = result?.value() ?: return ""
            return value.toString()
        }

        private fun postAll(handler: EventHandler, event: EventJS): EventResult {
            return try {
                if (!handler.hasListeners()) {
                    return EventResult.PASS
                }
                val startupHead: EventHandlerContainer?
                val serverHead: EventHandlerContainer?
                val clientHead: EventHandlerContainer?
                try {
                    startupHead = findHead(handler, ScriptType.STARTUP)
                    serverHead = findHead(handler, ScriptType.SERVER)
                    clientHead = findHead(handler, ScriptType.CLIENT)
                } catch (_: LinkageError) {
                    return fallbackPost(handler, event)
                }
                if (serverHead == null && clientHead == null) {
                    return if (startupHead == null) EventResult.PASS else handler.post(ScriptType.STARTUP, event)
                }
                if (serverHead != null && clientHead == null) {
                    return handler.post(ScriptType.SERVER, event)
                }
                if (clientHead != null && serverHead == null) {
                    return handler.post(ScriptType.CLIENT, event)
                }
                if (serverHead == null || clientHead == null) {
                    return EventResult.PASS
                }
                if (startupHead == null) {
                    val serverResult = handler.post(ScriptType.SERVER, event)
                    if (isInterrupted(serverResult)) {
                        return serverResult
                    }
                    return handler.post(ScriptType.CLIENT, event)
                }
                val startupResult = handler.post(ScriptType.STARTUP, event)
                if (isInterrupted(startupResult)) {
                    return startupResult
                }
                val serverResult = runHead(ScriptType.SERVER, handler, serverHead, event)
                if (isInterrupted(serverResult)) {
                    return serverResult
                }
                runHead(ScriptType.CLIENT, handler, clientHead, event)
            } catch (error: Throwable) {
                LOGGER.warn("[dlc-manager] Failed to dispatch KubeJS event on {}", handler, error)
                EventResult.PASS
            }
        }

        private fun fallbackPost(handler: EventHandler, event: EventJS): EventResult {
            val serverResult = handler.post(ScriptType.SERVER, event)
            if (isInterrupted(serverResult)) {
                return serverResult
            }
            return handler.post(ScriptType.CLIENT, event)
        }

        private fun findHead(handler: EventHandler, type: ScriptType): EventHandlerContainer? {
            var found: EventHandlerContainer? = null
            handler.forEachListener(type) { container ->
                if (found == null) {
                    found = container
                }
            }
            return found
        }

        private fun isInterrupted(result: EventResult?): Boolean =
            result != null && (result.interruptFalse() || result.interruptTrue() || result.interruptDefault())

        private fun runHead(type: ScriptType, handler: EventHandler, head: EventHandlerContainer, event: EventJS): EventResult {
            return try {
                head.handle(event, null)
            } catch (exit: EventExit) {
                val value = exit.result?.value()
                if (exit.result != null && exit.result.error() && value is Throwable) {
                    LOGGER.warn("[dlc-manager] KubeJS event listener failed on {}", handler, value)
                    return EventResult.PASS
                }
                exit.result ?: EventResult.PASS
            } catch (_: LinkageError) {
                handler.post(type, event)
            } catch (error: Throwable) {
                LOGGER.warn("[dlc-manager] KubeJS event listener failed on {}", handler, error)
                EventResult.PASS
            }
        }
    }

    class BeforeStateChangeEventJS(
        private val delegate: DlcControlEvents.BeforeStateChangeEvent,
    ) : EventJS() {
        fun isEnabled(): Boolean = delegate.isEnabled()
        fun getTargets(): List<String> = delegate.getTargets()
        fun getItems(): List<DlcItemView> = delegate.getItems()
        fun getLinkedItems(): List<DlcItemView> = delegate.getLinkedItems()
        fun getSource(): String = delegate.getSource()
    }

    class StateChangedEventJS(
        private val delegate: DlcControlEvents.StateChangedEvent,
    ) : EventJS() {
        fun isEnabled(): Boolean = delegate.isEnabled()
        fun getChanges(): List<DlcChangeView> = delegate.getChanges()
        fun getLinkedChanges(): List<DlcChangeView> = delegate.getLinkedChanges()
        fun getSource(): String = delegate.getSource()
    }

    class BeforeApplyEventJS(
        private val delegate: DlcControlEvents.BeforeApplyEvent,
    ) : EventJS() {
        fun getMode(): String = delegate.getMode()
        fun getPendingItems(): List<DlcItemView> = delegate.getPendingItems()
        fun isRequiresRestart(): Boolean = delegate.isRequiresRestart()
        fun getSource(): String = delegate.getSource()
    }

    class AppliedEventJS(
        private val delegate: DlcControlEvents.AppliedEvent,
    ) : EventJS() {
        fun getMode(): String = delegate.getMode()
        fun getChangedCount(): Int = delegate.getChangedCount()
        fun getAppliedChanges(): List<DlcChangeView> = delegate.getAppliedChanges()
        fun isRequiresRestart(): Boolean = delegate.isRequiresRestart()
        fun isRequiresReload(): Boolean = delegate.isRequiresReload()
        fun isHotReloaded(): Boolean = delegate.isHotReloaded()
        fun isHelperScheduled(): Boolean = delegate.isHelperScheduled()
        fun getMessages(): List<String> = delegate.getMessages()
        fun getSource(): String = delegate.getSource()
    }

    class PresetChangedEventJS(
        private val delegate: DlcControlEvents.PresetChangedEvent,
    ) : EventJS() {
        fun getPresetId(): String = delegate.getPresetId()
        fun getPresetName(): String = delegate.getPresetName()
        fun isEnabled(): Boolean = delegate.isEnabled()
        fun getStatus(): String = delegate.getStatus()
        fun getSource(): String = delegate.getSource()
    }

    class ReloadTriggeredEventJS(
        private val delegate: DlcControlEvents.ReloadTriggeredEvent,
    ) : EventJS() {
        fun getKind(): String = delegate.getKind()
        fun getPhase(): String = delegate.getPhase()
        fun getSource(): String = delegate.getSource()
    }

    class RestartPromptedEventJS(
        private val delegate: DlcControlEvents.RestartPromptedEvent,
    ) : EventJS() {
        fun getStyle(): String = delegate.getStyle()
        fun getMessage(): String = delegate.getMessage()
        fun getPendingRestartIds(): List<String> = delegate.getPendingRestartIds()
        fun getSource(): String = delegate.getSource()
    }
}
//?} else if neoforge {
/*import com.cozooo.dlc_manager.core.control.DlcControlEvents
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView
import com.mojang.logging.LogUtils
import dev.latvian.mods.kubejs.event.EventExit
import dev.latvian.mods.kubejs.event.EventGroup
import dev.latvian.mods.kubejs.event.EventGroupRegistry
import dev.latvian.mods.kubejs.event.EventHandler
import dev.latvian.mods.kubejs.event.EventHandlerContainer
import dev.latvian.mods.kubejs.event.EventResult
import dev.latvian.mods.kubejs.event.KubeEvent
import dev.latvian.mods.kubejs.script.ScriptType
import dev.latvian.mods.kubejs.script.ScriptTypePredicate

object DlcKubeJsEvents {
    private val LOGGER = LogUtils.getLogger()

    @JvmField
    val GROUP: EventGroup = EventGroup.of("DlcEvents")

    @JvmField
    val BEFORE_STATE_CHANGE: EventHandler = GROUP.add("beforeStateChange", ScriptTypePredicate.ALL) { BeforeStateChangeEventJS::class.java }.hasResult()

    @JvmField
    val STATE_CHANGED: EventHandler = GROUP.add("stateChanged", ScriptTypePredicate.ALL) { StateChangedEventJS::class.java }

    @JvmField
    val BEFORE_APPLY: EventHandler = GROUP.add("beforeApply", ScriptTypePredicate.ALL) { BeforeApplyEventJS::class.java }.hasResult()

    @JvmField
    val APPLIED: EventHandler = GROUP.add("applied", ScriptTypePredicate.ALL) { AppliedEventJS::class.java }

    @JvmField
    val PRESET_CHANGED: EventHandler = GROUP.add("presetChanged", ScriptTypePredicate.ALL) { PresetChangedEventJS::class.java }

    @JvmField
    val RELOAD_TRIGGERED: EventHandler = GROUP.add("reloadTriggered", ScriptTypePredicate.ALL) { ReloadTriggeredEventJS::class.java }

    @JvmField
    val RESTART_PROMPTED: EventHandler = GROUP.add("restartPrompted", ScriptTypePredicate.ALL) { RestartPromptedEventJS::class.java }.hasResult()

    @JvmStatic
    fun registerGroup(registry: EventGroupRegistry) {
        try {
            registry.register(GROUP)
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to register KubeJS DlcEvents group", error)
        }
    }

    @JvmStatic
    fun createListener(): DlcControlEvents.Listener = object : DlcControlEvents.Listener() {
        override fun onBeforeStateChange(event: DlcControlEvents.BeforeStateChangeEvent) {
            val result = postAll(BEFORE_STATE_CHANGE, BeforeStateChangeEventJS(event))
            if (result.interruptFalse()) {
                event.cancel(extractReason(result))
            }
        }

        override fun onStateChanged(event: DlcControlEvents.StateChangedEvent) {
            postAll(STATE_CHANGED, StateChangedEventJS(event))
        }

        override fun onBeforeApply(event: DlcControlEvents.BeforeApplyEvent) {
            val result = postAll(BEFORE_APPLY, BeforeApplyEventJS(event))
            if (result.interruptFalse()) {
                event.cancel(extractReason(result))
            }
        }

        override fun onApplied(event: DlcControlEvents.AppliedEvent) {
            postAll(APPLIED, AppliedEventJS(event))
        }

        override fun onPresetChanged(event: DlcControlEvents.PresetChangedEvent) {
            postAll(PRESET_CHANGED, PresetChangedEventJS(event))
        }

        override fun onReloadTriggered(event: DlcControlEvents.ReloadTriggeredEvent) {
            postAll(RELOAD_TRIGGERED, ReloadTriggeredEventJS(event))
        }

        override fun onRestartPrompted(event: DlcControlEvents.RestartPromptedEvent) {
            val result = postAll(RESTART_PROMPTED, RestartPromptedEventJS(event))
            if (result.interruptFalse()) {
                event.cancel(extractReason(result))
            }
        }
    }

    private fun extractReason(result: EventResult?): String {
        val value = result?.value() ?: return ""
        return value.toString()
    }

    private fun postAll(handler: EventHandler, event: KubeEvent): EventResult {
        return try {
            if (!handler.hasListeners()) {
                return EventResult.PASS
            }
            val startupHead: EventHandlerContainer?
            val serverHead: EventHandlerContainer?
            val clientHead: EventHandlerContainer?
            try {
                startupHead = findHead(handler, ScriptType.STARTUP)
                serverHead = findHead(handler, ScriptType.SERVER)
                clientHead = findHead(handler, ScriptType.CLIENT)
            } catch (_: LinkageError) {
                return fallbackPost(handler, event)
            }
            if (serverHead == null && clientHead == null) {
                return if (startupHead == null) EventResult.PASS else handler.post(ScriptType.STARTUP, event)
            }
            if (serverHead != null && clientHead == null) {
                return handler.post(ScriptType.SERVER, event)
            }
            if (clientHead != null && serverHead == null) {
                return handler.post(ScriptType.CLIENT, event)
            }
            if (serverHead == null || clientHead == null) {
                return EventResult.PASS
            }
            if (startupHead == null) {
                val serverResult = handler.post(ScriptType.SERVER, event)
                if (isInterrupted(serverResult)) {
                    return serverResult
                }
                return handler.post(ScriptType.CLIENT, event)
            }
            val startupResult = handler.post(ScriptType.STARTUP, event)
            if (isInterrupted(startupResult)) {
                return startupResult
            }
            val serverResult = runHead(ScriptType.SERVER, handler, serverHead, event)
            if (isInterrupted(serverResult)) {
                return serverResult
            }
            runHead(ScriptType.CLIENT, handler, clientHead, event)
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] Failed to dispatch KubeJS event on {}", handler, error)
            EventResult.PASS
        }
    }

    private fun fallbackPost(handler: EventHandler, event: KubeEvent): EventResult {
        val serverResult = handler.post(ScriptType.SERVER, event)
        if (isInterrupted(serverResult)) {
            return serverResult
        }
        return handler.post(ScriptType.CLIENT, event)
    }

    private fun findHead(handler: EventHandler, type: ScriptType): EventHandlerContainer? {
        var found: EventHandlerContainer? = null
        handler.forEachListener(type) { container ->
            if (found == null) {
                found = container
            }
        }
        return found
    }

    private fun isInterrupted(result: EventResult?): Boolean =
        result != null && (result.interruptFalse() || result.interruptTrue() || result.interruptDefault())

    private fun runHead(type: ScriptType, handler: EventHandler, head: EventHandlerContainer, event: KubeEvent): EventResult {
        return try {
            head.handle(type.console, handler, event)
        } catch (exit: EventExit) {
            val result = try {
                exit.result
            } catch (_: NullPointerException) {
                null
            }
            val value = result?.value()
            if (value is Throwable) {
                LOGGER.warn("[dlc-manager] KubeJS event listener failed on {}", handler, value)
                return EventResult.PASS
            }
            result ?: EventResult.PASS
        } catch (_: LinkageError) {
            handler.post(type, event)
        } catch (error: Throwable) {
            LOGGER.warn("[dlc-manager] KubeJS event listener failed on {}", handler, error)
            EventResult.PASS
        }
    }

    class BeforeStateChangeEventJS(
        private val delegate: DlcControlEvents.BeforeStateChangeEvent,
    ) : KubeEvent {
        fun isEnabled(): Boolean = delegate.isEnabled()
        fun getTargets(): List<String> = delegate.getTargets()
        fun getItems(): List<DlcItemView> = delegate.getItems()
        fun getLinkedItems(): List<DlcItemView> = delegate.getLinkedItems()
        fun getSource(): String = delegate.getSource()
    }

    class StateChangedEventJS(
        private val delegate: DlcControlEvents.StateChangedEvent,
    ) : KubeEvent {
        fun isEnabled(): Boolean = delegate.isEnabled()
        fun getChanges(): List<DlcChangeView> = delegate.getChanges()
        fun getLinkedChanges(): List<DlcChangeView> = delegate.getLinkedChanges()
        fun getSource(): String = delegate.getSource()
    }

    class BeforeApplyEventJS(
        private val delegate: DlcControlEvents.BeforeApplyEvent,
    ) : KubeEvent {
        fun getMode(): String = delegate.getMode()
        fun getPendingItems(): List<DlcItemView> = delegate.getPendingItems()
        fun isRequiresRestart(): Boolean = delegate.isRequiresRestart()
        fun getSource(): String = delegate.getSource()
    }

    class AppliedEventJS(
        private val delegate: DlcControlEvents.AppliedEvent,
    ) : KubeEvent {
        fun getMode(): String = delegate.getMode()
        fun getChangedCount(): Int = delegate.getChangedCount()
        fun getAppliedChanges(): List<DlcChangeView> = delegate.getAppliedChanges()
        fun isRequiresRestart(): Boolean = delegate.isRequiresRestart()
        fun isRequiresReload(): Boolean = delegate.isRequiresReload()
        fun isHotReloaded(): Boolean = delegate.isHotReloaded()
        fun isHelperScheduled(): Boolean = delegate.isHelperScheduled()
        fun getMessages(): List<String> = delegate.getMessages()
        fun getSource(): String = delegate.getSource()
    }

    class PresetChangedEventJS(
        private val delegate: DlcControlEvents.PresetChangedEvent,
    ) : KubeEvent {
        fun getPresetId(): String = delegate.getPresetId()
        fun getPresetName(): String = delegate.getPresetName()
        fun isEnabled(): Boolean = delegate.isEnabled()
        fun getStatus(): String = delegate.getStatus()
        fun getSource(): String = delegate.getSource()
    }

    class ReloadTriggeredEventJS(
        private val delegate: DlcControlEvents.ReloadTriggeredEvent,
    ) : KubeEvent {
        fun getKind(): String = delegate.getKind()
        fun getPhase(): String = delegate.getPhase()
        fun getSource(): String = delegate.getSource()
    }

    class RestartPromptedEventJS(
        private val delegate: DlcControlEvents.RestartPromptedEvent,
    ) : KubeEvent {
        fun getStyle(): String = delegate.getStyle()
        fun getMessage(): String = delegate.getMessage()
        fun getPendingRestartIds(): List<String> = delegate.getPendingRestartIds()
        fun getSource(): String = delegate.getSource()
    }
}
*///?}
