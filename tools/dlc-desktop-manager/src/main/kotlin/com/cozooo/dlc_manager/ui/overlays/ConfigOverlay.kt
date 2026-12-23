package com.cozooo.dlc_manager.ui.overlays

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.model.ConfigModel
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.DlcMotion
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ButtonVariant
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcCheckbox
import com.cozooo.dlc_manager.ui.components.DlcDropdown
import com.cozooo.dlc_manager.ui.components.DlcPlainTooltipBox
import com.cozooo.dlc_manager.ui.components.DlcTextField
import com.cozooo.dlc_manager.ui.components.ModalController

@Composable
fun ConfigOverlay(
    model: ConfigModel,
    descriptionKey: String = "dlc_manager.config.local_desc",
    saveKey: String = "dlc_manager.config.local_save",
    cancelKey: String = "dlc_manager.config.local_cancel",
    modalController: ModalController,
    onSaved: (ConfigModel) -> Unit,
    onDismiss: () -> Unit,
) {
    var currentTab by remember(model) { mutableStateOf(ConfigModel.Tab.PATHS) }
    var revision by remember(model) { mutableIntStateOf(0) }
    val modified = remember(revision, model) { model.modified() }
    val shape = RoundedCornerShape(10.dp)
    val swallow = remember { MutableInteractionSource() }
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(min = 760.dp, max = 1040.dp)
            .heightIn(min = 500.dp, max = 700.dp)
            .border(BorderStroke(1.dp, Color(0x1A0F172A)), shape)
            .background(DlcColors.Panel, shape)
            .border(BorderStroke(1.dp, DlcColors.BorderStrong), shape)
            .clickable(interactionSource = swallow, indication = null) {},
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(listOf(DlcColors.Panel, DlcColors.PanelMuted)),
                    RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp),
                )
                .padding(horizontal = 22.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(tr("dlc_manager.config.menu.title"), style = LocalDlcTextStyles.current.title)
            Text(tr(descriptionKey), style = LocalDlcTextStyles.current.muted)
        }
        HorizontalDivider(color = DlcColors.Border)

        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .width(176.dp)
                    .fillMaxHeight()
                    .background(DlcColors.PanelMuted)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ConfigModel.Tab.entries.forEach { tab ->
                    val selected = tab == currentTab
                    val tabInteraction = remember(tab) { MutableInteractionSource() }
                    val tabHovered by tabInteraction.collectIsHoveredAsState()
                    val tabShape = RoundedCornerShape(6.dp)
                    val tabBg = when {
                        selected -> DlcColors.AccentSoft
                        tabHovered -> Color(0xFFEDF4FF)
                        else -> DlcColors.PanelMuted
                    }
                    val tabTextColor = when {
                        selected -> DlcColors.Text
                        tabHovered -> Color(0xFF344054)
                        else -> DlcColors.TextMuted
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(tabShape)
                            .background(tabBg, tabShape)
                            .border(
                                BorderStroke(1.dp, if (selected) Color(0xFFBBD3FF) else Color.Transparent),
                                tabShape,
                            )
                            .hoverable(tabInteraction)
                            .clickable(interactionSource = tabInteraction, indication = null) { currentTab = tab }
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                    ) {
                        Text(
                            text = tr(tab.labelKey),
                            style = LocalDlcTextStyles.current.bodyStrong.copy(
                                color = tabTextColor,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                        )
                    }
                }
            }
            VerticalDivider(color = DlcColors.Border)
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Crossfade(
                    targetState = currentTab,
                    animationSpec = tween(140, easing = DlcMotion.StandardEasing),
                    label = "configTabContent",
                ) { tab ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState)
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        model.options(tab).forEach { option ->
                            ConfigOptionRow(
                                option = option,
                                revision = revision,
                                onChanged = { revision++ },
                                onResetClick = {
                                    modalController.confirm(
                                        title = I18n.tr("dlc_manager.config.reset_title"),
                                        message = I18n.tr("dlc_manager.config.reset_prompt"),
                                        confirmText = I18n.tr("dlc_manager.config.reset_yes"),
                                        cancelText = I18n.tr("dlc_manager.config.reset_no"),
                                        richText = false,
                                        onConfirm = {
                                            option.resetToDefault()
                                            revision++
                                        },
                                    )
                                },
                            )
                        }
                    }
                }
                VerticalScrollbar(
                    adapter = rememberScrollbarAdapter(scrollState),
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                )
            }
        }

        HorizontalDivider(color = DlcColors.Border)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DlcColors.PanelMuted)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        ) {
            DlcButton(
                text = tr(cancelKey),
                onClick = {
                    if (!model.modified()) {
                        onDismiss()
                    } else {
                        modalController.confirm(
                            title = I18n.tr("dlc_manager.config.cancel_title"),
                            message = I18n.tr("dlc_manager.config.cancel_prompt"),
                            confirmText = I18n.tr("dlc_manager.config.cancel_yes"),
                            cancelText = I18n.tr("dlc_manager.config.cancel_no"),
                            richText = false,
                            onConfirm = {
                                model.loadFromConfig()
                                onDismiss()
                            },
                        )
                    }
                },
            )
            DlcButton(
                text = tr(saveKey),
                variant = ButtonVariant.PRIMARY,
                enabled = modified,
                onClick = {
                    model.applyToConfig()
                    onSaved(model)
                    onDismiss()
                },
            )
        }
    }
}

