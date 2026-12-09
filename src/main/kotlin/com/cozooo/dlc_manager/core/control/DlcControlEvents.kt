package com.cozooo.dlc_manager.core.control

import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcChangeView
import com.cozooo.dlc_manager.core.control.DlcControlModels.DlcItemView
import com.mojang.logging.LogUtils
import java.util.concurrent.CopyOnWriteArrayList

object DlcControlEvents {
    private val LOGGER = LogUtils.getLogger()
    private val listeners = CopyOnWriteArrayList<Listener>()

    @JvmStatic
    fun register(listener: Listener?) {
        if (listener != null) {
            listeners.addIfAbsent(listener)
        }
    }

    @JvmStatic
    fun unregister(listener: Listener?) {
        if (listener != null) {
            listeners.remove(listener)
        }
    }

    @JvmStatic
    fun clear() {
        listeners.clear()
    }

    @JvmStatic
    fun fireBeforeStateChange(
        enabled: Boolean,
        targets: List<String>?,
        items: List<DlcItemView>?,
        linkedItems: List<DlcItemView>?,
        source: String?,
    ): BeforeStateChangeEvent {
        val event = BeforeStateChangeEvent(enabled, targets, items, linkedItems, source)
        for (listener in listeners) {
            try {
                listener.onBeforeStateChange(event)
                if (event.isCancelled()) {
                    break
                }
            } catch (error: Throwable) {
                LOGGER.warn("[dlc-manager] listener failed on BeforeStateChangeEvent", error)
            }
        }
        return event
    }

    @JvmStatic
    fun fireStateChanged(
        enabled: Boolean,
        changes: List<DlcChangeView>?,
        linkedChanges: List<DlcChangeView>?,
        source: String?,
    ) {
        val event = StateChangedEvent(enabled, changes, linkedChanges, source)
        for (listener in listeners) {
            try {
                listener.onStateChanged(event)
            } catch (error: Throwable) {
                LOGGER.warn("[dlc-manager] listener failed on StateChangedEvent", error)
            }
        }
    }

    @JvmStatic
    fun fireBeforeApply(
        mode: String?,
        pendingItems: List<DlcItemView>?,
        requiresRestart: Boolean,
        source: String?,
    ): BeforeApplyEvent {
        val event = BeforeApplyEvent(mode, pendingItems, requiresRestart, source)
        for (listener in listeners) {
            try {
                listener.onBeforeApply(event)
                if (event.isCancelled()) {
                    break
                }
            } catch (error: Throwable) {
                LOGGER.warn("[dlc-manager] listener failed on BeforeApplyEvent", error)
            }
        }
        return event
    }

    @JvmStatic
    fun fireApplied(
        mode: String?,
        changedCount: Int,
        appliedChanges: List<DlcChangeView>?,
        requiresRestart: Boolean,
        requiresReload: Boolean,
        hotReloaded: Boolean,
        helperScheduled: Boolean,
        messages: List<String>?,
        source: String?,
    ) {
        val event = AppliedEvent(
            mode,
            changedCount,
            appliedChanges,
            requiresRestart,
            requiresReload,
            hotReloaded,
            helperScheduled,
            messages,
            source,
        )
        for (listener in listeners) {
            try {
                listener.onApplied(event)
            } catch (error: Throwable) {
                LOGGER.warn("[dlc-manager] listener failed on AppliedEvent", error)
            }
        }
    }

    @JvmStatic
    fun firePresetChanged(presetId: String?, presetName: String?, enabled: Boolean, status: String?, source: String?) {
        val event = PresetChangedEvent(presetId, presetName, enabled, status, source)
        for (listener in listeners) {
            try {
                listener.onPresetChanged(event)
            } catch (error: Throwable) {
                LOGGER.warn("[dlc-manager] listener failed on PresetChangedEvent", error)
            }
        }
    }

    @JvmStatic
    fun fireReloadTriggered(kind: String?, phase: String?, source: String?) {
        val event = ReloadTriggeredEvent(kind, phase, source)
        for (listener in listeners) {
            try {
                listener.onReloadTriggered(event)
            } catch (error: Throwable) {
                LOGGER.warn("[dlc-manager] listener failed on ReloadTriggeredEvent", error)
            }
        }
    }

    @JvmStatic
    fun fireRestartPrompted(
        style: String?,
        message: String?,
        pendingRestartIds: List<String>?,
        source: String?,
    ): RestartPromptedEvent {
        val event = RestartPromptedEvent(style, message, pendingRestartIds, source)
        for (listener in listeners) {
            try {
                listener.onRestartPrompted(event)
                if (event.isCancelled()) {
                    break
                }
            } catch (error: Throwable) {
                LOGGER.warn("[dlc-manager] listener failed on RestartPromptedEvent", error)
            }
        }
        return event
    }

    open class Listener {
        open fun onBeforeStateChange(event: BeforeStateChangeEvent) {}
        open fun onStateChanged(event: StateChangedEvent) {}
        open fun onBeforeApply(event: BeforeApplyEvent) {}
        open fun onApplied(event: AppliedEvent) {}
        open fun onPresetChanged(event: PresetChangedEvent) {}
        open fun onReloadTriggered(event: ReloadTriggeredEvent) {}
        open fun onRestartPrompted(event: RestartPromptedEvent) {}
    }

