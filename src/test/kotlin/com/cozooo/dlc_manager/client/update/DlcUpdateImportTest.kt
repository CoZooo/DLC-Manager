package com.cozooo.dlc_manager.client.update

import com.cozooo.dlc_manager.client.update.DlcUpdateService.ImportValidationResult
import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class DlcUpdateImportTest {
    @Test
    fun singleVersionUpdatesMatchPacksWithAnIndependentDlcVersion(@TempDir game: Path) {
        val original = DlcPlatformServices.get().takeIf { DlcPlatformServices.hasProvider() }
        val root = DlcConfig.getDlcRootRaw()
        DlcPlatformServices.setProvider(object : DlcPlatformServices.Provider by DlcPlatformServices.get() {
            override fun gameDir() = game
            override fun configDir(): Path = game.resolve("config")
        })
        try {
            DlcConfig.setDlcRoot("DLC")
            DlcUpdateVersion("2.0", "7").save(game.resolve("DLC"))
            fun validate(version: String, extra: String = ""): ImportValidationResult {
                val path = game.resolve("update.zip")
                ZipOutputStream(Files.newOutputStream(path)).use { zip ->
                    zip.putNextEntry(ZipEntry("update.dc"))
                    zip.write("[version]\nversion = '$version'\nversion_new = '2.1'\n$extra".toByteArray())
                    zip.closeEntry()
                }
                return DlcUpdateService.validateImportPackage(path)
            }
            assertEquals(ImportValidationResult.VALID, validate("2.0"))
            assertEquals(ImportValidationResult.VERSION_MISMATCH, validate("1.9"))
            assertEquals(ImportValidationResult.VERSION_MISMATCH, validate("2.0", "dlc = '6'"))
            assertEquals(ImportValidationResult.VALID, validate("2.0", "dlc = '7'"))
            assertEquals("7", DlcUpdateVersion.load(game.resolve("DLC")).dlc)
        } finally {
            DlcConfig.setDlcRoot(root)
            DlcPlatformServices.setProvider(original)
        }
    }
}
