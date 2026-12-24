package com.cozooo.dlc_manager.platform

import com.cozooo.dlc_manager.core.DlcDcConfigIO
import com.cozooo.dlc_manager.core.DlcDcFormatUtil
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Locale

data class LauncherPack(
    val path: Path,
    val name: String,
    val available: Boolean,
    val version: String? = null,
    val icon: Path? = null,
    val background: Path? = null,
    val wikiUrl: String = "",
    val starfall: Boolean = false,
)

data class LauncherSnapshot(
    val packs: List<LauncherPack> = emptyList(),
    val selected: LauncherPack? = null,
    val theme: String = "dark",
    val themeStyle: String = "classic",
    val backdropMode: String = "auto",
    val language: String? = null,
    val proxyEnabled: Boolean = false,
    val proxyAddress: String = "",
    val authorShortcutEnabled: Boolean = false,
    val authorShortcutShowLabel: Boolean = true,
    val originalLayout: Boolean = false,
    val originalTheme: String = "light",
) {
    val activeTheme: String get() = if (originalLayout) originalTheme else theme
}

class LauncherLibrary(settingsFile: Path = defaultFile()) {
    private val file = settingsFile.toAbsolutePath().normalize()

    @Synchronized
    fun read(): LauncherSnapshot = snapshot(load())

    @Synchronized
    fun select(path: Path): LauncherSnapshot {
        val directory = checkedPath(path.normalize())
        require(isGameDirectory(directory))
        val settings = load()
        val paths = directories(settings)
        val key = packId(directory)
        if (paths[key] == null) {
            require(paths.size < MAX_PACKS)
            paths[key] = directory
        } else if (settings.string("selectedId") == key) {
            return snapshot(settings)
        }
        return savePacks(settings, paths.values, key)
    }

    @Synchronized
    fun remove(path: Path): LauncherSnapshot {
        val settings = load()
        val paths = directories(settings)
        val key = packId(path.normalize())
        require(paths.remove(key) != null)
        val next = settings.string("selectedId")?.takeIf(paths::containsKey)
            ?: paths.entries.firstOrNull { isGameDirectory(it.value) }?.key
            ?: paths.keys.firstOrNull()
        val updated = settings.toMutableMap()
        for (field in listOf("wikiOverrides", "noticeAck")) {
            val entries = settings[field] as? JsonObject ?: continue
            updated[field] = JsonObject(entries - key)
        }
        return savePacks(JsonObject(updated), paths.values, next)
    }

    @Synchronized
    fun setWiki(path: Path, url: String): LauncherSnapshot {
        val settings = load()
        val key = packId(path.normalize())
        require(key in directories(settings))
        val overrides = (settings["wikiOverrides"]?.jsonObject ?: emptyMap()).toMutableMap()
        if (url.isBlank()) overrides.remove(key) else overrides[key] = JsonPrimitive(requireNotNull(webUrl(url)))
        val updated = JsonObject(settings + ("wikiOverrides" to JsonObject(overrides)))
        save(updated)
        return snapshot(updated)
    }

    @Synchronized
    fun setOriginalLayout(enabled: Boolean) {
        save(JsonObject(load() + ("originalLayout" to JsonPrimitive(enabled))))
    }

    @Synchronized
    fun setAppearance(theme: String, themeStyle: String, backdropMode: String, originalLayout: Boolean = false) {
        require(theme in themes && themeStyle in styles && backdropMode in backdrops)
        val themeKey = if (originalLayout) "originalTheme" else "theme"
        save(JsonObject(load() + mapOf(
            themeKey to JsonPrimitive(theme),
            "themeStyle" to JsonPrimitive(themeStyle),
            "backdropMode" to JsonPrimitive(backdropMode),
        )))
    }

    @Synchronized
    fun setAuthorShortcut(enabled: Boolean, showLabel: Boolean) {
        save(JsonObject(load() + mapOf(
            "authorShortcutEnabled" to JsonPrimitive(enabled),
            "authorShortcutShowLabel" to JsonPrimitive(showLabel),
        )))
    }

