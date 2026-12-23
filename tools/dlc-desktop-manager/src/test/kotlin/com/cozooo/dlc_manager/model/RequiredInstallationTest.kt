package com.cozooo.dlc_manager.model

import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.platform.DesktopPlatformProvider
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import java.util.ArrayDeque
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RequiredInstallationTest {
    @TempDir
    lateinit var game: Path

    @AfterTest
    fun reset() {
        DlcPlatformServices.setProvider(null)
        DlcConfig.setDlcRoot("DLC")
    }

    @Test
    fun localInstallationInstallsAndRecoversDeletedTargets() {
        val provider = DesktopPlatformProvider(game, { "en_us" }, {})
        DlcPlatformServices.setProvider(provider)
        val config = game.resolve("config/dlc_manager").createDirectories()
        config.resolve("config.dc").writeText("[paths]\ndlcRoot = \"first,second\"\n")
        writeResource("first", "main")
        writeResource("second", "other")
        RequiredInstallation.installLocal(game)
        assertEquals("main", game.resolve("mods/main.jar").readText())
        assertEquals("other", game.resolve("mods/other.jar").readText())
        assertSame(provider, DlcPlatformServices.get())

        game.resolve("mods/main.jar").deleteExisting()
        RequiredInstallation.installLocal(game)
        assertEquals("main", game.resolve("mods/main.jar").readText())
    }

    @Test
    fun readyServerDoesNotStartInstallation() = runTest {
        val remote = FakeRemote(ready(), ready())
        RequiredInstallation.installRemote(remote, pollIntervalMs = 1L)
        assertNull(remote.started)
        assertEquals(1, remote.listCalls)
        assertEquals(0, remote.statusCalls)
    }

    @Test
    fun remoteDownloadsMissingAndVerifiesAfterPolling() = runTest {
        val remote = FakeRemote(
            json("""{"items":[{"id":"parent","hasFile":true,"needsApply":true},{"id":"child","hasFile":false,"needsApply":true},{"id":"ready","hasFile":true,"needsApply":false}]}"""),
            ready(),
            json("""{"status":{"finished":false}}"""),
            json("""{"status":{"finished":true,"success":true}}"""),
        )
        RequiredInstallation.installRemote(remote, pollIntervalMs = 1L)
        assertEquals(listOf("parent", "child"), remote.started)
        assertEquals(2, remote.statusCalls)
        assertEquals(2, remote.listCalls)
    }

    @Test
    fun remoteFailureAndMalformedResponsesThrow() = runTest {
        val fail = FakeRemote(missing(), ready(), json("""{"status":{"finished":true,"success":false,"error":"boom"}}"""))
        val ex = assertFailsWith<IOException> { RequiredInstallation.installRemote(fail, pollIntervalMs = 1L) }
        assertTrue(ex.message.orEmpty().contains("boom"))

        val stillMissing = FakeRemote(missing(), missing(), json("""{"status":{"finished":true,"success":true}}"""))
        assertFailsWith<IOException> { RequiredInstallation.installRemote(stillMissing, pollIntervalMs = 1L) }
    }

    private fun writeResource(root: String, id: String) {
        val required = game.resolve(root).resolve("required").createDirectories()
        required.resolve("$id.dc").writeText("identifier = \"$id\"\nfile_name = \"$id.jar\"\nappliedTarget = \"mods/$id.jar\"\n")
        required.resolve("$id.jar").writeText(id)
    }

    private fun ready() = json("""{"items":[{"id":"main","hasFile":true,"needsApply":false}]}""")
    private fun missing() = json("""{"items":[{"id":"main","hasFile":false,"needsApply":true}]}""")
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private class FakeRemote(
        private val before: JsonObject,
        private val after: JsonObject,
        vararg statuses: JsonObject,
    ) : RequiredInstallation.Remote {
        private val queue = ArrayDeque(statuses.toList())
        var started: List<String>? = null
        var listCalls = 0
        var statusCalls = 0

        override fun list(): JsonObject = if (++listCalls == 1) before else after
        override fun start(ids: List<String>) { started = ids.toList() }
        override fun status(): JsonObject {
            statusCalls++
            return queue.remove()
        }
    }
}
