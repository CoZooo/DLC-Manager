package com.cozooo.dlc_manager.client.screen

import java.util.function.BooleanSupplier
import java.util.function.Consumer
import java.util.function.Supplier

class DlcUiInputBinding private constructor(
    private val value: () -> String?,
    private val current: () -> Boolean,
    private val change: (String) -> Unit,
) : Runnable {
    constructor(value: Supplier<String?>, current: BooleanSupplier, change: Consumer<String>) :
        this(value::get, current::getAsBoolean, change::accept)

    companion object {
        internal fun bind(value: () -> String?, current: () -> Boolean, change: (String) -> Unit) =
            DlcUiInputBinding(value, current, change)
    }

    private var previous = value().orEmpty()

    override fun run() {
        if (!current()) return
        val next = value().orEmpty()
        if (next == previous) return
        previous = next
        change(next)
    }
}
