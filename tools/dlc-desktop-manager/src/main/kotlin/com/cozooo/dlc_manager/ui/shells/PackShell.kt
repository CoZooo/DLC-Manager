package com.cozooo.dlc_manager.ui.shells

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.model.PackActionState
import com.cozooo.dlc_manager.model.PackRowState
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcActionPanel
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcDropdown
import com.cozooo.dlc_manager.ui.components.DlcFormattedText
import com.cozooo.dlc_manager.ui.components.DlcMarkdownText
import com.cozooo.dlc_manager.ui.components.DlcProgressBar
import com.cozooo.dlc_manager.ui.components.DlcToolbar
import java.util.Locale

data class PackVersionOption(
    val key: String,
    val text: String,
    val selected: Boolean,
)

@Composable
fun <G> PackShellView(
    groups: List<G>,
    keyOf: (G) -> String,
    actionState: PackActionState,
    countText: String,
    operationStatus: String,
    statusText: String,
    progressVisible: Boolean,
    progressValue: Float?,
    onRefresh: () -> Unit,
    onImport: () -> Unit,
    onImportUrl: () -> Unit,
    onApply: () -> Unit,
    onCancel: () -> Unit,
    rowContent: @Composable (index: Int, total: Int, group: G) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()

    Column(modifier = modifier.fillMaxSize().background(DlcColors.Bg)) {
        DlcToolbar {
            DlcButton(
                text = tr("dlc_manager.pack.refresh"),
                variant = ButtonVariant.PRIMARY,
                enabled = !actionState.refreshDisabled,
                onClick = onRefresh,
            )
            DlcButton(
                text = tr("dlc_manager.pack.import"),
                enabled = !actionState.importDisabled,
                onClick = onImport,
            )
            DlcButton(
                text = tr("dlc_manager.pack.import_url"),
                enabled = !actionState.importUrlDisabled,
                onClick = onImportUrl,
            )
            if (countText.isNotBlank()) {
                Text(countText, style = LocalDlcTextStyles.current.muted)
            }
            Spacer(Modifier.weight(1f))
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .background(DlcColors.Panel, DlcColors.shapes.panel)
                .border(BorderStroke(1.dp, DlcColors.Border), DlcColors.shapes.panel),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = groups,
                    key = { _, g -> keyOf(g) },
                ) { index, group ->
                    rowContent(index, groups.size, group)
                }
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
            )
        }

        DlcActionPanel {
            DlcButton(
                text = tr(actionState.applyTextKey),
                variant = ButtonVariant.PRIMARY,
                enabled = !actionState.applyDisabled,
                onClick = onApply,
            )
            if (actionState.cancelVisible) {
                DlcButton(
                    text = tr(actionState.cancelTextKey),
                    enabled = !actionState.cancelDisabled,
                    onClick = onCancel,
                )
            }
            if (progressVisible) {
                DlcProgressBar(progress = progressValue, modifier = Modifier.width(200.dp))
            }
            if (operationStatus.isNotBlank()) {
                Text(
                    text = operationStatus,
                    style = LocalDlcTextStyles.current.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.weight(1f))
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
fun PackRowCard(
    state: PackRowState,
    title: String,
    author: String,
    description: String,
    icon: ImageBitmap?,
    iconFallback: String,
    versionOptions: List<PackVersionOption>,
    selectedVersion: PackVersionOption?,
    actionText: String,
    onSelectVersion: (PackVersionOption) -> Unit,
    onOpenHomepage: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggleInstall: () -> Unit,
    onDelete: () -> Unit,
    onOpenIssue: () -> Unit,
    onOpenSponsor: () -> Unit,
) {
    val interaction = remember(title) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val rowBg = if (hovered) DlcColors.RowHover else DlcColors.PanelMuted
    val cardShape = DlcColors.shapes.panel
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg, cardShape)
            .border(BorderStroke(1.dp, DlcColors.Border), cardShape)
            .hoverable(interaction)
            .pointerInput(title) {
                detectTapGestures(onDoubleTap = { if (state.showHomepageHint) onOpenHomepage() })
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            DlcButton(
                text = "▲",
                enabled = state.showMoveUp,
                onClick = onMoveUp,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                modifier = Modifier.alpha(if (state.showMoveUp) 1f else 0.25f).width(28.dp),
            )
            DlcButton(
                text = "▼",
                enabled = state.showMoveDown,
                onClick = onMoveDown,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                modifier = Modifier.alpha(if (state.showMoveDown) 1f else 0.25f).width(28.dp),
            )
        }

        val iconShape = DlcColors.shapes.artwork
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(iconShape)
                .background(if (DlcColors.launcher) DlcColors.PanelMuted else Color(0xFFEEF2F7), iconShape)
                .border(BorderStroke(1.dp, DlcColors.Border), iconShape),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) {
                Image(
                    bitmap = icon,
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(60.dp),
                )
            } else {
                val initial = iconFallback.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "P"
                Text(
                    text = initial.uppercase(Locale.ROOT),
                    style = LocalDlcTextStyles.current.title.copy(
                        color = if (DlcColors.launcher) DlcColors.TextMuted else Color(0xFF475467),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DlcFormattedText(
                    text = title,
                    style = LocalDlcTextStyles.current.bodyStrong.copy(fontSize = 14.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (state.showHomepageHint) {
                    Text(
                        text = tr("dlc_manager.pack.double_click_homepage"),
                        style = LocalDlcTextStyles.current.caption.copy(
                            color = if (DlcColors.launcher) DlcColors.TextMuted else Color(0xFF5F7FB4),
                            fontSize = 11.sp,
                        ),
                    )
                }
            }
            DlcFormattedText(text = author, style = LocalDlcTextStyles.current.caption)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = tr("dlc_manager.pack.version_prefix"),
                    style = LocalDlcTextStyles.current.caption.copy(
                        color = if (DlcColors.launcher) DlcColors.TextMuted else Color(0xFF5F7FB4),
                    ),
                )
                val fallback = selectedVersion ?: versionOptions.firstOrNull() ?: PackVersionOption("", "", true)
                DlcDropdown(
                    selected = fallback,
                    options = versionOptions.ifEmpty { listOf(fallback) },
                    onSelect = { opt -> if (!opt.selected) onSelectVersion(opt) },
                    label = { it.text },
                    enabled = state.canSwitchVersion,
                    pill = true,
                    modifier = Modifier.widthIn(min = 136.dp, max = 220.dp),
                )
            }
            DlcMarkdownText(text = description, style = LocalDlcTextStyles.current.caption)
        }

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DlcButton(text = actionText, onClick = onToggleInstall, modifier = Modifier.width(100.dp))
                DlcButton(text = tr("dlc_manager.common.delete"), variant = ButtonVariant.DANGER, onClick = onDelete, modifier = Modifier.width(100.dp))
            }
            if (state.showIssueAction || state.showSponsorAction) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.showIssueAction) {
                        DlcButton(text = tr("dlc_manager.pack.feedback"), onClick = onOpenIssue, modifier = Modifier.width(100.dp))
                    }
                    if (state.showSponsorAction) {
                        DlcButton(text = tr("dlc_manager.pack.support_author"), onClick = onOpenSponsor, modifier = Modifier.width(100.dp))
                    }
                }
            }
        }
    }
}
