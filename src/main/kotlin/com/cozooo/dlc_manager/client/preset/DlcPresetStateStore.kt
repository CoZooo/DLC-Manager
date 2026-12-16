package com.cozooo.dlc_manager.client.preset

import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcStateConfig
import java.nio.file.Path

object DlcPresetStateStore {
    private const val PRESETS_KEY = "presets"

    @JvmStatic
    fun getStatePath(): Path = DlcConfig.getDlcRoot().resolve("tmp/state.dc")

    @JvmStatic
    fun loadPresetStatus(): MutableMap<String, DlcPresetStatus> {
        val presets = DlcDcFormatUtil.readRecord(getStatePath())?.category(PRESETS_KEY)
            ?: DlcDcFormatUtil.readRecord(DlcStateConfig.legacyStatePath())?.category(PRESETS_KEY)
        return linkedMapOf<String, DlcPresetStatus>().apply {
            presets?.forEachText { id, value -> put(id, DlcPresetStatus.fromString(value)) }
        }
    }

    @JvmStatic
    fun savePresetStatus(statuses: Map<String, DlcPresetStatus?>?) {
        val entries = buildMap {
            for ((id, status) in statuses.orEmpty()) {
                if (!id.isNullOrBlank() && status != null) put(id, status.toConfigValue())
            }
        }
        DlcStateConfig.editStateFile(getStatePath()) {
            updateCategory(PRESETS_KEY) { replaceEntries(entries) }
        }
    }
}
