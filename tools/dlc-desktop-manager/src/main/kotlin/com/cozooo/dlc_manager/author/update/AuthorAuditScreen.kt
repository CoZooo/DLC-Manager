package com.cozooo.dlc_manager.author.update

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcTextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

@Composable
internal fun AuthorAuditScreen(project: AuthorProject, onBack: () -> Unit) {
    var revision by remember { mutableIntStateOf(0) }
    var query by remember(project.id) { mutableStateOf("") }
    var onlyWarnings by remember { mutableStateOf(false) }
    var report by remember(project, revision) { mutableStateOf<AuthorAudit.Report?>(null) }
    var failure by remember(project, revision) { mutableStateOf<String?>(null) }
    LaunchedEffect(project, revision) {
        try {
            report = runInterruptible(Dispatchers.IO) {
                AuthorAudit.inspect(project.source, AuthorWorkspace().baselineFiles(project))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = authorFailure(e, "scan_failed")
        }
    }
    val styles = LocalDlcTextStyles.current
    Column(Modifier.fillMaxSize().authorPanel().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DlcButton(tr("dlc_manager.workspace.back"), onBack)
            Text(tr("dlc_manager.author.audit.title"), style = styles.title, modifier = Modifier.weight(1f))
            DlcButton(authorText("scan"), { revision++ }, enabled = report != null || failure != null)
        }
        Text(tr("dlc_manager.author.audit.scope"), style = styles.muted)
        val results = report
        if (results == null) {
            Text(failure ?: authorText("scanning"), style = styles.body, color = if (failure == null) DlcColors.Text else DlcColors.Error)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("dlc_manager.author.audit.count", results.jars, results.entries.count { it.kind.warning }), style = styles.bodyStrong)
            DlcTextField(query, { query = it }, Modifier.weight(1f), placeholder = tr("dlc_manager.author.audit.search"))
            DlcButton(tr(if (onlyWarnings) "dlc_manager.author.audit.all" else "dlc_manager.author.audit.warnings"), { onlyWarnings = !onlyWarnings })
        }
        val rows = remember(results, query, onlyWarnings) {
            results.entries.filter { (!onlyWarnings || it.kind.warning) &&
                (it.source.contains(query, true) || it.detail.contains(query, true)) }
        }
        val scroll = rememberLazyListState()
        LaunchedEffect(rows) { scroll.scrollToItem(0) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (rows.isEmpty()) Text(tr("dlc_manager.author.audit.empty"), style = styles.muted)
            LazyColumn(Modifier.fillMaxSize().padding(end = 14.dp), state = scroll) {
                items(rows) { entry ->
                    HorizontalDivider(color = DlcColors.Border)
                    SelectionContainer {
                        Column(Modifier.padding(vertical = 8.dp)) {
                            Text(tr("dlc_manager.author.audit.${entry.kind.name.lowercase()}") + "  ·  " + entry.detail,
                                style = styles.bodyStrong, color = if (entry.kind.warning) DlcColors.Warn else DlcColors.Text)
                            Text(entry.source, style = styles.caption)
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd))
        }
    }
}
