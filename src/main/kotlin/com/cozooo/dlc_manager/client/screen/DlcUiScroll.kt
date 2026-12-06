package com.cozooo.dlc_manager.client.screen

import com.sighs.apricityui.init.Element
import com.sighs.apricityui.layout.ScrollLayout

internal object DlcUiScroll {
    data class State(val top: Double, val target: Double)
    @JvmStatic fun capture(element: Element) = State(element.getScrollTop(), element.targetScrollTop)

    @JvmStatic fun restore(element: Element, state: State) {
        val limit = limit(element)
        val previousTop = element.getScrollTop()
        element.scrollTop = state.top.coerceIn(0.0, limit)
        element.document.commitImmediateScroll(element, 0.0, element.scrollTop - previousTop)
        element.setScrollTop(state.target.coerceIn(0.0, limit))
        element.document.onScrollMetricsCommitted(element)
    }

    @JvmStatic fun scrollBy(element: Element, delta: Double): Boolean {
        val limit = limit(element)
        if (limit == 0.0) return false
        element.scrollTo(0.0, (element.targetScrollTop + delta).coerceIn(0.0, limit))
        return true
    }

    @JvmStatic fun scrollToEnd(element: Element) {
        element.setScrollTop(limit(element))
    }
    @JvmStatic fun isAtEnd(element: Element, tolerance: Double): Boolean = element.targetScrollTop >= limit(element) - tolerance

    private fun limit(element: Element): Double {
        if (!element.hasVerticalScrollRange()) return 0.0
        val metrics = ScrollLayout.metrics(element)
        return metrics.content().height() - metrics.port().height()
    }
}
