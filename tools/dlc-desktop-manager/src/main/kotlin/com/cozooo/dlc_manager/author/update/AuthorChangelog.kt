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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.app.AppController
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcDropdown
import com.cozooo.dlc_manager.ui.components.DlcMarkdownText
import com.cozooo.dlc_manager.ui.components.DlcTabStrip
import com.cozooo.dlc_manager.ui.components.DlcTextField
import com.cozooo.dlc_manager.ui.components.Glyph
import com.cozooo.dlc_manager.ui.components.LauncherGlyph
import com.cozooo.dlc_manager.ui.components.ToolIcon
import com.cozooo.dlc_manager.ui.components.rememberDlcTextFieldState
import java.util.Locale

private val languageCode = Regex("[a-z]{2,3}_[a-z0-9]{2,4}")
internal fun noteLocale(value: String): String? =
    value.trim().lowercase().replace('-', '_').takeIf(languageCode::matches)

private val commonLanguages = listOf(
    "zh_cn", "en_us", "zh_tw", "zh_hk", "ja_jp", "ko_kr", "de_de", "es_es", "fr_fr", "it_it",
    "pt_br", "ru_ru", "uk_ua", "en_gb", "es_mx", "pt_pt", "pl_pl", "tr_tr", "id_id", "vi_vn",
)

private fun languageName(code: String): String {
    if (code == I18n.CHINESE_LANG || code == I18n.FALLBACK_LANG) return I18n.tr("dlc_manager.language.$code")
    val locale = Locale.forLanguageTag(code.replace('_', '-'))
    return locale.getDisplayName(locale).takeUnless { it.isBlank() || it.startsWith(locale.language + " (") } ?: code
}

@Composable
private fun AddTranslation(state: AuthorUpdateController, close: () -> Unit) {
    val notes = state.options.changelog
    val first = notes.size < 2
    var original by remember { mutableStateOf(state.notesLanguage) }
    val available = commonLanguages.filterNot { if (first) it == original else it in notes }
    var target by remember(original) { mutableStateOf(available.firstOrNull().orEmpty()) }
    var custom by remember { mutableStateOf("") }
    val code = if (target.isEmpty()) noteLocale(custom) else target
    val duplicate = if (first) code == original else code in notes
    val other = authorText("notes_other")
    val styles = LocalDlcTextStyles.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (first) {
                Text(authorText("notes_source"), style = styles.bodyStrong)
                DlcDropdown(original, (listOf(original) + commonLanguages).distinct(), { original = it },
                    ::languageName, Modifier.weight(1f))
            }
            Text(authorText("notes_target"), style = styles.bodyStrong)
            DlcDropdown(target, available + "", { target = it },
                { if (it.isEmpty()) other else languageName(it) }, Modifier.weight(1f))
            DlcButton(tr("dlc_manager.common.cancel"), close, variant = ButtonVariant.GHOST)
            DlcButton(authorText("notes_add"), {
                if (code != null) state.addTranslation(code, original)
                close()
            }, enabled = state.editable && code != null && !duplicate, variant = ButtonVariant.PRIMARY)
        }
        if (target.isEmpty()) {
            DlcTextField(custom, { custom = it }, Modifier.fillMaxWidth(), placeholder = authorText("notes_code"))
            if (duplicate || (custom.isNotEmpty() && code == null)) {
                Text(authorText(if (duplicate) "notes_duplicate" else "notes_code"),
                    color = DlcColors.Warn, style = styles.caption)
            }
        }
    }
}

@Composable
internal fun AuthorChangelog(app: AppController) {
    val state = app.authorUpdates
    val project = state.project ?: return
    val notes = state.options.changelog
    val active = state.notesLanguage
    val text = notes[active].orEmpty()
    val styles = LocalDlcTextStyles.current
    val source = notes.keys.firstOrNull()
    val translating = source != null && active != source
    var adding by remember(project.id) { mutableStateOf(false) }
    var compare by remember(project.id, active, source) {
        mutableStateOf(translating && text.isEmpty() && !notes[source].isNullOrBlank())
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().authorPanel()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(authorText("notes"), style = styles.title)
                Text(state.options.target.version, Modifier.weight(1f), style = styles.muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!adding) {
                    DlcButton(onClick = { adding = true }, enabled = state.editable) {
                        LauncherGlyph(Glyph.Plus, DlcColors.Text, Modifier.size(15.dp))
                        Text(authorText("notes_translate"), style = styles.bodyStrong)
                    }
                }
            }
            if (adding) {
                HorizontalDivider(color = DlcColors.Border)
                AddTranslation(state) { adding = false }
            } else if (notes.size > 1) {
                DlcTabStrip(
                    tabs = notes.keys.toList(), selected = active, onSelect = state::selectNote,
                    label = ::languageName,
                    trailing = {
                        val title = authorText("notes_remove", languageName(active))
                        ToolIcon(Glyph.Trash2, title, size = 32.dp, danger = true, enabled = state.editable) {
                            if (text.isBlank()) state.removeTranslation(active)
                            else app.modalController.confirm(
                                title, I18n.tr("dlc_manager.author.update.notes_remove_confirm"),
                                confirmText = I18n.tr("dlc_manager.common.delete"),
                                cancelText = I18n.tr("dlc_manager.common.cancel"),
                                confirmVariant = ButtonVariant.DANGER, richText = false,
                            ) { state.removeTranslation(active) }
                        }
                    },
                )
            }
        }
        key(project.id, active) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().authorPanel()) {
                    Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(if (notes.size > 1) languageName(active) else authorText("notes_editor"),
                            style = styles.sectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f))
                        Text("Markdown", style = styles.caption)
                    }
                    HorizontalDivider(color = DlcColors.Border)
                    val editor = rememberDlcTextFieldState(text) { state.editNote(it, active) }
                    val scroll = rememberScrollState()
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        BasicTextField(
                            state = editor, enabled = state.editable, scrollState = scroll,
                            modifier = Modifier.fillMaxSize().padding(16.dp),
                            cursorBrush = SolidColor(DlcColors.Accent), textStyle = styles.body,
                            decorator = { field ->
                                Box(Modifier.fillMaxSize()) {
                                    if (editor.text.isEmpty()) Text(authorText("notes_placeholder"), style = styles.muted)
                                    field()
                                }
                            },
                        )
                        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight().authorPanel()) {
                    Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(if (compare && source != null) authorText("notes_original", languageName(source))
                            else authorText("notes_preview"), modifier = Modifier.weight(1f), style = styles.sectionTitle,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (translating) {
                            DlcButton(authorText(if (compare) "notes_preview" else "notes_compare"),
                                { compare = !compare }, variant = ButtonVariant.GHOST)
                        }
                    }
                    HorizontalDivider(color = DlcColors.Border)
                    val content = if (compare && source != null) notes.getValue(source) else text
                    key(compare) {
                        val scroll = rememberScrollState()
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp)) {
                                if (content.isBlank()) Text(authorText(if (compare) "notes_no_source" else "notes_empty"),
                                    style = styles.muted)
                                else SelectionContainer { DlcMarkdownText(content) }
                            }
                            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                        }
                    }
                }
            }
        }
    }
}
