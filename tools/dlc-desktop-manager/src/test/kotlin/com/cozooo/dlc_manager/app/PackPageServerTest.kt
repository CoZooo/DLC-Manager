package com.cozooo.dlc_manager.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.io.TempDir
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PackPageServerTest {
    @TempDir lateinit var game: Path
    private val client = HttpClient.newHttpClient()
    private val desktop get() = game.resolve("config/dlc_manager/desktop").createDirectories()
    private val plugin = PackPlugin("guide", setOf("context", "storage", "navigate"))
    private val page get() = PackExtension(game, "Guide", "index.html", plugin, "青山", "1.21.1", "light")

    private fun PackPageServer.get(resource: String) = client.send(
        HttpRequest.newBuilder(URI.create(url + resource)).GET().build(), HttpResponse.BodyHandlers.ofString(),
    )

    private val PackPageServer.token: String
        get() = get("").body().substringAfter("\"X-DLC-Page\":\"").substringBefore('"').also { assertEquals(36, it.length) }

    private fun PackPageServer.post(
        body: String,
        credential: String = token,
        origin: String = "http://" + URI.create(url).authority,
    ) = client.send(
        HttpRequest.newBuilder(URI.create(url + "call"))
            .header("Content-Type", "application/json")
            .header("Origin", origin)
            .header("X-DLC-Page", credential)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun pluginResourcesAndBridgeAreIsolatedFromOtherPages() {
        desktop.resolve("index.html").writeText("legacy")
        desktop.resolve("plugins/guide").createDirectories().resolve("index.html").writeText("plugin")
        desktop.resolve("plugins/other").createDirectories().resolve("secret.js").writeText("other")
        PackPageServer(PackExtension(game, "Home", "index.html")).use { legacy ->
            assertFalse(legacy.get("").body().contains("X-DLC-Page"))
            assertEquals("legacy", legacy.get("assets/index.html").body())
            assertEquals(404, legacy.get("assets/plugins/other/secret.js").statusCode())
            assertEquals(404, legacy.get("assets/dlc.js").statusCode())
        }
        PackPageServer(page).use { server ->
            assertEquals("plugin", server.get("assets/index.html").body())
            val sdk = server.get("assets/sub/dlc.js")
            assertTrue(sdk.body().contains("window.dlc"))
            assertFalse(sdk.body().contains(server.token))
            assertTrue(sdk.headers().firstValue("Content-Security-Policy").get().contains("default-src 'none'"))
            assertEquals(404, server.get("assets/%2e%2e/other/secret.js").statusCode())
            assertEquals(404, server.get("assets/plugins/other/secret.js").statusCode())
            assertEquals(404, server.get("call").statusCode())
        }
    }

    @Test
    fun contextRequiresCorrectOriginAndPerPageCredential() {
        val call = """{"method":"context"}"""
        PackPageServer(page).use { server ->
            assertEquals(404, server.post(call, origin = "null").statusCode())
            assertEquals(404, server.post(call, credential = "wrong").statusCode())
            val response = server.post(call)
            assertEquals(200, response.statusCode())
            val result = Json.parseToJsonElement(response.body()).jsonObject
            assertEquals(setOf("id", "packName", "version", "theme", "language"), result.keys)
            assertEquals("青山", result.getValue("packName").jsonPrimitive.content)
            assertEquals("light", result.getValue("theme").jsonPrimitive.content)
            PackPageServer(page).use { another ->
                assertEquals(404, another.post(call, credential = server.token).statusCode())
            }
        }
    }

    @Test
    fun undeclaredCapabilitiesDenyAllCallsAndNavigationIsSingleUse() {
        val actions = mutableListOf<PackAction>()
        val open = """{"method":"open","action":"presets"}"""
        val restricted = PackExtension(game, "Menu", "index.html", PackPlugin("menu", emptySet()))
        PackPageServer(restricted) { actions.add(it) }.use { server ->
            assertEquals(404, server.post(open).statusCode())
            assertEquals(404, server.post("""{"method":"context"}""").statusCode())
            assertEquals(404, server.post("""{"method":"set","key":"a","value":"b"}""").statusCode())
        }
        PackPageServer(page) { actions.add(it) }.use { server ->
            assertEquals(404, server.post("""{"method":"open","action":"folder"}""").statusCode())
            assertEquals(404, server.post("""{"method":"open","action":"page"}""").statusCode())
            assertEquals(200, server.post(open).statusCode())
            assertEquals(404, server.post(open).statusCode())
        }
        assertEquals(listOf(PackAction.PRESETS), actions)
    }

    @Test
    fun storageUsesBoundedStringValuesAcrossSessionsAndSeparatesPlugins() {
        val property = "dlc_manager.user.dir"
        val previous = System.setProperty(property, game.resolve("state").toString())
        val read = """{"method":"get","key":"chapter"}"""
        try {
            PackPageServer(page).use { server ->
                assertEquals(404, server.post("""{"method":"set","key":"chapter","value":4}""").statusCode())
                assertEquals(404, server.post("""{"method":"set","key":"../escape","value":"4"}""").statusCode())
                assertEquals(404, server.post("""{"method":"set","key":"chapter","value":"${"a".repeat(4097)}"}""").statusCode())
                assertEquals(404, server.post(" ".repeat(33000)).statusCode())
                assertEquals("true", server.post("""{"method":"set","key":"chapter","value":"4"}""").body())
            }
            PackPageServer(page).use { server ->
                assertEquals("\"4\"", server.post(read).body())
            }
            val other = PackExtension(game, "Other", "index.html", PackPlugin("other", setOf("storage")))
            PackPageServer(other).use { server ->
                assertEquals("null", server.post(read).body())
            }
        } finally {
            if (previous == null) System.clearProperty(property) else System.setProperty(property, previous)
        }
    }
}
