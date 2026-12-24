package com.cozooo.dlc_manager.platform

import com.cozooo.dclanguage.DcArray
import com.cozooo.dclanguage.DcDocument
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

class NoGameInstancesException : IllegalArgumentException()
class LauncherLibraryFullException(val limit: Int) : IllegalArgumentException()

internal data class LauncherImport(
    val snapshot: LauncherSnapshot,
    val instances: List<Path>,
    val isContainer: Boolean,
)

data class LauncherPack(
    val path: Path,
    val name: String,
    val available: Boolean,
    val version: String? = null,
    val icon: Path? = null,
    val background: Path? = null,
    val wikiUrl: String = "",
)

data class LauncherSnapshot(
    val packs: List<LauncherPack> = emptyList(),
    val selected: LauncherPack? = null,
    val theme: String = "dark",
    val themeStyle: String = "classic",
    val backdropMode: String = "auto",
    val authorShortcutEnabled: Boolean = false,
    val originalLayout: Boolean = false,
    val originalTheme: String = "light",
    val disabledPlugins: Set<String> = emptySet(),
) {
    val activeTheme: String get() = if (originalLayout) originalTheme else theme
}

class LauncherLibrary internal constructor(private val config: DesktopConfig) {
    constructor() : this(DesktopConfig())

    fun read(): LauncherSnapshot = snapshot(config.read())

    private fun readPack(directory: Path): LauncherPack {
        val pack = LauncherPack(directory, defaultName(directory), false)
        if (!isGameDirectory(directory)) return pack
        return runCatching { inspect(pack.copy(available = true), directory.toRealPath()) }.getOrDefault(pack)
    }

    internal fun refreshSelected(snapshot: LauncherSnapshot): LauncherSnapshot {
        val selected = snapshot.selected ?: return snapshot
        val updated = readPack(selected.path)
        return snapshot.copy(packs = snapshot.packs.map { if (it.path == selected.path) updated else it }, selected = updated)
    }

    private fun snapshot(document: DcDocument): LauncherSnapshot {
        val entries = document.directories().map(::readPack)
        val selected = document.selectedDirectory()
        return LauncherSnapshot(
            packs = entries,
            selected = entries.firstOrNull { it.path == selected }
                ?: entries.firstOrNull { it.available } ?: entries.firstOrNull(),
            theme = document.getString("appearance", "launcherTheme") ?: "dark",
            themeStyle = document.getString("appearance", "style") ?: "classic",
            backdropMode = document.getString("appearance", "background") ?: "auto",
            authorShortcutEnabled = document.get("general", "authorShortcut")?.asBoolean() ?: false,
            originalLayout = document.getString("appearance", "layout") == "original",
            originalTheme = document.getString("appearance", "originalTheme") ?: "light",
            disabledPlugins = document.disabledPlugins(),
        )
    }

    fun select(path: Path): LauncherSnapshot = select(path, discoverSiblings = false)

    fun selectGameInstance(path: Path): LauncherSnapshot = select(path, discoverSiblings = true)

    internal fun importDirectory(path: Path): LauncherImport {
        val root = checkedPath(path.normalize())
        fun single(game: Path) = LauncherImport(select(game), listOf(game), isContainer = false)
        if (isGameDirectory(root)) return single(root)
        if (root.parent == null || !Files.isDirectory(root, NOFOLLOW_LINKS)) throw NoGameInstancesException()
        if (root.isPrismInstance()) root.instanceDirectory()?.let { return single(it) }
        val instances = root.discoverInstances(MAX_PACKS + 1)
        if (instances.isEmpty()) throw NoGameInstancesException()
        return LauncherImport(addInstances(instances, preserveSelection = true), instances, isContainer = true)
    }

    private fun select(path: Path, discoverSiblings: Boolean): LauncherSnapshot {
        val directory = checkedPath(path.normalize())
        require(isGameDirectory(directory))
        val neighbors = if (discoverSiblings) directory.launcherNeighbors() else emptyList()
        return addInstances(listOf(directory), neighbors = neighbors)
    }

    private fun addInstances(
        instances: List<Path>,
        preserveSelection: Boolean = false,
        neighbors: List<Path> = emptyList(),
    ): LauncherSnapshot {
        return snapshot(config.update {
            val paths = directories()
            val selected = selectedDirectory()
            val next = selected?.takeIf { preserveSelection && it in paths && isGameDirectory(it) }
                ?: instances.first()
            val previousSize = paths.size
            paths.addAll(instances)
            if (paths.size > MAX_PACKS) throw LauncherLibraryFullException(MAX_PACKS)
            for (neighbor in neighbors) {
                if (paths.size >= MAX_PACKS - 16) break
                paths.add(neighbor)
            }
            if (previousSize != paths.size) {
                set("library", "directories", DcArray.ofStrings(paths.map(Path::toString)))
            }
            if (next != selected) set("library", "selected", next.toString())
        })
    }