    private fun savePacks(settings: JsonObject, paths: Collection<Path>, selectedId: String?): LauncherSnapshot {
        val updated = JsonObject(settings + mapOf(
            "paths" to JsonArray(paths.map { JsonPrimitive(it.toString()) }),
            "selectedId" to JsonPrimitive(selectedId),
        ))
        save(updated)
        return snapshot(updated)
    }

    private fun load(): JsonObject {
        val text = try {
            Files.readString(file).removePrefix("\uFEFF")
        } catch (_: NoSuchFileException) {
            return JsonObject(mapOf("paths" to JsonArray(emptyList())))
        }
        val settings = json.parseToJsonElement(text).jsonObject
        require(settings["paths"] is JsonArray)
        return settings
    }

    private fun save(settings: JsonObject) {
        Files.createDirectories(file.parent)
        val temp = Files.createTempFile(file.parent, "launcher-", ".tmp")
        try {
            Files.writeString(temp, json.encodeToString(JsonObject.serializer(), settings) + "\n")
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun directories(settings: JsonObject): MutableMap<String, Path> {
        val paths = settings["paths"] as JsonArray
        require(paths.size <= MAX_PACKS)
        val unique = linkedMapOf<String, Path>()
        for (entry in paths) {
            require(entry is JsonPrimitive && entry.isString)
            val path = checkedPath(Path.of(entry.content.trim().removeSurrounding("\"")).normalize())
            unique.putIfAbsent(packId(path), path)
        }
        return unique
    }

    private fun snapshot(settings: JsonObject): LauncherSnapshot {
        val overrides = settings["wikiOverrides"] as? JsonObject
        val entries = directories(settings).mapValues { (key, directory) ->
            val fallback = LauncherPack(directory, defaultName(directory), false, wikiUrl = webUrl(overrides.string(key)).orEmpty())
            if (!isGameDirectory(directory)) fallback else runCatching {
                inspect(fallback.copy(available = true), directory.toRealPath())
            }.getOrDefault(fallback)
        }
        val selected = settings.string("selectedId")?.let(entries::get)
            ?: entries.values.firstOrNull { it.available } ?: entries.values.firstOrNull()
        val proxy = settings["downloadProxy"] as? JsonObject
        return LauncherSnapshot(
            packs = entries.values.toList(),
            selected = selected,
            theme = settings.string("theme")?.takeIf(themes::contains) ?: "dark",
            themeStyle = settings.string("themeStyle")?.takeIf(styles::contains) ?: "classic",
            backdropMode = settings.string("backdropMode")?.takeIf(backdrops::contains) ?: "auto",
            language = settings.string("language")?.lowercase()?.takeIf { it == "en_us" || it == "zh_cn" },
            proxyEnabled = (proxy?.get("enabled") as? JsonPrimitive)?.booleanOrNull ?: false,
            proxyAddress = proxy.string("address").orEmpty(),
            authorShortcutEnabled = (settings["authorShortcutEnabled"] as? JsonPrimitive)?.booleanOrNull ?: false,
            authorShortcutShowLabel = (settings["authorShortcutShowLabel"] as? JsonPrimitive)?.booleanOrNull ?: true,
            originalLayout = settings["originalLayout"] == JsonPrimitive(true),
            originalTheme = settings.string("originalTheme")?.takeIf(themes::contains) ?: "light",
        )
    }

    companion object {
        private const val MAX_PACKS = 128
        private val themes = setOf("dark", "light")
        private val styles = setOf("classic", "industrial", "arcade")
        private val backdrops = setOf("auto", "starfall", "none")
        private val json = Json { prettyPrint = true }

        fun defaultFile(): Path {
            System.getenv("LAUNCHER_CONFIG")?.takeIf(String::isNotBlank)?.let { return Path.of(it) }
            val home = System.getenv("LOCALAPPDATA")?.takeIf(String::isNotBlank)?.let { Path.of(it, "NovaGate") }
                ?: Path.of(System.getProperty("user.home"), ".nova-gate")
            val file = home.resolve("launcher.local.json")
            val portable = Path.of("launcher.local.json").toAbsolutePath()
            return if (Files.notExists(file) && Files.isRegularFile(portable)) portable else file
        }

        fun isGameDirectory(path: Path?): Boolean =
            path != null && Files.isDirectory(path.resolve("mods")) && Files.isDirectory(path.resolve("config"))

        private fun checkedPath(path: Path): Path {
            val value = path.toString()
            require(path.isAbsolute && value.length <= 4096 && value.none(Char::isISOControl))
            if (File.separatorChar == '\\') require(!value.startsWith("\\\\"))
            return path
        }

        // Nova Gate uses these exact IDs as keys for per-pack overrides and notice acknowledgments.
        private fun packId(path: Path): String {
            val key = if (File.separatorChar == '\\') path.toString().lowercase(Locale.ROOT) else path.toString()
            val bytes = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            return HexFormat.of().formatHex(bytes, 0, 12)
        }
    }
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
    var prism = root.metadata("instance.cfg")
    var prismRoot = root
    if (prism.isEmpty() && root.fileName.toString().equals(".minecraft", true) && root.parent != null) {
        prism = root.parent.metadata("instance.cfg")
        if (prism.isNotEmpty()) prismRoot = root.parent
    }
    val modrinth = root.jsonFile("modrinth.index.json")?.takeIf { it.string("game") == "minecraft" }
    val manifest = root.jsonFile("manifest.json")?.takeIf { it.string("manifestType") == "minecraftModpack" }
    val curse = root.jsonFile("minecraftinstance.json")
    val profile = root.versionProfile()
    val id = profile.string("id")?.takeUnless {
        it == profile.string("inheritsFrom") || it == profile.string("clientVersion") || versionId.matches(it)
    }
    val name = label(
        prism.setting("name", '='), curse.string("name"), modrinth.string("name"), manifest.string("name"),
        profile.string("name"), profile.string("displayName"), id,
    ) ?: pack.name
    val version = label(
        (modrinth?.get("dependencies") as? JsonObject).string("minecraft"),
        (manifest?.get("minecraft") as? JsonObject).string("version"),
        curse.string("gameVersion"), profile.string("clientVersion"), profile.string("inheritsFrom"),
    )
    val config = root.metadata("config/dlc_manager/config.dc").takeIf(String::isNotBlank)?.let(DlcDcFormatUtil::readGenericText)
    fun field(section: String, key: String) =
        DlcDcConfigIO.getStringIgnoreCase(DlcDcConfigIO.getObjectIgnoreCase(config, section), key)
    val wiki = pack.wikiUrl.ifEmpty {
        webUrl(field("modpack", "modpackUrl")) ?: webUrl(field("ui", "modpackUrl"))
            ?: if ("无穷匠艺" in listOf(name, pack.name)) "https://www.mcmod.cn/modpack/1257.html" else ""
    }
    return pack.copy(
        name = name,
        version = version,
        wikiUrl = wiki,
        icon = root.icon() ?: if (prismRoot != root) prismRoot.image("icon.png", false) else null,
        background = root.background(field("ui", "backgroundImage"))
            ?: if (prismRoot != root) prismRoot.background(null) else null,
        starfall = listOf(name, pack.name).any { it.contains("starfall", true) || "星渊列车" in it } ||
            Files.isDirectory(root.resolve("config/fancymenu/assets/starfall"), NOFOLLOW_LINKS) ||
            Files.isDirectory(root.resolve("kubejs/assets/starfall"), NOFOLLOW_LINKS),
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
            paths.asSequence().map { it.fileName.toString().removeSuffix(".jar") + ".json" }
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
