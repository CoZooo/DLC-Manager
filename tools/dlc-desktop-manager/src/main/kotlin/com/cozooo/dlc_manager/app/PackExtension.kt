package com.cozooo.dlc_manager.app

import com.cozooo.dclanguage.DcDocument
import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcDefinition
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal data class PackPlugin(
    val id: String,
    val capabilities: Set<String>,
    val name: String = id,
    val version: String = "1",
    val priority: Int = 0,
)

class PackExtension internal constructor(
    val instance: Path,
    val title: String,
    val entry: String,
    internal val plugin: PackPlugin? = null,
    val packName: String = "",
    val version: String? = null,
    val theme: String = "dark",
)

internal enum class PackAction {
    LOCAL, REMOTE, PRESETS, PACKS, UPDATES, DOWNLOADS, CONFIG, NOTICE, MODS, FOLDER, DIAGNOSTICS, WIKI, PAGE,
}

internal data class PackControl(
    val action: PackAction, val label: String? = null, val entry: String? = null,
    val plugin: PackPlugin? = null,
)

internal data class PackLayout(
    val title: String? = null,
    val showOverview: Boolean = true,
    val showVersion: Boolean = true,
    val showLinks: Boolean = true,
    val showDirectory: Boolean = true,
    val header: List<PackControl> = listOf(PackControl(PackAction.WIKI)),
    val actions: List<PackControl> = listOf(PackControl(PackAction.LOCAL), PackControl(PackAction.REMOTE)),
    val shortcuts: List<PackControl> = listOf(
        PackControl(PackAction.CONFIG), PackControl(PackAction.MODS), PackControl(PackAction.DOWNLOADS),
        PackControl(PackAction.NOTICE), PackControl(PackAction.DIAGNOSTICS),
    ),
) {
    fun available(wiki: String): PackLayout {
        if (wiki.isNotBlank()) return this
        fun List<PackControl>.visible() = filterNot { it.action == PackAction.WIKI }
        return copy(header = header.visible(), actions = actions.visible(), shortcuts = shortcuts.visible())
    }

    companion object {
        fun read(instance: Path, language: String): PackLayout {
            val path = extensionFile(instance, "extension.dc", 64 * 1024) ?: return PackLayout()
            return PackLayout().applyDocument(instance, language, readManifest(path), null)
        }
    }

    internal fun applyDocument(instance: Path, language: String, document: DcDocument, plugin: PackPlugin?): PackLayout {
        val home = document.category("home")
        val controls = document.category("controls")
        fun visible(name: String, fallback: Boolean) = DlcDcConfigIO.getBooleanIgnoreCase(home, name, fallback)
        fun control(id: String): PackControl {
            val section = DlcDcConfigIO.getObjectIgnoreCase(controls, id)
            fun text(key: String) = DlcDcConfigIO.getStringIgnoreCase(section, key)?.trim()?.takeIf { it.isNotEmpty() }
            val action = PackAction.valueOf((text("action") ?: id).uppercase())
            val label = (if (language.startsWith("zh")) text("labelZh") else null) ?: text("label")
            val entry = if (action == PackAction.PAGE) {
                val file = requireNotNull(text("entry"))
                require(file.endsWith(".html", ignoreCase = true))
                val prefix = plugin?.let { "plugins/" + it.id + "/" }.orEmpty()
                require(!file.startsWith("plugins/", ignoreCase = true) && extensionFile(instance, prefix + file) != null)
                file
            } else null
            return PackControl(action, label?.take(48), entry, plugin)
        }
        fun slot(name: String, limit: Int, defaults: List<PackControl>): List<PackControl> {
            fun ids(section: String) = DlcDcConfigIO.getArrayIgnoreCase(document.category(section), name)
                ?.map { it.asString() }?.distinct()
            val slots = ids("home")?.map(::control) ?: defaults.map { existing ->
                val id = existing.action.name.lowercase()
                if (existing.plugin == null && DlcDcConfigIO.hasIgnoreCase(controls, id)) control(id) else existing
            }
            val buttons = slots + ids("contribute").orEmpty().map(::control)
            require(buttons.size <= limit)
            return buttons
        }
        return PackLayout(
            title = document.getString("home", "title")?.trim()?.takeIf { it.isNotEmpty() }?.take(96) ?: title,
            showOverview = visible("showOverview", showOverview), showVersion = visible("showVersion", showVersion),
            showLinks = visible("showLinks", showLinks), showDirectory = visible("showDirectory", showDirectory),
            header = slot("header", 2, header), actions = slot("actions", 2, actions),
            shortcuts = slot("shortcuts", 12, shortcuts),
        )
    }
}

