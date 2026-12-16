package com.cozooo.dlc_manager.client.screen

import java.util.concurrent.Executor

class DlcUiFrameTasks : Executor {
    private var pending = mutableListOf<Runnable>()
    private var ready: MutableList<Runnable>? = mutableListOf()

    override fun execute(task: Runnable) {
        synchronized(this) { pending.add(task) }
    }

    fun runPending() {
        val current = synchronized(this) {
            val batch = ready ?: return
            if (batch.isEmpty()) {
                ready = pending
                pending = batch
                return
            }
            ready = null
            batch
        }
        try {
            repeat(current.size) { current[it].run() }
        } finally {
            current.clear()
            synchronized(this) {
                ready = pending
                pending = current
            }
        }
    }

    fun clear() {
        synchronized(this) {
            pending.clear()
            ready?.clear()
        }
    }
}
