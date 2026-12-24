package com.cozooo.dlc_manager.app

import com.cozooo.dlc_manager.client.notice.DlcNoticeRuntime
import com.cozooo.dlc_manager.client.preset.DlcPresetRuntimeState
import com.cozooo.dlc_manager.core.DlcPaths
import com.cozooo.dlc_manager.core.DlcRuntimeState
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.platform.DesktopPlatformProvider
import com.cozooo.dlc_manager.platform.DlcPlatformServices
import com.cozooo.dlc_manager.platform.LauncherLibrary
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.applyPalette
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LauncherNavigationTest {
    @TempDir
    lateinit var tempDir: Path

    private val previousProvider = DlcPlatformServices.get().takeIf { DlcPlatformServices.hasProvider() }
    private val previousLanguage = I18n.currentLanguage
    private val previousPalette = DlcColors
    private val scope = TestScope()
    private lateinit var controller: AppController
    private val first get() = tempDir.resolve("First")
    private val second get() = tempDir.resolve("Second")

    @BeforeTest
    fun start() {
        for (pack in listOf(first, second)) {
            pack.resolve("mods").createDirectories()
            pack.resolve("config").createDirectories()
        }
        val library = LauncherLibrary(tempDir.resolve("launcher.local.json"))
        library.select(first)
        controller = AppController(scope, DesktopPlatformProvider(first, { "en_us" }, {}), library = library)
    }

    @AfterTest
    fun stop() {
        scope.cancel()
        controller.shutdown()
        DlcNoticeRuntime.resetSessionState()
        DlcPresetRuntimeState.clearAll()
        DlcRuntimeState.clearOverrides()
        DlcRuntimeState.updateItemIndex(emptyList())
        DlcPlatformServices.setProvider(previousProvider)
        I18n.setLanguage(previousLanguage)
        applyPalette(if (previousPalette.dark) "dark" else "light", previousPalette.style)
    }

    @Test
    fun switchingLayoutsKeepsThePackAndRestoresLauncherPreferences() {
        controller.setAppearance("dark", "arcade", "none")
        controller.setAuthorShortcut(enabled = true, showLabel = false)
        assertTrue(controller.selectPack(second))
        val launcher = controller.launcher
        controller.switchManagerLayout()
        assertFalse(controller.showingLauncherHome)
        assertFalse(controller.canUseAuthorShortcut)
        assertEquals(ViewMode.HOME, controller.currentView)
        assertEquals(launcher.copy(originalLayout = true), controller.launcher)
        assertFalse(DlcColors.dark)
        assertEquals("original", DlcColors.style)
        assertTrue(second.resolve("config").listDirectoryEntries().isEmpty())

        controller.showRemoteWorkspace()
        assertEquals(ViewMode.REMOTE, controller.currentView)
        assertEquals(second, DlcPaths.gameDir())
        controller.showHome()
        assertTrue(controller.launcher.originalLayout)
        controller.showAuthorWorkspace()
        controller.switchManagerLayout()
        assertTrue(controller.showingLauncherHome)
        assertTrue(controller.canUseAuthorShortcut)
        assertEquals(launcher, controller.launcher)
        assertTrue(DlcColors.dark)
        assertEquals("arcade", DlcColors.style)
        assertEquals(second.toString(), controller.localGameDirText)
    }

    @Test
    fun originalLocalWorkspaceUsesTheSelectedPackAndBlocksSwitchingDuringInstallation() {
        controller.switchManagerLayout()
        assertTrue(controller.selectPack(second))
        controller.showLocalWorkspace()
        assertEquals(ViewMode.LOCAL, controller.currentView)
        assertEquals(second, DlcPaths.gameDir())
        assertTrue(controller.requiredInstaller.isBlocking)
        controller.switchManagerLayout()
        assertEquals(ViewMode.LOCAL, controller.currentView)
        assertTrue(controller.launcher.originalLayout)
    }

    @Test
    fun originalManagerCanOpenWithoutAPackButTheLauncherStillPromptsForOne() {
        controller.removePack(first)
        controller.switchManagerLayout()
        controller.showLocalWorkspace()
        assertEquals(ViewMode.LOCAL, controller.currentView)
        assertEquals(ActiveOverlay.None, controller.activeOverlay)
        assertFalse(controller.localGameDirSelected)
        controller.showHome()
        controller.showRemoteWorkspace()
        assertEquals(ViewMode.REMOTE, controller.currentView)
        controller.switchManagerLayout()
        controller.openLocal()
        assertEquals(ViewMode.HOME, controller.currentView)
        assertEquals(ActiveOverlay.Library, controller.activeOverlay)
    }

    @Test
    fun switchingIsBlockedDuringOverlaysAndSyncAndDoesNotCommitOnWriteFailure() {
        controller.openManagerSettings()
        controller.switchManagerLayout()
        assertEquals(ActiveOverlay.ManagerSettings, controller.activeOverlay)
        assertTrue(controller.showingLauncherHome)
        controller.dismissOverlay()
        controller.showRemoteWorkspace()
        controller.syncBusyProvider = { true }
        controller.switchManagerLayout()
        assertEquals(ViewMode.REMOTE, controller.currentView)
        assertFalse(controller.launcher.originalLayout)
        controller.syncBusyProvider = { false }
        val file = tempDir.resolve("launcher.local.json")
        file.writeText("invalid")
        controller.switchManagerLayout()
        assertTrue(controller.modalController.isShowing)
        assertEquals(ViewMode.REMOTE, controller.currentView)
        assertFalse(controller.launcher.originalLayout)
    }

    @Test
    fun authorShortcutRespectsTheSettingAndOverlaysWithoutChangingThePack() {
        controller.openAuthorShortcut()
        assertEquals(ViewMode.HOME, controller.currentView)
        controller.openManagerSettings()
        controller.setAuthorShortcut(enabled = true, showLabel = false)
        controller.openAuthorShortcut()
        assertEquals(ViewMode.HOME, controller.currentView)
        assertEquals(ActiveOverlay.ManagerSettings, controller.activeOverlay)
        controller.dismissOverlay()
        controller.openAuthorShortcut()
        assertEquals(ViewMode.AUTHOR, controller.currentView)
        assertFalse(controller.canUseAuthorShortcut)
        controller.showHome()
        assertEquals(first, controller.launcher.selected?.path)
        assertFalse(controller.localGameDirSelected)
        assertTrue(first.resolve("config").listDirectoryEntries().isEmpty())

        controller.setAuthorShortcut(enabled = false, showLabel = false)
        assertFalse(controller.canUseAuthorShortcut)
        controller.showAuthorWorkspace()
        assertEquals(ViewMode.AUTHOR, controller.currentView)
    }

    @Test
    fun browsingDoesNotInitializeAnyPackAndLocalShortcutUsesTheNewSelection() {
        controller.acceptDirectory(second)
        controller.openLibrary()
        assertTrue(controller.selectPack(first))
        assertTrue(controller.selectPack(second))
        assertFalse(controller.localGameDirSelected)
        for (pack in listOf(first, second)) {
            assertEquals(setOf("mods", "config"), pack.listDirectoryEntries().map { it.name }.toSet())
            assertTrue(pack.resolve("config").listDirectoryEntries().isEmpty())
        }

        controller.openLocal(LocalTab.PRESET)
        assertEquals(ViewMode.LOCAL, controller.currentView)
        assertEquals(LocalTab.PRESET, controller.localTab)
        assertEquals(ActiveOverlay.None, controller.activeOverlay)
        assertEquals(second, DlcPaths.gameDir())
        assertEquals(second.toString(), controller.localGameDirText)
    }

    @Test
    fun remoteSyncUsesTheNewSelectionInsteadOfTheInitialDirectory() {
        assertTrue(controller.selectPack(second))
        controller.showRemoteWorkspace()
        assertEquals(ViewMode.REMOTE, controller.currentView)
        assertEquals(second.toString(), controller.serverSyncTab.gameDirText)
        assertEquals(second.resolve("config"), DlcPlatformServices.configDir())
        assertFalse(controller.serverStore.isConnected)
    }

    @Test
    fun missingSelectionReopensLibraryInsteadOfManagingThePreviousPack() {
        assertTrue(controller.selectPack(second))
        second.resolve("mods").deleteExisting()
        controller.openLocal()
        assertEquals(ViewMode.HOME, controller.currentView)
        assertEquals(ActiveOverlay.Library, controller.activeOverlay)
        assertFalse(controller.localGameDirSelected)
        assertTrue(first.resolve("config").listDirectoryEntries().isEmpty())
    }
}
