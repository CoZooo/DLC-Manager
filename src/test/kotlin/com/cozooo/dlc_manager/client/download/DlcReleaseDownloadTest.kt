package com.cozooo.dlc_manager.client.download

import com.cozooo.dlc_manager.core.DlcConfig
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.io.path.exists
import kotlin.io.path.readBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DlcReleaseDownloadTest {
    private fun withHost(handler: (HttpExchange) -> Unit, test: (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            try {
                handler(exchange)
            } finally {
                exchange.close()
            }
        }
        val previous = DlcConfig.buildSharedConfig()
        server.start()
        try {
            DlcConfig.setDownloadMirrorMode(DlcConfig.DOWNLOAD_MIRROR_MIRROR_ONLY)
            DlcConfig.setMaxSegmentsPerFile(2)
            DlcConfig.setMinSegmentBytes(1024L * 1024)
            test("http://127.0.0.1:${server.address.port}")
        } finally {
            DlcConfig.applySharedConfig(previous)
            server.stop(0)
        }
    }

    @Test
    fun directGetSkipsProbesAndRejectsRedirectsAndOversizedBodies(@TempDir dir: Path) {
        val requests = ConcurrentLinkedQueue<String>()
        val payload = byteArrayOf(1, 2, 3)
        withHost({ exchange ->
            requests.add("${exchange.requestMethod} ${exchange.requestURI.path}")
            when (exchange.requestURI.path) {
                "/redirect" -> {
                    exchange.responseHeaders.set("Location", "/ok")
                    exchange.sendResponseHeaders(302, -1)
                }
                "/partial" -> exchange.sendResponseHeaders(206, -1)
                "/chunked" -> {
                    exchange.sendResponseHeaders(200, 0)
                    exchange.responseBody.write(payload + payload)
                }
                else -> {
                    exchange.sendResponseHeaders(200, payload.size.toLong())
                    exchange.responseBody.write(payload)
                }
            }
        }) { origin ->
            fun download(path: String, size: Long = 3L) =
                DlcDownloadService.downloadRelease("$origin/$path", dir, "$path.zip", size, null, null)
            assertContentEquals(payload, download("ok").readBytes())
            for (path in listOf("redirect", "partial", "chunked", "wrong-size")) {
                assertFailsWith<IOException> { download(path, if (path == "wrong-size") 2L else 3L) }
                assertFalse(dir.resolve("$path.zip").exists())
                assertFalse(dir.resolve("$path.zip.part").exists())
            }
            assertFailsWith<DlcDownloadService.DownloadCanceledException> {
                DlcDownloadService.downloadRelease("$origin/canceled", dir, "cancel.zip", 3L, null) { true }
            }
            assertEquals(listOf("GET /ok", "GET /redirect", "GET /partial", "GET /chunked", "GET /wrong-size"), requests.toList())
        }
    }

    @Test
    fun requestsOnlyActualSegmentsAndChecksContentRange(@TempDir dir: Path) {
        val data = ByteArray(2 * 1024 * 1024) { (it % 251).toByte() }
        val requests = ConcurrentLinkedQueue<String>()
        withHost({ exchange ->
            val range = exchange.requestHeaders.getFirst("Range").orEmpty()
            requests.add("${exchange.requestMethod} $range")
            if (exchange.requestURI.path == "/invalid" || range.isEmpty()) {
                exchange.responseHeaders.set("Content-Range", "bytes 0-1/${data.size}")
                exchange.sendResponseHeaders(206, -1)
            } else {
                val (start, end) = range.removePrefix("bytes=").split('-').map(String::toInt)
                exchange.responseHeaders.set("Content-Range", "bytes $start-$end/${data.size}")
                val count = end - start + 1
                exchange.sendResponseHeaders(206, count.toLong())
                exchange.responseBody.write(data, start, count)
            }
        }) { origin ->
            fun download(path: String) = DlcDownloadService.downloadRelease(
                "$origin/$path", dir, "$path.zip", data.size.toLong(), null, null,
            )
            assertContentEquals(data, download("ok").readBytes())
            assertEquals(listOf("GET bytes=0-1048575", "GET bytes=1048576-2097151"), requests.sorted())
            requests.clear()
            assertEquals("package_mismatch", assertFailsWith<IOException> { download("invalid") }.message)
            assertTrue(requests.none { it == "GET " })
            assertFalse(dir.resolve("invalid.zip").exists())
            assertFalse(dir.resolve("invalid.zip.part").exists())
        }
    }
}
