package com.cozooo.dlc_manager.platform

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalDownloadProxyTest {
    @Test
    fun validatesAndNormalizesStoredAddresses() {
        val enabled = DownloadProxySettings(true, " Proxy.LAN:65535 ")
        assertEquals("http://proxy.lan:65535", DownloadProxySettings.decode(enabled.encode()).address)
        assertTrue(DownloadProxySettings(true, "http://[::1]:7890/").valid)
        assertTrue(DownloadProxySettings(false, "").valid)
        for (input in listOf("", "host", "host:0", "host:65536", "user:p@host:1", "https://host:2", "host:1/p", "host:1?q")) {
            assertFalse(DownloadProxySettings(true, input).valid, input)
        }
        val broken = DownloadProxySelector(null) { DownloadProxySettings.decode("{broken") }
        assertFailsWith<IllegalStateException> { broken.select(URI("https://api.modrinth.com/")) }
    }

    @Test
    fun onlyRoutesDownloadHostsAndNeverAddsDirectFallback() {
        val previous = ProxySelector.of(InetSocketAddress("127.0.0.1", 1234))
        var settings = DownloadProxySettings(true, "127.0.0.1:7890")
        val selector = DownloadProxySelector(previous) { settings }
        for (host in listOf(
            "api.curseforge.com", "www.curseforge.com", "edge.forgecdn.net", "mediafilez.forgecdn.net",
            "api.modrinth.com", "cdn.modrinth.com", "cdn-alt.modrinth.com", "mod.mcimirror.top",
        )) {
            val uri = URI("https://$host/file.jar")
            val expected = requireNotNull(settings.proxy)
            assertEquals(listOf(expected), selector.select(uri))
            selector.connectFailed(uri, expected.address(), IOException("refused"))
            assertEquals(listOf(expected), selector.select(uri))
        }
        for (url in listOf("https://github.com/", "https://api.modrinth.com.example.org", "socket://api.modrinth.com:25565")) {
            val uri = URI(url)
            assertEquals(previous.select(uri), selector.select(uri))
        }
        settings = settings.copy(enabled = false)
        val uri = URI("https://cdn.modrinth.com/")
        assertEquals(previous.select(uri), selector.select(uri))
    }

    @Test
    fun liveSelectorRoutesApiConnectAndSharedDownloaderThroughLoopback(@TempDir target: Path) {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val requests = CompletableFuture.supplyAsync {
                List(3) {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val input = socket.getInputStream().bufferedReader()
                        val request = input.readLine()
                        while (!input.readLine().isNullOrEmpty()) {
                            // Consume the remaining request headers.
                        }
                        val response = when {
                            request.startsWith("CONNECT ") -> "502 Bad Gateway\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
                            request.startsWith("HEAD ") -> "200 OK\r\nConnection: close\r\nAccept-Ranges: bytes\r\nContent-Length: 3\r\n\r\n"
                            else -> "200 OK\r\nConnection: close\r\nContent-Length: 3\r\n\r\njar"
                        }
                        socket.getOutputStream().write("HTTP/1.1 $response".toByteArray())
                        request
                    }
                }
            }
            var settings = DownloadProxySettings(false, "")
            val original = ProxySelector.getDefault()
            try {
                ProxySelector.setDefault(DownloadProxySelector(null) { settings })
                val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()
                settings = DownloadProxySettings(true, "127.0.0.1:${server.localPort}")
                val request = HttpRequest.newBuilder(URI("https://api.modrinth.com/v2/version/test"))
                    .timeout(Duration.ofSeconds(3)).build()
                assertFailsWith<IOException> { client.send(request, HttpResponse.BodyHandlers.discarding()) }
                val url = "http://edge.forgecdn.net/files/test.jar"
                val file = DlcDownloadService.download(url, target, "test.jar", null, null)
                assertEquals("jar", file.readText())
                val lines = requests.get(5, TimeUnit.SECONDS)
                assertTrue(lines[0].startsWith("CONNECT api.modrinth.com:443 "))
                assertTrue(lines[1].startsWith("HEAD $url "))
                assertTrue(lines[2].startsWith("GET $url "))
            } finally {
                ProxySelector.setDefault(original)
            }
        }
    }
}
