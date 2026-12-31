package com.cozooo.dlc_manager.client.update

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.client.server.releaseAsset
import com.cozooo.dlc_manager.client.server.toReleaseRequest
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.AssetCandidate
import com.cozooo.dlc_manager.client.update.DlcPackReleaseUpdateService.Side
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DlcPackReleaseDownloadTest {
    @Test
    fun remoteUpdatesRequireOneNativeManifestAtTheRoot(@TempDir dir: Path) {
        val doc = DcDocuments.create()
        doc.set("version", "version", "1")
        doc.set("version", "version_new", "2")
        val bytes = DcDocuments.writeText(doc).encodeToByteArray()
        val path = dir.resolve("update.zip")
        for (names in listOf(listOf("nested/update.dc"), listOf("update.dc", "./update.dc"))) {
            ZipOutputStream(java.nio.file.Files.newOutputStream(path)).use { zip ->
                for (name in names) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            assertEquals("2", DlcUpdatePackage.fromZip(path)?.manifest?.version?.baseNew)
            assertEquals(null, DlcUpdatePackage.releaseVersion(path))
        }
    }

    @Test
    fun verifiesPackageBeforePublishingAndOnReuse(@TempDir game: Path) {
        val document = DcDocuments.create()
        document.set("version", "version", "1.0")
        document.set("version", "version_new", "2.0")
        val bytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip ->
                zip.putNextEntry(ZipEntry("update.dc"))
                zip.write(DcDocuments.writeText(document).encodeToByteArray())
                zip.closeEntry()
            }
        }.toByteArray()
        val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/package.zip") {
            it.sendResponseHeaders(200, bytes.size.toLong())
            it.responseBody.use { output -> output.write(bytes) }
        }
        val asset = AssetCandidate(
            "http://127.0.0.1:${server.address.port}/package.zip", bytes.size.toLong(), hash,
            DlcUpdateManifest.VersionInfo("universal", "1.0", "2.0"),
        )
        val original = DlcPlatformServices.get().takeIf { DlcPlatformServices.hasProvider() }
        val root = DlcConfig.getDlcRootRaw()
        val mirror = DlcConfig.getDownloadMirrorMode()
        DlcPlatformServices.setProvider(object : DlcPlatformServices.Provider by DlcPlatformServices.get() {
            override fun gameDir() = game
            override fun configDir(): Path = game.resolve("config")
        })
        server.start()
        try {
            DlcConfig.setDlcRoot("DLC")
            DlcConfig.setDownloadMirrorMode(DlcConfig.DOWNLOAD_MIRROR_MIRROR_ONLY)
            val dir = requireNotNull(DlcUpdateService.updateDir)
            val service = DlcPackReleaseUpdateService
            for (bad in listOf(
                asset.copy(sha256 = "0".repeat(64)),
                asset.copy(version = DlcUpdateManifest.VersionInfo("universal", "1.0", "3.0")),
                asset.copy(version = DlcUpdateManifest.VersionInfo("client", "1.0", "2.0")),
            )) {
                val error = assertFailsWith<IOException> { service.downloadAndImport(bad.toReleaseRequest().releaseAsset(), Side.SERVER) }
                assertEquals("package_mismatch", error.message)
                assertTrue(dir.listDirectoryEntries().isEmpty())
            }
            service.downloadAndImport(asset.toReleaseRequest().releaseAsset(), Side.SERVER)
            val installed = dir.resolve(asset.name)
            assertTrue(asset.matches(installed))
            assertFalse(asset.copy(version = DlcUpdateManifest.VersionInfo("universal", "1.0", "3.0")).matches(installed))
            server.removeContext("/package.zip")
            service.downloadAndImport(asset, Side.SERVER)
            installed.writeBytes(ByteArray(bytes.size))
            assertFalse(asset.matches(installed))
            assertFailsWith<IOException> { service.downloadAndImport(asset, Side.SERVER) }
        } finally {
            server.stop(0)
            DlcConfig.setDlcRoot(root)
            DlcConfig.setDownloadMirrorMode(mirror)
            DlcPlatformServices.setProvider(original)
        }
    }
}
