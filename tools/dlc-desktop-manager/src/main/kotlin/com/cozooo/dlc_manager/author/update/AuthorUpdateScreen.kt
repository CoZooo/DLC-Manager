package com.cozooo.dlc_manager.author.update

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.app.AppController
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.LocalLanguage
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.ChipTone
import com.cozooo.dlc_manager.ui.components.DlcActionPanel
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcDropdown
import com.cozooo.dlc_manager.ui.components.GearIcon
import com.cozooo.dlc_manager.ui.components.DlcPlainTooltipBox
import com.cozooo.dlc_manager.ui.components.DlcProgressBar
import com.cozooo.dlc_manager.ui.components.DlcStatusChip
import com.cozooo.dlc_manager.ui.components.DlcTextField
import com.cozooo.dlc_manager.ui.components.DlcToolbar
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun authorText(key: String, vararg args: Any?) = tr("dlc_manager.author.update.$key", *args)

internal fun Modifier.authorPanel() = background(DlcColors.Panel, DlcColors.shapes.panel)
    .border(1.dp, DlcColors.Border, DlcColors.shapes.panel)

@Composable
internal fun AuthorUpdateScreen(app: AppController) {
    val state = app.authorUpdates
    val project = state.project
    LaunchedEffect(state) { state.start(app.launcher.selected?.path) }
    Column(Modifier.fillMaxSize()) {
        if (project != null && state.page !in listOf(AuthorPage.CREATE, AuthorPage.DIRECTORY, AuthorPage.AUDIT,
                AuthorPage.BACKUP, AuthorPage.SETTINGS)) {
            DlcToolbar {
                DlcDropdown(
                    project, state.projects, state::select, { it.name },
                    Modifier.weight(1f).widthIn(max = 250.dp), enabled = !state.busy,
                )
                if (state.page == AuthorPage.CHANGES) {
                    val title = authorText("settings")
                    DlcPlainTooltipBox(title) {
                        DlcButton(onClick = state::showSettings, enabled = !state.busy,
                            modifier = Modifier.semantics { contentDescription = title }) {
                            GearIcon(color = DlcColors.Text)
                        }
                    }
                }
                DlcButton(authorText("new"), { state.newProject(app.launcher.selected?.path) }, enabled = !state.busy)
                DlcPlainTooltipBox(project.source.toString(), Modifier.weight(1.5f)) {
                    Text(project.source.toString(), style = LocalDlcTextStyles.current.caption,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (state.page == AuthorPage.CHANGES) {
                    DlcButton(authorText("directory"), { state.browse() }, enabled = !state.busy)
                    DlcButton(tr("dlc_manager.author.audit.title"), state::showAudit, enabled = !state.busy)
                    DlcButton(authorText("history", project.releases.size), state::showHistory, enabled = !state.busy)
                    DlcButton(authorText("scan"), state::scan, enabled = !state.busy)
                } else {
                    DlcButton(authorText("changes"), state::showChanges, enabled = !state.busy)
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(14.dp)) {
            when (state.page) {
                AuthorPage.CREATE -> CreateProject(app)
                AuthorPage.SETTINGS -> state.settings?.let { ProjectSettingsScreen(app, it) }
                AuthorPage.CHANGES -> AuthorChanges(state)
                AuthorPage.CHANGELOG -> AuthorChangelog(app)
                AuthorPage.DIRECTORY -> state.directory?.let { AuthorDirectoryScreen(app, it) }
                AuthorPage.AUDIT -> if (project != null) AuthorAuditScreen(project, state::showChanges)
                AuthorPage.BACKUP -> AuthorBackupScreen(app, state::exitBackup)
                AuthorPage.POLICY -> state.policy?.let { PolicyPreview(state.options, it) }
                AuthorPage.DIFF -> TextPreview(state.diff.first, state.diff.second)
                AuthorPage.REVIEW -> state.review?.let { review ->
                    val version = review.preview.project.current.label() + " → " + review.options.target.label()
                    val included = review.preview.changes.count { it.path !in review.held }
                    val description = authorText("summary", included, review.preview.changes.size) +
                        "   ·   " + authorText(if (review.options.rehearse) "check_plan" else "disabled")
                    TextPreview("$version   /   update.dc", review.manifest, description,
                        review.preview.project.output.toString())
                }
                AuthorPage.HISTORY -> if (project != null) ReleaseHistory(state, project)
                AuthorPage.RELEASE -> state.details?.let { detail ->
                    val release = detail.release
                    TextPreview(release.version.label() + "   /   update.dc", detail.manifest,
                        authorText("report." + release.verification), release.archive.toString())
                }
            }
        }
        if (state.page != AuthorPage.AUDIT && (state.page != AuthorPage.BACKUP || state.busy || state.error.isNotEmpty())) {
            AuthorActions(app)
        }
    }
}

@Composable
private fun CreateProject(app: AppController) {
    val state = app.authorUpdates
    val enabled = !state.busy
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 660.dp).fillMaxWidth().authorPanel().padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(authorText("new"), style = LocalDlcTextStyles.current.title)
            Text(authorText("name"), style = LocalDlcTextStyles.current.sectionTitle)
            DlcTextField(state.newName, { state.newName = it }, Modifier.fillMaxWidth(), enabled = enabled)
            for (source in listOf(true, false)) {
                Text(authorText(if (source) "source" else "output"), style = LocalDlcTextStyles.current.sectionTitle)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DlcTextField(
                        if (source) state.newSource else state.newOutput,
                        { if (source) state.changeSource(it) else state.newOutput = it },
                        Modifier.weight(1f), enabled = enabled,
                    )
                    DlcButton(authorText("browse"), { state.chooseDirectory(source, app.windowProvider()) },
                        enabled = enabled)
                }
            }
            Text(authorText("output_hint"), style = LocalDlcTextStyles.current.caption)
            BaselinePicker(state)
        }
    }
}

