package com.cozooo.dlc_manager.client.sync

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.core.*
import com.cozooo.dlc_manager.sync.DlcSyncFailure
import com.cozooo.dlc_manager.sync.DlcSyncModel.*
import com.google.gson.JsonObject
import java.nio.file.Path
import java.nio.charset.StandardCharsets
import kotlin.io.path.exists

internal object DlcSyncSettings {
    @JvmStatic fun item(key: String, path: Path): Item {
        val values = DlcDcJsonBridge.toGsonObject(DlcConfig.buildSyncConfig(read(path)))
        val bytes = values.toString().toByteArray(StandardCharsets.UTF_8)
        return Item(key, "config", File(key, bytes.size.toLong(), DlcFileMatch.hash(java.io.ByteArrayInputStream(bytes))), emptyList(), null,
            emptyMap(), emptyMap(), null, values)
    }
    private fun read(path: Path): DcObject = if (path.exists()) DcDocuments.read(path).toObject() else DcObject()
    @JvmStatic fun write(path: Path, incoming: JsonObject, journal: Journal) {
        val incomingDc = DlcDcJsonBridge.fromGsonObject(incoming)
        val values = DlcConfig.buildSyncConfig(incomingDc)
        val original = read(path)
        val previous = DlcConfig.buildSyncConfig(original)
        for ((section, entries) in values.entrySet()) {
            val category = existingKey(original, section)
            var target = DlcDcConfigIO.getObjectIgnoreCase(original, category)
            val incomingSection = DlcDcConfigIO.getObjectIgnoreCase(incomingDc, section)
            val previousSection = previous.getObject(section)
            for ((key, value) in entries.asObject().entrySet()) {
                if (DlcDcConfigIO.getIgnoreCase(incomingSection, key) == null || value == previousSection?.get(key)) continue
                val destination = target ?: DcObject().also { target = it; original.put(category, it) }
                if (section == "modpack" && key == "updateGitRepo" && DlcDcConfigIO.getIgnoreCase(destination, "updateGithubRepo") != null) destination.put(existingKey(destination, "updateGithubRepo"), value.deepCopy())
                destination.put(existingKey(destination, key), value.deepCopy())
            }
        }
        journal.capture(path)
        path.ensureParentDirectories()
        if (!DlcDcConfigIO.write(path, original, DlcDcConfigIO.Layout.GENERIC)) throw DlcSyncFailure("settings_save")
    }
    private fun existingKey(obj: DcObject, key: String) = obj.keySet().firstOrNull { it.equals(key, true) } ?: key
}
