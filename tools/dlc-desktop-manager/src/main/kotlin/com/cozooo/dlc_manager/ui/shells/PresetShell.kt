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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.client.preset.DlcPresetStatus
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.model.PresetFlow
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.ChipTone
import com.cozooo.dlc_manager.ui.components.DlcActionPanel
import com.cozooo.dlc_manager.ui.components.DlcInlineBadge
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcFormattedText
import com.cozooo.dlc_manager.ui.components.DlcProgressBar
import com.cozooo.dlc_manager.ui.components.DlcStatusChip
import com.cozooo.dlc_manager.ui.components.DlcToolbar
import com.cozooo.dlc_manager.ui.components.DlcTooltipBox
import com.cozooo.dlc_manager.ui.components.ModalController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Stable
class PresetShellState<T>(
    private val scope: CoroutineScope,
    private val modalController: ModalController,
    private val adapter: Adapter<T>,
) {
    data class ApplyResult<T>(
        val entries: List<T>,
        val dlcChanged: Boolean,
        val statusText: String,
    )

    interface Adapter<T> {
        fun available(): Boolean
        fun unavailableStatusText(): String
        suspend fun load(): List<T>
        suspend fun apply(pending: Map<String, Boolean>): ApplyResult<T>
        fun id(entry: T): String
        fun enabled(entry: T): Boolean
        fun alarm(entry: T): Boolean
        fun displayName(entry: T, lang: String): String
        fun tip(entry: T, lang: String): String
        fun displayStatus(entry: T, flow: PresetFlow<T>): DlcPresetStatus
        fun blockerNames(entry: T, entries: List<T>, flow: PresetFlow<T>, lang: String): List<String>
        fun afterApplied(result: ApplyResult<T>)
    }

    val entries = mutableStateListOf<T>()
    val flow = PresetFlow(adapter::id, adapter::enabled)
    var statusText by mutableStateOf(adapter.unavailableStatusText())
    var busy by mutableStateOf(false)
    var loadedForCurrentContext = false
    var revision by mutableIntStateOf(0)
        private set

    fun onContextChanged(message: String? = null) {
        loadedForCurrentContext = false
        entries.clear()
        flow.clear()
        statusText = message?.takeIf { it.isNotBlank() } ?: adapter.unavailableStatusText()
        revision++
    }

    fun onTabSelected() {
        if (!adapter.available() || loadedForCurrentContext) {
            revision++
            return
        }
        refreshAsync()
    }

    fun hasPendingChanges(): Boolean = flow.hasPendingChanges()

    fun applyPendingChanges() {
        if (hasPendingChanges()) applyAsync()
    }

    fun cancelPendingChanges() {
        if (!hasPendingChanges()) return
        flow.clear()
        statusText = I18n.tr("dlc_manager.status.canceled_value", I18n.tr("dlc_manager.local.cancel_changes"))
        revision++
    }

    fun clearAll() {
        flow.setAll(entries.toList(), false)
        statusText = I18n.tr("dlc_manager.pending.apply")
        revision++
    }

    fun refreshAsync() {
        if (!adapter.available()) {
            statusText = adapter.unavailableStatusText()
            revision++
            return
        }
        loadedForCurrentContext = true
        busy = true
        statusText = I18n.tr("dlc_manager.status.loading")
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { adapter.load() } }
            busy = false
            result.onSuccess { loaded ->
                flow.clear()
                entries.clear()
                entries.addAll(loaded)
                statusText = if (entries.isEmpty()) I18n.tr("dlc_manager.preset.none") else I18n.tr("dlc_manager.status.loaded")
            }.onFailure { err ->
                statusText = I18n.tr("dlc_manager.status.load_failed", err.message ?: err.javaClass.simpleName)
            }
            revision++
        }
    }

    fun applyAsync() {
        if (!flow.hasPendingChanges()) {
            statusText = I18n.tr("dlc_manager.status.select_list_item")
            return
        }
        val pending = flow.pendingChanges()
        busy = true
        statusText = I18n.tr("dlc_manager.status.applying")
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { adapter.apply(pending) } }
            busy = false
            result.onSuccess { applied ->
                flow.clear()
                entries.clear()
                entries.addAll(applied.entries)
                statusText = applied.statusText.ifBlank { I18n.tr("dlc_manager.status.apply_done") }
                revision++
                adapter.afterApplied(applied)
            }.onFailure { err ->
                statusText = I18n.tr("dlc_manager.status.apply_failed", err.message ?: err.javaClass.simpleName)
                revision++
            }
        }
    }

    fun toggleEntry(entry: T) {
        val nextEnabled = !flow.effectiveEnabled(entry)
        val lang = I18n.currentLanguage
        if (nextEnabled) {
            val blockers = adapter.blockerNames(entry, entries.toList(), flow, lang)
            if (blockers.isNotEmpty()) {
                statusText = I18n.tr("dlc_manager.preset.blocked_by", blockers.joinToString(", "))
                revision++
                return
            }
        }
        if (nextEnabled && adapter.alarm(entry)) {
            val tip = adapter.tip(entry, lang).ifBlank { I18n.tr("dlc_manager.preset.alarm_confirm") }
            modalController.confirm(
                title = I18n.tr("dlc_manager.preset.alarm_title"),
                message = tip,
                onConfirm = {
                    flow.setPending(entry, true)
                    statusText = I18n.tr("dlc_manager.pending.apply")
                    revision++
                },
            )
            return
        }
        flow.setPending(entry, nextEnabled)
        statusText = I18n.tr("dlc_manager.pending.apply")
        revision++
    }

    fun adapter() = adapter
    fun available(): Boolean = adapter.available()
}

