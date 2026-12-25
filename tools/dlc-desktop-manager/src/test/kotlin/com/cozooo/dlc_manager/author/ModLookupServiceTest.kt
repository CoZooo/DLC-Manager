package com.cozooo.dlc_manager.author

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.Properties
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
    fun lookupRetriesTransientFailuresButNeverForwardsCredentialsToRedirects() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        val indexRequests = AtomicInteger()
        val redirects = AtomicInteger()
        val unauthorized = AtomicInteger()
        val received = AtomicReference<String>()
        server.createContext("/") { exchange ->
            exchange.use {
                val status = when (it.requestURI.path) {
                    "/index.json" -> if (indexRequests.incrementAndGet() == 1) 503 else 200
                    "/v1/search" -> {
                        it.responseHeaders.set("Location", "$base/forbidden")
                        302
                    }
                    "/v1/resolve" -> {
                        unauthorized.incrementAndGet()
                        received.set(it.requestBody.readBytes().decodeToString())
                        401
                    }
                    else -> { redirects.incrementAndGet(); 200 }
                }
                val bytes = "状态 $status".encodeToByteArray()
                it.sendResponseHeaders(status, bytes.size.toLong())
                it.responseBody.write(bytes)
            }
        }
        server.start()
        try {
            val service = ModLookupService(Properties().apply {
                setProperty("MOD_INDEX_URL", "$base/index.json")
                setProperty("MOD_SEARCH_API_BASE", base)
                setProperty("MOD_SEARCH_API_KEY", "key")
            })
            assertEquals(ModLookupService.Reply(200, "状态 200"), service.fetch("$base/index.json", ""))
            assertEquals(2, indexRequests.get())
            assertEquals(302, service.fetch("$base/v1/search?q=test", "").status)
            assertEquals(0, redirects.get())
            val body = """{"project":"示例"}"""
            assertEquals(ModLookupService.Reply(401, "状态 401"), service.fetch("$base/v1/resolve", body))
            assertEquals(1, unauthorized.get())
            assertEquals(body, received.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun cancellingATrackedRequestStopsWaitingAndDoesNotRetry() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                requests.incrementAndGet()
                entered.countDown()
                release.await(10, TimeUnit.SECONDS)
                it.sendResponseHeaders(204, -1)
            }
        }
        server.start()
        val index = "http://127.0.0.1:${server.address.port}/index.json"
        val service = ModLookupService(Properties().apply { setProperty("MOD_INDEX_URL", index) })
        try {
            val response = CompletableFuture.supplyAsync {
                runCatching { service.fetchTracked("first", index, "") }.exceptionOrNull()
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertFailsWith<IllegalArgumentException> { service.fetchTracked("first", index, "") }
            service.cancel("first")
            assertTrue(response.get(5, TimeUnit.SECONDS) is InterruptedException)
            release.countDown()
            assertEquals(204, service.fetchTracked("first", index, "").status)
            assertEquals(2, requests.get())
        } finally {
            release.countDown()
            service.cancelAll()
            server.stop(0)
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
            val body = """{"ok":true}""".encodeToByteArray()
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
