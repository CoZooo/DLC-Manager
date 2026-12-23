package com.cozooo.dlc_manager.platform

import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.nio.file.Path
import java.util.Locale
import java.util.jar.JarFile
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readLines

class DesktopPlatformProvider(
    initialGameDir: Path = Path.of(""),
    private val readStoredLang: () -> String? = { PreferencesStore.getOrNull(PreferencesStore.KEY_LANGUAGE) },
    private val writeStoredLang: (String?) -> Unit = { PreferencesStore.put(PreferencesStore.KEY_LANGUAGE, it) },
) : DlcPlatformServices.Provider {
    @Volatile
    private var currentGameDir: Path = initialGameDir.toAbsolutePath().normalize()

    @Volatile
    private var currentConfigDir: Path = currentGameDir.resolve("config")

    @Volatile
    private var storedLanguageOverride: String? = normalizeLanguage(readStoredLang())

    var languageOverride: String?
        get() = storedLanguageOverride
        set(value) {
            val normalized = normalizeLanguage(value)
            storedLanguageOverride = normalized
            writeStoredLang(normalized)
            I18n.setLanguage(normalized ?: systemLanguageCode())
        }

    init {
        I18n.setLanguage(languageCode())
    }

    fun setGameDir(path: Path) {
        currentGameDir = path.toAbsolutePath().normalize()
        currentConfigDir = currentGameDir.resolve("config")
    }

    override fun gameDir(): Path = currentGameDir

    override fun configDir(): Path = currentConfigDir

    override fun isModLoaded(modId: String?): Boolean {
        if (modId.isNullOrBlank()) return false
        if (modId.equals("tacz", ignoreCase = true)) return hasTaczSupportJar()
        val needle = modId.lowercase(Locale.ROOT)
        return modFiles().any { jar ->
            jar.name.lowercase(Locale.ROOT).contains(needle) ||
                jarContainsIgnoreCase(jar, "modid=\"$needle\"") ||
                jarContainsIgnoreCase(jar, "modid='$needle'") ||
                jarContainsIgnoreCase(jar, "modId = \"$needle\"") ||
                jarContainsIgnoreCase(jar, "\"id\":\"$needle\"") ||
                jarContainsIgnoreCase(jar, "\"id\": \"$needle\"")
        }
    }

    fun hasTaczSupportJar(): Boolean =
        modFiles().any { jar ->
            val fileName = jar.name
            (fileName.startsWith("tacz-") || fileName.startsWith("TACZ-")) &&
                fileName.endsWith(".jar", ignoreCase = true)
        }

    override fun isDedicatedServer(): Boolean = false

    override fun languageCode(): String =
        storedLanguageOverride?.takeIf { it.isNotBlank() } ?: systemLanguageCode()

    override fun loaderName(): String {
        for (jar in modFiles()) {
            when {
                jarHasEntry(jar, "fabric.mod.json") -> return "Fabric"
                jarHasEntry(jar, "META-INF/neoforge.mods.toml") -> return "NeoForge"
                jarHasEntry(jar, "META-INF/mods.toml") -> return "Forge"
            }
        }
        return if (currentConfigDir.resolve("fabric_loader_dependencies.json").exists()) "Fabric" else ""
    }

    override fun mcVersion(): String {
        readLatestVersionJson()?.let { return it }
        for (jar in modFiles()) {
            readMinecraftVersionFromJar(jar)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return ""
    }

    override fun modVersion(modId: String?): String = ""

    override fun modFilePath(modId: String?): Path? = null

    override fun isResourcePackSelected(fileName: String?): Boolean {
        if (fileName.isNullOrBlank()) return false
        val selected = selectedResourcePackIds()
        if (selected != null) {
            val stripped = stripArchiveExtension(fileName)
            return "file/$fileName" in selected ||
                "file/$stripped" in selected ||
                "vanilla/$fileName" in selected ||
                "vanilla/$stripped" in selected
        }
        return currentGameDir.resolve("resourcepacks").resolve(fileName).exists()
    }

    override fun playerName(): String = "DLC-Manager-Desktop"

    override fun playerUuid(): String = "desktop-manager-0000-0000-0000-000000000000"

    private fun selectedResourcePackIds(): Set<String>? {
        val options = currentGameDir.resolve("options.txt")
        if (!options.exists()) return null
        return runCatching {
            val line = options.readLines().firstOrNull { it.startsWith("resourcePacks:") } ?: return null
            val raw = line.removePrefix("resourcePacks:").trim()
            if (raw.isEmpty() || raw == "[]") return emptySet()
            val array = json.decodeFromString<JsonArray>(raw)
            buildSet {
                for (element in array) {
                    (element as? JsonPrimitive)?.contentOrNull?.let(::add)
                }
            }
        }.getOrNull()
    }

    private fun modFiles(): List<Path> {
        val modsDir = currentGameDir.resolve("mods")
        if (!modsDir.isDirectory()) return emptyList()
        return runCatching {
            modsDir.listDirectoryEntries()
                .filter { it.isRegularFile() && it.name.endsWith(".jar", ignoreCase = true) }
        }.getOrDefault(emptyList())
    }

    private fun readLatestVersionJson(): String? {
        val versionsDir = currentGameDir.resolve("versions")
        if (!versionsDir.isDirectory()) return null
        return runCatching {
            versionsDir.listDirectoryEntries()
                .filter { it.isDirectory() }
                .mapNotNull { extractMcVersion(it.name) }
                .maxWithOrNull(::compareVersions)
        }.getOrNull()
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val mcVersionRegex = Regex("""(\d+\.\d+(?:\.\d+)?)""")

        private fun systemLanguageCode(): String =
            if (Locale.getDefault().language.equals("zh", ignoreCase = true)) {
                I18n.CHINESE_LANG
            } else {
                I18n.FALLBACK_LANG
            }

        private fun normalizeLanguage(language: String?): String? {
            if (language.isNullOrBlank()) return null
            return when (language.trim().lowercase(Locale.ROOT).replace('-', '_')) {
                I18n.FALLBACK_LANG -> I18n.FALLBACK_LANG
                I18n.CHINESE_LANG -> I18n.CHINESE_LANG
                else -> null
            }
        }

        private fun jarHasEntry(jar: Path, entryName: String): Boolean =
            runCatching { JarFile(jar.toFile()).use { it.getEntry(entryName) != null } }.getOrDefault(false)

        private fun jarContainsIgnoreCase(jar: Path, needle: String): Boolean {
            if (needle.isBlank()) return false
            val lower = needle.lowercase(Locale.ROOT)
            return DESCRIPTOR_ENTRIES.any { entry ->
                readJarText(jar, entry)?.lowercase(Locale.ROOT)?.contains(lower) == true
            }
        }

        private fun readMinecraftVersionFromJar(jar: Path): String? {
            extractJsonString(readJarText(jar, "fabric.mod.json"), "minecraft")?.let { raw ->
                extractMcVersion(raw)?.let { return it }
            }
            for (entry in listOf("META-INF/neoforge.mods.toml", "META-INF/mods.toml")) {
                extractMcVersion(readJarText(jar, entry))?.let { return it }
            }
            return null
        }

        private fun readJarText(jar: Path, entryName: String): String? = runCatching {
            JarFile(jar.toFile()).use { jf ->
                val entry = jf.getEntry(entryName) ?: return null
                jf.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
            }
        }.getOrNull()

        private fun extractJsonString(content: String?, key: String): String? {
            if (content == null) return null
            return Regex(""""${Regex.escape(key)}"\s*:\s*"([^"]+)"""").find(content)?.groupValues?.get(1)
        }

        private fun extractMcVersion(text: String?): String? =
            text?.let { mcVersionRegex.find(it)?.groupValues?.get(1) }

        private fun compareVersions(left: String, right: String): Int {
            val a = left.split('.')
            val b = right.split('.')
            val len = maxOf(a.size, b.size)
            for (i in 0 until len) {
                val ai = a.getOrNull(i)?.toIntOrNull() ?: 0
                val bi = b.getOrNull(i)?.toIntOrNull() ?: 0
                if (ai != bi) return ai.compareTo(bi)
            }
            return left.compareTo(right)
        }

        private fun stripArchiveExtension(fileName: String): String {
            val lower = fileName.lowercase(Locale.ROOT)
            return if (lower.endsWith(".zip") || lower.endsWith(".jar")) {
                fileName.dropLast(4)
            } else {
                fileName
            }
        }

        private val DESCRIPTOR_ENTRIES = listOf(
            "fabric.mod.json",
            "META-INF/mods.toml",
            "META-INF/neoforge.mods.toml",
        )
    }
}
