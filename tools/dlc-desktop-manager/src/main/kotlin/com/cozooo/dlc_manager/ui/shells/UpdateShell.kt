package com.cozooo.dlc_manager.ui.shells

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.client.update.DlcUpdateRowPlanner
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.ChipTone
import com.cozooo.dlc_manager.ui.components.DlcActionPanel
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcMarkdownText
import com.cozooo.dlc_manager.ui.components.DlcProgressBar
import com.cozooo.dlc_manager.ui.components.DlcStatusChip
import com.cozooo.dlc_manager.ui.components.DlcToolbar

object UpdateRowFormatting {
    enum class Tag { MANAGER, AVAILABLE, ROLLED_BACK, HISTORY }
    enum class Action { NONE, APPLY, REAPPLY, ROLLBACK }

    fun describeTransition(item: DlcUpdateRowPlanner.UpdateRow): String {
        val baseLabel = "${item.displayOldVersion.orEmpty()} -> ${item.displayNewVersion.orEmpty()}"
        if (item.type == DlcUpdateRowPlanner.Type.MANAGER) {
            return I18n.tr("dlc_manager.update.manager_prefix") + baseLabel
        }
        val meta = item.meta
        val sourceBase = meta.baseOld
        val sourceDlc = meta.dlcOld
        val targetBase = meta.baseNew?.takeIf { it.isNotBlank() } ?: sourceBase
        val targetDlc = meta.dlcNew?.takeIf { it.isNotBlank() } ?: sourceDlc
        val baseChanged = normalizeVersion(sourceBase) != normalizeVersion(targetBase)
        val dlcChanged = normalizeVersion(sourceDlc) != normalizeVersion(targetDlc)
        return when {
            baseChanged && !dlcChanged -> {
                val prefixKey = if (sourceDlc.isNullOrBlank() && targetDlc.isNullOrBlank()) {
                    "dlc_manager.pack_update.version"
                } else {
                    "dlc_manager.update.base_prefix"
                }
                I18n.tr(prefixKey) + "${normalizeVersion(sourceBase)} -> ${normalizeVersion(targetBase)}"
            }
            !baseChanged && dlcChanged ->
                I18n.tr("dlc_manager.update.dlc_prefix") + "${normalizeVersion(sourceDlc)} -> ${normalizeVersion(targetDlc)}"
            else -> baseLabel
        }
    }

    fun tagFor(item: DlcUpdateRowPlanner.UpdateRow): Tag = when {
        item.type == DlcUpdateRowPlanner.Type.MANAGER -> Tag.MANAGER
        item.action == DlcUpdateRowPlanner.Action.UPDATE -> Tag.AVAILABLE
        item.action == DlcUpdateRowPlanner.Action.REUPDATE -> Tag.ROLLED_BACK
        else -> Tag.HISTORY
    }

    fun actionFor(item: DlcUpdateRowPlanner.UpdateRow): Action = when (item.action) {
        DlcUpdateRowPlanner.Action.UPDATE -> Action.APPLY
        DlcUpdateRowPlanner.Action.REUPDATE -> Action.REAPPLY
        DlcUpdateRowPlanner.Action.ROLLBACK, DlcUpdateRowPlanner.Action.MANAGER_ROLLBACK -> Action.ROLLBACK
        DlcUpdateRowPlanner.Action.NONE -> Action.NONE
    }

    private fun normalizeVersion(value: String?): String =
        if (value.isNullOrBlank()) "1.0.0" else value.trim()
}