private fun readManifest(path: Path): DcDocument {
    val document = DcDocuments.read(path)
    require(DlcDcDefinition.register("desktop_extension", document.root()).validate(document).valid())
    return document
}

internal data class PluginEntry(
    val key: String, val name: String, val plugin: PackPlugin?, val invalid: Boolean,
)

internal data class PluginCatalog(val layout: PackLayout, val entries: List<PluginEntry>) {
    private data class Manifest(val plugin: PackPlugin, val document: DcDocument)
    companion object {
        private val idPattern = Regex("[a-z0-9][a-z0-9_-]{0,47}")
        private val features = setOf("context", "navigate", "storage")

        fun load(instance: Path, language: String, disabled: Set<String>): PluginCatalog {
            val entries = mutableListOf<PluginEntry>()
            var layout = PackLayout()
            val base = pluginKey(instance, "@home")
            if (extensionFile(instance, "extension.dc", 64 * 1024) != null) {
                val result = runCatching { PackLayout.read(instance, language) }
                entries += PluginEntry(base, "", null, result.isFailure)
                if (base !in disabled) layout = result.getOrDefault(layout)
            }
            val manifests = mutableListOf<Manifest>()
            for (id in pluginFolders(instance)) {
                val key = pluginKey(instance, id)
                val manifest = runCatching {
                    val file = requireNotNull(extensionFile(instance, "plugins/$id/plugin.dc", 64 * 1024))
                    val doc = readManifest(file)
                    fun field(name: String) = doc.get("plugin", name)?.asString()?.trim()?.takeIf { it.isNotBlank() }
                    require(field("id") == id && field("api") == "1")
                    val name = (if (language.startsWith("zh")) field("nameZh") else null) ?: requireNotNull(field("name"))
                    val capabilities = DlcDcConfigIO.getArrayIgnoreCase(doc.category("plugin"), "capabilities")
                        ?.map { it.asString() }?.toSet().orEmpty()
                    require(features.containsAll(capabilities))
                    val plugin = PackPlugin(id, capabilities, name.take(64), requireNotNull(field("version")).take(24),
                        field("priority")?.toInt() ?: 0)
                    Manifest(plugin, doc)
                }.getOrElse {
                    entries += PluginEntry(key, id, null, true)
                    continue
                }
                manifests.add(manifest)
            }
            manifests.sortWith(compareBy({ it.plugin.priority }, { it.plugin.id }))
            for ((plugin, doc) in manifests) {
                val key = pluginKey(instance, plugin.id)
                val next = runCatching { layout.applyDocument(instance, language, doc, plugin) }
                entries += PluginEntry(key, plugin.name, plugin, next.isFailure)
                if (key !in disabled) layout = next.getOrDefault(layout)
            }
            return PluginCatalog(layout, entries)
        }

        private fun pluginFolders(instance: Path): List<String> {
            var directory = instance
            for (part in listOf("config", "dlc_manager", "desktop", "plugins")) {
                directory = directory.resolve(part)
                if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) return emptyList()
            }
            if (directory.toRealPath() != instance.toRealPath().resolve("config/dlc_manager/desktop/plugins")) return emptyList()
            return Files.newDirectoryStream(directory).use { files ->
                files.asSequence().filter {
                    Files.isDirectory(it, NOFOLLOW_LINKS) && idPattern.matches(it.fileName.toString())
                }.map { it.fileName.toString() }.sorted().take(32).toList()
            }
        }
    }
}

internal const val RESOURCE_LIMIT = 8 * 1024 * 1024

internal fun extensionFile(instance: Path, name: String, limit: Int = RESOURCE_LIMIT): Path? {
    if (name.length !in 1..512 || name.any { it in "\\:?#" || it.isISOControl() }) return null
    var path = instance
    for (part in ("config/dlc_manager/desktop/" + name).split('/')) {
        if (part.isBlank() || part.startsWith('.') || part.endsWith('.') || part.endsWith(' ')) return null
        path = path.resolve(part)
        if (Files.isSymbolicLink(path)) return null
    }
    if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || Files.size(path) > limit) return null
    return path.takeIf { it.toRealPath().startsWith(instance.toRealPath().resolve("config/dlc_manager/desktop")) }
}
