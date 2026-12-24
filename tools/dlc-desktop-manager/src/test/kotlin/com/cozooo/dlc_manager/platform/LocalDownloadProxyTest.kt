package com.cozooo.dlc_manager.platform

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.download.DlcSharedService
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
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
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalDownloadProxyTest {
    @Test
    fun validatesAndNormalizesStoredAddresses(@TempDir temp: Path) {
        val file = temp.resolve("desktop.dc")
        val config = DesktopConfig(file)
        val enabled = DownloadProxySettings(DownloadProxyMode.CUSTOM, " Proxy.LAN:65535 ")
        enabled.save(config)
        assertEquals(DownloadProxySettings(DownloadProxyMode.CUSTOM, "http://proxy.lan:65535"), DownloadProxySettings.read(config))
        assertTrue(DownloadProxySettings(DownloadProxyMode.CUSTOM, "http://[::1]:7890/").valid)
        assertTrue(DownloadProxySettings(DownloadProxyMode.OFF, "").valid)
        for (input in listOf("", "host", "host:0", "host:65536", "user:p@host:1", "https://host:2", "host:1/p", "host:1?q")) {
            assertFalse(DownloadProxySettings(DownloadProxyMode.CUSTOM, input).valid, input)
        }
        file.writeText("[downloads]\nproxyEnabled = [")
        val broken = DownloadProxySelector(null) { DownloadProxySettings.read(config) }
        assertFailsWith<IllegalStateException> { broken.select(URI("https://api.modrinth.com/")) }
    }

    @Test
    fun onlyRoutesDownloadHostsAndNeverAddsDirectFallback() {
        val previous = ProxySelector.of(InetSocketAddress("127.0.0.1", 1234))
        var settings = DownloadProxySettings(DownloadProxyMode.CUSTOM, "127.0.0.1:7890")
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
        settings = settings.copy(mode = DownloadProxyMode.OFF)
        val uri = URI("https://cdn.modrinth.com/")
        assertEquals(listOf(Proxy.NO_PROXY), selector.select(uri))
        assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI("socket://cdn.modrinth.com:443")))
        settings = settings.copy(mode = DownloadProxyMode.SYSTEM)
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
                        while (!input.readLine().isNullOrEmpty()) {}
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
            var settings = DownloadProxySettings(DownloadProxyMode.OFF, "")
            val original = ProxySelector.getDefault()
            try {
                ProxySelector.setDefault(DownloadProxySelector(null) { settings })
                val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()
                settings = DownloadProxySettings(DownloadProxyMode.CUSTOM, "127.0.0.1:${server.localPort}")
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

    @Test
    fun oldProxyModeMigratesWithoutLosingTheCustomAddress(@TempDir temp: Path) {
        val file = temp.resolve("desktop.dc")
        val config = DesktopConfig(file)
        file.writeText("[downloads]\nproxyEnabled = true\nproxyAddress = \"http://localhost:7890\"\n")
        val previous = DownloadProxySettings.read(config)
        assertEquals(DownloadProxyMode.CUSTOM, previous.mode)
        previous.copy(mode = DownloadProxyMode.SYSTEM).save(config)
        assertEquals(DownloadProxyMode.SYSTEM, DownloadProxySettings.read(config).mode)
        assertFalse(file.readText().contains("proxyEnabled"))
        DownloadProxySettings(DownloadProxyMode.CUSTOM, "SOCKS5://Proxy.LAN:1080/").save(config)
        val custom = DownloadProxySettings.read(config)
        assertEquals("socks5://proxy.lan:1080", custom.address)
        assertEquals(Proxy.Type.SOCKS, custom.proxy?.type())
    }

    @Test
    fun socks5NegotiatesCatalogAndDownloadConnections(@TempDir target: Path) {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val requests = CompletableFuture.supplyAsync {
                List(3) {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val input = socket.getInputStream().buffered()
                        val output = socket.getOutputStream()
                        assertEquals(5, input.read())
                        assertTrue(0.toByte() in input.readNBytes(input.read()))
                        output.write(byteArrayOf(5, 0))
                        assertEquals(listOf(5, 1, 0), List(3) { input.read() })
                        val length = when (input.read()) {
                            1 -> 4
                            3 -> input.read()
                            4 -> 16
                            else -> error("Invalid SOCKS5 destination type")
                        }
                        input.readNBytes(length)
                        assertEquals(80, input.read() * 256 + input.read())
                        output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 80))
                        val headers = input.bufferedReader()
                        val line = headers.readLine()
                        while (!headers.readLine().isNullOrEmpty()) {}
                        val body = if (line.startsWith("HEAD ")) "" else "jar"
                        output.write(("HTTP/1.1 200 OK\r\nConnection: close\r\nAccept-Ranges: bytes\r\nContent-Length: 3\r\n\r\n" + body).toByteArray())
                        line
                    }
                }
            }
            val original = ProxySelector.getDefault()
            try {
                val settings = DownloadProxySettings(DownloadProxyMode.CUSTOM, "socks5://127.0.0.1:${server.localPort}")
                ProxySelector.setDefault(DownloadProxySelector(null) { settings })
                assertEquals("jar", DlcSharedService.catalogRequest("http://api.modrinth.com/check", null, null).body)
                val file = DlcDownloadService.download("http://edge.forgecdn.net/files/download.jar", target, "download.jar", null, null)
                assertEquals("jar", file.readText())
                val lines = requests.get(5, TimeUnit.SECONDS)
                assertTrue(lines[0].startsWith("GET /check "))
                assertTrue(lines[1].startsWith("HEAD /files/download.jar "))
                assertTrue(lines[2].startsWith("GET /files/download.jar "))
            } finally {
                ProxySelector.setDefault(original)
            }
        }
    }
}
