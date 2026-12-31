package com.cozooo.dlc_manager.model

import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.core.DlcDcJsonBridge
import com.cozooo.dlc_manager.platform.PlatformServices
import com.google.gson.JsonObject
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UpdateAndConfigModelsTest {
    @TempDir
    lateinit var tempDir: Path

    @BeforeTest
    fun setUp() {
        val game = tempDir.resolve("game")
        PlatformServices.setProvider(object : PlatformServices.Provider {
            override fun gameDir(): Path = game
            override fun configDir(): Path = game.resolve("config")
            override fun isModLoaded(modId: String?): Boolean = false
            override fun isDedicatedServer(): Boolean = false
            override fun languageCode(): String = "en_us"
            override fun loaderName(): String = "fabric"
            override fun mcVersion(): String = "1.20.1"
            override fun modVersion(modId: String?): String = ""
            override fun modFilePath(modId: String?): Path? = null
            override fun playerName(): String = "Player"
            override fun playerUuid(): String = "00000000-0000-0000-0000-000000000000"
        })
        DlcConfig.loadClient()
    }

    @AfterTest
    fun tearDown() {
        PlatformServices.setProvider(null)
    }

    @Test
    fun exposesExpectedConfigGroupsAndChoices() {
        val model = ConfigModel()
        assertEquals(4, model.options(ConfigModel.Tab.PATHS).size)
        assertEquals(3, model.options(ConfigModel.Tab.SERVER).size)
        assertEquals(27, model.options(ConfigModel.Tab.UI).size)
        assertEquals(
            listOf("modpack", "updateManifestUrl", "autoUpdate", "forceUpdate", "packUpdateChannel"),
            model.options(ConfigModel.Tab.MODPACK).map { it.name },
        )
        assertEquals(7, model.options(ConfigModel.Tab.DOWNLOADS).size)
        assertEquals(DlcConfig.DEFAULT_COMPLEMENT_MODE, model.find("complementMode").value)
        assertTrue(model.find("titleAnchor").choiceValues.contains(DlcConfig.TITLE_ANCHOR_HIDDEN))
    }

    @Test
    fun applyingLocalConfigWritesThroughDlcConfig() {
        val model = ConfigModel()
        model.loadFromConfig()
        assertTrue(model.find("dlcRoot").setValueFromString("CustomDLC"))
        assertTrue(model.find("maxConcurrentDownloads").setValueFromString("7"))
        val manifests = "https://updates.example/modpack.dc,http://[::1]:8080/updates.dc"
        assertTrue(model.find("updateManifestUrl").setValueFromString(manifests))
        model.applyToConfig()
        DlcConfig.loadClient()
        assertEquals(manifests, DlcConfig.getUpdateManifestUrl())
        assertEquals("CustomDLC", DlcConfig.getDlcRootRaw())
        assertEquals(7, DlcConfig.getMaxConcurrentDownloads())
    }

    @Test
    fun serverSourceEditsJsonWithoutLocalDlcConfig() {
        val root = DlcDcJsonBridge.toGsonObject(DlcConfig.buildServerConfig())
        var saved: JsonObject? = null
        val model = ConfigModel(ConfigModel.serverSource(root) { saved = it })
        model.loadFromConfig()
        assertEquals(4, model.options(ConfigModel.Tab.SERVER).size)
        assertTrue(model.find("serverPassword").setValueFromString("secret"))
        val url = "https://updates.example/server.dc"
        assertTrue(model.find("updateManifestUrl").setValueFromString(url))
        model.applyToConfig()
        assertEquals("secret", saved!!.getAsJsonObject("server").get("serverPassword").asString)
        assertEquals(url, saved.getAsJsonObject("modpack").get("updateManifestUrl").asString)
        assertEquals("", DlcConfig.getUpdateManifestUrl())
    }

    @Test
    fun updateToolbarFlowValidatesAndSubmitsUrl() {
        val events = mutableListOf<String>()
        val flow = UpdateToolbarFlow(object : UpdateToolbarFlow.Actions {
            override fun enabled() = true
            override fun disabled() { events += "disabled" }
            override fun refresh() { events += "refresh" }
            override fun importPackage() { events += "pkg" }
            override fun promptUrlImport(prompt: UpdateToolbarFlow.UrlImportPrompt) {
                prompt.submit("   ", "a.zip")
                prompt.submit(" https://example.com/u.zip ", " u.zip ")
            }
            override fun emptyUrl() { events += "empty" }
            override fun importUrl(url: String, fileName: String) { events += "url:$url:$fileName" }
            override fun extraAction() { events += "extra" }
        })
        flow.refresh()
        flow.importPackage()
        flow.importUrl()
        flow.extraAction()
        assertEquals(listOf("refresh", "pkg", "empty", "url:https://example.com/u.zip:u.zip", "extra"), events)
    }
}
