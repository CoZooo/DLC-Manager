package com.cozooo.dlc_manager.author.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.app.AppController
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.platform.PlatformDesktop
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcTextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.nio.file.Path

@Composable
internal fun AuthorBackupScreen(app: AppController, onBack: () -> Unit) {
    val project = app.authorUpdates.project
    val scope = rememberCoroutineScope()
    val styles = LocalDlcTextStyles.current
    val busy = app.authorUpdates.backupBusy
    var error by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf<Path?>(null) }
    var archive by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }

    fun launchTask(failureKey: String, action: suspend () -> Unit) {
        if (app.authorUpdates.backupBusy) return
        app.authorUpdates.backupBusy = true
        saved = null
        error = ""
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = authorFailure(e, failureKey)
            } finally {
                app.authorUpdates.backupBusy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().authorPanel().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DlcButton(tr("dlc_manager.workspace.back"), onBack, enabled = !busy)
            Text(tr("dlc_manager.author.backup.title"), style = styles.title)
        }
        if (project != null) {
            Text(tr("dlc_manager.author.backup.content", project.name), style = styles.muted)
            DlcButton(tr("dlc_manager.author.backup.export"), {
                launchTask("backup_failed") {
                    val target = PlatformDesktop.saveFile(
                        app.windowProvider(), "author-${project.id.take(8)}.zip", "zip",
                        I18n.tr("dlc_manager.author.backup.export"),
                    ) ?: return@launchTask
                    runInterruptible(Dispatchers.IO) { AuthorBackup().export(project, target) }
                    saved = target
                }
            }, enabled = !busy)
            saved?.let { Text(tr("dlc_manager.author.backup.saved", it), style = styles.body, color = DlcColors.Ok) }
            HorizontalDivider(color = DlcColors.Border)
        }
        Text(tr("dlc_manager.author.backup.restore"), style = styles.sectionTitle)
        Text(tr("dlc_manager.author.backup.rebind"), style = styles.muted)
        for ((index, title) in listOf(
            tr("dlc_manager.author.backup.file"), authorText("source"), authorText("output"),
        ).withIndex()) {
            val value = when (index) { 0 -> archive; 1 -> source; else -> output }
            val change: (String) -> Unit = { when (index) { 0 -> archive = it; 1 -> source = it; else -> output = it } }
            Text(title, style = styles.bodyStrong)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DlcTextField(value, change, Modifier.weight(1f), enabled = !busy)
                DlcButton(authorText("browse"), {
                    launchTask("open_failed") {
                        val selected = if (index == 0) PlatformDesktop.pickSingleFile(app.windowProvider(), title, setOf("zip"))
                        else PlatformDesktop.pickDirectory(app.windowProvider(), title, onFailure = { throw it })
                        if (selected != null) change(selected.toString())
                    }
                }, enabled = !busy)
            }
        }
        DlcButton(tr("dlc_manager.author.backup.restore"), {
            launchTask("restore_failed") {
                val restored = runInterruptible(Dispatchers.IO) {
                    AuthorBackup().restore(Path.of(archive), Path.of(source), Path.of(output))
                }
                app.authorUpdates.backupBusy = false
                app.authorUpdates.refreshProjects(restored)
            }
        }, enabled = !busy && archive.isNotBlank() && source.isNotBlank() && output.isNotBlank(), variant = ButtonVariant.PRIMARY)
        if (busy) Text(authorText("loading"), style = styles.muted)
        if (error.isNotBlank()) Text(error, color = DlcColors.Error, style = styles.body)
    }
}