@Composable
fun <T> UpdateShellView(
    versionText: String,
    rollbackInfo: String,
    updateHint: String,
    rows: List<T>,
    transitionText: (T) -> String,
    changelogOf: (T) -> String,
    tagOf: (T) -> UpdateRowFormatting.Tag,
    actionOf: (T) -> UpdateRowFormatting.Action,
    onPerformAction: (T) -> Unit,
    available: Boolean,
    busy: Boolean,
    extraActionEnabled: Boolean,
    progressVisible: Boolean,
    progressValue: Float?,
    statusText: String,
    refreshText: String = tr("dlc_manager.update.check_local"),
    importText: String = tr("dlc_manager.update.import_package"),
    importUrlText: String = tr("dlc_manager.update.import_url"),
    extraActionText: String = tr("dlc_manager.pack_update.check_button"),
    onRefresh: () -> Unit,
    onImport: () -> Unit,
    onImportUrl: () -> Unit,
    onExtraAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeChangelog by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val changelogScroll = rememberScrollState()
    val controlsEnabled = available && !busy

    Column(modifier = modifier.fillMaxSize().background(DlcColors.Bg)) {
        DlcToolbar {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                Text(versionText, style = LocalDlcTextStyles.current.bodyStrong)
                if (rollbackInfo.isNotBlank()) {
                    Text(rollbackInfo, style = LocalDlcTextStyles.current.caption)
                }
                if (updateHint.isNotBlank()) {
                    Text(updateHint, style = LocalDlcTextStyles.current.caption)
                }
            }
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(tr("dlc_manager.update.version_list_header"), style = LocalDlcTextStyles.current.sectionTitle)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(DlcColors.Panel, RoundedCornerShape(8.dp))
                        .border(BorderStroke(1.dp, DlcColors.Border), RoundedCornerShape(8.dp)),
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                        contentPadding = PaddingValues(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(rows) { _, row ->
                            UpdateRowCard(
                                tag = tagOf(row),
                                transition = transitionText(row),
                                action = actionOf(row),
                                busy = busy,
                                onHover = { activeChangelog = changelogOf(row) },
                                onAction = { onPerformAction(row) },
                            )
                        }
                    }
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(listState),
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(tr("dlc_manager.update.changelog_header"), style = LocalDlcTextStyles.current.sectionTitle)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(DlcColors.Panel, RoundedCornerShape(8.dp))
                        .border(BorderStroke(1.dp, DlcColors.Border), RoundedCornerShape(8.dp)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(changelogScroll)
                            .padding(14.dp),
                    ) {
                        if (activeChangelog.isBlank()) {
                            Text(tr("dlc_manager.update.changelog_prompt"), style = LocalDlcTextStyles.current.muted)
                        } else {
                            DlcMarkdownText(text = activeChangelog)
                        }
                    }
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(changelogScroll),
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
                    )
                }
            }
        }

        DlcActionPanel {
            DlcButton(text = refreshText, variant = ButtonVariant.PRIMARY, enabled = controlsEnabled, onClick = onRefresh)
            DlcButton(text = importText, enabled = controlsEnabled, onClick = onImport)
            DlcButton(text = importUrlText, enabled = controlsEnabled, onClick = onImportUrl)
            DlcButton(
                text = extraActionText,
                variant = ButtonVariant.PRIMARY,
                enabled = controlsEnabled && extraActionEnabled,
                onClick = onExtraAction,
            )
            Spacer(Modifier.weight(1f))
            if (progressVisible) {
                DlcProgressBar(progress = progressValue, modifier = Modifier.width(180.dp))
            }
            Text(
                text = statusText,
                style = LocalDlcTextStyles.current.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun UpdateRowCard(
    tag: UpdateRowFormatting.Tag,
    transition: String,
    action: UpdateRowFormatting.Action,
    busy: Boolean,
    onHover: () -> Unit,
    onAction: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(hovered) {
        if (hovered) onHover()
    }
    val (tagKey, tone) = when (tag) {
        UpdateRowFormatting.Tag.MANAGER -> "dlc_manager.update.tag_manager" to ChipTone.NEUTRAL
        UpdateRowFormatting.Tag.AVAILABLE -> "dlc_manager.update.tag_available" to ChipTone.OK
        UpdateRowFormatting.Tag.ROLLED_BACK -> "dlc_manager.update.tag_rolled_back" to ChipTone.WARN
        UpdateRowFormatting.Tag.HISTORY -> "dlc_manager.update.tag_history" to ChipTone.NEUTRAL
    }

    val rowBg = if (hovered) DlcColors.FileRowHover else DlcColors.Panel
    val rowShape = RoundedCornerShape(6.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .hoverable(interaction)
            .background(rowBg, rowShape)
            .border(BorderStroke(1.dp, if (hovered) Color(0xFFD5E2F7) else DlcColors.Border), rowShape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DlcStatusChip(text = tr(tagKey), tone = tone)
        Text(
            text = transition,
            style = LocalDlcTextStyles.current.bodyStrong,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        when (action) {
            UpdateRowFormatting.Action.APPLY -> DlcButton(
                text = tr("dlc_manager.update.apply"),
                variant = ButtonVariant.PRIMARY,
                enabled = !busy,
                onClick = onAction,
            )
            UpdateRowFormatting.Action.REAPPLY -> DlcButton(
                text = tr("dlc_manager.update.reapply"),
                variant = ButtonVariant.PRIMARY,
                enabled = !busy,
                onClick = onAction,
            )
            UpdateRowFormatting.Action.ROLLBACK -> DlcButton(
                text = tr("dlc_manager.update.rollback"),
                variant = ButtonVariant.DANGER,
                enabled = !busy,
                onClick = onAction,
            )
            UpdateRowFormatting.Action.NONE -> Unit
        }
    }
}
