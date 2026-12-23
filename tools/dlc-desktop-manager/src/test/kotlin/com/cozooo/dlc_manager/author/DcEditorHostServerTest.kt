package com.cozooo.dlc_manager.author

import com.cozooo.dlc_manager.app.AppController
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.platform.DesktopPlatformProvider
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import dev.nucleusframework.webview.web.NativeWebView
import dev.nucleusframework.window.tao.TaoCursorIcon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlin.io.encoding.Base64
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DcEditorHostServerTest {
    private val http = HttpClient.newHttpClient()

    @Test
    fun indexHtmlInjectsBridgeAndOmitsBundledFonts(@TempDir tempDir: Path) {
        val resources = mapOf(
            "/author-tools/dc-editor/index.html" to "<html><head><title>DC</title></head><body>ok</body></html>".toByteArray(),
        )
        val server = DcEditorHostServer(
            lookup = ModLookupService(Properties()),
            dialogs = fakeDialogs(tempDir),
            resourceLoader = { resources[it] },
        )
        try {
            val port = server.start()
            val indexRes = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/index.html")).GET().build(),
                HttpResponse.BodyHandlers.ofString(Charsets.UTF_8),
            )
            assertEquals(200, indexRes.statusCode())
            assertTrue(indexRes.body().contains("window.dlcEditorHost"))
            assertTrue(indexRes.body().contains("embedded-editor"))
            assertTrue(indexRes.body().contains("modLookupConfig"))
            assertTrue(indexRes.body().contains("/__dlc_host/cursor"))

            val notoRes = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/assets/NotoSansSC-Regular-abcd1234.ttf")).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray(),
            )
            assertEquals(404, notoRes.statusCode())

            val monoRes = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/assets/JetbrainsMono-Regular-YOoXGhhF.ttf")).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray(),
            )
            assertEquals(404, monoRes.statusCode())
        } finally {
            server.stop()
        }
    }

    @Test
    fun bridgeEnforcesTokenPathTraversalAndWritesAtomically(@TempDir tempDir: Path) {
        val server = DcEditorHostServer(
            lookup = ModLookupService(Properties()),
            dialogs = fakeDialogs(tempDir),
            resourceLoader = { path ->
                if (path == "/author-tools/dc-editor/index.html") "<html><head></head></html>".toByteArray() else null
            },
        )
        try {
            val port = server.start()

            // Path traversal blocked
            val traversal = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/../secret")).GET().build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(403, traversal.statusCode())

            // Missing token rejected
            val noToken = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/__dlc_host/open-files"))
                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(403, noToken.statusCode())

            // open-files
            val opened = postBridge(port, server.token, "open-files", "{}")
            assertEquals(200, opened.statusCode())
            val openedArr = Json.parseToJsonElement(opened.body()).jsonArray
            assertEquals(1, openedArr.size)
            assertEquals("sample.dc", openedArr[0].jsonObject.getValue("name").jsonPrimitive.content)

            // pick-file
            val picked = postBridge(port, server.token, "pick-file", "{}")
            assertEquals(200, picked.statusCode())
            assertEquals("picked.jar", Json.parseToJsonElement(picked.body()).jsonObject.getValue("name").jsonPrimitive.content)

            // save-file
            val saved = postBridge(
                port,
                server.token,
                "save-file",
                """{"suggestedName":"out.dc","text":"name: \"hello\""}""",
            )
            assertEquals(200, saved.statusCode())
            assertEquals("name: \"hello\"", Files.readString(tempDir.resolve("out.dc"), Charsets.UTF_8))

            // save-archive
            val rawBytes = byteArrayOf(80, 75, 3, 4, 9)
            val b64 = Base64.encode(rawBytes)
            val archive = postBridge(
                port,
                server.token,
                "save-archive",
                """{"suggestedName":"pack.zip","base64":"$b64"}""",
            )
            assertEquals(200, archive.statusCode())
            assertContentEquals(rawBytes, Files.readAllBytes(tempDir.resolve("pack.zip")))
        } finally {
            server.stop()
        }
    }

    @Test
    fun cursorEndpointEnforcesTokenAndForwardsCursor(@TempDir tempDir: Path) {
        val received = mutableListOf<String>()
        val server = DcEditorHostServer(
            lookup = ModLookupService(Properties()),
            dialogs = fakeDialogs(tempDir),
            resourceLoader = { null },
            onCursorChange = { received += it },
        )
        try {
            val port = server.start()
            val unauthorized = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/__dlc_host/cursor"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""{"cursor":"pointer"}"""))
                    .build(),
                HttpResponse.BodyHandlers.ofString(Charsets.UTF_8),
            )
            assertEquals(403, unauthorized.statusCode())
            assertTrue(received.isEmpty())

            val ok = postBridge(port, server.token, "cursor", """{"cursor":"pointer"}""")
            assertEquals(204, ok.statusCode())
            assertEquals(listOf("pointer"), received)
        } finally {
            server.stop()
        }
    }

    @Test
    fun mapsCssCursorsToTaoIcons() {
        assertEquals(TaoCursorIcon.HAND, mapCssCursorToTaoIcon("pointer"))
        assertEquals(TaoCursorIcon.HAND, mapCssCursorToTaoIcon("url(custom.cur) 4 4, pointer"))
        assertEquals(TaoCursorIcon.TEXT, mapCssCursorToTaoIcon("text"))
        assertEquals(TaoCursorIcon.TEXT, mapCssCursorToTaoIcon("vertical-text"))
        assertEquals(TaoCursorIcon.CROSSHAIR, mapCssCursorToTaoIcon("crosshair"))
        assertEquals(TaoCursorIcon.EW_RESIZE, mapCssCursorToTaoIcon("col-resize"))
        assertEquals(TaoCursorIcon.NS_RESIZE, mapCssCursorToTaoIcon("row-resize"))
        assertEquals(TaoCursorIcon.NESW_RESIZE, mapCssCursorToTaoIcon("nesw-resize"))
        assertEquals(TaoCursorIcon.NWSE_RESIZE, mapCssCursorToTaoIcon("nwse-resize"))
        assertEquals(TaoCursorIcon.MOVE, mapCssCursorToTaoIcon("move"))
        assertEquals(TaoCursorIcon.GRAB, mapCssCursorToTaoIcon("grab"))
        assertEquals(TaoCursorIcon.GRABBING, mapCssCursorToTaoIcon("grabbing"))
        assertEquals(TaoCursorIcon.NOT_ALLOWED, mapCssCursorToTaoIcon("not-allowed"))
        assertEquals(TaoCursorIcon.WAIT, mapCssCursorToTaoIcon("wait"))
        assertEquals(TaoCursorIcon.PROGRESS, mapCssCursorToTaoIcon("progress"))
        assertEquals(TaoCursorIcon.HELP, mapCssCursorToTaoIcon("help"))
        assertEquals(TaoCursorIcon.DEFAULT, mapCssCursorToTaoIcon("default"))
        assertEquals(TaoCursorIcon.DEFAULT, mapCssCursorToTaoIcon("auto"))
        assertEquals(TaoCursorIcon.DEFAULT, mapCssCursorToTaoIcon(""))
        assertEquals(TaoCursorIcon.DEFAULT, mapCssCursorToTaoIcon(null))
    }

    @Test
    fun macOsWebViewBridgeRejectsNonMacWebView() {
        val plain = NativeWebView()
        assertFalse(MacOsWebViewBridge.isCreated(plain))
        assertNull(MacOsWebViewBridge.asPlatformViewOrNull(plain))
        MacOsWebViewBridge.setCursorIcon(0L, TaoCursorIcon.DEFAULT)
    }

    @Test
    fun indexHtmlInjectsLiveLocaleAndDisablesCaching(@TempDir tempDir: Path) {
        var locale = "zh_cn"
        val resources = mapOf(
            "/author-tools/dc-editor/index.html" to "<html><head><title>DC</title></head><body>ok</body></html>".toByteArray(),
        )
        val server = DcEditorHostServer(
            lookup = ModLookupService(Properties()),
            dialogs = fakeDialogs(tempDir),
            resourceLoader = { resources[it] },
            localeProvider = { locale },
        )
        try {
            val port = server.start()
            val zhRes = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/index.html")).GET().build(),
                HttpResponse.BodyHandlers.ofString(Charsets.UTF_8),
            )
            assertEquals(200, zhRes.statusCode())
            assertEquals("no-store", zhRes.headers().firstValue("Cache-Control").orElse(""))
            assertTrue(zhRes.body().contains("#embedded=1&locale=zh_cn"))

            locale = "en_us"
            val enRes = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/index.html")).GET().build(),
                HttpResponse.BodyHandlers.ofString(Charsets.UTF_8),
            )
            assertEquals(200, enRes.statusCode())
            assertEquals("no-store", enRes.headers().firstValue("Cache-Control").orElse(""))
            assertTrue(enRes.body().contains("#embedded=1&locale=en_us"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun authorToolsControllerStartsWithRequestedLocaleAndDispatchesLocaleScripts() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val zhController = AuthorToolsController(scope) { null }
        val enController = AuthorToolsController(scope) { null }
        try {
            zhController.ensureStarted("zh_cn")
            assertTrue(zhController.editorUrl?.endsWith("#embedded=1&locale=zh_cn") == true)

            enController.ensureStarted("en_us")
            assertTrue(enController.editorUrl?.endsWith("#embedded=1&locale=en_us") == true)

            val scripts = mutableListOf<String>()
            zhController.attachJsEvaluator { scripts += it }
            zhController.setLocale("en_us")
            zhController.setLocale("zh_cn")
            assertEquals(2, scripts.size)
            assertTrue(scripts[0].contains("const locale = 'en_us';"))
            assertTrue(scripts[1].contains("const locale = 'zh_cn';"))
        } finally {
            zhController.shutdown()
            enController.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun appControllerRegistersProviderBeforeAuthorToolsStarts() {
        val previousLang = I18n.currentLanguage
        val previousProvider = if (DlcPlatformServices.hasProvider()) DlcPlatformServices.get() else null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val provider = DesktopPlatformProvider(
            readStoredLang = { "zh_cn" },
            writeStoredLang = {},
        )
        val controller = AppController(scope = scope, provider = provider)
        try {
            assertEquals("zh_cn", DlcPlatformServices.languageCode())
            controller.authorTools.ensureStarted()
            assertTrue(controller.authorTools.editorUrl?.endsWith("#embedded=1&locale=zh_cn") == true)
        } finally {
            controller.shutdown()
            scope.cancel()
            DlcPlatformServices.setProvider(previousProvider)
            I18n.setLanguage(previousLang)
        }
    }

    private fun postBridge(port: Int, token: String, endpoint: String, body: String): HttpResponse<String> =
        http.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/__dlc_host/$endpoint"))
                .header("Content-Type", "application/json")
                .header(DcEditorHostServer.TOKEN_HEADER, token)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString(Charsets.UTF_8),
        )

    private fun fakeDialogs(tempDir: Path) = object : DcEditorHostServer.FileDialogBridge {
        override fun openDcFiles() = listOf(DcEditorHostServer.OpenedFile("sample.dc", "/tmp/sample.dc", "a: 1"))
        override fun pickAnyFile() = DcEditorHostServer.PickedFile("picked.jar", "/tmp/picked.jar")
        override fun saveDcFile(suggestedName: String, text: String, path: String?): DcEditorHostServer.SavedFile {
            val out = tempDir.resolve(suggestedName)
            DcEditorHostServer.atomicWrite(out, text.toByteArray(Charsets.UTF_8))
            return DcEditorHostServer.SavedFile(out.fileName.toString(), out.toString())
        }
        override fun saveZipFile(suggestedName: String, bytes: ByteArray): DcEditorHostServer.SavedFile {
            val out = tempDir.resolve(suggestedName)
            DcEditorHostServer.atomicWrite(out, bytes)
            return DcEditorHostServer.SavedFile(out.fileName.toString(), out.toString())
        }
    }
}
