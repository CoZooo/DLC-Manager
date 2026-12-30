package com.cozooo.dlc_manager.author.update

import com.electronwill.nightconfig.core.UnmodifiableConfig
import com.electronwill.nightconfig.toml.TomlParser
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.file.Path
import java.util.jar.Manifest
import java.util.zip.ZipFile

internal object AuthorModMetadata {
    data class Dependency(val id: String, val relation: String, val range: String)
    data class Mod(
        val loader: String,
        val id: String,
        val version: String,
        val provides: Set<String>,
        val dependencies: List<Dependency>,
    )
    data class Metadata(val mods: List<Mod>, val nested: List<String>)

    private const val LIMIT = 1024 * 1024
    private const val MANIFEST = "META-INF/MANIFEST.MF"
    private const val FABRIC = "fabric.mod.json"
    private val toml = mapOf("META-INF/mods.toml" to "forge", "META-INF/neoforge.mods.toml" to "neoforge")
    private val descriptors = toml.keys + FABRIC + MANIFEST
    private val identifier = Regex("[a-z][a-z0-9_-]{1,63}")

    fun inspect(path: Path): Metadata = ZipFile(path.toFile()).use { zip ->
        val seen = mutableSetOf<String>()
        val nested = mutableListOf<String>()
        require(zip.size() <= 200_000) { "Too many ZIP entries" }
        for (entry in zip.entries()) {
            checkAuthorTask()
            if (entry.name in descriptors) require(seen.add(entry.name)) { "Duplicate ${entry.name}" }
            if (entry.name.endsWith(".jar", true) && nested.size < 128) nested += entry.name.take(256)
        }
        fun read(name: String): ByteArray {
            val entry = requireNotNull(zip.getEntry(name))
            require(entry.size in 1..LIMIT.toLong()) { "$name: invalid metadata size" }
            val bytes = zip.getInputStream(entry).use { it.readNBytes(LIMIT + 1) }
            require(bytes.size <= LIMIT) { "$name > 1 MiB" }
            return bytes
        }
        val mods = buildList {
            if (FABRIC in seen) add(fabric(JsonParser.parseString(read(FABRIC).decodeToString()).asJsonObject))
            for ((name, loader) in toml) {
                if (name !in seen) continue
                val manifest = if (MANIFEST in seen) Manifest(read(MANIFEST).inputStream()) else null
                val version = manifest?.mainAttributes?.getValue("Implementation-Version")
                addAll(forge(TomlParser().parse(read(name).decodeToString()), loader, version))
            }
        }
        Metadata(mods, nested)
    }

    private fun id(value: String?): String = requireNotNull(value?.takeIf(identifier::matches)) { "Invalid mod ID" }

    private fun fabric(json: JsonObject): Mod {
        val mod = id(json.get("id")?.asString)
        val provides = mutableSetOf<String>()
        json.getAsJsonArray("provides")?.forEach {
            require(json.get("schemaVersion")?.asString == "1" && provides.size < 512)
            val alias = id(it.asString)
            require(alias != mod && provides.add(alias)) { "Invalid alias: $alias" }
        }
        val dependencies = buildList {
            for (relation in listOf("depends", "recommends", "suggests", "conflicts", "breaks")) {
                for ((key, value) in json.getAsJsonObject(relation)?.entrySet().orEmpty()) {
                    val range = if (value.isJsonArray) value.asJsonArray.joinToString(" | ") { it.asString } else value.asString
                    add(Dependency(id(key), relation, range.take(256)))
                }
            }
        }
        return Mod("fabric", mod, json.get("version")?.asString.orEmpty().take(256), provides, dependencies)
    }

    private fun forge(root: UnmodifiableConfig, loader: String, manifest: String?): List<Mod> {
        val declarations = root.get<List<UnmodifiableConfig>>("mods")
        return declarations.orEmpty().map { table ->
            val mod = id(table.get<String>("modId"))
            val raw = table.get<String>("version").orEmpty()
            val version = if (raw == "\${file.jarVersion}") manifest ?: raw else raw
            val dependencies = root.get<List<UnmodifiableConfig>>("dependencies.$mod").orEmpty().map {
                val type = it.get<String>("type") ?: if (it.get<Boolean>("mandatory") == false) "optional" else "required"
                Dependency(id(it.get<String>("modId")), type.lowercase(), it.get<String>("versionRange").orEmpty().take(256))
            }
            Mod(loader, mod, version.take(256), emptySet(), dependencies)
        }
    }
}
