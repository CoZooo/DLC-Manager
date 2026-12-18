package com.cozooo.dlc_manager.client.screen

import com.sighs.apricityui.init.Element
import com.sighs.apricityui.layout.ScrollLayout
import kotlin.math.abs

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
        if (!delta.isFinite() || delta == 0.0) return false
        val limit = limit(element)
        if (limit <= 0.0) return false
        val current = element.targetScrollTop.coerceIn(0.0, limit)
        val next = (current + delta).coerceIn(0.0, limit)
        if (abs(next - current) <= 1.0e-6) return false
        element.scrollTo(0.0, next)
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
