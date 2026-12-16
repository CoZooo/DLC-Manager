package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.pack.DlcPackUpdateGuard
import com.cozooo.dlc_manager.client.update.DlcUpdateManifest
import com.cozooo.dlc_manager.client.update.DlcUpdatePackage
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner.normalizeVersion
import com.cozooo.dlc_manager.client.update.DlcUpdateService
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.platform.DlcTextCompat
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

object DlcUpdatePackGuard {
    fun confirmBeforeUpdate(
        returnScreen: Screen,
        packages: List<DlcUpdatePackage?>,
        proceed: (DlcPackUpdateGuard.CheckResult?, Boolean) -> Unit,
    ) {
        if (packages.isEmpty()) return proceed(null, false)
        val client = Minecraft.getInstance()
        val chain = packages.filterNotNull()
        val unknown = DlcUpdateService.unknownParameters(chain)
        if (unknown.isNotEmpty()) {
            client.setScreen(DlcUpdateCompatibilityScreen(returnScreen, unknown) { action ->
                chain.forEach { it.compatibilityAction = action }
                confirmBeforeUpdate(returnScreen, packages, proceed)
            })
            return
        }
        val target = resolveTargetVersion(chain)
        val check = DlcPackUpdateGuard.check(DlcPaths.dlcRoot(), target.base, target.dlc)
        fun chooseWorlds(uninstall: Boolean) {
            chain.forEach { it.isAllowUninstallPacks = uninstall }
            client.setScreen(DlcWorldBackupScreen(returnScreen, chain) { proceed(check, uninstall) })
        }
        if (!check.hasInstalledPacks() || !check.hasIncompatiblePacks()) return chooseWorlds(false)
        client.setScreen(
            DlcConfirmScreen({ accepted ->
                client.setScreen(returnScreen)
                if (accepted) chooseWorlds(true)
            }, DlcTextCompat.translatable("dlc_manager.pack.manager_title"),
                DlcConfirmUtil.buildPackUpdateIncompatibleConfirmMessage(check), DlcConfirmUtil.confirmYes(), DlcConfirmUtil.confirmNo()),
        )
    }

    fun resolveTargetVersion(packages: List<DlcUpdatePackage?>?): TargetVersion =
        targetVersion(packages?.asReversed()?.firstNotNullOfOrNull { it?.manifest?.version })

    internal fun targetVersion(version: DlcUpdateManifest.VersionInfo?) = TargetVersion(
        normalizeVersion(version?.baseNew?.takeIf { it.isNotBlank() } ?: version?.base),
        normalizeVersion(version?.dlcNew?.takeIf { it.isNotBlank() } ?: version?.dlcOld),
    )

    data class TargetVersion(val base: String, val dlc: String)
}
