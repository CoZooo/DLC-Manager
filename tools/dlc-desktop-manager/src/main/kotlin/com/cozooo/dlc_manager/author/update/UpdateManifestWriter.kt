package com.cozooo.dlc_manager.author.update

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.client.update.DlcUpdateDcParser
import com.cozooo.dlc_manager.client.update.DlcUpdateManifest
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcDefinition

internal object UpdateManifestWriter {
    private val versionPattern = Regex("""[\p{L}\p{N}_][\p{L}\p{N}_.+-]*""")
    private val digestPattern = Regex("[a-fA-F0-9]{64}")
    private val ignored = setOf(
        "update.dc", "update.json", "changelog", "changelog.md", "readme", "readme.md", "manual_operation",
        "options.txt", "launcher_profiles.json", "launcher_accounts.json", "usercache.json",
    )

    fun validVersion(value: String): Boolean = versionPattern.matches(value)

    fun readVersion(text: String): PackVersion {
        val root = DcDocuments.readText(text).root()
        fun field(name: String): String? {
            val value = DlcDcConfigIO.getIgnoreCase(root, name) ?: return null
            require(value.isString) { "version.dc: expected a string for $name" }
            return value.asString().trim().takeIf { it.isNotEmpty() }?.also {
                require(validVersion(it)) { "version.dc: invalid $name" }
            }
        }
        val version = requireNotNull(field("version") ?: field("base")) { "version.dc: missing version" }
        return PackVersion(version)
    }

    fun included(path: String): Boolean = isSafePackPath(path) && !ignored(path)

    fun ignored(path: String): Boolean {
        val name = path.lowercase()
        if (name in ignored || name.startsWith("servers.dat") || name.substringAfterLast('/') == "version.dc") return true
        if (name.split('/').any { it.startsWith(".git") || it == ".ds_store" || it.startsWith(".dlc-author-") }) return true
        var parent = name
        while (parent.isNotEmpty()) {
            if (isExcludedDirectory(parent)) return true
            parent = parent.substringBeforeLast('/', "")
        }
        if (name == "config/dlc_manager" || name.startsWith("config/dlc_manager/")) {
            return name != "config/dlc_manager/config.dc" && !name.startsWith("config/dlc_manager/desktop/")
        }
        return false
    }

    fun render(
        current: PackVersion,
        options: ReleaseOptions,
        changes: List<PackChange>,
        before: Map<String, PackFile> = changes.mapNotNull { c -> c.before?.let { c.path to it } }.toMap(),
        target: Map<String, PackFile> = changes.mapNotNull { c -> c.after?.let { c.path to it } }.toMap(),
        read: (PackFile) -> ByteArray,
    ): String {
        val root = DcObject().put("hidden", options.hidden)
        when (val manager = options.updateManager.trim()) {
            "" -> Unit
            "true", "false" -> root.put("UpdateDLCM", manager.toBoolean())
            else -> {
                require(validVersion(manager)) { "Invalid UpdateDLCM version" }
                root.put("UpdateDLCM", manager)
            }
        }
        root.put("version", versions(current, options))
        val changelog = DcObject()
        for ((locale, message) in options.changelog) {
            if (message.isNotBlank()) changelog.put(locale, message)
        }
        if (!changelog.isEmpty) root.put("changelog", changelog)

        val files = DcObject()
        val updates = DcObject()
        val paths = sortedSetOf<String>()
        val delta = if (options.semanticDc) UpdateDcDelta(before, target, read) else null
        for (change in changes.sortedBy { it.path }) {
            val path = change.path
            checkAuthorTask()
            require(included(path) && paths.add(packPathKey(path))) { "Invalid or duplicate update path: $path" }
            if (change.after == null) {
                val original = requireNotNull(change.before) { "Missing original file: $path" }
                val deletion = DcObject()
                if (path.startsWith("mods/")) {
                    require(digestPattern.matches(original.sha256)) { "Missing SHA-256: $path" }
                    deletion.put("hash", original.sha256)
                }
                files.section("del").put(path, deletion)
                continue
            }
            val override = options.overrides[path]
            if (override == null && delta?.add(updates, change) == true) continue
            val addition = DcObject().put("target", path)
            when (override) {
                null, "true", "false" -> addition.put("override", override != "false")
                "all", "none" -> addition.put("override", override)
                else -> throw IllegalArgumentException("Invalid override for $path: $override")
            }
            files.section("add").put(path, addition)
        }
        if (options.advancedDc.isNotBlank()) {
            applyAdvanced(options.advancedDc, files, updates, paths)
        }
        if (!files.isEmpty) root.put("file", files)
        if (!updates.isEmpty) root.put("update", updates)
        return checkedText(root)
    }

    private fun versions(current: PackVersion, options: ReleaseOptions): DcObject {
        require(options.platform in setOf("universal", "client", "server")) { "Invalid platform: ${options.platform}" }
        val target = options.target
        require(validVersion(current.version) && validVersion(target.version)) { "Invalid modpack version" }
        require(current != target) { "The release must change the modpack version" }
        return DcObject().apply {
            put("platform", options.platform)
            put("version", current.version)
            put("version_new", target.version)
        }
    }