    fun remove(path: Path): LauncherSnapshot = snapshot(config.update {
        val paths = directories()
        require(paths.remove(path.normalize()))
        val next = selectedDirectory()?.takeIf { it in paths }
            ?: paths.firstOrNull(::isGameDirectory) ?: paths.firstOrNull()
        set("library", "directories", DcArray.ofStrings(paths.map(Path::toString)))
        if (next == null) remove("library", "selected") else set("library", "selected", next.toString())
    })

    fun setOriginalLayout(enabled: Boolean) {
        config.update { set("appearance", "layout", if (enabled) "original" else "launcher") }
    }

    fun setAppearance(theme: String, themeStyle: String, backdropMode: String, originalLayout: Boolean = false) {
        config.update {
            set("appearance", if (originalLayout) "originalTheme" else "launcherTheme", theme)
            set("appearance", "style", themeStyle)
            set("appearance", "background", backdropMode)
        }
    }

    fun setAuthorShortcut(enabled: Boolean) {
        config.update { set("general", "authorShortcut", enabled) }
    }

    internal fun setPluginEnabled(key: String, enabled: Boolean): Set<String> = config.update {
        val disabled = disabledPlugins()
        if (enabled) disabled.remove(key) else disabled.add(key)
        if (disabled.isEmpty()) remove("plugins", "disabled")
        else set("plugins", "disabled", DcArray.ofStrings(disabled))
    }.disabledPlugins()

    private fun DcDocument.disabledPlugins(): MutableSet<String> =
        (get("plugins", "disabled") as? DcArray)?.mapTo(linkedSetOf()) { it.asString() } ?: linkedSetOf()

    private fun DcDocument.selectedDirectory(): Path? =
        getString("library", "selected")?.let { checkedPath(Path.of(it).normalize()) }

    private fun DcDocument.directories(): MutableSet<Path> {
        val paths = get("library", "directories")?.asArray() ?: return linkedSetOf()
        require(paths.size() <= MAX_PACKS)
        return paths.mapTo(linkedSetOf()) { checkedPath(Path.of(it.asString()).normalize()) }
    }

    companion object {
        private const val MAX_PACKS = 128

        fun isGameDirectory(path: Path?): Boolean =
            path != null && Files.isDirectory(path.resolve("mods")) && Files.isDirectory(path.resolve("config"))

        internal fun checkedPath(path: Path): Path {
            val value = path.toString()
            require(path.isAbsolute && value.length <= 4096 && value.none(Char::isISOControl))
            if (File.separatorChar == '\\') require(!value.startsWith("\\\\"))
            return path
        }
    }
}

private val gameFolders = listOf(".minecraft", "minecraft")
private val instanceContainers = setOf("instances", "minecraft instances", "versions", "profiles", "modpacks")

private fun Path.isPrismInstance(): Boolean =
    Files.isRegularFile(resolve("instance.cfg"), NOFOLLOW_LINKS) || Files.isRegularFile(resolve("mmc-pack.json"), NOFOLLOW_LINKS)

private fun Path.hasLauncherMetadata(): Boolean = isPrismInstance() || listOf(
    "instance.json", "minecraftinstance.json", "profile.json", "modrinth.index.json", "manifest.json", "$fileName.json",
).any { Files.isRegularFile(resolve(it), NOFOLLOW_LINKS) }

private fun Path.instanceDirectory(): Path? {
    val candidates = if (isPrismInstance()) gameFolders.map(::resolve) + listOf(this) else listOf(this)
    return candidates.firstOrNull { dir ->
        Files.isDirectory(dir, NOFOLLOW_LINKS) && Files.isDirectory(dir.resolve("mods"), NOFOLLOW_LINKS) &&
            Files.isDirectory(dir.resolve("config"), NOFOLLOW_LINKS)
    }?.let { runCatching { LauncherLibrary.checkedPath(it) }.getOrNull() }
}

private fun Path.discoverInstances(limit: Int, owner: Path? = null, requireMetadata: Boolean = false): List<Path> =
    Files.newDirectoryStream(this).use { entries ->
        val candidates = if (owner == null) entries.asSequence() else entries.asSequence().take(256)
        candidates.filter {
            it != owner && Files.isDirectory(it, NOFOLLOW_LINKS) && (!requireMetadata || it.hasLauncherMetadata())
        }.mapNotNull { it.instanceDirectory() }.take(limit).sorted().toList()
    }

