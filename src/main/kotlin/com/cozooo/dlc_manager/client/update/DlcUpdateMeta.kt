package com.cozooo.dlc_manager.client.update

import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import java.nio.file.Path

class DlcUpdateMeta {
    var dlcOld: String? = null
    var dlcNew: String? = null
    var baseOld: String? = null
    var baseNew: String? = null
    var timestamp: String? = null
    @get:JvmName("isHidden")
    var hidden = false
    val changelog = mutableMapOf<String, String>()
    val restorePaths = mutableListOf<String>()
    val createdPaths = mutableListOf<String>()
    var versionOld: String? by ::baseOld
    var versionNew: String? by ::baseNew

    internal val targetBase get() = baseNew?.takeUnless { it.isBlank() } ?: baseOld
    internal val targetDlc get() = dlcNew?.takeUnless { it.isBlank() } ?: dlcOld

    fun save(metaPath: Path?) {
        val path = DlcDcFormatUtil.toDcPath(metaPath) ?: return
        DlcDcFormatUtil.editRecord(path) {
            remove("base_old", "base_new", "isHidden")
            this["dlc_old"] = dlcOld.orEmpty()
            this["dlc_new"] = dlcNew.orEmpty()
            this["version_old"] = baseOld?.takeIf(String::isNotBlank)
            this["version_new"] = baseNew?.takeIf(String::isNotBlank)
            this["timestamp"] = timestamp.orEmpty()
            this["hidden"] = hidden
            this["changelog"] = changelog
            this["restore"] = restorePaths
            this["created"] = createdPaths
        }
    }

    fun setChangelog(values: Map<out String?, String?>?) {
        changelog.clear()
        values?.forEach { (key, value) ->
            if (!key.isNullOrBlank() && !value.isNullOrBlank()) changelog[key.lowercase()] = value
        }
    }

    fun resolveChangelog(lang: String?): String =
        DlcDcConfigIO.normalizeLangKey(lang)?.let(changelog::get)
            ?: changelog["en_us"] ?: changelog.values.firstOrNull().orEmpty()

    companion object {
        @JvmStatic
        fun load(metaPath: Path?): DlcUpdateMeta? {
            val record = DlcDcFormatUtil.readRecord(metaPath) ?: return null
            return DlcUpdateMeta().apply {
                dlcOld = record.text("dlc_old")
                dlcNew = record.text("dlc_new")
                baseOld = record.text("version_old")?.takeIf(String::isNotBlank) ?: record.text("base_old")
                baseNew = record.text("version_new")?.takeIf(String::isNotBlank) ?: record.text("base_new")
                timestamp = record.text("timestamp")
                hidden = record.flag("hidden")
                setChangelog(record.entries("changelog"))
                restorePaths += record.strings("restore")
                createdPaths += record.strings("created")
            }
        }
    }
}
