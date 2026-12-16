package com.cozooo.dlc_manager.client.preset

import com.cozooo.dclanguage.DcDocument
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcDcFormatUtil.Record
import java.io.IOException
import java.nio.file.FileVisitResult.CONTINUE
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.visitFileTree

object DlcPresetLoader {
    @JvmStatic
    @JvmOverloads
    @OptIn(ExperimentalPathApi::class)
    fun loadAll(roots: List<Path>? = DlcConfig.getDlcRoots(), migrate: Boolean = true): List<DlcPresetEntry> {
        val entries = mutableListOf<DlcPresetEntry>()
        for (root in roots.orEmpty().distinct()) {
            val directory = ensurePresetRoot(root)?.takeIf { it.isDirectory() } ?: continue
            try {
                directory.visitFileTree {
                    onVisitFile { path, _ ->
                        if (DlcDcConfigIO.isDc(path)) readEntry(path, migrate)?.let(entries::add)
                        CONTINUE
                    }
                }
            } catch (_: IOException) {
            }
        }
        entries.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.fileName.orEmpty() })
        return entries
    }

    @JvmStatic
    fun ensurePresetRoot(dlcRoot: Path?): Path? = dlcRoot?.resolve("preset")?.also {
        try {
            it.createDirectories()
        } catch (_: IOException) {
        }
    }

    private fun readEntry(path: Path, migrate: Boolean): DlcPresetEntry? {
        val document = DlcDcFormatUtil.readDocument(path) ?: return null
        val root = Record(document.root())
        val basic = root.category("basic")
        val fileName = DlcDcFormatUtil.stripConfigExtension(path.name)
        val identifier = basic?.text("identifier")?.trim()?.takeIf(String::isNotEmpty)
        val id = identifier ?: root.text("identifier")?.trim()?.takeIf(String::isNotEmpty) ?: fileName
        val legacyAlarm = root.boolean("alarm")
        val alarm = basic?.boolean("alarm") ?: legacyAlarm ?: false
        val enable = root.relationNames("dependencies", "enable")
        val conflicts = root.relationNames("conflicts")
        val alarmTip = if (alarm) root.translations("Alarm") else emptyMap()
        val legacy = identifier == null || "identifier" in root || legacyAlarm != null || "enable" in root ||
            ("conflicts" in root && root.category("conflicts") == null)
        if (migrate && legacy) {
            root.remove("identifier", "enable")
            if (legacyAlarm != null) root.removeField("alarm")
            root.updateCategory("basic") {
                this["identifier"] = id
                this["alarm"] = alarm
            }
            root.mergeRelations("dependencies", enable)
            if (root.category("conflicts") == null) root.mergeRelations("conflicts", conflicts)
            document.saveMigration(path)
        }
        return DlcPresetEntry(
            id, fileName, path, root.translations("DisplayName"), root.translations("tip"),
            alarmTip, enable, conflicts, alarm, DlcPresetStatus.OFF,
        )
    }

    private fun Record.translations(key: String): Map<String, String> = buildMap {
        category(key)?.forEachText { language, text ->
            DlcDcConfigIO.normalizeLangKey(language)?.let { put(it, text) }
        }
    }

    private fun DcDocument.saveMigration(path: Path) {
        try {
            asSection("basic").asSection("dependencies").asSection("conflicts")
            DlcDcFormatUtil.writeDocument(path, this)
        } catch (_: IOException) {
        } catch (_: IllegalArgumentException) {
        } catch (_: IllegalStateException) {
        }
    }
}
