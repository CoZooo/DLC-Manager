package com.cozooo.dlc_manager.author.update

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcParseException
import com.cozooo.dclanguage.DcValue
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcDefinition
import com.cozooo.dlc_manager.core.DlcDcFormatUtil

internal class UpdateDcDelta(
    private val baseline: Map<String, PackFile>,
    private val target: Map<String, PackFile>,
    private val read: (PackFile) -> ByteArray,
) {
    private val indexes = mutableMapOf<String, Map<String, String>?>()

    fun add(updates: DcObject, change: PackChange): Boolean {
        val before = change.before ?: return false
        val after = change.after ?: return false
        val path = change.path
        if (!path.startsWith("DLC/") || !path.endsWith(".dc", ignoreCase = true) ||
            before.size > MAX_DC_BYTES || after.size > MAX_DC_BYTES
        ) return false
        val kind = path.substringAfter('/').substringBefore('/')
        if (kind !in setOf("info", "remote", "required", "preset") || !candidate(kind, path) ||
            path.startsWith("DLC/info/remote/") || path.substringAfterLast('/').lowercase() in setOf("notice.dc", "_metadata.dc")
        ) return false

        fun parse(file: PackFile): DcObject = try {
            parseDc(file)
        } catch (failure: DcParseException) {
            throw IllegalArgumentException("$path: ${failure.message}", failure)
        }
        val original = parse(before)
        val updated = parse(after)
        fun DcObject.identifier() = DlcDcConfigIO.getObjectIgnoreCase(this, "basic")?.let {
            DlcDcConfigIO.getStringIgnoreCase(it, "identifier")
        }
        val id = original.identifier()?.takeIf { it.isNotBlank() && it == it.trim() } ?: return false
        if (id != updated.identifier() || baseline[path] != before || target[path] != after) return false
        // 安装器按标识符定位文件，未勾选的文件也可能重名。
        val lookup = packPathKey(id)
        if (index(kind)?.get(lookup) != path) return false
        if (kind == "required") {
            val info = index("info") ?: return false
            if (info[lookup] == AMBIGUOUS) return false
        }

        val fields = DcObject()
        for (section in original.keySet() + updated.keySet()) {
            if (original[section] == updated[section]) continue
            val old = original.getObject(section)
            val next = updated.getObject(section) ?: return false
            // 写入 null 不等于删除字段。
            if (next.isEmpty || !next.keySet().containsAll(old?.keySet().orEmpty())) return false
            for ((name, value) in next.entrySet()) {
                if (old?.get(name) == value) continue
                val key = operation(kind, section, name, value) ?: return false
                if (fields.has(key)) return false
                fields.put(key, value)
            }
        }
        if (fields.isEmpty) return false
        val group = updates.section(kind)
        require(!group.has(id)) { "Multiple changed files have the same $kind identifier: $id" }
        group.put(id, fields)
        return true
    }

    private fun parseDc(file: PackFile): DcObject =
        DcDocuments.readText(read(file).decodeToString(throwOnInvalidSequence = true)).root()
            .also { DlcDcConfigIO.canonicalizeAliases(it) }

    private fun candidate(kind: String, path: String): Boolean {
        if (!DlcDcFormatUtil.isDcName(path)) return false
        val normalized = path.lowercase()
        val file = normalized.substringAfterLast('/')
        if (kind == "remote" && normalized.startsWith("dlc/info/remote/")) return true
        if (!normalized.startsWith("dlc/$kind/")) return false
        return when (kind) {
            "remote" -> !normalized.startsWith("dlc/remote/redirect/") && file != DlcDcFormatUtil.FOLDER_METADATA_FILE_NAME
            "required" -> normalized.count { it == '/' } == 2 && file != "notice.dc"
            "info" -> file != "notice.dc" && file != "version.dc"
            else -> true
        }
    }

    private fun index(kind: String): Map<String, String>? {
        if (kind !in indexes) indexes[kind] = buildIndex(kind)
        return indexes[kind]
    }

    private fun buildIndex(kind: String): Map<String, String>? {
        val owners = mutableMapOf<String, String>()
        for ((side, snapshot) in listOf(baseline, target).withIndex()) {
            for ((path, file) in snapshot) {
                if (side == 1 && baseline[path] == file || !candidate(kind, path)) continue
                checkAuthorTask()
                if (file.size > MAX_DC_BYTES) return null
                val root = try {
                    parseDc(file)
                } catch (_: DcParseException) {
                    return null
                } catch (_: java.nio.charset.CharacterCodingException) {
                    return null
                }
                val basic = DlcDcConfigIO.getObjectIgnoreCase(root, "basic")
                val download = DlcDcConfigIO.getObjectIgnoreCase(root, "download")
                val sections = if (kind == "preset") listOfNotNull(basic, root) else listOfNotNull(basic, download, root)
                fun field(name: String): String? = sections.firstNotNullOfOrNull {
                    DlcDcConfigIO.getStringIgnoreCase(it, name)?.trim()?.takeIf(String::isNotEmpty)
                }
                val stem = DlcDcFormatUtil.stripConfigExtension(path.substringAfterLast('/'))
                fun record(id: String) {
                    owners.merge(packPathKey(id), path) { old, next -> if (old == next) old else AMBIGUOUS }
                }
                val id = field("identifier")
                when (kind) {
                    "info" -> id?.let(::record)
                    "required" -> record(id ?: stem)
                    "remote" -> record(id ?: field("source") ?: field("name") ?: stem)
                    "preset" -> {
                        id?.let(::record)
                        record(stem)
                    }
                }
            }
        }
        return owners
    }

    private fun operation(kind: String, section: String, name: String, value: DcValue): String? {
        if (value.isNull || value is DcObject || name.isBlank() || '.' in name) return null
        val catalog = DlcDcDefinition.catalog()
        val profile = catalog.profile(kind)
        val category = catalog.category(profile, listOf(section))?.path()?.single() ?: return null
        if (!addressable(category)) return null
        val declared = catalog.field(profile, listOf(category), name)
        val field = when {
            declared != null -> if (declared.name() == "*") name else declared.name()
            category == "basic" && name.lowercase() in setOf("dependencies", "conflicts") &&
                catalog.category(profile, listOf(name)) != null -> name.lowercase()
            else -> return null
        }
        return when (val key = "$category.$field") {
            "basic.identifier" -> null
            "download.modrinth_versionid" -> "modrinth".takeIf { value.isString && value.asString().isNotBlank() }
            "download.curseforge_fileid" -> "curseforge".takeIf { value.isString && value.asString().isNotBlank() }
            "download.directUrl" -> "directUrl"
            else -> key
        }
    }

    companion object {
        private const val MAX_DC_BYTES = 1024L * 1024
        private const val AMBIGUOUS = ""

        fun addressable(section: String) = section.lowercase() in
            setOf("basic", "download", "displayname", "tip", "dependencies", "conflicts")
    }
}
