package com.cozooo.dlc_manager.ui.shells

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.model.GroupCollapseModel
import com.cozooo.dlc_manager.model.RemoteDownloadListModel
import com.cozooo.dlc_manager.model.SelectionModel
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.DlcMotion
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.ChevronIcon
import com.cozooo.dlc_manager.ui.components.ChipTone
import com.cozooo.dlc_manager.ui.components.DlcActionPanel
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcCheckbox
import com.cozooo.dlc_manager.ui.components.DlcDropdown
import com.cozooo.dlc_manager.ui.components.DlcFormattedText
import com.cozooo.dlc_manager.ui.components.DlcProgressBar
import com.cozooo.dlc_manager.ui.components.DlcStatusChip
import com.cozooo.dlc_manager.ui.components.DlcToolbar
import com.cozooo.dlc_manager.ui.components.DlcTooltipBox

@Stable
class RemoteDownloadShellState<T>(
    private val adapter: Adapter<T>,
    private val onRefresh: () -> Unit,
    private val onDownloadMissing: () -> Unit,
    private val onDownloadSelected: () -> Unit,
    private val onCancelBatch: () -> Unit,
    private val itemActionFactory: (T) -> (() -> Unit)?,
) {
    interface Adapter<T> {
        fun id(item: T): String
        fun title(item: T): String
        fun type(item: T): DlcType?
        fun folder(item: T): String
        fun missing(item: T): Boolean
        fun hidden(item: T): Boolean = false
        fun tooltip(item: T): String = ""
        fun itemActionVisible(item: T): Boolean = missing(item)
        fun itemActionDisabled(item: T): Boolean = false
        fun itemActionDanger(item: T): Boolean = false
        fun itemActionText(item: T): String = I18n.tr("dlc_manager.server.download")
        fun progress(item: T): Float = Float.NaN
        fun progressText(item: T): String = ""
    }

    val items = mutableStateListOf<T>()
    val selectionModel = SelectionModel(adapter::id)
    val collapseModel = GroupCollapseModel()

    var available by mutableStateOf(true)
    var busy by mutableStateOf(false)
    var cancelVisible by mutableStateOf(false)
    var countText by mutableStateOf("")
    var statusText by mutableStateOf("")
    var totalProgress: Float? by mutableStateOf(null)
    var totalProgressText by mutableStateOf("")
    var typeFilter by mutableStateOf<DlcType?>(null)
    var revision by mutableIntStateOf(0)
        private set

    fun setItems(nextItems: Collection<T>) {
        items.clear()
        items.addAll(nextItems)
        selectionModel.pruneTo(items)
        val types = visibleTypes()
        if (typeFilter != null && typeFilter !in types) {
            typeFilter = null
        }
        revision++
    }

    fun visibleTypes(): List<DlcType> {
        val found = items.mapNotNull(adapter::type).distinct()
        return found.ifEmpty { DlcType.entries }
    }

    fun rows(includeCollapsed: Boolean = false): List<RemoteDownloadListModel.Row<T>> {
        revision
        return RemoteDownloadListModel.rows(
            items = items,
            typeFilter = typeFilter,
            folderResolver = adapter::folder,
            typeResolver = adapter::type,
            hiddenPredicate = adapter::hidden,
            collapsedPredicate = if (includeCollapsed) ({ false }) else collapseModel::isCollapsed,
            labelResolver = { raw ->
                if (raw == RemoteDownloadListModel.ROOT_GROUP) I18n.tr("dlc_manager.group.root") else raw
            },
        )
    }

    fun visibleItems(): List<T> = rows().mapNotNull {
        if (it.type == RemoteDownloadListModel.RowType.ITEM) it.item else null
    }

    fun selectedItems(): List<T> = selectionModel.selectedItems(items).filter(adapter::missing)
    fun selectedIds(): List<String> = selectedItems().map(adapter::id).filter(String::isNotBlank)

    fun toggleFolder(key: String) {
        collapseModel.toggle(key)
        revision++
    }

    fun setSelected(item: T, selected: Boolean) {
        selectionModel.setSelected(item, selected)
        revision++
    }

    fun selectAllVisible() {
        selectionModel.selectAll(visibleItems(), adapter::missing)
        revision++
    }

    fun clearSelection() {
        selectionModel.clear()
        revision++
    }

    fun invertSelectionVisible() {
        selectionModel.invertVisible(visibleItems(), adapter::missing)
        revision++
    }

    fun refresh() = onRefresh()
    fun downloadMissing() = onDownloadMissing()
    fun downloadSelected() = onDownloadSelected()
    fun cancelBatch() = onCancelBatch()
    fun refreshRows() { revision++ }
    fun missingCount(): Int = items.count(adapter::missing)

    fun adapter() = adapter
    fun actionFor(item: T): (() -> Unit)? = itemActionFactory(item)
}

