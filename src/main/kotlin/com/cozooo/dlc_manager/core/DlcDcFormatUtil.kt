package com.cozooo.dlc_manager.core

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcBoolean
import com.cozooo.dclanguage.DcDocument
import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcNull
import com.cozooo.dclanguage.DcNumber
import com.cozooo.dclanguage.DcObject
import com.cozooo.dclanguage.DcString
import com.cozooo.dclanguage.DcTypes
import com.cozooo.dclanguage.DcValue
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.DosFileAttributeView
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermission
import java.util.ArrayDeque
import java.util.Locale
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.readText

object DlcDcFormatUtil {
    private val logger: Logger = Logger.getLogger(DlcDcFormatUtil::class.java.name)
    const val DC_EXTENSION: String = ".dc"
    const val FOLDER_METADATA_FILE_NAME: String = "_metadata.dc"
    private val downloadKeys = setOf(
        "modrinth_projectid", "modrinth_versionid", "curseforge_projectid", "curseforge_fileid", "directurl", "priority",
    )

    @JvmStatic
    fun isDcName(name: String?): Boolean = name != null && name.lowercase(Locale.ROOT).endsWith(DC_EXTENSION)

    @JvmStatic
    fun toDcPath(path: Path?): Path? {
        if (path == null) return null
        val fileName = path.fileName?.toString() ?: path.toString()
        if (isDcName(fileName)) return path
        val base = stripConfigExtension(fileName)
        return path.parent?.resolve(base + DC_EXTENSION) ?: Path.of(base + DC_EXTENSION)
    }

    @JvmStatic
    fun resolveConfigPath(dir: Path?, baseName: String?): Path? =
        if (dir == null || baseName.isNullOrBlank()) null else dir.resolve(baseName + DC_EXTENSION)

    @JvmStatic
    fun stripConfigExtension(name: String?): String =
        if (name == null) "" else if (isDcName(name)) name.dropLast(DC_EXTENSION.length) else name

