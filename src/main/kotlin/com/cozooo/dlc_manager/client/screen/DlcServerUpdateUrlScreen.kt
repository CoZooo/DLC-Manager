package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.server.DlcServerConnection
import com.cozooo.dlc_manager.client.server.DlcServerEntry
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateService.PackageImport
import com.cozooo.dlc_manager.platform.DlcTextCompat
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import java.nio.file.Path

class DlcServerUpdateUrlScreen(
    parent: Screen?,
    private val entry: DlcServerEntry?,
) : DlcUpdateUrlPageScreen<Unit>(DlcUiPage.SERVER_UPDATE_URL, parent) {
    override fun importPackage(path: Path): PackageImport {
        val validation = DlcUpdateService.validateImportPackage(path)
        if (!validation.isValid) return PackageImport.Invalid(validation)
        return if (DlcServerConnection.importUpdatePackage(entry, 8000, path)) PackageImport.Imported else PackageImport.Rejected
    }

    override fun afterImport() = Unit
    override fun importFailure() = DlcTextCompat.translatable("dlc_manager.update.failed")

    override fun onImported(value: Unit) {
        (pageParent as? DlcServerUpdateManagerScreen)?.refreshData()
        Minecraft.getInstance().setScreen(pageParent)
    }
}
