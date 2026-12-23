package com.cozooo.dlc_manager.platform

import com.cozooo.dlc_manager.i18n.I18n
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.outputStream
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopPlatformProviderTest {
    @TempDir
    lateinit var tempDir: Path

    @AfterTest
    fun tearDown() {
        I18n.setLanguage(I18n.FALLBACK_LANG)
    }

    @Test
    fun languageOverridePersistsAndUpdatesI18n() {
        var stored: String? = "zh_cn"
        val provider = DesktopPlatformProvider(
            initialGameDir = tempDir,
            readStoredLang = { stored },
            writeStoredLang = { stored = it },
        )
        assertEquals("zh_cn", provider.languageCode())
        assertEquals("zh_cn", I18n.currentLanguage)

        provider.languageOverride = "en-US"
        assertEquals("en_us", stored)
        assertEquals("en_us", provider.languageCode())
        assertEquals("en_us", I18n.currentLanguage)

        provider.languageOverride = "invalid"
        assertEquals(null, stored)
    }

    @Test
    fun detectsLoaderAndMcVersionFromModsAndVersionsDir() {
        val modsDir = tempDir.resolve("mods").createDirectories()
        writeJar(
            modsDir.resolve("example-fabric.jar"),
            "fabric.mod.json" to """{"id":"example_mod","depends":{"minecraft":"1.21.1"}}""",
        )
        writeJar(modsDir.resolve("tacz-1.21.1-1.0.0.jar"))
        val versionsDir = tempDir.resolve("versions")
        versionsDir.resolve("1.20.1").createDirectories()
        versionsDir.resolve("1.21.4-fabric").createDirectories()

        val provider = DesktopPlatformProvider(
            initialGameDir = tempDir,
            readStoredLang = { "en_us" },
            writeStoredLang = {},
        )
        assertEquals("Fabric", provider.loaderName())
        assertEquals("1.21.4", provider.mcVersion())
        assertTrue(provider.isModLoaded("tacz"))
        assertTrue(provider.hasTaczSupportJar())
        assertTrue(provider.isModLoaded("example_mod"))
        assertFalse(provider.isModLoaded("missing_mod"))
    }

    @Test
    fun detectsSelectedResourcePacksFromOptionsTxt() {
        val provider = DesktopPlatformProvider(
            initialGameDir = tempDir,
            readStoredLang = { "en_us" },
            writeStoredLang = {},
        )
        tempDir.resolve("options.txt").writeText("""resourcePacks:["vanilla","file/custom.zip","file/unpacked"]""")
        assertTrue(provider.isResourcePackSelected("custom.zip"))
        assertTrue(provider.isResourcePackSelected("unpacked.zip"))
        assertFalse(provider.isResourcePackSelected("other.zip"))
    }

    @Test
    fun fallsBackToResourcePacksFolderWhenOptionsMissing() {
        val packsDir = tempDir.resolve("resourcepacks").createDirectories()
        packsDir.resolve("present.zip").writeText("zip")
        val provider = DesktopPlatformProvider(
            initialGameDir = tempDir,
            readStoredLang = { "en_us" },
            writeStoredLang = {},
        )
        assertTrue(provider.isResourcePackSelected("present.zip"))
        assertFalse(provider.isResourcePackSelected("absent.zip"))
    }

    private fun writeJar(path: Path, vararg entries: Pair<String, String>) {
        JarOutputStream(path.outputStream()).use { jar ->
            for ((name, content) in entries) {
                jar.putNextEntry(JarEntry(name))
                jar.write(content.toByteArray(Charsets.UTF_8))
                jar.closeEntry()
            }
        }
    }
}
