package com.cozooo.dlc_manager.client.required

import com.cozooo.dlc_manager.bootstrap.DlcStartupRequirements
import com.cozooo.dlc_manager.client.screen.DlcRequiredDownloadScreen
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

object DlcRequiredManager {
    fun tryShowFromTitle(parent: Screen?): Boolean {
        if (DlcStartupRequirements.usesEarlyInstallation()) return false
        val missing = DlcRequiredRuntime.pollMissingDownloadsForTitlePrompt()
        if (missing.isEmpty()) {
            return false
        }
        Minecraft.getInstance().setScreen(DlcRequiredDownloadScreen(parent, missing))
        return true
    }

    fun markPrompted() {
        DlcRequiredRuntime.markPrompted()
    }

    fun loadEntries(): List<DlcRequiredEntry> {
        return DlcRequiredRuntime.loadEntries()
    }

    fun loadAllEntries(): List<DlcRequiredEntry> {
        return DlcRequiredRuntime.loadAllEntries()
    }

    fun buildIndex(entries: List<DlcRequiredEntry>?): Map<String, DlcRequiredEntry> {
        return DlcRequiredRuntime.buildIndex(entries)
    }

    fun buildDependents(entries: List<DlcRequiredEntry>?): Map<String, Set<String>> {
        return DlcRequiredRuntime.buildDependents(entries)
    }

    fun collectDependencies(roots: List<DlcRequiredEntry>?): List<DlcRequiredEntry> {
        return DlcRequiredRuntime.collectDependencies(roots)
    }

    fun hasMissingDownloads(): Boolean {
        return DlcRequiredRuntime.hasMissingDownloads()
    }

    fun hasMissingDownloadsForPrompt(): Boolean {
        return !DlcStartupRequirements.usesEarlyInstallation() && DlcRequiredRuntime.hasMissingDownloadsForPrompt()
    }

    fun hasMissingOrApply(): Boolean {
        return DlcRequiredRuntime.hasMissingOrApply()
    }

    fun collectMissingDownloads(): List<DlcRequiredEntry> {
        return DlcRequiredRuntime.collectMissingDownloads()
    }

    fun collectMissingDownloadsForPrompt(): List<DlcRequiredEntry> {
        return if (DlcStartupRequirements.usesEarlyInstallation()) emptyList() else DlcRequiredRuntime.collectMissingDownloadsForPrompt()
    }

    fun collectMissingOrApply(): List<DlcRequiredEntry> {
        return DlcRequiredRuntime.collectMissingOrApply()
    }

    fun hasMissingAppliedTargets(): Boolean {
        return DlcRequiredRuntime.hasMissingAppliedTargets()
    }

    fun entryNeedsApply(entry: DlcRequiredEntry?): Boolean {
        return DlcRequiredRuntime.entryNeedsApply(entry)
    }

    fun guessFileName(entry: DlcRequiredEntry?): String? {
        return DlcRequiredRuntime.guessFileName(entry)
    }

    fun ensureFileNameKey(entry: DlcRequiredEntry?, fileName: String?) {
        DlcRequiredRuntime.ensureFileNameKey(entry, fileName)
    }

    fun updateFileNameKey(entry: DlcRequiredEntry?, fileName: String?) {
        DlcRequiredRuntime.updateFileNameKey(entry, fileName)
    }

}
