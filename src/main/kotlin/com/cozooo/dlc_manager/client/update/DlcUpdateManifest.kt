package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcNull
import com.cozooo.dclanguage.DcNumber
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcValue
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import com.cozooo.dlc_manager.core.DlcDcJsonBridge
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.stream.JsonReader
import java.io.IOException
import kotlin.io.path.bufferedReader
import kotlin.io.path.exists
import java.nio.file.Path
import java.util.Locale
import java.util.regex.Pattern

class DlcUpdateManifest {
    private val unknown = mutableListOf<String>()
    val unknownParameters: List<String> get() = unknown.toList()
    var version: VersionInfo? = null
        private set
    var fileOps: FileOps? = null
        private set
    var isHidden = false
        private set
    var isUpdateDLCM = false
        private set
    var updateDLCMVersion: String? = null
        private set
    var changelog: Map<String, String> = emptyMap()
        private set
    var updateOps = UpdateOps()
        private set

    fun resolveChangelog(lang: String?): String =
        DlcDcConfigIO.normalizeLangKey(lang)?.let(changelog::get)
            ?: changelog["en_us"] ?: changelog.values.firstOrNull().orEmpty()

    class VersionInfo(
        val platform: String = "universal",
        val base: String? = null,
        val baseNew: String? = null,
        val dlcOld: String? = null,
        val dlcNew: String? = null,
    ) {
        val version get() = base
        val versionNew get() = baseNew
    }

    class FileOps {
        val del = mutableListOf<String>()
        val deleteHashes = mutableMapOf<String, String>()
        val add = mutableMapOf<String, AddEntry>()
        val move = mutableMapOf<String, String>()
        val modify = mutableListOf<ModifyEntry>()
    }

    class UpdateOps {
        val info = mutableMapOf<String, UpdateEntry>()
        val remote = mutableMapOf<String, UpdateEntry>()
        val required = mutableMapOf<String, UpdateEntry>()
        val preset = mutableMapOf<String, UpdateEntry>()
    }

    class UpdateEntry(
        val curseforge: String? = null,
        val modrinth: String? = null,
        val fields: MutableMap<String, DcValue> = mutableMapOf(),
    )

    class AddEntry(
        val sourcePath: String? = null,
        val appliedTarget: String? = null,
        val overrideMode: OverrideMode = OverrideMode.TRUE,
        val isSourceDir: Boolean = false,
    )

    class ModifyEntry(
        val targetPath: String? = null,
        val find: String? = null,
        val normalizedFind: String? = null,
        val replace: String? = null,
        val which: WhichSpec = WhichSpec.all(),
    )

    enum class OverrideMode {
        TRUE,
        FALSE,
        ALL,
        NONE,
    }

    sealed class WhichSpec {
        val isAll get() = this === All
        val isLast get() = this === Last
        open val indexes: List<Int> get() = emptyList()

        data object All : WhichSpec()
        data object Last : WhichSpec()
        class Selected(override val indexes: List<Int>) : WhichSpec()

        companion object {
            @JvmStatic fun all(): WhichSpec = All
            @JvmStatic fun last(): WhichSpec = Last
            @JvmStatic fun indexes(indexes: List<Int>?): WhichSpec = Selected(indexes.orEmpty())
        }
    }

    private class UpdateDLCMConfig {
        var enabled = false
        var version: String? = null
    }

