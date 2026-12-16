package com.cozooo.dlc_manager.client.screen

import com.sighs.apricityui.init.Document
import com.sighs.apricityui.init.Element
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

abstract class DlcFilePageScreen(page: DlcUiPage, parent: Screen?, title: Component) : DlcPageScreen(page, parent, title) {
    protected constructor(parent: Screen?, title: Component) : this(DlcUiPage.PAGE, parent, title)
    private val selections = mutableListOf<() -> Unit>()

    protected fun fileList(title: String?): Element {
        selections.clear()
        return section(title, null)
    }

    protected fun fileRow(list: Element, name: String, description: String?, checked: () -> String,
                          enabled: () -> Boolean, select: () -> Unit, open: (() -> Unit)?) {
        fileRowLine(list, name, description, checked, enabled, select, open, false)
    }

    protected fun managerRowLine(list: Element, name: String, checked: () -> String, enabled: () -> Boolean, select: () -> Unit): Element {
        return fileRowLine(list, name, null, checked, enabled, select, null, true)
    }

    private fun fileRowLine(list: Element, name: String, description: String?, checked: () -> String,
                            enabled: () -> Boolean, select: () -> Unit, open: (() -> Unit)?, managerStyle: Boolean): Element {
        val line = if (managerStyle) list.appendChild(pageDocument.createElement("div")) else node(list, "div", "page-row file-row")
        val button = action(line, "") {
            if (enabled()) { select(); syncSelections() }
        }
        val box = button.getElement()
        box.setAttribute("class", "button file-checkbox")
        box.setAttribute("role", "checkbox")
        box.setAttribute("aria-label", tr("dlc_manager.ui.select") + " " + name)
        box.setInnerHTML("<svg class=\"file-checkmark\" viewBox=\"0 0 16 16\"><path d=\"M3 8 L6.5 11.5 L13 4.5\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"></path></svg><span class=\"file-mixed\"></span>")
        if (managerStyle) {
            DlcUiRows.managerRow(pageDocument, line, name, false, false)
        } else {
            val copy = node(line, "div", "row-copy")
            text(copy, name, "row-title")
            if (!description.isNullOrBlank()) text(copy, description, "row-description")
        }
        if (open != null) {
            val document = pageDocument
            val generation = document.refreshGeneration
            line.setAttribute("class", "page-row file-row directory-row")
            line.addEventListener("dblclick") { event ->
                val target = event.target
                if (target is Element && box.contains(target)) return@addEventListener
                if (enabled() && Minecraft.getInstance().screen === this
                    && document === getLinkedDocument() && document.isCurrentGeneration(generation)) {
                    event.preventDefault()
                    Document.runWithContext(document) { open() }
                }
            }
        }
        var previous: String? = null
        val sync: () -> Unit = {
            val state = checked()
            if (state != previous) {
                previous = state
                box.setAttribute("aria-checked", state)
            }
            button.setEnabled(enabled())
        }
        selections.add(sync)
        sync()
        return line
    }

    protected fun syncSelections() { selections.forEach { it() } }
    override fun updatePage() { syncSelections() }
}
