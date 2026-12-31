package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dclanguage.DcObject
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.Side
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DlcPackReleaseIndexTest {
    private fun release(
        file: String = "update.zip",
        from: String = "1.0",
        to: String = "2.0",
        platform: String = "universal",
    ): DcObject = DcObject()
        .put("platform", platform).put("version", from).put("version_new", to)
        .put("file", file).put("size", 123).put("sha256", "ab".repeat(32))

    private fun index(vararg entries: DcObject): String {
        val document = DcDocuments.create()
        val releases = DcObject()
        document.root().put("format", 1).put("releases", releases)
        entries.forEachIndexed { i, entry -> releases.put("r${i + 1}", entry) }
        return DcDocuments.writeText(document)
    }

    private fun withHost(respond: (HttpExchange) -> Unit, test: (String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            try {
                respond(exchange)
            } finally {
                exchange.close()
            }
        }
        server.start()
        try {
            test("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }

    private fun HttpExchange.send(text: String) {
        val bytes = text.encodeToByteArray()
        sendResponseHeaders(200, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun check(url: String, side: Side = Side.CLIENT, dlc: String? = null) = runBlocking {
        DlcPackReleaseUpdateService.checkForUpdates("", url, "1.0", dlc, side)
    }

    @Test
    fun followsVersionAndDlcEdgesAcrossSourcesForEachSide() {
        val first = index(
            release("shared.zip").put("dlc", "4").put("dlc_new", "5").put("changelog", "共同更新"),
            release("wrong-dlc.zip", to = "9.0").put("dlc", "8").put("dlc_new", "9"),
        )
        val second = index(
            release("client.zip", "2.0", "3.0", "client").put("dlc", "5").put("dlc_new", "6"),
            release("server.zip", "2.0", "4.0", "server").put("dlc", "5").put("dlc_new", "7"),
        )
        withHost({ exchange ->
            when (exchange.requestURI.path) {
                "/a/index.dc" -> exchange.send(first)
                "/b/index.dc" -> exchange.send(second)
                else -> exchange.sendResponseHeaders(404, -1)
            }
        }) { origin ->
            val urls = "$origin/b/index.dc, $origin/a/index.dc"
            val client = check(urls, Side.CLIENT, "4")
            assertNull(client.error)
            assertTrue(client.hasUpdate && client.canDownload)
            assertEquals("3.0", client.targetBase)
            assertEquals("6", client.targetDlc)
            assertEquals("共同更新", client.steps.first().changelog)
            assertEquals(listOf("$origin/a/shared.zip", "$origin/b/client.zip"), client.steps.map { it.assets.single().url })
            val server = check(urls, Side.SERVER, "4")
            assertNull(server.error)
            assertEquals("4.0", server.targetBase)
            assertEquals("7", server.targetDlc)
            assertEquals(listOf("$origin/a/shared.zip", "$origin/b/server.zip"), server.steps.map { it.assets.single().url })
        }
    }

    @Test
    fun baseOnlyUpdatesKeepTheInstalledDlcForTheNextStep() {
        val entries = index(
            release("base.zip"),
            release("both.zip", "2.0", "3.0").put("dlc", "4").put("dlc_new", "5"),
        )
        withHost({ it.send(entries) }) { host ->
            val result = check("$host/releases.dc", dlc = "4")
            assertEquals(listOf("4", "5"), result.steps.map { it.newDlc })
            assertNull(result.steps.first().assets.single().version.dlcNew)
        }
    }

    @Test
    fun fetchesOnlyTheGivenManifestAndEncodesRelativePackagePathsOnce() {
        val path = "/pack%20A/releases.dc?v=1"
        val requests = ConcurrentLinkedQueue<String>()
        withHost({ exchange ->
            requests.add(exchange.requestURI.toString())
            exchange.send(index(release("updates/包 A+B.zip")))
        }) { origin ->
            val result = check(origin + path)
            assertNull(result.error)
            assertTrue(result.canDownload)
            assertEquals("$origin/pack%20A/updates/%E5%8C%85%20A+B.zip", result.steps.single().assets.single().url)
            assertEquals(listOf(path), requests.toList())
        }
    }

    @Test
    fun doesNotProbeRepositoriesOrFetchInvalidManifestAddresses() {
        val requests = ConcurrentLinkedQueue<String>()
        withHost({ exchange ->
            requests.add(exchange.requestURI.toString())
            exchange.sendResponseHeaders(404, -1)
        }) { origin ->
            assertFalse(check("").hasUpdate)
            for (url in listOf(
                "$origin/team/pack", "$origin/team/pack.git", "$origin/api/v5/repos/team/pack/releases",
                "$origin/index.dc#fragment", origin.replace("http:", "ftp:") + "/index.dc",
                origin.replace("://", "://user@") + "/index.dc", origin.removePrefix("http://") + "/index.dc",
                "http://127.0.0.1:65536/releases.dc",
            )) {
                assertEquals("invalid_manifest_url", check(url).error, url)
            }
            assertTrue(requests.isEmpty(), requests.toString())
        }
    }

    @Test
    fun distinguishesAnEmptyIndexFromInvalidDataAndTransportErrors() {
        val malformed = listOf(
            "", "[]", "format = 1", "format = 2\n[releases]\n",
            index(release().put("platform", "other")),
            index(release().put("size", 0)),
            index(release().put("sha256", "invalid")),
            index(release().put("dlc", "4")),
        )
        withHost({ exchange ->
            when (val path = exchange.requestURI.path) {
                "/empty.dc" -> exchange.send(index())
                "/missing.dc" -> exchange.sendResponseHeaders(404, -1)
                "/uncached.dc" -> exchange.sendResponseHeaders(304, -1)
                else -> exchange.send(malformed[path.removePrefix("/").removeSuffix(".dc").toInt()])
            }
        }) { origin ->
            val empty = check("$origin/empty.dc")
            assertNull(empty.error)
            assertFalse(empty.hasUpdate || empty.canDownload)
            assertEquals("HTTP 404", check("$origin/missing.dc").error)
            assertEquals("invalid_manifest", check("$origin/uncached.dc").error)
            malformed.forEachIndexed { i, body -> assertEquals("invalid_manifest", check("$origin/$i.dc").error, body) }
        }
    }

    @Test
    fun rejectsTheWholeIndexIfAPackageCanEscapeItsDirectory() {
        val paths = listOf(
            "../pack.zip", "dir/../pack.zip", "dir\\pack.zip", "/pack.zip", "//other/pack.zip",
            "https://other/pack.zip", "%2e%2e/pack.zip", "dir?x=pack.zip", "dir#pack.zip", "pack.jar",
        )
        withHost({ exchange ->
            val i = exchange.requestURI.path.removePrefix("/").removeSuffix(".dc").toInt()
            exchange.send(index(release(), release(paths[i], "2.0", "3.0")))
        }) { origin ->
            paths.forEachIndexed { i, path ->
                val result = check("$origin/$i.dc")
                assertEquals("invalid_manifest", result.error, path)
                assertFalse(result.canDownload, path)
            }
        }
    }

    @Test
    fun doesNotReuseAnIndexWithAConflictingResponseTagOrAcceptPartialMetadata() {
        withHost({ exchange ->
            if (exchange.requestURI.path == "/partial.dc") {
                exchange.responseHeaders.set("Content-Range", "bytes 0-8/999")
                exchange.send(index())
            } else if (exchange.requestHeaders.getFirst("If-None-Match") == null) {
                exchange.responseHeaders.set("ETag", "\"old\"")
                exchange.send(index(release()))
            } else {
                exchange.responseHeaders.set("ETag", "\"other\"")
                exchange.sendResponseHeaders(304, -1)
            }
        }) { origin ->
            assertTrue(check("$origin/index.dc").canDownload)
            assertEquals("invalid_manifest", check("$origin/index.dc").error)
            assertEquals("invalid_manifest", check("$origin/partial.dc").error)
        }
    }

    @Test
    fun revalidatesTheCachedIndexAndReplacesItAfterANewResponse() {
        val tags = ConcurrentLinkedQueue<String>()
        val first = index(release(platform = "client"), release("server.zip", to = "3.0", platform = "server"))
        val next = index(release("new.zip", to = "4.0"))
        withHost({ exchange ->
            tags.add(exchange.requestHeaders.getFirst("If-None-Match").orEmpty())
            when (tags.size) {
                1 -> {
                    exchange.responseHeaders.set("ETag", "\"one\"")
                    exchange.send(first)
                }
                3 -> {
                    exchange.responseHeaders.set("ETag", "\"two\"")
                    exchange.send(next)
                }
                else -> exchange.sendResponseHeaders(304, -1)
            }
        }) { origin ->
            val url = "$origin/cache.dc"
            assertEquals("2.0", check(url).targetBase)
            assertEquals("3.0", check(url, Side.SERVER).targetBase)
            assertEquals("4.0", check(url).targetBase)
            assertEquals("$origin/new.zip", check(url).steps.single().assets.single().url)
            assertEquals(listOf("", "\"one\"", "\"one\"", "\"two\""), tags.toList())
        }
    }
}
