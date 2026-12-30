package com.cozooo.dlc_manager.client.update

import com.cozooo.dlc_manager.client.server.toReleaseApi
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.ReleaseApi
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.Side
import com.cozooo.dlc_manager.core.DlcConfig
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DlcPackReleaseRepositoryTest {
    private val service = DlcPackReleaseUpdateService
    private val v5 = "/api/v5/repos/team/pack/releases?per_page=100"
    private val v4 = "/api/v4/projects/team%2Fpack/releases?per_page=100"

    private fun endpoints(url: String, api: ReleaseApi = ReleaseApi()): List<String> =
        assertNotNull(service.releaseEndpoints(url, api), url).map { it.url }

    @Test
    fun ipLiteralsOnlyUseTheConfiguredOrigin() {
        for (origin in listOf("http://192.0.2.1:18080", "http://[2001:db8::1]:1808")) {
            assertEquals(listOf("$origin$v5", "$origin$v4"), endpoints("$origin/team/pack"))
        }
    }

    @Test
    fun retainsCustomPortsAcrossFallbacksAndGitLabSubgroups() {
        assertEquals(
            listOf(
                "https://git.example:47234$v5",
                "https://api.git.example:47234/repos/team/pack/releases?per_page=100",
                "https://git.example:47234$v4",
            ),
            endpoints("https://git.example:47234/team/pack"),
        )
        assertEquals(
            listOf("http://gitlab.example:8080/api/v4/projects/team%2Fsub%2Fpack/releases?per_page=100"),
            endpoints("http://gitlab.example:8080/team/sub/pack/-/releases"),
        )
    }

    @Test
    fun normalizesDefaultPortsAndUsesHttpsForBareAndSshRepositories() {
        assertEquals("http://192.0.2.1$v5", endpoints("http://192.0.2.1:80/team/pack").first())
        for (repo in listOf("git.example/team/pack", "git@git.example:team/pack.git", "HTTPS://git.example:443/team/pack")) {
            assertEquals("https://git.example$v5", endpoints(repo).first(), repo)
        }
        assertEquals("https://git.example:8443$v5", endpoints("git.example:8443/team/pack").first())
        assertEquals("https://notgithub.com$v5", endpoints("https://notgithub.com/team/pack").first())
    }

    @Test
    fun rejectsInvalidSchemeAndPorts() {
        assertNull(service.releaseEndpoints("ftp://git.example/team/pack", ReleaseApi()))
        for (port in listOf("", "0", "-1", "65536", "bad")) {
            assertNull(service.releaseEndpoints("https://git.example:$port/team/pack", ReleaseApi()), port)
        }
    }

    @Test
    fun explicitApiSkipsProbesAndKeepsPublicProvidersIndependent() {
        val origin = "http://gitlab.example:8080"
        assertEquals(listOf("$origin$v5"), endpoints("$origin/team/pack", ReleaseApi("v5")))
        assertEquals(listOf("$origin$v4"), endpoints("$origin/team/pack", ReleaseApi("gitlab")))
        val custom = ReleaseApi("custom", "/proxy/{owner}/{repo}/{project}")
        assertEquals(
            listOf("$origin/proxy/team/pack/team%2Fsub%20group%2Fpack?per_page=100"),
            endpoints("$origin/team/sub%20group/pack.git", custom),
        )
        assertEquals(
            listOf("$origin/proxy/team/releases/team%2Fsub%2Freleases?per_page=100"),
            endpoints("$origin/team/sub/releases.git", custom),
        )
        assertEquals(
            listOf("https://api.github.com/repos/team/pack/releases?per_page=100"),
            endpoints("github.com/team/pack", custom),
        )
    }

    @Test
    fun invalidApiSettingsFailWithoutFallingBackToAuto() = runBlocking {
        val url = "http://127.0.0.1:1/team/pack"
        suspend fun error(api: ReleaseApi) = service.checkForUpdates("", url, "1.0", null, Side.CLIENT, api).error
        assertEquals("invalid_update_git_api", error(ReleaseApi("typo")))
        for (path in listOf("", "relative", "//other/path", "https://other/path", "/{bad}", "/a?x=1", "/a#b", "/%2e%2e/x")) {
            assertEquals("invalid_update_git_api_path", error(ReleaseApi("custom", path)), path)
        }
    }

    @Test
    fun serverSettingsOverrideLocalConfigurationAndLegacyServersUseAuto() {
        val url = "http://git.example:18080/team/pack"
        val previous = ReleaseApi.local()
        try {
            DlcConfig.setUpdateGitApi("custom")
            DlcConfig.setUpdateGitApiPath("/local/{repo}")
            val server = buildJsonObject {
                put("updateGitApi", "custom")
                put("updateGitApiPath", "/server/{project}")
            }
            assertEquals(listOf("http://git.example:18080/local/pack?per_page=100"), endpoints(url, ReleaseApi.local()))
            assertEquals(listOf("http://git.example:18080/server/team%2Fpack?per_page=100"), endpoints(url, server.toReleaseApi()))
            assertEquals(endpoints(url), endpoints(url, buildJsonObject {}.toReleaseApi()))
        } finally {
            DlcConfig.setUpdateGitApi(previous.mode)
            DlcConfig.setUpdateGitApiPath(previous.path)
        }
    }

    @Test
    fun discoversDownloadableReleaseOnLocalHttpAfterV5NotFound() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val origin = "http://127.0.0.1:${server.address.port}"
        val asset = "$origin/Client_1.3.8_1.1.0.zip"
        val requests = ConcurrentLinkedQueue<String>()
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.toString()
            requests.add(path)
            if (path == "$v4&page=1" || path == "/mirror/team%2Fpack?per_page=100&page=1") {
                val body = """
                    [{"tag_name":"1.3.7_1.0.0-1.3.8_1.1.0","assets":{"links":[{"direct_asset_url":"$asset"}]}}]
                """.trimIndent().toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            } else {
                exchange.sendResponseHeaders(404, -1)
                exchange.close()
            }
        }
        server.start()
        try {
            val result = runBlocking {
                service.checkForUpdates("", "$origin/team/pack", "1.3.7", "1.0.0", Side.CLIENT, ReleaseApi())
            }
            assertNull(result.error)
            assertEquals(listOf("$v5&page=1", "$v4&page=1"), requests.toList())
            assertTrue(result.hasUpdate && result.canDownload)
            assertEquals("1.3.8", result.targetBase)
            assertEquals("1.1.0", result.targetDlc)
            assertEquals(asset, result.steps.single().assets.single().url)

            requests.clear()
            val custom = runBlocking {
                service.checkForUpdates("", "$origin/team/pack", "1.3.7", "1.0.0", Side.CLIENT, ReleaseApi("custom", "/mirror/{project}"))
            }
            assertEquals(listOf("/mirror/team%2Fpack?per_page=100&page=1"), requests.toList())
            assertTrue(custom.canDownload)
            assertEquals(asset, custom.steps.single().assets.single().url)
        } finally {
            server.stop(0)
        }
    }
}
