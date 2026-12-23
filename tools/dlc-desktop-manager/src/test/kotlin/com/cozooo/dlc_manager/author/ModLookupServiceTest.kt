package com.cozooo.dlc_manager.author

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.Properties
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModLookupServiceTest {
    @Test
    fun endpointValidationRejectsUnsafeUrls() {
        assertEquals("https://example.com/index.json?v=1", ModLookupService.endpoint("https://example.com/index.json?v=1", allowQuery = true))
        assertEquals("", ModLookupService.endpoint("http://example.com/index.json", allowQuery = true))
        assertEquals("http://127.0.0.1:8080/api", ModLookupService.endpoint("http://127.0.0.1:8080/api", allowQuery = false))
        assertEquals("http://localhost:8080/api", ModLookupService.endpoint("http://localhost:8080/api", allowQuery = false))
        assertEquals("", ModLookupService.endpoint("https://user:pass@example.com/api", allowQuery = false))
        assertEquals("", ModLookupService.endpoint("https://example.com/api#frag", allowQuery = false))
        assertEquals("", ModLookupService.endpoint("https://example.com/api?a=1", allowQuery = false))
    }

    @Test
    fun publicSettingsNeverExposeApiKey() {
        val props = Properties().apply {
            setProperty("MOD_INDEX_URL", "https://example.com/index.json")
            setProperty("MOD_SEARCH_API_BASE", "https://api.example.com/")
            setProperty("MOD_SEARCH_API_KEY", "super-secret-token")
        }
        val service = ModLookupService(props)
        val settings = service.publicSettings()
        assertEquals(setOf("externalIndexUrl", "backendBaseUrl"), settings.keys)
        assertEquals("https://example.com/index.json", settings["externalIndexUrl"])
        assertEquals("https://api.example.com", settings["backendBaseUrl"])
        assertFalse(settings.values.any { it.contains("super-secret-token") })
    }

    @Test
    fun unknownCatalogAndDisallowedBackendRoutesAreRejected() {
        val props = Properties().apply {
            setProperty("MOD_SEARCH_API_BASE", "http://127.0.0.1:9999")
        }
        val service = ModLookupService(props)
        assertFailsWith<IllegalArgumentException> {
            service.fetch("https://evil.example.com/catalog", "")
        }
        assertFailsWith<IllegalArgumentException> {
            service.fetch("http://127.0.0.1:9999/v1/admin", "")
        }
        assertFailsWith<IllegalArgumentException> {
            service.fetch("http://127.0.0.1:9999/v1/search#frag", "")
        }
        assertFailsWith<IllegalArgumentException> {
            service.fetch("http://127.0.0.1:9999/v1/search", "{}")
        }
        assertFailsWith<IllegalArgumentException> {
            service.fetch("http://127.0.0.1:9999/v1/resolve", "")
        }
    }

    @Test
    fun backendAuthModesAttachExpectedHeadersAndQueryParams() {
        val observedHeader = AtomicReference<String?>()
        val observedQuery = AtomicReference<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            observedHeader.set(
                ex.requestHeaders.getFirst("Authorization")
                    ?: ex.requestHeaders.getFirst("X-Custom-Auth")
                    ?: ex.requestHeaders.getFirst("X-API-Key"),
            )
            observedQuery.set(ex.requestURI.rawQuery)
            val body = """{"ok":true}""".toByteArray(StandardCharsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"

            // x-api-key (default)
            ModLookupService(Properties().apply {
                setProperty("MOD_SEARCH_API_BASE", base)
                setProperty("MOD_SEARCH_API_KEY", "k1")
                setProperty("MOD_SEARCH_AUTH_MODE", "x-api-key")
            }).fetch("$base/v1/search?q=dlc", "")
            assertEquals("k1", observedHeader.get())

            // bearer
            ModLookupService(Properties().apply {
                setProperty("MOD_SEARCH_API_BASE", base)
                setProperty("MOD_SEARCH_API_KEY", "k2")
                setProperty("MOD_SEARCH_AUTH_MODE", "bearer")
            }).fetch("$base/v1/versions", "")
            assertEquals("Bearer k2", observedHeader.get())

            // custom-header
            ModLookupService(Properties().apply {
                setProperty("MOD_SEARCH_API_BASE", base)
                setProperty("MOD_SEARCH_API_KEY", "k3")
                setProperty("MOD_SEARCH_AUTH_MODE", "custom-header")
                setProperty("MOD_SEARCH_AUTH_HEADER", "X-Custom-Auth")
            }).fetch("$base/v1/resolve", """{"ids":[]}""")
            assertEquals("k3", observedHeader.get())

            // query
            observedHeader.set(null)
            ModLookupService(Properties().apply {
                setProperty("MOD_SEARCH_API_BASE", base)
                setProperty("MOD_SEARCH_API_KEY", "k 4")
                setProperty("MOD_SEARCH_AUTH_MODE", "query")
                setProperty("MOD_SEARCH_AUTH_QUERY_PARAM", "token")
            }).fetch("$base/v1/search?q=abc", "")
            assertTrue(observedQuery.get()?.contains("token=k+4") == true)
        } finally {
            server.stop(0)
        }
    }
}
