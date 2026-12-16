package com.cozooo.dlc_manager.client.update

import com.cozooo.dlc_manager.core.DlcConfig
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import java.nio.file.Path

object DlcUpdateRuntime {
    private var promptedThisSession = false

    class ClientUpdateSnapshot private constructor(
        baseVersion: String?,
        currentVersion: String?,
        val rollbackFrom: String?,
        val rolledBackMode: Boolean,
        val updateCheck: DlcUpdateService.UpdateCheckResult?,
        history: List<DlcUpdateMeta>?,
    ) {
        val baseVersion: String = baseVersion ?: ""
        val currentVersion: String = currentVersion ?: ""
        val history: List<DlcUpdateMeta> = history ?: emptyList()

        companion object {
            fun create(
                baseVersion: String?,
                currentVersion: String?,
                rollbackFrom: String?,
                rolledBackMode: Boolean,
                updateCheck: DlcUpdateService.UpdateCheckResult?,
                history: List<DlcUpdateMeta>?,
            ): ClientUpdateSnapshot {
                return ClientUpdateSnapshot(baseVersion, currentVersion, rollbackFrom, rolledBackMode, updateCheck, history)
            }
        }
    }

    fun pollTitlePromptCandidate(): DlcUpdateService.UpdateCheckResult? {
        if (promptedThisSession) {
            return null
        }
        val result = DlcUpdateService.checkForUpdates()
        if (!result.hasUpdates()) {
            return null
        }
        if (DlcUpdateService.isPromptSkippedForUpdate(result)) {
            return null
        }
        promptedThisSession = true
        return result
    }

    fun isPrompted(): Boolean {
        return promptedThisSession
    }

    fun markPrompted() {
        promptedThisSession = true
    }

    fun buildLocalizedChangelog(result: DlcUpdateService.UpdateCheckResult?): String {
        if (result == null) {
            return ""
        }
        return DlcUpdateService.buildChangelogText(result.updates, DlcPlatformServices.languageCode())
    }

    fun isUpdateManagerEnabled(): Boolean {
        return DlcConfig.isUpdateManagerOn()
    }

    fun loadClientSnapshot(dlcRoot: Path?): ClientUpdateSnapshot {
        val version = DlcUpdateVersion.load(dlcRoot)
        val currentVersion = version.dlc ?: ""
        val baseVersion = version.base ?: ""
        val rollbackFrom = version.rollbackFrom
        val rolledBackMode = DlcUpdateService.isRollbackMarkerActive(rollbackFrom, baseVersion, currentVersion)
        val rolledHistory = if (rolledBackMode) {
            DlcUpdateRowPlanner.visibleOnly(DlcUpdateService.listUpdateHistoryFrom(rollbackFrom))
        } else emptyList()
        val baseHistory = rolledHistory.ifEmpty { DlcUpdateRowPlanner.visibleOnly(DlcUpdateService.listUpdateHistory()) }
        val updateCheck = DlcUpdateService.checkForUpdates()
        return ClientUpdateSnapshot.create(
            baseVersion,
            currentVersion,
            rollbackFrom,
            rolledBackMode,
            updateCheck,
            baseHistory,
        )
    }
}