private fun Path.launcherNeighbors(): List<Path> {
    if (Files.isSymbolicLink(this)) return emptyList()
    val owner = if (fileName.toString().lowercase() in gameFolders && parent?.isPrismInstance() == true) parent else this
    val container = owner.parent ?: return emptyList()
    if (container.parent == null || Files.isSymbolicLink(owner) || Files.isSymbolicLink(container)) return emptyList()
    val knownLayout = container.fileName.toString().lowercase() in instanceContainers
    if (!knownLayout && !owner.hasLauncherMetadata()) return emptyList()
    return runCatching {
        container.discoverInstances(32, owner, requireMetadata = !knownLayout)
    }.getOrDefault(emptyList())
}

private fun JsonObject?.string(key: String): String? =
    (this?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun webUrl(value: String?): String? {
    if (value.isNullOrBlank()) return null
    val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() !in setOf("https", "http") || uri.host.isNullOrEmpty() || uri.userInfo != null) return null
    return uri.toASCIIString()
}

private fun defaultName(path: Path): String {
    val name = path.fileName?.toString() ?: return "Minecraft"
    if (!name.equals(".minecraft", ignoreCase = true)) return name
    return path.parent?.fileName?.toString()?.takeUnless { it.lowercase() in setOf("mc", "minecraft", "roaming") }
        ?: "Minecraft"
}

private val versionId = Regex(
    """\d+(?:\.\d+)+(?:[-_][\w.-]+)?|\d{2}w\d{2}[a-z]|(?:forge|fabric|quilt|neoforge)[-_ ]*\d[\w.-]*""",
    RegexOption.IGNORE_CASE,
)

private fun inspect(pack: LauncherPack, root: Path): LauncherPack {
    val prismRoot = if (root.fileName.toString().lowercase() in gameFolders && root.parent?.isPrismInstance() == true)
        root.parent else root
    val prism = prismRoot.metadata("instance.cfg")
    val components = prismRoot.jsonFile("mmc-pack.json")?.get("components") as? JsonArray
    val minecraft = components?.filterIsInstance<JsonObject>()?.firstOrNull { it.string("uid") == "net.minecraft" }
    val xmcl = root.jsonFile("instance.json")?.takeIf { it["runtime"] is JsonObject }
    val profileMetadata = root.jsonFile("profile.json")?.get("metadata") as? JsonObject
    val modrinthProfile = profileMetadata?.takeIf { it.string("game_version") != null }
    val modrinth = root.jsonFile("modrinth.index.json")?.takeIf { it.string("game") == "minecraft" }
    val manifest = root.jsonFile("manifest.json")?.takeIf { it.string("manifestType") == "minecraftModpack" }
    val curse = root.jsonFile("minecraftinstance.json")
    val profile = root.versionProfile()
    val id = profile.string("id")?.takeUnless {
        it == profile.string("inheritsFrom") || it == profile.string("clientVersion") || versionId.matches(it)
    }
    val name = label(
        prism.setting("name", '='), xmcl.string("name"), modrinthProfile.string("name"),
        curse.string("name"), modrinth.string("name"), manifest.string("name"),
        profile.string("name"), profile.string("displayName"), id,
    ) ?: if (prismRoot != root) defaultName(prismRoot) else pack.name
    val version = label(
        minecraft.string("version"), (xmcl?.get("runtime") as? JsonObject).string("minecraft"),
        modrinthProfile.string("game_version"),
        (modrinth?.get("dependencies") as? JsonObject).string("minecraft"),
        (manifest?.get("minecraft") as? JsonObject).string("version"),
        curse.string("gameVersion"), profile.string("clientVersion"), profile.string("inheritsFrom"),
    )
    val config = root.metadata("config/dlc_manager/config.dc").takeIf(String::isNotBlank)
        ?.let(DlcDcFormatUtil::readGenericText)?.let { DlcDcFormatUtil.Record(it) }
    return pack.copy(
        name = name,
        version = version,
        wikiUrl = webUrl(config?.category("modpack")?.text("modpackUrl")).orEmpty(),
        icon = (xmcl.string("icon") ?: modrinthProfile.string("icon"))?.let { root.image(it, false) }
            ?: root.icon() ?: if (prismRoot != root) prismRoot.image("icon.png", false) else null,
        background = root.background(config?.category("ui")?.text("backgroundImage"))
            ?: if (prismRoot != root) prismRoot.background(null) else null,
    )
}

private fun label(vararg values: String?): String? = values.firstNotNullOfOrNull {
    it?.trim()?.take(160)?.filterNot(Char::isISOControl)?.ifBlank { null }
}

