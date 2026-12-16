package com.cozooo.dlc_manager.client.update

import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcPaths
import java.nio.file.Path
import kotlin.io.path.exists

class DlcUpdateVersion(
    var base: String? = null,
    var dlc: String? = null,
    var rollbackFrom: String? = null,
    var changelogShown: String? = null,
) {
    fun save(dlcRoot: Path?) {
        if (dlcRoot == null) return
        DlcDcFormatUtil.editRecord(DlcPaths.resolveVersionConfigPath(dlcRoot)) {
            remove("base", "rollbackFrom", "changelogShown")
            this["version"] = base?.takeIf(String::isNotBlank) ?: DEFAULT_VERSION
            this["dlc"] = dlc?.takeIf(String::isNotBlank)
            this["rollback_from"] = rollbackFrom?.takeIf(String::isNotBlank)
            this["changelog_shown"] = changelogShown?.takeIf(String::isNotBlank)
        }
    }

    var version: String? by ::base

    var modpack: String?
        get() = DlcConfig.getModpack()
        set(value) = DlcConfig.setModpack(value)

    companion object {
        private const val DEFAULT_VERSION = "1.0.0"

        @JvmStatic
        fun load(dlcRoot: Path?): DlcUpdateVersion {
            val fallback = DlcUpdateVersion(base = DEFAULT_VERSION)
            if (dlcRoot == null) return fallback
            val path = DlcPaths.resolveVersionConfigPath(dlcRoot)
            if (!path.exists()) return fallback.apply { save(dlcRoot) }
            val record = DlcDcFormatUtil.readRecord(path) ?: return fallback
            val canonical = record.text("version")?.takeIf(String::isNotBlank)
            val legacy = record.text("base")?.takeIf(String::isNotBlank)
            if (canonical == null && legacy != null) {
                DlcDcFormatUtil.editRecord(path) {
                    remove("base")
                    this["version"] = legacy
                }
            }
            return DlcUpdateVersion(
                base = canonical ?: legacy ?: DEFAULT_VERSION,
                dlc = record.text("dlc")?.takeIf(String::isNotBlank),
                rollbackFrom = record.text("rollback_from")?.takeIf(String::isNotBlank) ?: record.text("rollbackFrom"),
                changelogShown = record.text("changelog_shown")?.takeIf(String::isNotBlank) ?: record.text("changelogShown"),
            )
        }
    }
}
