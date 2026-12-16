package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.core.DlcMessageAdapter
import com.cozooo.dlc_manager.client.download.DlcDownloadService
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.client.update.DlcUpdateService.PackageImport
import com.cozooo.dlc_manager.client.update.DlcUpdateService.UpdateCheckResult
import com.cozooo.dlc_manager.platform.DlcTextCompat
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists

abstract class DlcUpdateUrlPageScreen<T>(
    page: DlcUiPage,
    parent: Screen?,
) : DlcUrlPageScreen<DlcUpdateUrlPageScreen.Outcome<T>>(page, parent, "dlc_manager.update") {
    sealed interface Outcome<out T> {
        data class Imported<T>(val value: T) : Outcome<T>
        object Rejected : Outcome<Nothing>
        data class Invalid(val validation: DlcUpdateService.ImportValidationResult) : Outcome<Nothing>
    }

    internal abstract fun importPackage(path: Path): PackageImport
    protected abstract fun afterImport(): T
    protected abstract fun onImported(value: T)
    protected abstract fun importFailure(): Component

    final override fun fetch(url: String): Outcome<T> {
        val directory = DlcUpdateService.updateDir?.createDirectories() ?: throw IOException("missing dlc root")
        val name = fileName(url, "update.zip") { it.endsWith(".zip", ignoreCase = true) }
        val path = DlcDownloadService.download(url, directory, name, progressListener, null)
        val result = try {
            importPackage(path).also { if (it is PackageImport.Invalid) path.deleteIfExists() }
        } catch (error: Exception) {
            try {
                path.deleteIfExists()
            } catch (cleanup: IOException) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
        return when (result) {
            PackageImport.Imported -> Outcome.Imported(afterImport())
            PackageImport.Rejected -> Outcome.Rejected
            is PackageImport.Invalid -> Outcome.Invalid(result.validation)
        }
    }

    final override fun onDownloaded(result: Outcome<T>) {
        val error = when (result) {
            is Outcome.Imported -> return onImported(result.value)
            Outcome.Rejected -> importFailure()
            is Outcome.Invalid -> DlcMessageAdapter.toImportValidationComponent(result.validation)
        }
        onImportError(error)
        fail(error.string)
    }

    protected open fun onImportError(message: Component) {}
}

class DlcUpdateUrlScreen(parent: Screen?) : DlcUpdateUrlPageScreen<UpdateCheckResult>(DlcUiPage.LOCAL_UPDATE_URL, parent) {
    override fun importPackage(path: Path) = DlcUpdateService.importLocalPackage(path)
    override fun afterImport() = DlcUpdateService.checkForUpdates(true)
    override fun importFailure() = DlcTextCompat.translatable("dlc_manager.update.dlc_root_missing")
    override fun shouldCloseOnEsc() = true

    override fun onImported(value: UpdateCheckResult) {
        if (value.hasUpdates()) {
            Minecraft.getInstance().setScreen(DlcUpdatePromptScreen(pageParent, value))
        } else {
            showToast(DlcTextCompat.translatable("dlc_manager.update.no_updates"))
            Minecraft.getInstance().setScreen(pageParent)
        }
    }

    override fun onImportError(message: Component) = showToast(message)

    private fun showToast(message: Component) {
        DlcScreenCompat.addOrUpdatePeriodicNotification(
            DlcScreenCompat.toastManager(Minecraft.getInstance()),
            DlcTextCompat.translatable("dlc_manager.update.manager_title"),
            message,
        )
    }
}