@Composable
private fun BaselinePicker(state: AuthorUpdateController) {
    val styles = LocalDlcTextStyles.current
    val language = LocalLanguage.current
    val status = state.baselineStatus
    val current = authorText("git_current")
    val choices = remember(state.baselines) { listOf(null) + state.baselines }
    state.gitRoot?.let { root ->
        Text(authorText("git_storage"), style = styles.sectionTitle)
        val managed = authorText("git_managed")
        val linked = authorText("git_linked")
        DlcDropdown(
            selected = state.useSourceGit, options = listOf(false, true),
            onSelect = state::selectRepository, label = { if (it) linked else managed },
            modifier = Modifier.fillMaxWidth(), enabled = !state.busy,
        )
        Text(if (state.useSourceGit) authorText("git_linked_hint", root) else authorText("git_managed_hint"),
            style = styles.caption)
    }
    if (status == BaselineStatus.EMPTY) {
        Text(authorText("git_empty"), style = styles.caption)
        DlcButton(tr("dlc_manager.common.refresh_list"), { state.changeSource(state.newSource, debounce = false) },
            enabled = !state.busy)
        return
    }
    Text(authorText("git"), style = styles.sectionTitle)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        key(state.newSource, status) {
            DlcDropdown(
                selected = state.selectedBaseline,
                options = choices,
                onSelect = state::selectBaseline,
                label = { item ->
                    if (item == null) current else {
                        val type = I18n.trFor(language, "dlc_manager.author.update.git_${item.kind.name.lowercase()}")
                        val name = when (item.kind) {
                            BaselineKind.COMMIT, BaselineKind.HEAD -> item.commit.take(10)
                            else -> "${item.name} · ${item.commit.take(10)}"
                        }
                        "$type · $name" + if (item.subject.isBlank()) "" else "  ${item.subject.take(60)}"
                    }
                },
                modifier = Modifier.weight(1f),
                enabled = !state.busy && status == BaselineStatus.READY,
            )
        }
        DlcButton(tr("dlc_manager.common.refresh_list"), { state.changeSource(state.newSource, debounce = false) },
            enabled = !state.busy && state.newSource.isNotBlank() && status != BaselineStatus.LOADING)
    }
    if (status == BaselineStatus.READY) Text(authorText("git_hint"), style = styles.muted)
    val hint = when (status) {
        BaselineStatus.NO_SOURCE -> "git_choose_source"
        BaselineStatus.LOADING -> "git_loading"
        BaselineStatus.INVALID -> "git_invalid"
        BaselineStatus.UNAVAILABLE -> "git_unavailable"
        BaselineStatus.FAILED -> "git_failed"
        BaselineStatus.EMPTY, BaselineStatus.READY -> null
    }
    if (hint != null) {
        val warning = status == BaselineStatus.INVALID || status == BaselineStatus.UNAVAILABLE || status == BaselineStatus.FAILED
        Text(authorText(hint), style = styles.caption, color = if (warning) DlcColors.Warn else DlcColors.TextMuted)
    }
}