    @JvmStatic
    fun read(path: Path?): DcObject? {
        if (path == null || !path.exists()) return null
        return try {
            readNode(readStructuredDocument(path).root())
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    @JvmStatic
    fun write(ordered: DcObject?): String {
        if (ordered == null) return ""
        val root = DcObject()
        updateNode(root, ordered)
        return DcDocuments.writeText(DcDocuments.fromObject(root))
    }

    @JvmStatic
    fun write(path: Path?, ordered: DcObject?): Boolean = writeDocument(path, ordered, structured = true, canonicalizeAliases = false)

    @JvmStatic
    fun writeCanonical(path: Path?, ordered: DcObject?): Boolean = writeDocument(path, ordered, structured = true, canonicalizeAliases = true)

    @JvmStatic
    fun readGeneric(path: Path?): DcObject? = readDocument(path)?.root()

    @JvmStatic
    fun readDocument(path: Path?): DcDocument? {
        if (path == null || !path.exists()) return null
        return try {
            DcDocuments.read(path)
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    @JvmStatic
    fun readElement(path: Path?): DcValue? =
        if (path == null || !isDcName(path.fileName?.toString())) null else readGeneric(path)

    @JvmStatic
    fun readObject(path: Path?): DcObject? = readElement(path) as? DcObject

    @JvmStatic
    fun readGenericText(text: String?): DcObject? {
        if (text == null) return null
        return try {
            DcDocuments.readText(text).root()
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    @JvmStatic
    fun writeGeneric(obj: DcObject?): String =
        if (obj == null) "" else DcDocuments.writeText(DcDocuments.fromObject(obj))

    @JvmStatic
    fun writeGeneric(path: Path?, obj: DcObject?): Boolean = writeDocument(path, obj, false)

    @JvmStatic
    fun writeGenericFresh(path: Path?, obj: DcObject?): Boolean {
        if (path == null || obj == null) return false
        return try {
            writeDocument(path, DcDocuments.fromObject(obj))
            true
        } catch (e: IOException) {
            logger.log(Level.WARNING, "Failed to write fresh DC document to $path: ${e.message}", e)
            false
        } catch (e: IllegalArgumentException) {
            logger.log(Level.WARNING, "Failed to write fresh DC document to $path: ${e.message}", e)
            false
        } catch (e: IllegalStateException) {
            logger.log(Level.WARNING, "Failed to write fresh DC document to $path: ${e.message}", e)
            false
        }
    }

    internal class Record(internal val fields: DcObject) {
        fun text(key: String): String? = DlcDcConfigIO.getStringIgnoreCase(fields, key)
        fun boolean(key: String): Boolean? = DlcDcConfigIO.getBooleanIgnoreCase(fields, key)
        fun flag(key: String): Boolean = boolean(key) ?: false
        fun stringList(key: String): List<String>? = DlcDcConfigIO.getArrayIgnoreCase(fields, key)
            ?.mapNotNull { it.takeIf(DcValue::isScalar)?.asString() }
        fun strings(key: String): List<String> = stringList(key).orEmpty()

        fun category(key: String): Record? = DlcDcConfigIO.getObjectIgnoreCase(fields, key)?.let(::Record)

        fun localized(key: String): Map<String, String> = buildMap {
            category(key)?.fields?.entrySet()?.forEach { (language, value) ->
                if (value is DcString) {
                    DlcDcConfigIO.normalizeLangKey(language)?.let { put(it, value.value()) }
                }
            }
        }

        fun forEachText(action: (String, String) -> Unit) {
            for ((key, value) in fields.entrySet()) {
                val scalar = if (value is DcArray) value.singleOrNull() else value
                if (scalar != null && scalar.isScalar) action(key, scalar.asString())
            }
        }

        fun forEachSection(action: (String, Record) -> Unit) {
            for ((id, value) in fields.entrySet()) if (value is DcObject) action(id, Record(value))
        }

        fun updateCategory(key: String, edit: Record.() -> Unit) {
            val name = fields.keySet().firstOrNull { it.equals(key, true) } ?: key
            val child = section(name) ?: Record(DcObject())
            child.edit()
            fields.put(name, child.fields)
        }

        fun retainEntries(keys: Set<String>) {
            fields.keySet().retainAll(keys)
        }

        fun mergeRelations(key: String, values: List<String>) {
            val existing = if (category(key) == null) emptySet() else relationNames(key).toSet()
            updateCategory(key) {
                for (value in values) if (value !in existing && !fields.has(value)) fields.put(value, value)
            }
        }

        fun removeField(key: String) = DlcDcConfigIO.removeIgnoreCase(fields, key)

        fun replaceEntries(entries: Map<String, String>) {
            retainEntries(entries.keys)
            entries.forEach { (name, value) -> fields.put(name, value) }
        }

        fun entries(key: String): Map<String, String> = buildMap {
            DlcDcConfigIO.getObjectIgnoreCase(fields, key)?.entrySet()?.forEach { (name, value) ->
                if (value.isScalar) put(name, value.asString())
            }
        }

        operator fun contains(key: String): Boolean = DlcDcConfigIO.hasIgnoreCase(fields, key)

        fun relationNames(vararg keys: String): List<String> = buildSet {
            fun collect(element: DcValue?) {
                when (element) {
                    null, is DcNull -> Unit
                    is DcBoolean, is DcNumber, is DcString -> element.asString().splitToSequence(',', '\n', '\r')
                        .map(String::trim).filter(String::isNotEmpty).forEach { add(it) }
                    is DcArray -> element.forEach(::collect)
                    is DcObject -> {
                        val id = DlcDcConfigIO.getStringIgnoreCase(element, "identifier")
                        if (!id.isNullOrBlank()) {
                            add(id.trim())
                            return
                        }
                        for ((key, value) in element.entrySet()) {
                            val before = size
                            collect(value)
                            if (before == size && key.isNotBlank()) add(key.trim())
                        }
                    }
                }
            }
            keys.forEach { collect(DlcDcConfigIO.getIgnoreCase(fields, it)) }
        }.toList()

        fun remove(vararg names: String) {
            fields.keySet().removeAll { key -> names.any { it.equals(key, ignoreCase = true) } }
        }

        private fun put(key: String, value: DcValue?) {
            fields.keySet().removeAll { it != key && it.equals(key, ignoreCase = true) }
            if (value == null) fields.remove(key) else fields.put(key, value)
        }

        operator fun set(key: String, value: String?) = put(key, value?.let(DcTypes.STRING::encode))
        operator fun set(key: String, value: Boolean) = put(key, DcTypes.BOOLEAN.encode(value))
        operator fun set(key: String, value: List<String>) = put(key, DcArray.ofStrings(value))
        operator fun set(key: String, value: Map<String, String>) {
            put(key, if (value.isEmpty()) null else DcObject().apply { value.forEach { (k, v) -> put(k, v) } })
        }

        fun section(key: String): Record? = (fields.get(key) as? DcObject)?.let(::Record)

        fun editSection(key: String, edit: Record.() -> Unit) {
            val child = section(key) ?: Record(DcObject())
            child.edit()
            if (child.fields.isEmpty) fields.remove(key) else fields.put(key, child.fields)
        }
    }

    internal fun readRecord(path: Path?): Record? = readObject(path)?.let(::Record)

    internal fun editRecord(path: Path, seed: Path? = null, edit: Record.() -> Unit): Boolean =
        editDocument(path, false, false, seed) { Record(root()).edit() }

    private fun writeDocument(path: Path?, value: DcObject?, structured: Boolean, canonicalizeAliases: Boolean = false): Boolean {
        if (path == null || value == null) return false
        return editDocument(path, structured, canonicalizeAliases) {
            if (structured) {
                val input = if (canonicalizeAliases) value.deepCopy().also { DlcDcConfigIO.canonicalizeAliases(it) } else value
                updateNode(root(), input, canonicalizeAliases)
            } else {
                root().clear()
                value.entrySet().forEach { (key, child) -> root().put(key, child.deepCopy()) }
            }
        }
    }

    private inline fun editDocument(
        path: Path,
        structured: Boolean,
        canonicalizeAliases: Boolean = false,
        seed: Path? = null,
        edit: DcDocument.() -> Unit,
    ): Boolean {
        return try {
            val document = if (path.exists()) {
                if (structured) readStructuredDocument(path) else DcDocuments.read(path)
            } else readDocument(seed) ?: DcDocuments.create()
            if (structured && canonicalizeAliases) {
                canonicalizeDocumentAliases(document, emptyList(), document.root())
            }
            document.edit()
            writeDocument(path, document)
            true
        } catch (e: IOException) {
            logger.log(Level.WARNING, "Failed to write DC document to $path: ${e.message}", e)
            false
        } catch (e: IllegalArgumentException) {
            logger.log(Level.WARNING, "Failed to write DC document to $path: ${e.message}", e)
            false
        } catch (e: IllegalStateException) {
            logger.log(Level.WARNING, "Failed to write DC document to $path: ${e.message}", e)
            false
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun writeDocument(path: Path?, document: DcDocument?) {
        if (path == null) throw IOException("Target path is null")
        if (document == null) throw IOException("Document is null")
        try {
            DcDocuments.write(path, document)
        } catch (primaryError: IOException) {
            var target = path.toAbsolutePath().normalize()
            if (target.isSymbolicLink()) {
                target = try {
                    target.toRealPath()
                } catch (_: IOException) {
                    throw primaryError
                }
            }
            if (!target.exists() || target.isDirectory()) {
                throw primaryError
            }
            clearReadOnlyAttribute(target)
            try {
                DcDocuments.write(path, document)
            } catch (retryError: IOException) {
                retryError.addSuppressed(primaryError)
                throw retryError
            }
        }
    }

    private fun clearReadOnlyAttribute(target: Path) {
        if (!target.exists()) return
        try {
            val dosView = Files.getFileAttributeView(target, DosFileAttributeView::class.java)
            dosView?.setReadOnly(false)
        } catch (_: IOException) {
        } catch (_: UnsupportedOperationException) {
        } catch (_: SecurityException) {
        }
        try {
            val posixView = Files.getFileAttributeView(target, PosixFileAttributeView::class.java)
            if (posixView != null) {
                val permissions = HashSet(posixView.readAttributes().permissions())
                if (permissions.add(PosixFilePermission.OWNER_WRITE)) {
                    posixView.setPermissions(permissions)
                }
            }
        } catch (_: IOException) {
        } catch (_: UnsupportedOperationException) {
        } catch (_: SecurityException) {
        }
    }

    private fun readStructuredDocument(path: Path): DcDocument {
        return try {
            val direct = DcDocuments.read(path)
            val text = direct.toText()
            val rewritten = rewriteLegacyHeaders(text)
            if (rewritten === text) direct else DcDocuments.readText(rewritten)
        } catch (parseError: IOException) {
            val text = path.readText()
            val rewritten = rewriteLegacyHeaders(text)
            if (rewritten === text) throw parseError
            DcDocuments.readText(rewritten)
        }
    }

    private fun rewriteLegacyHeaders(text: String): String {
        val headers = DcDocuments.categoryHeaders(text)
        val frames = ArrayDeque<HeaderFrame>()
        val branches = HashSet<List<String>>()
        var copied = 0
        val rewritten = buildString(text.length) {
            for ((index, header) in headers.withIndex()) {
                while (!frames.isEmpty() && frames.peek().indentation >= header.indentation()) frames.pop()
                val parent = frames.peek()
                var node = parent?.node ?: emptyList()
                val names = header.names()
                val raw = text.substring(header.start(), header.end())
                val dependency = names.size > 1 && names[0].equals("dependencies", true)
                val next = headers.getOrNull(index + 1)
                val nestedHeader = next != null && next.indentation() > header.indentation() && next.names().size == 1 && isSection(next.names()[0])
                val quotedPath = '"' in raw || '\'' in raw
                val completePath = names.size > 2 && (quotedPath || names.drop(2).any(::isSection) ||
                    branches.any { startsWith(names, it) && names.size > it.size })
                val relationChild = parent?.relation != null && !isSection(names[0]) && !dependency
                var replacement: String? = null
                var relation: String? = null
                if (dependency && (names.size == 2 || !completePath || nestedHeader && !quotedPath)) {
                    node = node + listOf(names[0], names.drop(1).joinToString("."))
                    branches.add(node)
                    replacement = formatHeader(node)
                } else if (relationChild) {
                    node = node + listOf(parent.relation, names.joinToString("."))
                    branches.add(node)
                    if (header.bracketed()) replacement = formatHeader(node)
                } else if (names.size > 1) {
                    val last = names.last()
                    if (isSection(last)) {
                        node = names.dropLast(1)
                        if (node.size > 1 && node[0].equals("dependencies", true)) branches.add(node)
                        if (last.equals("dependencies", true) || last.equals("conflicts", true)) relation = last
                    } else if (names[names.lastIndex - 1].equals("dependencies", true)) {
                        node = names
                        branches.add(node)
                    } else {
                        branches.filter { startsWith(names, it) }.maxByOrNull { it.size }?.let { node = it }
                    }
                } else if (names[0].equals("dependencies", true) || names[0].equals("conflicts", true)) {
                    relation = names[0]
                }
                frames.push(HeaderFrame(header.indentation(), node, relation))
                if (replacement != null && replacement != raw) {
                    append(text, copied, header.start()).append(replacement)
                    copied = header.end()
                }
            }
            if (copied > 0) append(text, copied, text.length)
        }
        return if (copied == 0) text else rewritten
    }

    private fun canonicalizeDocumentAliases(document: DcDocument, path: List<String>, container: DcObject?) {
        if (container == null) return
        deduplicateContainerAliases(container)
        for (key in container.keySet().toList()) {
            val canonical = canonicalAliasKey(key)
            if (canonical != null && canonical != key) {
                document.renameKey(path, key, canonical)
            }
        }
        for ((key, value) in container.entrySet().toList()) {
            val child = value as? DcObject ?: continue
            when {
                key.equals("basic", ignoreCase = true) || key.equals("download", ignoreCase = true) ->
                    canonicalizeDocumentAliases(document, path + key, child)
                key.equals("dependencies", ignoreCase = true) || key.equals("conflicts", ignoreCase = true) -> {
                    val relationPath = path + key
                    for ((relKey, relValue) in child.entrySet().toList()) {
                        val branch = relValue as? DcObject ?: continue
                        canonicalizeDocumentAliases(document, relationPath + relKey, branch)
                    }
                }
            }
        }
    }

    private fun canonicalAliasKey(key: String): String? = when (key.lowercase(Locale.ROOT)) {
        "file_name", "filename" -> "source"
        "appliedtarget" -> "target"
        "ishidden" -> "hidden"
        else -> null
    }

    private fun startsWith(path: List<String>, prefix: List<String>): Boolean =
        path.size >= prefix.size && path.subList(0, prefix.size) == prefix

    private fun formatHeader(path: List<String>): String = path.joinToString(".", "[", "]") {
        if (it.matches(Regex("[A-Za-z_][A-Za-z0-9_-]*"))) it else DcDocuments.writeValue(DcString.quoted(it))
    }

    private data class HeaderFrame(val indentation: Int, val node: List<String>, val relation: String?)

    private fun readNode(document: DcObject): DcObject {
        val out = DcObject()
        document.entrySet().forEach { (key, value) ->
            if (!isSection(key)) putPreferred(out, key, value.deepCopy())
        }
        for (section in listOf("download", "basic")) {
            objectValue(document, section)?.entrySet()?.forEach { (key, value) -> putPreferred(out, key, value.deepCopy()) }
        }
        for (relation in listOf("dependencies", "conflicts")) {
            val entries = DcObject()
            collectRelation(get(out, relation), entries)
            collectRelation(get(document, relation), entries)
            put(out, relation, if (entries.isEmpty) DcString.of("") else entries)
        }
        for (section in listOf("DisplayName", "tip")) {
            val value = get(document, section)
            if (value != null) put(out, section, value.deepCopy())
            else if (get(out, section) == null) out.put(section, DcObject())
        }
        return out
    }

    private fun collectRelation(value: DcValue?, entries: DcObject) {
        if (value == null || value.isNull) return
        when {
            value.isScalar -> value.asString().split(Regex("[,\\n\\r]+")).forEach {
                val trimmed = it.trim()
                if (trimmed.isNotEmpty()) entries.put(trimmed, trimmed)
            }
            value is DcArray -> value.forEach { collectRelation(it, entries) }
            value is DcObject -> value.entrySet().forEach { (key, child) ->
                when {
                    child is DcObject -> entries.put(key, if (child.isEmpty) DcString.of(key) else readNode(child))
                    child.isNull -> entries.put(key, key)
                    else -> collectRelation(child, entries)
                }
            }
        }
    }

    private fun updateNode(document: DcObject, value: DcObject, canonicalizeAliases: Boolean = false) {
        val previous = readNode(document)
        previous.entrySet().forEach { (key, _) -> if (get(value, key) == null) removeField(document, key) }
        if (canonicalizeAliases) {
            deduplicateSiblingAliases(document)
        }
        for ((key, current) in value.entrySet()) {
            if (get(previous, key) == current && actualKey(previous, key) == key) continue
            if (key.equals("dependencies", true) || key.equals("conflicts", true)) {
                val relation = writeRelation(current, objectValue(document, key), canonicalizeAliases)
                val spelling = actualKey(document, key)
                removeField(document, key)
                if (!relation.isEmpty) document.put(spelling, relation)
                continue
            }
            var container = fieldContainer(document, key)
            if (container == null) {
                if (current is DcObject && !isSection(key)) {
                    container = document
                } else if (key.equals("DisplayName", true) || key.equals("tip", true)) {
                    if (current is DcObject && current.isEmpty) continue
                    container = document
                } else {
                    val section = if (key.lowercase(Locale.ROOT) in downloadKeys) "download" else "basic"
                    container = objectValue(document, section) ?: DcObject().also { document.put(actualKey(document, section), it) }
                }
            }
            put(container, key, current.deepCopy())
        }
    }

    private fun writeRelation(value: DcValue, original: DcObject?, canonicalizeAliases: Boolean = false): DcObject {
        val semantic = DcObject()
        collectRelation(value, semantic)
        val out = DcObject()
        for ((key, child) in semantic.entrySet()) {
            val before = original?.get(key)
            if (child is DcObject) {
                val branch = (before as? DcObject)?.deepCopy() ?: DcObject()
                updateNode(branch, child, canonicalizeAliases)
                out.put(key, branch)
            } else {
                out.put(key, if (before != null && (before !is DcObject || before.isEmpty)) before.deepCopy() else DcObject())
            }
        }
        return out
    }

    private fun fieldContainer(document: DcObject, key: String): DcObject? {
        for (section in listOf("basic", "download")) {
            val fields = objectValue(document, section)
            if (fields != null && get(fields, key) != null) return fields
        }
        return document.takeIf { !key.equals("basic", true) && !key.equals("download", true) && get(document, key) != null }
    }

    private fun removeField(document: DcObject, key: String) {
        for (section in listOf("basic", "download")) {
            objectValue(document, section)?.let { it.remove(actualKey(it, key)) }
        }
        if (!key.equals("basic", true) && !key.equals("download", true)) document.remove(actualKey(document, key))
    }

    private fun isSection(key: String): Boolean =
        listOf("basic", "download", "dependencies", "conflicts", "DisplayName", "tip").any { it.equals(key, true) }

    private fun objectValue(value: DcObject, key: String): DcObject? = get(value, key) as? DcObject

    private fun get(value: DcObject, key: String): DcValue? = value.get(actualKey(value, key))

    private fun put(value: DcObject, key: String, element: DcValue) {
        val existing = actualKey(value, key)
        if (existing == key) {
            value.put(key, element)
            return
        }
        val rebuilt = DcObject()
        for ((candidate, child) in value.entrySet()) {
            if (candidate == existing) rebuilt.put(key, element) else rebuilt.put(candidate, child)
        }
        value.clear()
        rebuilt.entrySet().forEach { (candidate, child) -> value.put(candidate, child) }
    }

    private fun putPreferred(value: DcObject, key: String, element: DcValue) {
        val existing = actualKey(value, key)
        if (existing != key && aliasRank(existing) < aliasRank(key)) {
            return
        }
        put(value, key, element)
    }

    private fun deduplicateSiblingAliases(document: DcObject) {
        deduplicateContainerAliases(document)
        for (section in listOf("basic", "download")) {
            objectValue(document, section)?.let(::deduplicateContainerAliases)
        }
    }

    private fun deduplicateContainerAliases(container: DcObject) {
        val keys = container.keySet().toList()
        val bestByCanonical = HashMap<String, String>()
        for (key in keys) {
            val canonical = canonicalAliasKey(key) ?: key.takeIf { it.lowercase(Locale.ROOT) in setOf("source", "target", "hidden") }?.lowercase(Locale.ROOT)
                ?: continue
            val existing = bestByCanonical[canonical]
            if (existing == null || aliasRank(key) < aliasRank(existing)) {
                bestByCanonical[canonical] = key
            }
        }
        for (key in keys) {
            val canonical = canonicalAliasKey(key) ?: continue
            val best = bestByCanonical[canonical]
            if (best != null && best != key) {
                container.remove(key)
            }
        }
    }

    private fun aliasRank(key: String): Int = when (key.lowercase(Locale.ROOT)) {
        "source", "target", "hidden" -> 0
        "file_name", "appliedtarget", "ishidden" -> 1
        "filename" -> 2
        else -> Int.MAX_VALUE
    }

    private fun actualKey(value: DcObject, key: String): String {
        if (value.has(key)) return key
        value.keySet().firstOrNull { it.equals(key, true) }?.let { return it }
        val aliases = when (key.lowercase(Locale.ROOT)) {
            "source", "file_name", "filename" -> listOf("source", "file_name", "filename")
            "target", "appliedtarget" -> listOf("target", "appliedTarget")
            "hidden", "ishidden" -> listOf("hidden", "isHidden")
            else -> emptyList()
        }
        return aliases.asSequence().flatMap { alias -> value.keySet().asSequence().filter { it.equals(alias, true) } }.firstOrNull() ?: key
    }
}
