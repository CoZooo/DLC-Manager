package com.cozooo.dlc_manager.client.download

import com.cozooo.dlc_manager.core.DlcConfig
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DlcHttpClientTest {
    @Test
    fun readOnlyLookupsRetryRateLimitsAndServerErrorsWithinTheConfiguredAttemptLimit() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val attempts = AtomicInteger()
        server.createContext("/lookup") { exchange ->
            exchange.use {
                val valid = it.requestMethod == "POST" &&
                    it.requestHeaders.getFirst("x-api-key") == "test-key" &&
                    it.requestBody.readBytes().decodeToString() == "[]"
                val code = when {
                    !valid -> 400
                    attempts.incrementAndGet() == 1 -> 429
                    else -> 503
                }
                it.sendResponseHeaders(code, -1)
            }
        }
        val previous = DlcConfig.getMaxRetryCount()
        try {
            server.start()
            val url = "http://127.0.0.1:${server.address.port}/lookup"
            DlcConfig.setMaxRetryCount(3)
            assertEquals(503, DlcSharedService.catalogRequest(url, "[]", "test-key").statusCode)
            assertEquals(3, attempts.get())
            DlcConfig.setMaxRetryCount(1)
            assertEquals(503, DlcSharedService.catalogRequest(url, "[]", "test-key").statusCode)
            assertEquals(4, attempts.get())
        } finally {
            DlcConfig.setMaxRetryCount(previous)
            server.stop(0)
        }
    }

    @Test
    fun retryAfterCannotExtendTheRequestDeadline() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val attempts = AtomicInteger()
        server.createContext("/") { exchange ->
            exchange.use {
                attempts.incrementAndGet()
                it.responseHeaders.set("Retry-After", "30")
                it.sendResponseHeaders(429, -1)
            }
        }
        try {
            server.start()
            assertFailsWith<SocketTimeoutException> {
                DlcHttpClient.request(
                    "http://127.0.0.1:${server.address.port}/", connectTimeoutMs = 1000, requestTimeoutMs = 1500,
                )
            }
            assertEquals(1, attempts.get())
        } finally {
            server.stop(0)
        }
    }
}
