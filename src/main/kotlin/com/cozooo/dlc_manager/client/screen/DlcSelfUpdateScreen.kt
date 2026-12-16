package com.cozooo.dlc_manager.client.screen

import com.cozooo.dlc_manager.client.DlcClientRuntime
import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService
import com.cozooo.dlc_manager.client.selfupdate.DlcSelfUpdateService.SelfUpdateResult
import com.cozooo.dlc_manager.platform.DlcTextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen

class DlcSelfUpdateScreen(
    parent: Screen?,
    preset: SelfUpdateResult?,
    private val showSkipThisUpdateButton: Boolean = false,
) : DlcPageScreen(DlcUiPage.SELF_UPDATE, parent, DlcTextCompat.translatable("dlc_manager.self_update.title")) {
    private sealed class State(val result: SelfUpdateResult?) {
        data object Checking : State(null)
        class Ready(result: SelfUpdateResult, val failed: Boolean = false) : State(result)
        class Downloading(result: SelfUpdateResult) : State(result)
    }

    private var state: State = preset?.let { State.Ready(it) } ?: State.Checking
    private var check: Job? = null

    override fun buildPage() {
        if (state === State.Checking && check == null) startCheck()
        val current = state
        val result = current.result
        val available = result?.takeIf { it.hasUpdate }
        val body = node(content, "div", "page-dialog")
        text(body, result?.currentVersion?.let { tr("dlc_manager.self_update.current", it) }, "page-description")
        text(body, available?.latestVersion?.let { tr("dlc_manager.self_update.latest", it) }, "section-title")
        val message = when (current) {
            State.Checking -> tr("dlc_manager.self_update.checking")
            is State.Downloading -> tr("dlc_manager.self_update.downloading")
            is State.Ready -> when {
                current.failed -> tr("dlc_manager.self_update.failed")
                available == null -> tr("dlc_manager.self_update.none")
                else -> ""
            }
        }
        text(body, message, "page-message")
        val ready = current is State.Ready
        action(footer, tr("dlc_manager.self_update.skip"), ::onClose).setEnabled(ready)
        if (showSkipThisUpdateButton) {
            action(footer, tr("dlc_manager.self_update.skip_this_update")) {
                if (available != null && state === current) {
                    DlcSelfUpdateService.skipPromptForUpdate(available)
                    onClose()
                }
            }.setEnabled(ready && available != null)
        }
        action(footer, tr("dlc_manager.self_update.download")) {
            if (available != null && state === current) startDownload(available)
        }.apply {
            getElement().setAttribute("class", "button primary")
            setEnabled(ready && available != null)
        }
    }

    private fun startCheck() {
        check = DlcClientRuntime.clientTasks.launch {
            state = try {
                State.Ready(withContext(Dispatchers.IO) { DlcSelfUpdateService.checkForUpdate() })
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                State.Ready(SelfUpdateResult.failed(null), failed = true)
            }
            check = null
            refreshPage()
        }
    }

    private fun startDownload(result: SelfUpdateResult) {
        state = State.Downloading(result)
        refreshPage()
        DlcClientRuntime.clientTasks.launch {
            val success = try {
                withContext(Dispatchers.IO) { DlcSelfUpdateService.downloadUpdate(result).success }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
            state = State.Ready(result, failed = !success)
            if (success) showRestartPrompt() else refreshPage()
        }
    }

    override fun removed() {
        check?.cancel()
        check = null
        super.removed()
    }

    private fun showRestartPrompt() {
        Minecraft.getInstance().setScreen(
            DlcConfirmScreen(
                { choice ->
                    if (choice) {
                        Minecraft.getInstance().stop()
                    } else {
                        Minecraft.getInstance().setScreen(pageParent)
                    }
                },
                DlcTextCompat.translatable("dlc_manager.self_update.title"),
                DlcTextCompat.translatable("dlc_manager.self_update.restart"),
                DlcTextCompat.translatable("dlc_manager.restart_now"),
                DlcTextCompat.translatable("dlc_manager.restart_later"),
            )
        )
    }
}
