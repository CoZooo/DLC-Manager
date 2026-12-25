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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cozooo.dlc_manager.client.remote.DlcRedirectEntry
import com.cozooo.dlc_manager.core.DlcType
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.model.DlcManagementListModel
import com.cozooo.dlc_manager.model.GroupCollapseModel
import com.cozooo.dlc_manager.model.PendingToggleModel
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.DlcMotion
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.ChevronIcon
import com.cozooo.dlc_manager.ui.components.DlcActionPanel
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcCheckbox
import com.cozooo.dlc_manager.ui.components.DlcDropdown
import com.cozooo.dlc_manager.ui.components.DlcFormattedText
import com.cozooo.dlc_manager.ui.components.DlcInlineBadge
import com.cozooo.dlc_manager.ui.components.DlcProgressBar
import com.cozooo.dlc_manager.ui.components.DlcTextField
import com.cozooo.dlc_manager.ui.components.DlcToolbar
import com.cozooo.dlc_manager.ui.components.DlcTooltipBox
import com.cozooo.dlc_manager.ui.components.DlcTypeBadge

@Stable
class DlcManagementShellState<T>(
    private val adapter: Adapter<T>,
    private val onApply: () -> Unit,
    private val onCancel: () -> Unit,
    private val onEnableTargets: (List<T>) -> Unit,
    private val onDisableTargets: (List<T>) -> Unit,
) {
    interface Adapter<T> {
        fun id(item: T): String
        fun displayName(item: T): String
        fun typeText(item: T): String
        fun baselineEnabled(item: T): Boolean
        fun effectiveEnabled(item: T): Boolean
        fun setEffectiveEnabled(item: T, enabled: Boolean)
        fun type(item: T): DlcType? = null
        fun folder(item: T): String = DlcManagementListModel.ROOT_GROUP
        fun folderLabel(raw: String): String =
            if (raw == DlcManagementListModel.ROOT_GROUP) I18n.tr("dlc_manager.group.root") else raw
        fun visibleType(type: DlcType): Boolean = type != DlcType.DLC_PACK
        fun canEnable(item: T): Boolean = true
        fun canDisable(item: T): Boolean = true
        fun missingDependencies(item: T): Boolean = false
        fun blocked(item: T): Boolean = false
        fun blockedText(item: T): String = ""
        fun tooltip(item: T): String = ""
        fun openRedirect(item: T) {}
    }

    val items = mutableStateListOf<T>()
    val redirectEntries = mutableStateListOf<DlcRedirectEntry>()
    val collapseModel = GroupCollapseModel()
    val model = PendingToggleModel<T>(
        items = emptyList(),
        idResolver = adapter::id,
        baselineResolver = adapter::baselineEnabled,
        enabledResolver = adapter::effectiveEnabled,
        enabledWriter = adapter::setEffectiveEnabled,
    )

    var available by mutableStateOf(true)
    var busy by mutableStateOf(false)
    var statusText by mutableStateOf("")
    var statusTooltip by mutableStateOf("")
    var searchText by mutableStateOf("")
    var typeFilter by mutableStateOf<DlcType?>(null)
    var redirectOpenHandler: (DlcRedirectEntry) -> Unit = {}
    var revision by mutableIntStateOf(0)
        private set

    fun setItems(nextItems: Collection<T>) {
        items.clear()
        items.addAll(nextItems)
        model.resetItems(items)
        val visible = visibleTypes()
        if (typeFilter != null && typeFilter !in visible) {
            typeFilter = null
        }
        revision++
    }

    fun setRedirects(nextEntries: Collection<DlcRedirectEntry>) {
        redirectEntries.clear()
        redirectEntries.addAll(nextEntries)
        revision++
    }

    fun visibleTypes(): List<DlcType> {
        val found = items.mapNotNull(adapter::type).filter(adapter::visibleType).distinct()
        return found.ifEmpty { DlcType.entries.filter(adapter::visibleType) }
    }

    fun rows(includeCollapsed: Boolean = false): List<DlcManagementListModel.Row<T>> {
        revision // track invalidation
        return buildList {
            if (typeFilter == null && redirectEntries.isNotEmpty()) {
                val collapsed = collapseModel.isCollapsed(DlcManagementListModel.REDIRECT_FOLDER_KEY)
                add(
                    DlcManagementListModel.Row.redirectHeader(
                        label = I18n.tr("dlc_manager.redirect.header"),
                        folderKey = DlcManagementListModel.REDIRECT_FOLDER_KEY,
                        collapsed = collapsed,
                    ),
                )
                if (includeCollapsed || !collapsed) {
                    redirectEntries.forEach {
                        add(DlcManagementListModel.Row.redirectItem(it, DlcManagementListModel.REDIRECT_FOLDER_KEY))
                    }
                }
            }
            addAll(
                DlcManagementListModel.rows(
                    items = items.filter { adapter.type(it) != null },
                    searchText = searchText,
                    typeFilter = typeFilter,
                    visibleTypePredicate = adapter::visibleType,
                    folderResolver = adapter::folder,
                    displayNameResolver = adapter::displayName,
                    typeResolver = adapter::type,
                    labelResolver = adapter::folderLabel,
                    collapsedPredicate = if (includeCollapsed) ({ false }) else collapseModel::isCollapsed,
                    dirtyPredicate = model::isDirty,
                ),
            )
        }
    }

    fun visibleItems(): List<T> = rows().mapNotNull { row ->
        if (row.type == DlcManagementListModel.RowType.ITEM) row.item else null
    }

    fun toggleFolder(folderKey: String) {
        collapseModel.toggle(folderKey)
        revision++
    }

    fun setSelected(item: T, selected: Boolean) {
        model.setSelected(item, selected)
        revision++
    }

    fun selectAllVisible() {
        model.selectAll(visibleItems())
        revision++
    }

    fun clearSelection() {
        model.clearSelection()
        revision++
    }

    fun invertSelectionVisible() {
        model.invertSelection(visibleItems())
        revision++
    }

    fun enableSelected() {
        val targets = model.selectedItems().filter(adapter::canEnable)
        onEnableTargets(targets)
        model.clearSelection()
        revision++
    }

    fun disableSelected() {
        val targets = model.selectedItems().filter(adapter::canDisable)
        onDisableTargets(targets)
        model.clearSelection()
        revision++
    }

    fun toggleSingle(item: T) {
        if (model.effectiveEnabled(item)) {
            onDisableTargets(listOf(item))
        } else {
            onEnableTargets(listOf(item))
        }
        model.clearSelection()
        revision++
    }

    fun openRedirect(entry: DlcRedirectEntry) = redirectOpenHandler(entry)
    fun openItemRedirect(item: T) = adapter.openRedirect(item)
    fun apply() = onApply()
    fun cancel() = onCancel()

    fun hasPendingChanges(): Boolean = model.hasPendingChanges()
    fun changedItems(): List<T> = model.changedItems()

    fun commitCurrentState() {
        model.commitCurrentState()
        revision++
    }

    fun resetChanges() {
        model.resetChanges()
        revision++
    }

    fun refreshRows() {
        revision++
    }

    fun displayName(item: T): String = adapter.displayName(item)
    fun type(item: T): DlcType? = adapter.type(item)
    fun typeText(item: T): String = adapter.typeText(item)
    fun tooltip(item: T): String = adapter.tooltip(item)
    fun blocked(item: T): Boolean = adapter.blocked(item)
    fun blockedText(item: T): String = adapter.blockedText(item)
    fun missingDependencies(item: T): Boolean = adapter.missingDependencies(item)
}

