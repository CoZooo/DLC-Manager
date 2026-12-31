package com.cozooo.dlc_manager.core

import com.cozooo.dlc_manager.platform.DlcPlatformServices
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DlcUpdateManifestConfigTest {
    @Test
    fun retiredRepositoryFieldsStayInTheFileButNeverSupplyAManifest(@TempDir game: Path) {
        val provider = DlcPlatformServices.get().takeIf { DlcPlatformServices.hasProvider() }
        val previous = DlcConfig.buildServerConfig()
        val config = game.resolve("config/dlc_manager").createDirectories().resolve("config.dc")
        val legacy = """
            [ui]
            updateGithubRepo = "git.example/team/old"
            [modpack]
            modpackUrl = "https://example.org/"
            updateGitRepo = "https://git.example/team/pack" # keep
            updateGitApi = "custom"
            updateGitApiPath = "/versions/{project}"
        """.trimIndent()
        config.writeText(legacy)
        DlcPlatformServices.setProvider(object : DlcPlatformServices.Provider by DlcPlatformServices.get() {
            override fun gameDir() = game
            override fun configDir(): Path = game.resolve("config")
        })
        try {
            DlcConfig.reloadFromDisk(false)
            assertEquals("", DlcConfig.getUpdateManifestUrl())
            assertEquals("https://example.org/", DlcConfig.getModpackUrl())
            assertEquals(legacy, config.readText())

            val urls = "http://[::1]:8080/updates.dc, https://example.org/Pack.dc"
            DlcConfig.setUpdateManifestUrl(urls)
            DlcConfig.saveClient()
            val saved = config.readText()
            for (line in legacy.lines().filter { it.startsWith("updateGit") }) assertTrue(line in saved, line)
            DlcConfig.reloadFromDisk(true)
            assertEquals(urls, DlcConfig.getServerUpdateManifestUrl())
        } finally {
            DlcConfig.applyServerConfig(previous)
            DlcConfig.applySharedConfig(previous)
            DlcPlatformServices.setProvider(provider)
        }
    }
}
