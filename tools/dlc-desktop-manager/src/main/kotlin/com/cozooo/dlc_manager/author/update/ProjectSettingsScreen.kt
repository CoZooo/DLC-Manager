package com.cozooo.dlc_manager.author.update

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.app.AppController
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcCheckbox
import com.cozooo.dlc_manager.ui.components.DlcTextField

internal data class ProjectSettings(val name: String, val output: String, val excludes: String, val watch: Boolean) {
    constructor(project: AuthorProject) : this(project.name, project.output.toString(),
        project.excludes.joinToString("\n"), project.watch)
}

@Composable
internal fun ProjectSettingsScreen(app: AppController, form: ProjectSettings) {
    val state = app.authorUpdates
    val current = state.project ?: return
    val styles = LocalDlcTextStyles.current
    val scroll = rememberScrollState()
    val enabled = !state.busy
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 700.dp).fillMaxWidth().authorPanel().verticalScroll(scroll).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(authorText("settings"), style = styles.title)
            SelectionContainer {
                Text(authorText("source") + ": " + current.source, style = styles.muted)
            }
            current.gitRoot?.let { root ->
                SelectionContainer { Text(authorText("git_linked_hint", root), style = styles.muted) }
            }
            Text(authorText("name"), style = styles.sectionTitle)
            DlcTextField(form.name, { state.settings = form.copy(name = it) }, Modifier.fillMaxWidth(), enabled = enabled)
            Text(authorText("output"), style = styles.sectionTitle)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DlcTextField(form.output, { state.settings = form.copy(output = it) }, Modifier.weight(1f), enabled = enabled)
                DlcButton(authorText("browse"), { state.chooseDirectory(false, app.windowProvider()) }, enabled = enabled)
            }
            Text(authorText("output_hint"), style = styles.caption)
            DlcCheckbox(form.watch, { state.settings = form.copy(watch = it) }, enabled = enabled,
                label = authorText("watch"))
            Text(authorText("excludes"), style = styles.sectionTitle)
            Text(authorText("excludes_hint"), style = styles.caption)
            DlcTextField(form.excludes, { state.settings = form.copy(excludes = it) },
                Modifier.fillMaxWidth().height(108.dp), placeholder = "config/cache/**",
                enabled = enabled, singleLine = false, textStyle = styles.mono)
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}
