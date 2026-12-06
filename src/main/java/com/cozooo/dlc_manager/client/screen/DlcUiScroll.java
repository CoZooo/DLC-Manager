package com.cozooo.dlc_manager.client.screen;

import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.ScrollLayout;

final class DlcUiScroll {
    private DlcUiScroll() {}

    record State(double top, double target) {}
    static State capture(Element element) { return new State(element.getScrollTop(), element.getTargetScrollTop()); }

    static void restore(Element element, State state) {
        double limit = limit(element);
        double previousTop = element.getScrollTop();
        element.scrollTop = clamp(state.top(), limit);
        element.document.commitImmediateScroll(element, 0, element.scrollTop - previousTop);
        element.setScrollTop(clamp(state.target(), limit));
        element.document.onScrollMetricsCommitted(element);
    }

    static boolean scrollBy(Element element, double delta) {
        double limit = limit(element);
        if (limit == 0) return false;
        element.scrollTo(0, clamp(element.getTargetScrollTop() + delta, limit));
        return true;
    }

    static void scrollToEnd(Element element) {
        element.setScrollTop(limit(element));
    }
    static boolean isAtEnd(Element element, double tolerance) {
        return element.getTargetScrollTop() >= limit(element) - tolerance;
    }

    private static double limit(Element element) {
        if (!element.hasVerticalScrollRange()) return 0;
        var metrics = ScrollLayout.metrics(element);
        return metrics.content().height() - metrics.port().height();
    }

    private static double clamp(double offset, double limit) {
        return Math.max(0, Math.min(limit, offset));
    }
}