@Composable
private fun AuthorActions(app: AppController) {
    val state = app.authorUpdates
    val task = state.task?.takeUnless { it == "autosave" }
    val stale = state.stale && (state.page == AuthorPage.CHANGES || state.page == AuthorPage.CHANGELOG)
    val failed = state.error.isNotEmpty()
    val changes = state.preview?.changes
    val included = remember(changes, state.held) { changes?.count { it.path !in state.held } ?: 0 }
    DlcActionPanel {
        val text = when {
            task != null -> authorText(task)
            failed -> state.error
            stale -> authorText("stale")
            state.message.isNotEmpty() -> authorText(state.message)
            state.page == AuthorPage.CREATE || state.page == AuthorPage.CHANGELOG -> ""
            state.page == AuthorPage.SETTINGS -> authorText("rescan_note")
            state.page == AuthorPage.HISTORY -> state.project?.output.toString()
            state.page == AuthorPage.RELEASE -> state.details?.let { authorText(it.release.verification) }.orEmpty()
            state.page == AuthorPage.DIRECTORY -> state.directory?.let { authorText("selected", it.selected.size) }.orEmpty()
            state.page == AuthorPage.DIFF -> state.diff.first
            changes != null -> authorText("summary", included, changes.size)
            else -> authorText("scan_hint")
        }
        val color = when {
            failed -> DlcColors.Error
            stale -> DlcColors.Warn
            state.message.isNotEmpty() -> DlcColors.Ok
            else -> DlcColors.TextMuted
        }
        if (text.isEmpty()) {
            Spacer(Modifier.weight(1f))
        } else {
            DlcPlainTooltipBox(text, Modifier.weight(1f)) {
                SelectionContainer {
                    Text(text, color = color, style = LocalDlcTextStyles.current.body,
                        maxLines = if (failed) 2 else 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (task != null) {
            DlcProgressBar(null)
            if (state.cancellable) DlcButton(tr("dlc_manager.common.cancel"), state::cancel)
        } else when (state.page) {
            AuthorPage.CREATE -> {
                DlcButton(tr("dlc_manager.author.backup.title"), state::showBackup)
                if (state.project != null) DlcButton(tr("dlc_manager.common.cancel"), state::showChanges)
                DlcButton(authorText("create"), state::create,
                    enabled = state.canCreate,
                    variant = ButtonVariant.PRIMARY)
            }
            AuthorPage.CHANGES, AuthorPage.CHANGELOG -> {
                DlcButton(authorText("save"), state::save, enabled = state.dirty)
                DlcButton(authorText("review"), state::reviewChanges,
                    enabled = state.ready && (included > 0 || state.options.advancedDc.isNotBlank() ||
                        state.options.updateManager.trim() !in listOf("", "false")),
                    variant = ButtonVariant.PRIMARY)
            }
            AuthorPage.REVIEW -> DlcButton(authorText("publish"), state::publish,
                enabled = state.ready, variant = ButtonVariant.PRIMARY)
            AuthorPage.POLICY -> {
                DlcButton(tr("dlc_manager.common.cancel"), state::showHistory)
                DlcButton(authorText("apply_policy"), state::applyPolicy, variant = ButtonVariant.PRIMARY)
            }
            AuthorPage.SETTINGS -> {
                DlcButton(tr("dlc_manager.common.cancel"), state::showChanges)
                DlcButton(authorText("apply_settings"), state::saveSettings,
                    enabled = state.settings?.let { it.name.isNotBlank() && it.output.isNotBlank() } == true,
                    variant = ButtonVariant.PRIMARY)
            }
            AuthorPage.HISTORY -> {
                DlcButton(tr("dlc_manager.author.backup.title"), state::showBackup)
                DlcButton(authorText("output_open"), {
                    state.project?.let { state.openDirectory(it.output) }
                })
            }
            AuthorPage.RELEASE -> {
                DlcButton(authorText("history", state.project?.releases?.size), state::showHistory)
                DlcButton(authorText("run_check"), state::rehearse, variant = ButtonVariant.PRIMARY)
            }
            AuthorPage.DIRECTORY -> state.directory?.let { DirectoryActions(app, it) }
            AuthorPage.DIFF, AuthorPage.AUDIT, AuthorPage.BACKUP -> Unit
        }
    }
}

@Composable
private fun TextPreview(title: String, text: String, subtitle: String = "", output: String = "") {
    val lines = remember(text) { text.lines() }
    val scroll = rememberLazyListState()
    Column(Modifier.fillMaxSize().authorPanel()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = LocalDlcTextStyles.current.modalTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, style = LocalDlcTextStyles.current.muted)
            if (output.isNotEmpty()) DlcPlainTooltipBox(output) {
                Text(output, style = LocalDlcTextStyles.current.caption,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        HorizontalDivider(color = DlcColors.Border)
        Box(Modifier.weight(1f).padding(10.dp)) {
            SelectionContainer {
                LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), state = scroll) {
                    items(lines) { line ->
                        val color = when {
                            line.startsWith("+") -> DlcColors.Ok
                            line.startsWith("-") -> DlcColors.Error
                            line.trimStart().startsWith("[") -> DlcColors.Accent
                            else -> DlcColors.Text
                        }
                        Text(line, style = LocalDlcTextStyles.current.mono, color = color)
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun ReleaseHistory(state: AuthorUpdateController, project: AuthorProject) {
    val scroll = rememberLazyListState()
    if (project.releases.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(authorText("no_history"), style = LocalDlcTextStyles.current.muted)
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(end = 12.dp), state = scroll,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(project.releases, key = { it.id }) { release ->
                val date = remember(release.createdAt) {
                    runCatching {
                        Instant.parse(release.createdAt).atZone(ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                    }.getOrDefault(release.createdAt)
                }
                Column(Modifier.fillMaxWidth().authorPanel().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(release.version.label(), style = LocalDlcTextStyles.current.modalTitle,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        DlcStatusChip(authorText(release.verification),
                            if (release.verification == "passed") ChipTone.OK else ChipTone.WARN)
                        DlcButton(authorText("details"), { state.showRelease(release) }, enabled = !state.busy)
                        DlcButton(authorText("verify"), { state.verify(release) }, enabled = !state.busy)
                        DlcButton(authorText("files"), { state.browse(release) }, enabled = !state.busy)
                        DlcButton(authorText("policy"), { state.reviewPolicy(release) },
                            enabled = !state.busy && release.options != null)
                        DlcButton(authorText("reuse"), { state.historical(release) },
                            enabled = !state.busy && project.baseline != release.baseline)
                    }
                    SelectionContainer {
                        Column {
                            Text("$date   ·   " + release.archive, style = LocalDlcTextStyles.current.body)
                            Text("SHA-256  " + release.sha256, style = LocalDlcTextStyles.current.mono)
                        }
                    }
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun PolicyPreview(current: ReleaseOptions, release: PackRelease) {
    val previous = release.options ?: return
    val labels = listOf(
        authorText("platform"), authorText("hidden"), authorText("semantic"), authorText("rehearse"),
        authorText("manager"), authorText("custom"),
    )
    val rows = remember(current, previous, labels) {
        val changed = mutableListOf<String>()
        fun add(label: String, from: Any?, to: Any?) {
            if (from != to) changed += "$label:  ${from?.toString()?.ifBlank { null } ?: "—"}  →  ${to?.toString()?.ifBlank { null } ?: "—"}"
        }
        add(labels[0], current.platform, previous.platform)
        add(labels[1], current.hidden, previous.hidden)
        add(labels[2], current.semanticDc, previous.semanticDc)
        add(labels[3], current.rehearse, previous.rehearse)
        add(labels[4], current.updateManager, previous.updateManager)
        add(labels[5], current.advancedDc, previous.advancedDc)
        (current.overrides.keys + previous.overrides.keys).sorted().forEach { path ->
            add(path, current.overrides[path], previous.overrides[path])
        }
        changed.joinToString("\n")
    }
    TextPreview(authorText("policy_from", release.version.label()),
        rows.ifBlank { authorText("unchanged_policy") }, authorText("policy_note"))
}
