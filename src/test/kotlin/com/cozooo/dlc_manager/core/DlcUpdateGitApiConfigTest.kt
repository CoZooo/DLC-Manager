package com.cozooo.dlc_manager.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class DlcUpdateGitApiConfigTest {
    @Test
    fun legacyRepositoriesSyncWithAutomaticDiscovery() {
        val legacy = DlcDcFormatUtil.readGenericText("[modpack]\nupdateGithubRepo = \"git.example/team/pack\"")
        val settings = DlcConfig.buildSyncConfig(legacy).getObject("modpack")
        assertEquals("git.example/team/pack", settings.getString("updateGitRepo"))
        assertEquals("auto", settings.getString("updateGitApi"))
        assertEquals("", settings.getString("updateGitApiPath"))
    }

    @Test
    fun preservesUnrecognizedModesAndCaseSensitiveTemplates() {
        val previous = DlcConfig.buildSharedConfig()
        try {
            val path = "/Releases/{owner}/{repo}"
            DlcConfig.setUpdateGitApi(" Future ")
            DlcConfig.setUpdateGitApiPath(path)
            val saved = DlcDcFormatUtil.writeGeneric(DlcConfig.buildSharedConfig())
            DlcConfig.setUpdateGitApi(" ")
            DlcConfig.setUpdateGitApiPath(null)
            assertEquals("auto", DlcConfig.getUpdateGitApi())

            val parsed = assertNotNull(DlcDcFormatUtil.readGenericText(saved))
            DlcConfig.applySharedConfig(DlcConfig.buildSyncConfig(parsed))
            assertEquals("future", DlcConfig.getUpdateGitApi())
            assertEquals(path, DlcConfig.getUpdateGitApiPath())
        } finally {
            DlcConfig.applySharedConfig(previous)
        }
    }
}