private fun Path.versionProfile(): JsonObject? {
    fun profile(name: String) = jsonFile(name)?.takeIf {
        it.string("id") != null && (it.string("clientVersion") != null || it.string("inheritsFrom") != null ||
            it.string("mainClass") != null || it["libraries"] is JsonArray)
    }
    profile("$fileName.json")?.let { return it }
    val candidate = runCatching {
        Files.newDirectoryStream(this, "*.jar").use { paths ->
            paths.asSequence().take(128).map { it.fileName.toString().removeSuffix(".jar") + ".json" }
                .filter { Files.isRegularFile(resolve(it), NOFOLLOW_LINKS) }.singleOrNull()
        }
    }.getOrNull()
    return candidate?.let(::profile)
}

private fun Path.jsonFile(name: String): JsonObject? = runCatching {
    metadata(name).takeIf(String::isNotEmpty)?.let { Json.parseToJsonElement(it) as? JsonObject }
}.getOrNull()

private fun String.setting(key: String, separator: Char): String? =
    lineSequence().map(String::trimStart).firstOrNull { it.startsWith("$key$separator", true) }
        ?.substringAfter(separator)?.trim()

private const val MAX_METADATA = 512 * 1024

private fun Path.metadata(name: String): String {
    val file = localFile(name, MAX_METADATA) ?: return ""
    return runCatching {
        Files.newInputStream(file, NOFOLLOW_LINKS).use { stream ->
            stream.readNBytes(MAX_METADATA + 1).takeIf { it.size <= MAX_METADATA }
                ?.toString(Charsets.UTF_8)?.removePrefix("\uFEFF")
        }
    }.getOrNull().orEmpty()
}

// Resolve both relative traversal and symlinks before exposing an instance-provided image to Compose.
private fun Path.localFile(name: String, limit: Int): Path? {
    if (name.isBlank()) return null
    return runCatching {
        val relative = Path.of(name)
        if (relative.isAbsolute || relative.root != null) return null
        val file = resolve(relative).normalize()
        if (!file.startsWith(this) || !Files.isRegularFile(file, NOFOLLOW_LINKS)) return null
        file.toRealPath().takeIf { it.startsWith(this) && Files.size(it) in 1L..limit.toLong() }
    }.getOrNull()
}

private val imageFormats = listOf("png", "webp", "jpg", "jpeg")
private val pngHeader = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

private fun Path.image(name: String, background: Boolean): Path? {
    val ext = name.substringAfterLast('.').lowercase()
    if (ext !in imageFormats && (background || ext != "ico")) return null
    val path = localFile(name, if (background) 8 * 1024 * 1024 else 2 * 1024 * 1024) ?: return null
    val bytes = runCatching { Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readNBytes(12) } }.getOrNull()
        ?: return null
    val valid = when {
        bytes.size >= 8 && bytes.copyOf(8).contentEquals(pngHeader) -> true
        bytes.size >= 3 && bytes.copyOf(3).contentEquals(byteArrayOf(-1, -40, -1)) -> true
        bytes.size == 12 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" -> true
        else -> !background && bytes.size >= 6 && bytes.copyOf(4).contentEquals(byteArrayOf(0, 0, 1, 0))
    }
    return path.takeIf { valid }
}

private fun Path.background(configured: String?): Path? {
    configured?.trim()?.let { image(it, true) }?.let { return it }
    for (base in listOf("config/dlc_manager/background", "launcher-bg", "background", "PCL/Background")) {
        for (ext in imageFormats) image("$base.$ext", true)?.let { return it }
    }
    return null
}

private fun Path.icon(): Path? {
    val pcl = metadata("PCL/Setup.ini")
    if (pcl.setting("LogoCustom", ':').equals("true", true)) {
        pcl.setting("Logo", ':')?.let { image(it, false) }?.let { return it }
    }
    val defaults = listOf("PCL/Logo.png", "icon.png", "icon.webp", "icon.jpg", "icon.jpeg", "icon.ico", "pack.png", "modpack.png")
    defaults.firstNotNullOfOrNull { image(it, false) }?.let { return it }
    val options = metadata("config/fancymenu/options.txt")
    fun option(key: String): String? = options.lineSequence().firstOrNull {
        it.substringBefore('=').trim().substringAfter(':').equals(key, true)
    }?.substringAfter('=')?.trim()?.removeSuffix(";")?.trim()?.removeSurrounding("'")?.removeSurrounding("\"")
    if (option("show_custom_window_icon").equals("false", true)) return null
    return listOf("custom_window_icon_32", "custom_window_icon_16").firstNotNullOfOrNull { key ->
        option(key)?.let { image(it, false) }
    }
}