    companion object {
        private val GSON: Gson = GsonBuilder().create()
        private val LAST_JSON_PAIR: Pattern = Pattern.compile("\".*?\"\\s*:\\s*\".*?\"")

        @JvmStatic
        @Suppress("DEPRECATION")
        fun load(updateJson: Path?): DlcUpdateManifest? {
            if (updateJson == null || !updateJson.exists()) {
                return null
            }
            if (DlcDcFormatUtil.isDcName(updateJson.fileName?.toString())) {
                return fromDcObject(DlcUpdateDcParser.parse(updateJson))
            }
            val obj = try {
                updateJson.bufferedReader().use { reader ->
                    val jsonReader = JsonReader(reader)
                    jsonReader.isLenient = true
                    GSON.fromJson(jsonReader, JsonObject::class.java)
                }
            } catch (_: IOException) {
                return null
            }
            return fromDcObject(DlcDcJsonBridge.fromGsonObjectOrNull(obj))
        }

        @JvmStatic
        fun fromDcObject(source: DcObject?): DlcUpdateManifest? {
            if (source == null) {
                return null
            }
            val manifest = DlcUpdateManifest()
            DlcDcConfigIO.canonicalizeAliases(source)
            val obj = DlcUpdateCompatibility.knownFields(source, manifest.unknown)
            manifest.version = parseVersion(DlcDcConfigIO.getObjectIgnoreCase(obj, "version"))
            manifest.isHidden = getBoolean(obj, "hidden", false)
            val updateDLCMConfig = parseUpdateDLCM(DlcDcConfigIO.getIgnoreCase(obj, "UpdateDLCM"))
            manifest.isUpdateDLCM = updateDLCMConfig.enabled
            manifest.updateDLCMVersion = updateDLCMConfig.version
            val fileObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "file")
            manifest.fileOps = parseFileOps(fileObj)
            manifest.updateOps = parseUpdateOps(DlcDcConfigIO.getIgnoreCase(obj, "update"))
            manifest.changelog = parseChangelog(DlcDcConfigIO.getIgnoreCase(obj, "changelog"))
            if (manifest.changelog.isEmpty() && fileObj != null && DlcDcConfigIO.hasIgnoreCase(fileObj, "changelog")) {
                manifest.changelog = parseChangelog(DlcDcConfigIO.getIgnoreCase(fileObj, "changelog"))
            }
            return manifest
        }

        private fun parseVersion(obj: DcObject?): VersionInfo {
            if (obj == null) return VersionInfo()
            return VersionInfo(
                platform = normalizePlatform(getString(obj, "platform")),
                base = firstNonBlank(getString(obj, "version"), getString(obj, "base")),
                baseNew = firstNonBlank(getString(obj, "version_new"), getString(obj, "base_new")),
                dlcOld = firstNonBlank(getString(obj, "dlc"), getString(obj, "dlc_old")),
                dlcNew = getString(obj, "dlc_new"),
            )
        }

        private fun firstNonBlank(primary: String?, fallback: String?): String? {
            return if (primary.isNullOrBlank()) fallback else primary
        }

        private fun parseChangelog(element: DcValue?): Map<String, String> {
            val values: MutableMap<String, String> = LinkedHashMap()
            if (element == null || element.isNull) {
                return values
            }
            if (element.isScalar) {
                val raw = element.asString()
                if (!raw.isNullOrBlank()) {
                    values["en_us"] = raw
                }
                return values
            }
            if (element is DcObject) {
                for ((key, value) in element.entrySet()) {
                    if (value != null && value.isScalar) {
                        val raw = value.asString()
                        val normalized = DlcDcConfigIO.normalizeLangKey(key)
                        if (!raw.isNullOrBlank() && normalized != null) {
                            values[normalized] = raw
                        }
                    }
                }
            }
            return values
        }

        private fun parseUpdateDLCM(element: DcValue?): UpdateDLCMConfig {
            val config = UpdateDLCMConfig()
            if (element == null || element.isNull || !element.isScalar) {
                return config
            }
            if (element is DcBoolean) {
                config.enabled = element.value()
                return config
            }
            val raw = element.asString() ?: return config
            val value = raw.trim()
            if (value.isBlank() || value.equals("false", ignoreCase = true)) {
                return config
            }
            if (value.equals("true", ignoreCase = true)) {
                config.enabled = true
                return config
            }
            config.enabled = true
            config.version = value
            return config
        }

