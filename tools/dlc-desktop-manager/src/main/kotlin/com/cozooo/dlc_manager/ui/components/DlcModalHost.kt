package com.cozooo.dlc_manager.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.DlcMotion
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles

data class ModalAction(
    val label: String,
    val variant: ButtonVariant = ButtonVariant.DEFAULT,
    val dismissOnClick: Boolean = true,
    val onClick: () -> Unit,
)

sealed interface ModalContent {
    data class Dialog(
        val title: String,
        val message: String,
        val richText: Boolean = true,
        val actions: List<ModalAction>,
    ) : ModalContent

    data class UrlInput(
        val title: String,
        val urlLabel: String,
        val urlPlaceholder: String,
        val fileNameLabel: String,
        val fileNamePlaceholder: String,
        val confirmLabel: String,
        val cancelLabel: String,
        val onSubmit: (url: String, fileName: String) -> Unit,
    ) : ModalContent

    data class Custom(val content: @Composable (dismiss: () -> Unit) -> Unit) : ModalContent
}

@Stable
class ModalController {
    var active: ModalContent? by mutableStateOf(null)
        private set

    val isShowing: Boolean
        get() = active != null

    internal var isOverlayTransitionActive by mutableStateOf(false)

    val isVisibleOrAnimating: Boolean
        get() = isShowing || isOverlayTransitionActive

    fun show(content: ModalContent) {
        if (active == null) {
            active = content
        }
    }

    fun showReplace(content: ModalContent) {
        active = content
    }

    fun dismiss() {
        active = null
    }

    fun alert(
        title: String,
        message: String,
        confirmText: String = I18n.tr("dlc_manager.confirm_yes"),
        richText: Boolean = false,
        onConfirm: () -> Unit = {},
    ) {
        show(
            ModalContent.Dialog(
                title = title,
                message = message,
                richText = richText,
                actions = listOf(ModalAction(confirmText, ButtonVariant.PRIMARY, onClick = onConfirm)),
            ),
        )
    }

    fun confirm(
        title: String,
        message: String,
        confirmText: String = I18n.tr("dlc_manager.confirm_yes"),
        cancelText: String = I18n.tr("dlc_manager.confirm_no"),
        confirmVariant: ButtonVariant = ButtonVariant.PRIMARY,
        richText: Boolean = true,
        onCancel: () -> Unit = {},
        onConfirm: () -> Unit,
    ) {
        show(
            ModalContent.Dialog(
                title = title,
                message = message,
                richText = richText,
                actions = listOf(
                    ModalAction(cancelText, ButtonVariant.DEFAULT, onClick = onCancel),
                    ModalAction(confirmText, confirmVariant, onClick = onConfirm),
                ),
            ),
        )
    }

    fun openLink(
        title: String,
        message: String,
        cancelText: String = I18n.tr("dlc_manager.common.cancel"),
        copyText: String = I18n.tr("dlc_manager.redirect.copy"),
        openText: String = I18n.tr("dlc_manager.redirect.open"),
        onCopy: () -> Unit,
        onOpen: () -> Unit,
    ) {
        show(
            ModalContent.Dialog(
                title = title,
                message = message,
                richText = true,
                actions = listOf(
                    ModalAction(cancelText, ButtonVariant.DEFAULT) {},
                    ModalAction(copyText, ButtonVariant.DEFAULT, onClick = onCopy),
                    ModalAction(openText, ButtonVariant.PRIMARY, onClick = onOpen),
                ),
            ),
        )
    }
}

@Composable
fun DlcModalHost(controller: ModalController) {
    var lastContent by remember { mutableStateOf<ModalContent?>(null) }
    val active = controller.active
    if (active != null) {
        lastContent = active
    }
    val swallow = remember { MutableInteractionSource() }
    val transitionState = remember { MutableTransitionState(false) }
    transitionState.targetState = active != null
    AnimatedVisibility(
        visibleState = transitionState,
        enter = fadeIn(tween(160, easing = DlcMotion.StandardEasing)),
        exit = fadeOut(tween(130, easing = DlcMotion.StandardEasing)),
    ) {
        DisposableEffect(controller) {
            controller.isOverlayTransitionActive = true
            onDispose { controller.isOverlayTransitionActive = false }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(DlcColors.OverlayScrim)
                .clickable(interactionSource = swallow, indication = null) {}
                .padding(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier.animateEnterExit(
                    enter = scaleIn(initialScale = 0.96f, animationSpec = tween(200, easing = DlcMotion.StandardEasing)),
                    exit = scaleOut(targetScale = 0.97f, animationSpec = tween(130, easing = DlcMotion.StandardEasing)),
                ),
            ) {
                when (val current = lastContent) {
                    is ModalContent.Dialog -> DialogCard(current) { controller.dismiss() }
                    is ModalContent.UrlInput -> UrlInputCard(current) { controller.dismiss() }
                    is ModalContent.Custom -> current.content { controller.dismiss() }
                    null -> Unit
                }
            }
        }
    }
}

@Composable
private fun DialogCard(dialog: ModalContent.Dialog, dismiss: () -> Unit) {
    val shape = DlcColors.shapes.compactDialog
    val swallow = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .widthIn(min = 380.dp, max = 600.dp)
            .heightIn(max = 520.dp)
            .shadow(16.dp, shape)
            .background(DlcColors.Panel, shape)
            .border(BorderStroke(1.dp, DlcColors.Border), shape)
            .clickable(interactionSource = swallow, indication = null) {}
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(text = dialog.title, style = LocalDlcTextStyles.current.modalTitle)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            if (dialog.richText) {
                DlcFormattedText(text = dialog.message, style = LocalDlcTextStyles.current.body)
            } else {
                Text(text = dialog.message, style = LocalDlcTextStyles.current.body)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            dialog.actions.forEach { action ->
                DlcButton(
                    text = action.label,
                    variant = action.variant,
                    onClick = {
                        if (action.dismissOnClick) dismiss()
                        action.onClick()
                    },
                    modifier = Modifier.widthIn(min = 76.dp),
                )
            }
        }
    }
}

@Composable
private fun UrlInputCard(prompt: ModalContent.UrlInput, dismiss: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var fileName by remember { mutableStateOf("") }
    val shape = DlcColors.shapes.compactDialog
    val swallow = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .widthIn(min = 460.dp, max = 560.dp)
            .shadow(16.dp, shape)
            .background(DlcColors.Panel, shape)
            .border(BorderStroke(1.dp, DlcColors.Border), shape)
            .clickable(interactionSource = swallow, indication = null) {}
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = prompt.title, style = LocalDlcTextStyles.current.modalTitle)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = prompt.urlLabel, style = LocalDlcTextStyles.current.caption)
            DlcTextField(
                value = url,
                onValueChange = { url = it },
                placeholder = prompt.urlPlaceholder,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = prompt.fileNameLabel, style = LocalDlcTextStyles.current.caption)
            DlcTextField(
                value = fileName,
                onValueChange = { fileName = it },
                placeholder = prompt.fileNamePlaceholder,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.padding(top = 2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        ) {
            DlcButton(text = prompt.cancelLabel, onClick = dismiss)
            DlcButton(
                text = prompt.confirmLabel,
                variant = ButtonVariant.PRIMARY,
                onClick = {
                    dismiss()
                    prompt.onSubmit(url, fileName)
                },
            )
        }
    }
}
