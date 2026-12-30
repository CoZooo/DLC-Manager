package com.cozooo.dlc_manager.author.update

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcValue
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal object AuthorAudit {
    enum class Kind(val warning: Boolean = true) {
        INVALID, DUPLICATE, MISSING, CONFLICT, REFERENCE, OPTIONAL(false), NESTED(false), MOD(false),
    }

    data class Entry(val kind: Kind, val source: String, val detail: String)
    data class Report(val jars: Int, val entries: List<Entry>)

    fun inspect(source: Path, baseline: Map<String, PackFile>): Report {
        require(source.isPlainDirectory() && source.toRealPath() == source) { "Invalid source: $source" }
        val entries = mutableListOf<Entry>()
        val skippedLinks = mutableSetOf<String>()
        val jars = sortedMapOf<String, Path>()
        val documents = sortedMapOf<String, Path>()
        PackLinks().use { links ->
            links.walk(source, skipDirectory = ::isExcludedDirectory, onLink = skippedLinks::add) { file, name, attrs ->
                if (UpdateManifestWriter.included(name)) {
                    when {
                        !attrs.isRegularFile -> entries += Entry(Kind.INVALID, name, "—")
                        name.endsWith(".jar", true) -> jars[name] = file
                        name.endsWith(".dc", true) -> documents[name] = file
                    }
                }
            }
        }
        val active = jars.filterKeys { it.startsWith("mods/") }
        val mods = active.flatMap { (file, path) ->
            checkAuthorTask()
            try {
                val metadata = AuthorModMetadata.inspect(path)
                metadata.nested.forEach { entries += Entry(Kind.NESTED, file, it) }
                if (metadata.mods.isEmpty()) entries += Entry(Kind.INVALID, file, "—")
                metadata.mods.map { file to it }
            } catch (e: Exception) {
                checkAuthorTask()
                entries += Entry(Kind.INVALID, file, e.message.orEmpty().take(180))
                emptyList()
            }
        }
        val claims = mutableMapOf<String, MutableList<String>>()
        for ((file, mod) in mods) {
            for (id in mod.provides + mod.id) claims.getOrPut("${mod.loader}:$id") { mutableListOf() }.add(file)
        }
        for ((id, files) in claims) {
            if (files.size > 1) entries += Entry(Kind.DUPLICATE, files.joinToString(" · "), id)
        }
        for ((file, mod) in mods) {
            checkAuthorTask()
            val name = "${mod.loader}:${mod.id}  ${mod.version}"
            val aliases = mod.provides.takeIf { it.isNotEmpty() }?.joinToString(", ", "  (+", ")").orEmpty()
            val deps = mod.dependencies.joinToString(" · ") { "${it.relation} ${it.id} ${it.range}".trim() }
            entries += Entry(Kind.MOD, file, listOf(name + aliases, deps).filter(String::isNotBlank).joinToString("  /  "))
            for (dependency in mod.dependencies) {
                val target = "${mod.loader}:${dependency.id}"
                val present = claims[target]?.isNotEmpty() == true
                val kind = when {
                    dependency.id in runtimeIds -> continue
                    dependency.relation in conflicts -> if (present) Kind.CONFLICT else continue
                    present -> continue
                    dependency.relation in required -> Kind.MISSING
                    else -> Kind.OPTIONAL
                }
                entries += Entry(kind, file, "$name → $target ${dependency.range}".trim())
            }
        }
        val skipped = AuthorExclusions(emptyList(), skippedLinks)
        checkReferences(baseline.filterKeys { !skipped.excludes(it) }, jars, documents, entries)
        return Report(active.size, entries.sortedBy { it.kind.ordinal })
    }

    private val runtimeIds = setOf("java", "minecraft", "fabricloader", "forge", "neoforge", "javafml")
    private val conflicts = setOf("conflicts", "breaks", "incompatible", "discouraged")
    private val required = setOf("depends", "required")

    private fun checkReferences(
        baseline: Map<String, PackFile>,
        jars: Map<String, Path>,
        documents: Map<String, Path>,
        entries: MutableList<Entry>,
    ) {
        val names = jars.keys.mapTo(hashSetOf()) { it.substringAfterLast('/') }
        val removed = baseline.filterKeys { it.endsWith(".jar", true) && it.substringAfterLast('/') !in names }
        if (removed.isEmpty()) return
        val byName = removed.entries.groupBy { it.key.substringAfterLast('/') }
        val sizes = removed.values.mapTo(hashSetOf()) { it.size }
        val replacements = jars.filter { (name, path) -> name !in baseline && Files.size(path) in sizes }
            .entries.groupBy({ it.value.sha256() }, { it.key })
        for ((name, path) in documents) {
            checkAuthorTask()
            try {
                val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(1_048_577) }
                require(bytes.size <= 1_048_576) { "> 1 MiB" }
                val doc = DcDocuments.readText(bytes.decodeToString(throwOnInvalidSequence = true))
                fun visit(value: DcValue, location: String) {
                    when {
                        value is DcObject -> value.entrySet().forEach { (key, child) ->
                            visit(child, if (location.isEmpty()) key else "$location.$key")
                        }
                        value is DcArray -> value.forEachIndexed { index, child -> visit(child, "$location[$index]") }
                        value.isString -> {
                            val file = value.asString().substringBefore('?').substringBefore('#')
                                .replace('\\', '/').substringAfterLast('/')
                            val old = byName[file] ?: return
                            val replacement = old.singleOrNull()?.let { replacements[it.value.sha256]?.singleOrNull() }
                            entries += Entry(Kind.REFERENCE, name, "$location: $file" + (replacement?.let { " → $it" } ?: ""))
                        }
                    }
                }
                visit(doc.root(), "")
            } catch (e: Exception) {
                checkAuthorTask()
                entries += Entry(Kind.INVALID, name, e.message.orEmpty().take(180))
            }
        }
    }
}