        private fun parseFileOps(obj: DcObject?): FileOps {
            val ops = FileOps()
            if (obj == null) {
                return ops
            }
            if (DlcDcConfigIO.hasIgnoreCase(obj, "del")) {
                val deletes = DlcDcConfigIO.getIgnoreCase(obj, "del")
                if (deletes is DcObject) {
                    for ((path, value) in deletes.entrySet()) {
                        ops.del.add(path)
                        if (value is DcObject) {
                            DlcDcConfigIO.getStringIgnoreCase(value, "hash")?.let {
                                ops.deleteHashes[path] = it
                            }
                        }
                    }
                } else {
                    ops.del.addAll(readStringArray(deletes))
                }
            }
            if (DlcDcConfigIO.hasIgnoreCase(obj, "add")) {
                val addObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "add")
                if (addObj != null) {
                    for ((key, value) in addObj.entrySet()) {
                        if (key.isNullOrBlank()) {
                            continue
                        }
                        val addEntry = parseAddEntry(key, value)
                        if (addEntry != null) {
                            ops.add[key] = addEntry
                        }
                    }
                }
            }
            if (DlcDcConfigIO.hasIgnoreCase(obj, "move")) {
                val moveObj = DlcDcConfigIO.getObjectIgnoreCase(obj, "move")
                if (moveObj != null) {
                    for ((from, value) in moveObj.entrySet()) {
                        if (from.isNullOrBlank() || value == null || !value.isScalar) {
                            continue
                        }
                        val to = value.asString()
                        if (to.isNullOrBlank()) {
                            continue
                        }
                        ops.move[from] = to
                    }
                }
            }
            if (DlcDcConfigIO.hasIgnoreCase(obj, "modify")) {
                val modEl = DlcDcConfigIO.getIgnoreCase(obj, "modify")
                if (modEl is DcObject) {
                    for ((key, value) in modEl.entrySet()) {
                        if (value is DcArray) {
                            for (child in value) {
                                val mod = parseModifyEntry(key, child)
                                if (mod != null) {
                                    ops.modify.add(mod)
                                }
                            }
                        } else {
                            val mod = parseModifyEntry(key, value)
                            if (mod != null) {
                                ops.modify.add(mod)
                            }
                        }
                    }
                } else if (modEl is DcArray) {
                    for (element in modEl) {
                        if (element !is DcObject) {
                            continue
                        }
                        val path = getString(element, "path")
                        if (path.isNullOrBlank()) {
                            continue
                        }
                        val mod = parseModifyEntry(path, element)
                        if (mod != null) {
                            ops.modify.add(mod)
                        }
                    }
                }
            }
            return ops
        }

        private fun parseUpdateOps(element: DcValue?): UpdateOps {
            val ops = UpdateOps()
            if (element !is DcObject) {
                return ops
            }
            fun readGroup(name: String, target: MutableMap<String, UpdateEntry>) {
                val group = DlcDcConfigIO.getObjectIgnoreCase(element, name) ?: return
                for ((key, value) in group.entrySet()) {
                    if (key.isNullOrBlank()) continue
                    target[key] = parseUpdateEntry(value) ?: continue
                }
            }
            readGroup("info", ops.info)
            readGroup("remote", ops.remote)
            readGroup("required", ops.required)
            readGroup("preset", ops.preset)
            return ops
        }

        private fun parseUpdateEntry(element: DcValue?): UpdateEntry? {
            if (element !is DcObject) {
                return null
            }
            val curseforge = getString(element, "curseforge")
            val modrinth = getString(element, "modrinth")
            val directUrl = DlcDcConfigIO.getIgnoreCase(element, "directUrl")
            val extraFields: MutableMap<String, DcValue> = LinkedHashMap()
            for ((key, value) in element.entrySet()) {
                if (key.isNullOrBlank()) {
                    continue
                }
                if (key.equals("curseforge", ignoreCase = true) ||
                    key.equals("modrinth", ignoreCase = true) ||
                    key.equals("directUrl", ignoreCase = true)
                ) {
                    continue
                }
                flattenUpdateField(key, value, extraFields)
            }
            if (directUrl != null && !extraFields.containsKey("download.directUrl")) {
                extraFields["download.directUrl"] = directUrl.deepCopy()
            }
            if (curseforge.isNullOrBlank() && modrinth.isNullOrBlank() && extraFields.isEmpty()) {
                return null
            }
            return UpdateEntry(curseforge, modrinth, extraFields)
        }

        private fun flattenUpdateField(key: String?, value: DcValue?, out: MutableMap<String, DcValue>?) {
            if (key.isNullOrBlank() || out == null) {
                return
            }
            if (value == null || value.isNull) {
                out.putIfAbsent(key, DcNull.INSTANCE)
                return
            }
            if (value !is DcObject) {
                out.putIfAbsent(key, value.deepCopy())
                return
            }
            if (value.isEmpty()) {
                out.putIfAbsent(key, DcObject())
                return
            }
            for ((childKey, childValue) in value.entrySet()) {
                if (childKey.isNullOrBlank()) {
                    continue
                }
                flattenUpdateField("$key.$childKey", childValue, out)
            }
        }

        private fun parseAddEntry(key: String?, element: DcValue?): AddEntry? {
            if (element !is DcObject) {
                return null
            }
            return AddEntry(
                sourcePath = key,
                appliedTarget = getString(element, "target"),
                overrideMode = parseOverride(DlcDcConfigIO.getIgnoreCase(element, "override")),
                isSourceDir = key?.endsWith("/") == true,
            )
        }

        private fun parseModifyEntry(path: String?, element: DcValue?): ModifyEntry? {
            if (path.isNullOrBlank() || element !is DcObject) {
                return null
            }
            val find = getString(element, "find")
            val replace = getString(element, "replace")
            if (find == null || replace == null) {
                return null
            }
            return ModifyEntry(
                targetPath = path,
                find = find,
                normalizedFind = normalizeFind(find),
                replace = replace,
                which = parseWhich(DlcDcConfigIO.getIgnoreCase(element, "which")),
            )
        }

        private fun normalizeFind(find: String?): String? {
            if (find == null) {
                return null
            }
            val matcher = LAST_JSON_PAIR.matcher(find)
            var last: String? = null
            while (matcher.find()) {
                last = matcher.group()
            }
            if (!last.isNullOrBlank()) {
                return last.trim()
            }
            return find.trim()
        }

        private fun parseOverride(element: DcValue?): OverrideMode {
            if (element == null || element.isNull || !element.isScalar) {
                return OverrideMode.TRUE
            }
            if (element is DcBoolean) {
                return if (element.value()) OverrideMode.TRUE else OverrideMode.FALSE
            }
            val raw = element.asString() ?: return OverrideMode.TRUE
            return when (raw.trim().lowercase(Locale.ROOT)) {
                "all" -> OverrideMode.ALL
                "none" -> OverrideMode.NONE
                "false" -> OverrideMode.FALSE
                else -> OverrideMode.TRUE
            }
        }

        private fun parseWhich(element: DcValue?): WhichSpec {
            if (element == null || element.isNull) return WhichSpec.All
            if (element is DcNumber) {
                val index = element.asInt()
                return if (index == -1) WhichSpec.Last else WhichSpec.Selected(listOf(index))
            }
            if (element.isScalar) {
                val raw = element.asString()?.trim() ?: return WhichSpec.All
                if (raw.equals("last", ignoreCase = true)) return WhichSpec.Last
                val indexes = raw.split(',').mapNotNull { it.trim().toIntOrNull() }
                return when {
                    -1 in indexes -> WhichSpec.Last
                    indexes.isEmpty() -> WhichSpec.All
                    else -> WhichSpec.Selected(indexes)
                }
            }
            if (element !is DcArray) return WhichSpec.All
            val indexes = mutableListOf<Int>()
            var last = false
            for (child in element) {
                if (child == null || !child.isScalar) continue
                when (val spec = parseWhich(child)) {
                    WhichSpec.All -> return WhichSpec.All
                    WhichSpec.Last -> last = true
                    is WhichSpec.Selected -> indexes += spec.indexes
                }
            }
            return when {
                last -> WhichSpec.Last
                indexes.isEmpty() -> WhichSpec.All
                else -> WhichSpec.Selected(indexes)
            }
        }

        private fun readStringArray(element: DcValue?): List<String> {
            val values: MutableList<String> = ArrayList()
            if (element == null || element.isNull) {
                return values
            }
            if (element.isScalar) {
                element.asString()?.let(values::add)
                return values
            }
            if (element is DcArray) {
                for (child in element) {
                    if (child == null || child.isNull) {
                        continue
                    }
                    if (child.isScalar) {
                        child.asString()?.let(values::add)
                    }
                }
            }
            return values
        }

        private fun getString(obj: DcObject, key: String): String? {
            return DlcDcConfigIO.getStringIgnoreCase(obj, key)
        }

        private fun getBoolean(obj: DcObject, key: String, fallback: Boolean): Boolean {
            return DlcDcConfigIO.getBooleanIgnoreCase(obj, key, fallback)
        }

        private fun normalizePlatform(value: String?): String {
            if (value == null) {
                return "universal"
            }
            val normalized = value.trim().lowercase(Locale.ROOT)
            if (normalized == "client" || normalized == "server" || normalized == "universal") {
                return normalized
            }
            return "universal"
        }
    }
}