@Composable
private fun ConfigOptionRow(
    option: ConfigModel.Option,
    revision: Int,
    onChanged: () -> Unit,
    onResetClick: () -> Unit,
) {
    val isDefault = remember(revision, option) { option.isDefaultValue() }
    val comment = remember(option, I18n.currentLanguage) { option.comment() }

    DlcPlainTooltipBox(tooltip = comment) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DlcColors.PanelMuted, RoundedCornerShape(8.dp))
                .border(BorderStroke(1.dp, DlcColors.Border), RoundedCornerShape(8.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = option.label(),
                style = LocalDlcTextStyles.current.bodyStrong,
                modifier = Modifier.weight(1f),
            )
            when (option.type) {
                ConfigModel.OptionType.BOOLEAN -> {
                    val checked = remember(revision, option) { option.booleanValue }
                    DlcCheckbox(
                        checked = checked,
                        onCheckedChange = { next ->
                            option.setValueFromString(next.toString())
                            onChanged()
                        },
                        label = tr(if (checked) "dlc_manager.common.yes" else "dlc_manager.common.no"),
                        modifier = Modifier.widthIn(min = 110.dp),
                    )
                }
                ConfigModel.OptionType.INTEGER -> {
                    var draft by remember(option, revision) { mutableStateOf(option.integerValue.toString()) }
                    val min = option.min ?: Int.MIN_VALUE
                    val max = option.max ?: Int.MAX_VALUE
                    DlcTextField(
                        value = draft,
                        onValueChange = { next ->
                            draft = next
                            option.setValueFromString(next)
                            onChanged()
                        },
                        modifier = Modifier
                            .width(160.dp)
                            .onFocusChanged { state ->
                                if (!state.isFocused) {
                                    val clamped = option.integerValue.coerceIn(min, max)
                                    option.setValueFromString(clamped.toString())
                                    draft = clamped.toString()
                                    onChanged()
                                }
                            },
                    )
                }
                ConfigModel.OptionType.STRING -> {
                    var draft by remember(option, revision) { mutableStateOf(option.value) }
                    DlcTextField(
                        value = draft,
                        onValueChange = { next ->
                            draft = next
                            option.setValueFromString(next)
                            onChanged()
                        },
                        modifier = Modifier.width(320.dp),
                    )
                }
                ConfigModel.OptionType.CHOICE -> {
                    val current = remember(revision, option) { option.value }
                    val options = option.choiceValues
                    DlcDropdown(
                        selected = options.firstOrNull { it == current } ?: options.firstOrNull().orEmpty(),
                        options = options,
                        onSelect = { next ->
                            option.setValueFromString(next)
                            onChanged()
                        },
                        label = option::choiceLabel,
                        modifier = Modifier.width(260.dp),
                    )
                }
            }
            DlcButton(
                text = tr("dlc_manager.config.reset"),
                enabled = !isDefault,
                onClick = onResetClick,
            )
        }
    }
}