@Composable
fun <T> DlcManagementShellView(
    state: DlcManagementShellState<T>,
    topLeading: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = state.rows(includeCollapsed = true)
    val listState = rememberLazyListState()
    val hasPending = state.available && state.hasPendingChanges()
    val hasSelection = state.model.selectedIds.isNotEmpty()
    val typeOptions = listOf<DlcType?>(null) + state.visibleTypes()

    Column(modifier = modifier.fillMaxSize().background(DlcColors.Bg)) {
        DlcToolbar {
            topLeading()
            Spacer(Modifier.weight(1f))
            DlcButton(text = tr("dlc_manager.local.select_all"), enabled = state.available, onClick = state::selectAllVisible)
            DlcButton(text = tr("dlc_manager.local.select_none"), enabled = state.available, onClick = state::clearSelection)
            DlcButton(text = tr("dlc_manager.local.invert"), enabled = state.available, onClick = state::invertSelectionVisible)
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DlcColors.Panel, DlcColors.shapes.panel)
                    .border(BorderStroke(1.dp, DlcColors.Border), DlcColors.shapes.panel)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(tr("dlc_manager.local.filter"), style = LocalDlcTextStyles.current.muted)
                DlcTextField(
                    value = state.searchText,
                    onValueChange = {
                        state.searchText = it
                        state.refreshRows()
                    },
                    placeholder = tr("dlc_manager.local.search_prompt"),
                    modifier = Modifier.width(260.dp),
                )
                Text(tr("dlc_manager.local.type"), style = LocalDlcTextStyles.current.muted)
                DlcDropdown(
                    selected = state.typeFilter,
                    options = typeOptions,
                    onSelect = { next ->
                        state.typeFilter = next
                        state.clearSelection()
                    },
                    label = { type ->
                        type?.let { I18n.tr(it.getDisplayKey()) } ?: I18n.tr("dlc_manager.local.all_types")
                    },
                    modifier = Modifier.width(180.dp),
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(DlcColors.Panel, DlcColors.shapes.panel)
                    .border(BorderStroke(1.dp, DlcColors.Border), DlcColors.shapes.panel),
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
                            when (row.type) {
                                DlcManagementListModel.RowType.GROUP_HEADER -> "g:${row.groupType?.name}"
                                DlcManagementListModel.RowType.PATH_HEADER -> "p:${row.folderKey}"
                                DlcManagementListModel.RowType.REDIRECT_HEADER -> "rh:${row.folderKey}"
                                DlcManagementListModel.RowType.REDIRECT_ITEM -> "ri:${row.redirectEntry?.getRedirectUrl()}:${row.redirectEntry?.getFallbackName()}"
                                DlcManagementListModel.RowType.ITEM -> "i:${row.itemFolderKey}:${row.item?.hashCode()}"
                            }
                        },
                    ) { row ->
                        when (row.type) {
                            DlcManagementListModel.RowType.GROUP_HEADER -> {
                                val title = row.groupType?.let { tr(it.getDisplayKey()) }.orEmpty()
                                Text(
                                    text = title,
                                    style = LocalDlcTextStyles.current.sectionTitle.copy(
                                        color = if (DlcColors.launcher) DlcColors.Text else Color(0xFF31547F),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    modifier = Modifier.fillMaxWidth().padding(start = 6.dp, top = 8.dp, bottom = 4.dp),
                                )
                            }
                            DlcManagementListModel.RowType.PATH_HEADER,
                            DlcManagementListModel.RowType.REDIRECT_HEADER -> {
                                val isCollapsed = row.folderKey?.let(state.collapseModel::isCollapsed) == true
                                Box(modifier = Modifier.padding(bottom = 4.dp)) {
                                    FolderHeaderRow(
                                        label = row.label.orEmpty(),
                                        collapsed = isCollapsed,
                                        onToggle = { row.folderKey?.let(state::toggleFolder) },
                                    )
                                }
                            }
                            DlcManagementListModel.RowType.REDIRECT_ITEM -> {
                                val entry = row.redirectEntry ?: return@items
                                val isCollapsed = state.collapseModel.isCollapsed(DlcManagementListModel.REDIRECT_FOLDER_KEY)
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = !isCollapsed,
                                    enter = expandVertically(DlcMotion.expandSpec) + fadeIn(tween(200, easing = DlcMotion.StandardEasing)),
                                    exit = shrinkVertically(tween(220, easing = DlcMotion.StandardEasing)) + fadeOut(tween(150, easing = DlcMotion.StandardEasing)),
                                ) {
                                    val lang = I18n.currentLanguage
                                    val name = entry.resolveDisplayName(lang).ifBlank { entry.getRedirectUrl().orEmpty() }
                                    val rowInteraction = remember(entry) { MutableInteractionSource() }
                                    val hovered by rowInteraction.collectIsHoveredAsState()
                                    val rowBg = if (hovered) DlcColors.RowHover else DlcColors.PanelMuted
                                    val redirectShape = DlcColors.shapes.inset
                                    Box(modifier = Modifier.padding(bottom = 4.dp)) {
                                        DlcTooltipBox(tooltipProvider = { entry.resolveTip(lang) }) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(rowBg, redirectShape)
                                                    .border(BorderStroke(1.dp, DlcColors.Border), redirectShape)
                                                    .hoverable(rowInteraction)
                                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                DlcFormattedText(
                                                    text = name,
                                                    style = LocalDlcTextStyles.current.bodyStrong,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                DlcButton(
                                                    text = tr("dlc_manager.redirect.open"),
                                                    onClick = { state.openRedirect(entry) },
                                                    modifier = Modifier.width(96.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            DlcManagementListModel.RowType.ITEM -> {
                                val item = row.item ?: return@items
                                val isCollapsed = row.itemFolderKey?.let(state.collapseModel::isCollapsed) == true
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = !isCollapsed,
                                    enter = expandVertically(DlcMotion.expandSpec) + fadeIn(tween(200, easing = DlcMotion.StandardEasing)),
                                    exit = shrinkVertically(tween(220, easing = DlcMotion.StandardEasing)) + fadeOut(tween(150, easing = DlcMotion.StandardEasing)),
                                ) {
                                    Box(modifier = Modifier.padding(bottom = 4.dp)) {
                                        DlcItemRow(state = state, item = item)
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
        }

        DlcActionPanel {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DlcButton(
                        text = tr("dlc_manager.local.apply_changes"),
                        variant = ButtonVariant.PRIMARY,
                        enabled = hasPending && !state.busy,
                        onClick = state::apply,
                    )
                    DlcButton(
                        text = tr("dlc_manager.local.cancel_changes"),
                        enabled = hasPending && !state.busy,
                        onClick = state::cancel,
                    )
                    if (hasSelection) {
                        DlcButton(
                            text = tr("dlc_manager.local.enable_selected"),
                            variant = ButtonVariant.PRIMARY,
                            enabled = state.available && !state.busy,
                            onClick = state::enableSelected,
                        )
                        DlcButton(
                            text = tr("dlc_manager.local.disable_selected"),
                            enabled = state.available && !state.busy,
                            onClick = state::disableSelected,
                        )
                    }
                }
                if (hasPending) {
                    Text(
                        text = tr("dlc_manager.pending.unapplied_changes"),
                        style = LocalDlcTextStyles.current.caption.copy(
                            color = DlcColors.Warn,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (state.busy) {
                DlcProgressBar(progress = null, modifier = Modifier.width(180.dp))
            }
            DlcTooltipBox(tooltip = state.statusTooltip) {
                Text(
                    text = state.statusText,
                    style = LocalDlcTextStyles.current.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val AccentBarShape = RoundedCornerShape(999.dp)

@Composable
internal fun FolderHeaderRow(
    label: String,
    collapsed: Boolean,
    onToggle: () -> Unit,
) {
    val rotation by animateFloatAsState(
        targetValue = if (collapsed) 180f else 0f,
        animationSpec = tween(180, easing = DlcMotion.StandardEasing),
        label = "folderChevron",
    )
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val shape = DlcColors.shapes.control
    val btnBg = if (hovered || focused) DlcColors.RowHover else Color.Transparent
    val btnBorder = if (hovered || focused) DlcColors.BorderHover else Color.Transparent
    val labelColor = if (DlcColors.launcher) DlcColors.TextMuted else Color(0xFF475467)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = interaction, indication = null, onClick = onToggle)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(start = 12.dp, end = 4.dp, top = 3.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = LocalDlcTextStyles.current.caption.copy(
                color = labelColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .size(width = 28.dp, height = 26.dp)
                .clip(shape)
                .background(btnBg, shape)
                .border(BorderStroke(1.dp, btnBorder), shape),
            contentAlignment = Alignment.Center,
        ) {
            ChevronIcon(modifier = Modifier.size(14.dp).rotate(rotation), color = labelColor)
        }
    }
}

@Composable
private fun <T> DlcItemRow(
    state: DlcManagementShellState<T>,
    item: T,
) {
    val selected = state.model.isSelected(item)
    val enabled = state.model.effectiveEnabled(item)
    val dirty = state.model.isDirty(item)
    val blocked = state.blocked(item)
    val missingDeps = state.missingDependencies(item)
    val interaction = remember(item) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val accentColor = when {
        dirty -> DlcColors.RowAccentPending
        blocked || missingDeps -> DlcColors.Error
        enabled -> DlcColors.RowAccentEnabled
        else -> DlcColors.Panel.copy(alpha = 0f)
    }
    val rowBg = when {
        hovered -> DlcColors.RowHover
        selected -> DlcColors.RowSelectedNeutral
        else -> DlcColors.Panel
    }
    val rowBorder = if (selected) DlcColors.SelectionBorder else Color.Transparent

    DlcTooltipBox(tooltipProvider = { state.tooltip(item) }) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(rowBg, DlcColors.shapes.row)
                .border(BorderStroke(1.dp, rowBorder), DlcColors.shapes.row)
                .hoverable(interaction)
                .pointerInput(item) {
                    detectTapGestures(onDoubleTap = { state.openItemRedirect(item) })
                }
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DlcCheckbox(
                checked = selected,
                onCheckedChange = { state.setSelected(item, it) },
            )
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(24.dp)
                    .background(accentColor, AccentBarShape),
            )
            DlcFormattedText(
                text = state.displayName(item),
                style = LocalDlcTextStyles.current.bodyStrong,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (dirty) {
                DlcInlineBadge(
                    text = tr("dlc_manager.pending.apply"),
                    bg = DlcColors.PendingBadgeBg,
                    border = DlcColors.RowAccentPending,
                    fg = DlcColors.TogglePendingText,
                )
            }
            if (blocked) {
                val blockedLabel = state.blockedText(item).ifBlank { tr("dlc_manager.status.blocked") }
                DlcInlineBadge(
                    text = blockedLabel,
                    bg = DlcColors.PresetDisabledBadgeBg,
                    border = DlcColors.PresetDisabledBadgeBorder,
                    fg = DlcColors.PresetDisabledBadgeText,
                )
            }
            DlcTypeBadge(
                type = state.type(item),
                text = state.typeText(item),
            )
            DlcButton(
                text = tr(if (enabled) "dlc_manager.toggle.on" else "dlc_manager.toggle.off"),
                variant = when {
                    dirty -> ButtonVariant.TOGGLE_PENDING
                    enabled -> ButtonVariant.TOGGLE_ON
                    else -> ButtonVariant.TOGGLE_OFF
                },
                enabled = state.available && !state.busy,
                onClick = { state.toggleSingle(item) },
                modifier = Modifier.width(96.dp),
            )
        }
    }
}
