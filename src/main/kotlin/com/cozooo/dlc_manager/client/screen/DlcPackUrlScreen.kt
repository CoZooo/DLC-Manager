package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.pack.DlcPackArchive
import com.cozooo.dlc_manager.core.DlcPaths
import net.minecraft.client.Minecraft
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists

class DlcPackUrlScreen(
    private val parent: DlcPackManagerScreen,
) : DlcUrlPageScreen<Path>(DlcUiPage.LOCAL_PACK_URL, parent, "dlc_manager.pack", canCancel = true) {
    override fun fetch(url: String): Path {
        val directory = DlcPaths.dlcRoot().resolve("pack").createDirectories()
        val name = fileName(url, "pack.zip", DlcPackArchive::isArchiveFileName)
        return DlcDownloadService.download(url, directory, directory.uniqueName(name), progressListener, cancelChecker)
    }

    override fun onDownloaded(result: Path) {
        Minecraft.getInstance().setScreen(parent)
        parent.importDownloadedPack(result)
    }

    private fun Path.uniqueName(name: String): String {
        if (!resolve(name).exists()) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 1 until 10000) {
            val candidate = "$base-$i$ext"
            if (!resolve(candidate).exists()) return candidate
        }
        return "$base-${System.nanoTime()}$ext"
    }
}