@Composable
fun <T> RemoteDownloadShellView(
    state: RemoteDownloadShellState<T>,
    modifier: Modifier = Modifier,
) {
    val rows = state.rows(includeCollapsed = true)
    val listState = rememberLazyListState()
    val adapter = state.adapter()
    val hasSelection = state.selectedIds().isNotEmpty()
    val typeOptions = listOf<DlcType?>(null) + state.visibleTypes()

    Column(modifier = modifier.fillMaxSize().background(DlcColors.Bg)) {
        DlcToolbar {
            DlcButton(
                text = tr("dlc_manager.server.refresh_download_list"),
                variant = ButtonVariant.PRIMARY,
                enabled = state.available && !state.busy,
                onClick = state::refresh,
            )
            Text(tr("dlc_manager.local.type"), style = LocalDlcTextStyles.current.muted)
            DlcDropdown(
                selected = state.typeFilter,
                options = typeOptions,
                onSelect = { next ->
                    state.typeFilter = next
                    state.clearSelection()
                },
                label = { type -> type?.let { I18n.tr(it.getDisplayKey()) } ?: I18n.tr("dlc_manager.local.all_types") },
                modifier = Modifier.width(170.dp),
            )
            Text(state.countText, style = LocalDlcTextStyles.current.muted)
            Spacer(Modifier.weight(1f))
            DlcButton(text = tr("dlc_manager.local.select_all"), enabled = state.available, onClick = state::selectAllVisible)
            DlcButton(text = tr("dlc_manager.local.select_none"), enabled = state.available, onClick = state::clearSelection)
            DlcButton(text = tr("dlc_manager.local.invert"), enabled = state.available, onClick = state::invertSelectionVisible)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .background(DlcColors.Panel, RoundedCornerShape(8.dp))
                .border(BorderStroke(1.dp, DlcColors.Border), RoundedCornerShape(8.dp)),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.Top,
            ) {
                items(
                    items = rows,
                    key = { row ->
                        if (row.type == RemoteDownloadListModel.RowType.GROUP) {
                            "g:${row.groupKey}"
                        } else {
                            "i:${row.groupKey}:${row.item?.let(adapter::id)}"
                        }
                    },
                ) { row ->
                    if (row.type == RemoteDownloadListModel.RowType.GROUP) {
                        val isCollapsed = state.collapseModel.isCollapsed(row.groupKey)
                        val rotation by animateFloatAsState(
                            targetValue = if (isCollapsed) 180f else 0f,
                            animationSpec = tween(180, easing = DlcMotion.StandardEasing),
                            label = "remoteChevron",
                        )
                        val headerInteraction = remember(row.groupKey) { MutableInteractionSource() }
                        val headerHovered by headerInteraction.collectIsHoveredAsState()
                        val btnBg = if (headerHovered) DlcColors.AccentHover else DlcColors.AccentHover.copy(alpha = 0f)
                        val btnBorder = if (headerHovered) Color(0xFFD5E2F7) else Color(0xFFD5E2F7).copy(alpha = 0f)
                        val btnShape = RoundedCornerShape(6.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 4.dp)
                                .clickable(interactionSource = headerInteraction, indication = null) { state.toggleFolder(row.groupKey) }
                                .hoverable(headerInteraction)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = row.groupLabel.orEmpty(),
                                style = LocalDlcTextStyles.current.caption.copy(
                                    color = Color(0xFF475467),
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                modifier = Modifier
                                    .size(width = 28.dp, height = 26.dp)
                                    .clip(btnShape)
                                    .background(btnBg, btnShape)
                                    .border(BorderStroke(1.dp, btnBorder), btnShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                ChevronIcon(modifier = Modifier.size(14.dp).rotate(rotation), color = Color(0xFF475467))
                            }
                        }
                    } else {
                        val item = row.item ?: return@items
                        val isCollapsed = state.collapseModel.isCollapsed(row.groupKey)
                        androidx.compose.animation.AnimatedVisibility(
                            visible = !isCollapsed,
                            enter = expandVertically(DlcMotion.expandSpec) + fadeIn(tween(200, easing = DlcMotion.StandardEasing)),
                            exit = shrinkVertically(tween(220, easing = DlcMotion.StandardEasing)) + fadeOut(tween(150, easing = DlcMotion.StandardEasing)),
                        ) {
                            val missing = adapter.missing(item)
                            val selected = missing && state.selectionModel.isSelected(item)
                            val progress = adapter.progress(item)
                            val showProgress = !progress.isNaN()
                            val actionVisible = adapter.itemActionVisible(item)
                            val action = state.actionFor(item)
                            val rowInteraction = remember(adapter.id(item)) { MutableInteractionSource() }
                            val hovered by rowInteraction.collectIsHoveredAsState()
                            val rowBg = when {
                                hovered -> DlcColors.RowHover
                                selected -> DlcColors.RowSelectedNeutral
                                else -> DlcColors.Panel
                            }
                            val rowBorder = if (selected) Color(0xFFBBD3FF) else Color(0xFFBBD3FF).copy(alpha = 0f)
                            val rowShape = RoundedCornerShape(5.dp)
                            Box(modifier = Modifier.padding(bottom = 4.dp)) {
                                DlcTooltipBox(tooltipProvider = { adapter.tooltip(item) }) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(rowBg, rowShape)
                                            .border(BorderStroke(1.dp, rowBorder), rowShape)
                                            .hoverable(rowInteraction)
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        DlcCheckbox(
                                            checked = selected,
                                            enabled = missing && !state.busy,
                                            onCheckedChange = { state.setSelected(item, it) },
                                        )
                                        DlcStatusChip(
                                            text = tr(if (missing) "dlc_manager.status.missing" else "dlc_manager.status.present"),
                                            tone = if (missing) ChipTone.ERROR else ChipTone.OK,
                                            modifier = Modifier.width(62.dp),
                                        )
                                        DlcFormattedText(
                                            text = adapter.title(item),
                                            style = LocalDlcTextStyles.current.bodyStrong,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (showProgress) {
                                            Text(
                                                text = adapter.progressText(item),
                                                style = LocalDlcTextStyles.current.caption,
                                                textAlign = TextAlign.End,
                                                modifier = Modifier.width(40.dp),
                                            )
                                            DlcProgressBar(progress = progress, modifier = Modifier.width(96.dp))
                                        }
                                        if (actionVisible) {
                                            DlcButton(
                                                text = adapter.itemActionText(item),
                                                variant = if (adapter.itemActionDanger(item)) ButtonVariant.DANGER else ButtonVariant.DEFAULT,
                                                enabled = !adapter.itemActionDisabled(item) && action != null,
                                                onClick = { action?.invoke() },
                                                modifier = Modifier.width(86.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
            )
        }

        DlcActionPanel {
            DlcButton(
                text = tr("dlc_manager.server.download_missing"),
                variant = ButtonVariant.PRIMARY,
                enabled = state.available && !state.busy,
                onClick = state::downloadMissing,
            )
            DlcButton(
                text = tr("dlc_manager.common.download_selected"),
                enabled = state.available && !state.busy && hasSelection,
                onClick = state::downloadSelected,
            )
            Spacer(Modifier.weight(1f))
            if (state.cancelVisible) {
                DlcButton(
                    text = tr("dlc_manager.common.cancel"),
                    variant = ButtonVariant.DANGER,
                    enabled = state.available,
                    onClick = state::cancelBatch,
                )
            }
            if (state.busy || state.totalProgress != null) {
                DlcProgressBar(progress = state.totalProgress, modifier = Modifier.width(180.dp))
            }
            if (state.totalProgressText.isNotBlank()) {
                Text(state.totalProgressText, style = LocalDlcTextStyles.current.muted)
            }
            Text(
                text = state.statusText,
                style = LocalDlcTextStyles.current.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