    class BeforeStateChangeEvent(
        private val enabledValue: Boolean,
        targets: List<String>?,
        items: List<DlcItemView>?,
        linkedItems: List<DlcItemView>?,
        source: String?,
    ) {
        private val targetsValue = targets?.toList() ?: emptyList()
        private val itemsValue = items?.toList() ?: emptyList()
        private val linkedItemsValue = linkedItems?.toList() ?: emptyList()
        private val sourceValue = source ?: ""
        private var cancelledValue = false
        private var cancelReasonValue = ""

        fun isEnabled(): Boolean = enabledValue
        fun getTargets(): List<String> = targetsValue
        fun getItems(): List<DlcItemView> = itemsValue
        fun getLinkedItems(): List<DlcItemView> = linkedItemsValue
        fun getSource(): String = sourceValue
        fun isCancelled(): Boolean = cancelledValue
        fun getCancelReason(): String = cancelReasonValue

        fun cancel() {
            cancel("")
        }

        fun cancel(reason: String?) {
            cancelledValue = true
            cancelReasonValue = reason ?: ""
        }
    }

    class StateChangedEvent(
        private val enabledValue: Boolean,
        changes: List<DlcChangeView>?,
        linkedChanges: List<DlcChangeView>?,
        source: String?,
    ) {
        private val changesValue = changes?.toList() ?: emptyList()
        private val linkedChangesValue = linkedChanges?.toList() ?: emptyList()
        private val sourceValue = source ?: ""

        fun isEnabled(): Boolean = enabledValue
        fun getChanges(): List<DlcChangeView> = changesValue
        fun getLinkedChanges(): List<DlcChangeView> = linkedChangesValue
        fun getSource(): String = sourceValue
    }

    class BeforeApplyEvent(
        mode: String?,
        pendingItems: List<DlcItemView>?,
        private val requiresRestartValue: Boolean,
        source: String?,
    ) {
        private val modeValue = mode ?: ""
        private val pendingItemsValue = pendingItems?.toList() ?: emptyList()
        private val sourceValue = source ?: ""
        private var cancelledValue = false
        private var cancelReasonValue = ""

        fun getMode(): String = modeValue
        fun getPendingItems(): List<DlcItemView> = pendingItemsValue
        fun isRequiresRestart(): Boolean = requiresRestartValue
        fun getSource(): String = sourceValue
        fun isCancelled(): Boolean = cancelledValue
        fun getCancelReason(): String = cancelReasonValue

        fun cancel() {
            cancel("")
        }

        fun cancel(reason: String?) {
            cancelledValue = true
            cancelReasonValue = reason ?: ""
        }
    }

    class AppliedEvent(
        mode: String?,
        private val changedCountValue: Int,
        appliedChanges: List<DlcChangeView>?,
        private val requiresRestartValue: Boolean,
        private val requiresReloadValue: Boolean,
        private val hotReloadedValue: Boolean,
        private val helperScheduledValue: Boolean,
        messages: List<String>?,
        source: String?,
    ) {
        private val modeValue = mode ?: ""
        private val appliedChangesValue = appliedChanges?.toList() ?: emptyList()
        private val messagesValue = messages?.toList() ?: emptyList()
        private val sourceValue = source ?: ""

        fun getMode(): String = modeValue
        fun getChangedCount(): Int = changedCountValue
        fun getAppliedChanges(): List<DlcChangeView> = appliedChangesValue
        fun isRequiresRestart(): Boolean = requiresRestartValue
        fun isRequiresReload(): Boolean = requiresReloadValue
        fun isHotReloaded(): Boolean = hotReloadedValue
        fun isHelperScheduled(): Boolean = helperScheduledValue
        fun getMessages(): List<String> = messagesValue
        fun getSource(): String = sourceValue
    }

    class PresetChangedEvent(
        presetId: String?,
        presetName: String?,
        private val enabledValue: Boolean,
        status: String?,
        source: String?,
    ) {
        private val presetIdValue = presetId ?: ""
        private val presetNameValue = presetName ?: ""
        private val statusValue = status ?: ""
        private val sourceValue = source ?: ""

        fun getPresetId(): String = presetIdValue
        fun getPresetName(): String = presetNameValue
        fun isEnabled(): Boolean = enabledValue
        fun getStatus(): String = statusValue
        fun getSource(): String = sourceValue
    }

    class ReloadTriggeredEvent(
        kind: String?,
        phase: String?,
        source: String?,
    ) {
        private val kindValue = kind ?: ""
        private val phaseValue = phase ?: ""
        private val sourceValue = source ?: ""

        fun getKind(): String = kindValue
        fun getPhase(): String = phaseValue
        fun getSource(): String = sourceValue
    }

    class RestartPromptedEvent(
        style: String?,
        message: String?,
        pendingRestartIds: List<String>?,
        source: String?,
    ) {
        private val styleValue = style ?: ""
        private val messageValue = message ?: ""
        private val pendingRestartIdsValue = pendingRestartIds?.toList() ?: emptyList()
        private val sourceValue = source ?: ""
        private var cancelledValue = false
        private var cancelReasonValue = ""

        fun getStyle(): String = styleValue
        fun getMessage(): String = messageValue
        fun getPendingRestartIds(): List<String> = pendingRestartIdsValue
        fun getSource(): String = sourceValue
        fun isCancelled(): Boolean = cancelledValue
        fun getCancelReason(): String = cancelReasonValue

        fun cancel() {
            cancel("")
        }

        fun cancel(reason: String?) {
            cancelledValue = true
            cancelReasonValue = reason ?: ""
        }
    }
}