@Composable
fun <T> PresetShellView(
    state: PresetShellState<T>,
    modifier: Modifier = Modifier,
) {
    val lang by I18n.language.collectAsState()
    val adapter = state.adapter()
    state.revision // recomposition trigger
    val available = state.available()
    val hasPending = state.hasPendingChanges()
    val enabledCount = state.entries.count { state.flow.effectiveEnabled(it) }
    val listState = rememberLazyListState()

    Column(modifier = modifier.fillMaxSize().background(DlcColors.Bg)) {
        DlcToolbar {
            DlcButton(
                text = tr("dlc_manager.preset.refresh"),
                variant = ButtonVariant.PRIMARY,
                enabled = available && !state.busy,
                onClick = state::refreshAsync,
            )
            Text(
                text = if (state.entries.isEmpty() && !state.loadedForCurrentContext) "" else tr("dlc_manager.preset.count", state.entries.size, enabledCount),
                style = LocalDlcTextStyles.current.muted,
            )
            Spacer(Modifier.weight(1f))
            DlcButton(
                text = tr("dlc_manager.preset.clear_all"),
                enabled = available && !state.busy,
                onClick = state::clearAll,
            )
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
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(
                    items = state.entries,
                    key = { adapter.id(it) },
                ) { entry ->
                    val status = adapter.displayStatus(entry, state.flow)
                    val pending = state.flow.isPending(entry)
                    val effectiveEnabled = state.flow.effectiveEnabled(entry)
                    val rowInteraction = remember(adapter.id(entry)) { MutableInteractionSource() }
                    val hovered by rowInteraction.collectIsHoveredAsState()
                    val rowBg = if (hovered) DlcColors.RowHover else DlcColors.Panel
                    val presetRowShape = RoundedCornerShape(5.dp)
                    DlcTooltipBox(
                        tooltipProvider = {
                            val blockers = adapter.blockerNames(entry, state.entries.toList(), state.flow, lang)
                            buildString {
                                val tip = adapter.tip(entry, lang)
                                if (tip.isNotBlank()) append(tip)
                                blockers.forEach { blocker ->
                                    if (isNotEmpty()) append("\n\n")
                                    append("§4").append(I18n.tr("dlc_manager.preset.conflict", blocker)).append("§r")
                                }
                            }
                        },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(rowBg, presetRowShape)
                                .border(BorderStroke(1.dp, Color.Transparent), presetRowShape)
                                .hoverable(rowInteraction)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val (labelKey, tone) = when (status) {
                                DlcPresetStatus.ON -> "dlc_manager.preset.status_on" to ChipTone.OK
                                DlcPresetStatus.PART -> "dlc_manager.preset.status_part" to ChipTone.WARN
                                DlcPresetStatus.OFF -> "dlc_manager.preset.status_off" to ChipTone.NEUTRAL
                            }
                            DlcStatusChip(text = tr(labelKey), tone = tone, modifier = Modifier.width(64.dp))
                            DlcFormattedText(
                                text = adapter.displayName(entry, lang),
                                style = LocalDlcTextStyles.current.bodyStrong,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (pending) {
                                DlcInlineBadge(
                                    text = tr("dlc_manager.pending.apply"),
                                    bg = DlcColors.PendingBadgeBg,
                                    border = DlcColors.RowAccentPending,
                                    fg = DlcColors.TogglePendingText,
                                )
                            }
                            DlcButton(
                                text = tr(if (effectiveEnabled) "dlc_manager.preset.disable" else "dlc_manager.preset.enable"),
                                variant = when {
                                    pending -> ButtonVariant.TOGGLE_PENDING
                                    effectiveEnabled -> ButtonVariant.TOGGLE_ON
                                    else -> ButtonVariant.TOGGLE_OFF
                                },
                                enabled = available && !state.busy,
                                onClick = { state.toggleEntry(entry) },
                                modifier = Modifier.width(96.dp),
                            )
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
                text = tr("dlc_manager.preset.apply"),
                variant = ButtonVariant.PRIMARY,
                enabled = available && hasPending && !state.busy,
                onClick = state::applyPendingChanges,
            )
            DlcButton(
                text = tr("dlc_manager.local.cancel_changes"),
                enabled = available && hasPending && !state.busy,
                onClick = state::cancelPendingChanges,
            )
            if (hasPending) {
                Text(
                    text = tr("dlc_manager.pending.unapplied_changes"),
                    style = LocalDlcTextStyles.current.caption.copy(
                        color = DlcColors.Warn,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
            Spacer(Modifier.weight(1f))
            if (state.busy) {
                DlcProgressBar(progress = null, modifier = Modifier.width(160.dp))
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