    private fun applyAdvanced(text: String, files: DcObject, updates: DcObject, paths: MutableSet<String>) {
        val document = DcDocuments.readText(text)
        val extra = document.root()
        val validation = DlcDcDefinition.register("update", extra).validate(document)
        require(validation.valid()) { "update.dc: ${validation.issues().first()}" }
        require(extra.keySet().all { it == "update" || it == "file" }) { "Expected [update], [file.move] or [file.modify]" }
        extra.get("update")?.asObject()?.entrySet()?.forEach { (kind, group) ->
            for ((id, fields) in group.asObject().entrySet()) {
                require(fields is DcObject && !fields.isEmpty && id.isNotBlank()) { "Invalid update: $kind.$id" }
                val target = updates.section(kind)
                require(!target.has(id)) { "Duplicate update: $kind.$id" }
                target.put(id, fields)
            }
        }
        extra.get("file")?.asObject()?.entrySet()?.forEach { (operation, entries) ->
            require(operation == "move" || operation == "modify") { "Unsupported file operation: $operation" }
            for ((path, value) in entries.asObject().entrySet()) {
                fun reserve(name: String) {
                    require(included(name) && paths.add(packPathKey(name))) { "Invalid or conflicting path: $name" }
                }
                reserve(path)
                if (operation == "move") {
                    require(value.isString) { "Missing destination: $path" }
                    reserve(value.asString())
                } else {
                    require(value is DcObject && !value.getDcString("find")?.value().isNullOrBlank() &&
                        value.getDcString("replace") != null && !value.has("path")) { "Invalid modification: $path" }
                    value.get("which")?.let {
                        val which = it.asString()
                        require(which in setOf("all", "last", "-1") || which.split(',').all { index ->
                            (index.trim().toIntOrNull() ?: 0) > 0
                        }) {
                            "Invalid occurrence: $path"
                        }
                    }
                }
                files.section(operation).put(path, value)
            }
        }
    }

    fun validateAdvanced(
        manifest: String,
        before: Map<String, PackFile>,
        target: Map<String, PackFile>,
        excludes: List<String> = emptyList(),
        skippedLinks: Set<String> = emptySet(),
    ) {
        val ops = requireNotNull(DlcUpdateManifest.fromDcObject(DlcUpdateDcParser.parse(manifest))?.fileOps)
        if (ops.move.isEmpty() && ops.modify.isEmpty()) return
        val rules = AuthorExclusions(excludes, skippedLinks)
        require((ops.move.keys + ops.move.values + ops.modify.mapNotNull { it.targetPath }).none(rules::excludes)) {
            "Manual operation references an excluded path"
        }

        val files = mutableMapOf<String, String>()
        val folders = mutableMapOf<String, String>()
        fun register(path: String) {
            val key = packPathKey(path)
            require(key !in folders && (files.put(key, path) ?: path) == path) { "Ambiguous file: $path" }
            var parent = path.substringBeforeLast('/', "")
            while (parent.isNotEmpty()) {
                val folder = packPathKey(parent)
                require(folder !in files && (folders.put(folder, parent) ?: parent) == parent) {
                    "Conflicting folder: $parent"
                }
                parent = parent.substringBeforeLast('/', "")
            }
        }
        for (path in before.keys + target.keys) register(path)
        fun source(path: String) {
            require(included(path) && before[path] != null && before[path] == target[path]) {
                "Expected an unchanged file for a manual operation: $path"
            }
        }
        for ((from, to) in ops.move) {
            source(from)
            require(included(to) && packPathKey(to) !in files) { "Invalid or occupied destination: $to" }
            register(to)
        }
        ops.modify.forEach { source(requireNotNull(it.targetPath)) }
    }

    private fun checkedText(root: DcObject): String {
        val document = DcDocuments.fromObject(root)
        val validation = DlcDcDefinition.register("update").validate(document)
        require(validation.valid()) { "update.dc: ${validation.issues().first()}" }
        val text = DcDocuments.writeText(document)
        val parsed = requireNotNull(DlcUpdateManifest.fromDcObject(DlcUpdateDcParser.parse(text))) { "Invalid update.dc" }
        require(parsed.unknownParameters.isEmpty()) { "Unknown fields: ${parsed.unknownParameters.joinToString()}" }
        val operations = requireNotNull(parsed.fileOps)
        val files = root.getObject("file")
        fun paths(key: String) = files?.getObject(key)?.keySet().orEmpty()
        require(operations.add.keys == paths("add") && operations.add.all { (path, add) -> path == add.appliedTarget } &&
            operations.del.toSet() == paths("del") && operations.move.keys == paths("move") &&
            operations.modify.map { it.targetPath }.toSet() == paths("modify")) { "Could not preserve all file operations" }
        val groups = parsed.updateOps.run { mapOf("info" to info, "remote" to remote, "required" to required, "preset" to preset) }
        root.getObject("update")?.entrySet()?.forEach { (kind, group) ->
            val entries = groups[kind]
            require(entries != null && entries.keys == group.asObject().keySet()) { "Unsupported or empty update: $kind" }
            for (entry in entries.values) {
                if (kind == "info" || kind == "preset") {
                    require(entry.modrinth == null && entry.curseforge == null) { "Download operation in $kind" }
                }
                for (key in entry.fields.keys) {
                    require(key.substringAfter('.', "").isNotBlank() && UpdateDcDelta.addressable(key.substringBefore('.'))) {
                        "Unsupported update field: $kind.$key"
                    }
                }
            }
        }
        require(parsed.isUpdateDLCM || files != null || groups.values.any { it.isNotEmpty() }) { "No operations selected" }
        return text
    }
}

internal fun DcObject.section(name: String): DcObject = getObject(name) ?: DcObject().also { put(name, it) }
