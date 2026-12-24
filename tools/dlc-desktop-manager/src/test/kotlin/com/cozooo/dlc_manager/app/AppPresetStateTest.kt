package com.cozooo.dlc_manager.app

import com.cozooo.dlc_manager.core.DlcItem
import com.cozooo.dlc_manager.core.DlcRuntimeState
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.platform.DesktopPlatformProvider
import com.cozooo.dlc_manager.platform.DesktopConfig
import com.cozooo.dlc_manager.platform.LauncherLibrary
import kotlinx.coroutines.test.TestScope
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AppPresetStateTest {
    @TempDir
    lateinit var tempDir: Path

    @AfterTest
    fun clearRuntime() {
        DlcRuntimeState.clearOverrides()
        DlcRuntimeState.updateItemIndex(emptyList())
    }

    @Test
    fun presetOwnedDlcIsDisabledWhenNoEnabledPresetStillNeedsIt() {
        val controller = newController()
        val item = dlcItem("owned-dlc-id", "owned-dlc", false)
        DlcRuntimeState.ensureBaseline(item.getId(), false)
        DlcRuntimeState.updateItemIndex(listOf(item))
        DlcRuntimeState.updateBaseline(item.getId(), true)
        item.setEnabled(true)
        controller.rememberOwnedDlcForTest(item.getId()!!)

        controller.applyLocalPresetOwnedDlcOverrides()

        assertFalse(item.isEnabled())
        assertEquals(false, DlcRuntimeState.getOverride(item.getId()))
    }

    @Test
    fun restoringPresetSnapshotClearsPresetOwnedDlcTracking() {
        val controller = newController()
        val item = dlcItem("owned-cancel-id", "owned-cancel", true)
        DlcRuntimeState.updateItemIndex(listOf(item))
        controller.rememberOwnedDlcForTest(item.getId()!!)

        controller.restoreLocalPresetSnapshot()

        assertFalse(controller.hasOwnedDlcForTest(item.getId()!!))
    }

    @Test
    fun authorTabDefaultsToDcEditorAndSupportsSelection() {
        val controller = newController()
        assertEquals(AuthorTab.DC_EDITOR, controller.authorTab)
        assertEquals("dlc_manager.author.tab.dc_editor", controller.authorTab.labelKey)

        controller.selectAuthorTab(AuthorTab.DC_EDITOR)
        assertEquals(AuthorTab.DC_EDITOR, controller.authorTab)
    }

    private fun newController(): AppController {
        val provider = DesktopPlatformProvider(tempDir, { "en_us" }, {})
        val library = LauncherLibrary(DesktopConfig(tempDir.resolve("desktop.dc")))
        return AppController(scope = TestScope(), provider = provider, library = library)
    }

    private fun dlcItem(id: String, identifier: String, enabled: Boolean) = DlcItem(
        id,
        identifier,
        identifier,
        DlcType.MOD,
        Path.of("mods", "$identifier.jar"),
        "",
        enabled,
        emptyMap(),
        emptyMap(),
        emptyList(),
        emptyList(),
        true,
        false,
    )
}
