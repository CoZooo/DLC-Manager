package com.cozooo.dlc_manager.client.screen;

import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Box;
import com.sighs.apricityui.layout.Size;
import com.sighs.apricityui.element.Body;
import com.sighs.apricityui.element.Html;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.layout.Position;
import com.sighs.apricityui.layout.LayoutCommit;
import com.sighs.apricityui.layout.LayoutMeasureCache;
import com.sighs.apricityui.render.RectFrameCache;
import com.sighs.apricityui.render.TransformFrameCache;
import com.sighs.apricityui.style.StyleFrameCache;
import com.sighs.apricityui.viewport.ApricityViewport;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DlcUiScrollTest {
    private Element output(Document document, double height) {
        Element element = node(document.body, "");
        element.setAttribute("style", "width:200px;height:100px;padding:16px;overflow-x:hidden;overflow-y:auto");
        node(element, "").setAttribute("style", "height:" + height + "px");
        return element;
    }

    @Test void consoleScrollUsesNativeLimitWithPaddingWithoutOverscroll() {
        withDocument(newDocument(), document -> {
            Element element = output(document, 500);
            DlcUiScroll.scrollToEnd(element);
            assertEquals(400, element.getTargetScrollTop());
            assertTrue(DlcUiScroll.isAtEnd(element, 24));
            element.children.get(0).setAttribute("style", "height:540px");
            assertFalse(DlcUiScroll.isAtEnd(element, 24));
            DlcUiScroll.scrollToEnd(element);
            assertEquals(440, element.getTargetScrollTop());
        });
    }

    @Test void rebuildingAnInnerListPreservesOffsetsWithinTheNewScrollRange() {
        withDocument(newDocument(), document -> {
            Element previous = output(document, 900);
            previous.setScrollTop(350);
            previous.scrollTop = 200;
            var state = DlcUiScroll.capture(previous);
            previous.remove();
            Element rebuilt = output(document, 450);
            DlcUiScroll.restore(rebuilt, state);
            assertEquals(200, rebuilt.getScrollTop());
            assertEquals(350, rebuilt.getTargetScrollTop());
            assertEquals(450, rebuilt.scrollHeight);
            assertEquals(16 - 200, rebuilt.children.get(0).getBoundingClientRect().top - rebuilt.getBoundingClientRect().top, 0.001);

            Element shorter = output(document, 250);
            DlcUiScroll.restore(shorter, state);
            assertEquals(150, shorter.getScrollTop());
            assertEquals(150, shorter.getTargetScrollTop());

            Element returned = output(document, 450);
            DlcUiScroll.restore(returned, new DlcUiScroll.State(200, 0));
            document.stepScrollRender();
            assertTrue(returned.getScrollTop() < 200, "A restored offset must keep animating toward zero");
        });
    }

    @Test void shortOutputRemainsVisibleAndUserScrollingDisablesFollowing() {
        withDocument(newDocument(), document -> {
            Element element = output(document, 40);
            DlcUiScroll.scrollToEnd(element);
            assertEquals(0, element.getTargetScrollTop());
            assertFalse(DlcUiScroll.scrollBy(element, 100));
            element.children.get(0).setAttribute("style", "height:500px");
            assertTrue(DlcUiScroll.scrollBy(element, 100));
            assertEquals(100, element.getTargetScrollTop());
            assertFalse(DlcUiScroll.isAtEnd(element, 24));
        });
    }

    @Test void scrollByReturnsFalseAtTopAndBottomAndForInvalidDeltas() {
        withDocument(newDocument(), document -> {
            Element element = output(document, 500);
            assertFalse(DlcUiScroll.scrollBy(element, 0));
            assertFalse(DlcUiScroll.scrollBy(element, Double.NaN));
            assertFalse(DlcUiScroll.scrollBy(element, Double.POSITIVE_INFINITY));
            assertFalse(DlcUiScroll.scrollBy(element, -50));
            assertEquals(0, element.getTargetScrollTop(), 0.001);

            assertTrue(DlcUiScroll.scrollBy(element, 120));
            assertEquals(120, element.getTargetScrollTop(), 0.001);

            assertTrue(DlcUiScroll.scrollBy(element, 1000));
            assertEquals(400, element.getTargetScrollTop(), 0.001);

            assertFalse(DlcUiScroll.scrollBy(element, 50));
            assertEquals(400, element.getTargetScrollTop(), 0.001);

            assertTrue(DlcUiScroll.scrollBy(element, -80));
            assertEquals(320, element.getTargetScrollTop(), 0.001);
        });
    }

    @Test void loadingTooltipContentDoesNotPullTheSyncListBackToTheTop() throws Exception {
        var document = newDocument();
        String cssRoot = "/assets/apricityui/apricity/dlc_manager/ui/";
        try (var manager = getClass().getResourceAsStream(cssRoot + "manager.css");
             var page = getClass().getResourceAsStream(cssRoot + "page.css")) {
            document.registerStylesheet(new String(manager.readAllBytes(), StandardCharsets.UTF_8), "dlc_manager/ui/manager.css", 0);
            document.registerStylesheet(new String(page.readAllBytes(), StandardCharsets.UTF_8), "dlc_manager/ui/page.css", 1);
        }
        withDocument(document, ignored -> {
            document.body.setAttribute("class", "dlc-manager-ui");
            var shell = node(document.body, "page-shell sync-page");
            node(shell, "page-header");
            var content = node(shell, "");
            content.setAttribute("id", "page-content");
            var layout = node(content, "sync-layout");
            node(layout, "sync-types");
            var results = node(layout, "sync-results");
            var list = node(results, "page-section file-list");
            Element[] rows = new Element[80];
            var tooltip = new DlcUiTooltip(document);
            for (int i = 0; i < rows.length; i++) {
                rows[i] = node(list, "dlc-row sync-row");
                DlcUiRows.managerRow(document, rows[i], "DLC " + i, false, false);
                rows[i].setAttribute("class", "dlc-row sync-row");
                String name = "DLC " + i;
                tooltip.bind(rows[i], () -> new DlcUiTooltip.Content(name, "Description", List.of(), "Server missing"));
            }
            node(shell, "page-footer");
            document.commitPendingStyleRecalcForRender();
            document.commitRenderState();
            assertTrue(results.scrollHeight > results.getOffsetHeight() + 500,
                "Scroll area=" + results.scrollHeight + ", viewport=" + results.getOffsetHeight());
            results.scrollTop = 200;
            results.setScrollTop(500);
            double scrollHeight = results.scrollHeight;
            double viewportHeight = Box.of(results).innerSize().height();
            for (int i = 5; i < 25; i++) {
                var event = new MouseEvent("mouseenter", new Position(400, 300), 0);
                event.target = rows[i];
                rows[i].dispatchEvent(event);
                tooltip.update();
                RectFrameCache.begin();
                TransformFrameCache.begin();
                LayoutMeasureCache.begin();
                StyleFrameCache.begin();
                try {
                    if (document.commitPendingStyleRecalcForRender()) document.commitRenderStateForMotion();
                    else if (document.hasPendingRenderState()) document.commitRenderState();
                    assertEquals(scrollHeight, results.scrollHeight, 0.001, "The list's scroll extent must remain stable");
                    assertEquals(viewportHeight, Box.of(results).innerSize().height(), 0.001, "The list's viewport must remain stable");
                    document.stepScrollRender();
                    assertEquals(500, results.getTargetScrollTop(), 0.001,
                        "Tooltip layout must not erase the pending downward scroll");
                    LayoutCommit.commit(document);
                } finally {
                    StyleFrameCache.end();
                    LayoutMeasureCache.end();
                    TransformFrameCache.end();
                    RectFrameCache.end();
                }
            }
        });
    }

    private Document newDocument() {
        return new Document("dlc_manager/ui/page.html", false) {
            @Override public ApricityViewport getViewport() { return new ApricityViewport(1120, 640, 1, 1); }
            @Override public Size getViewportSize() { return new Size(1120, 640); }
        };
    }

    private void withDocument(Document document, Consumer<Document> test) {
        Document.runWithContext(document, () -> {
            document.documentElement = new Html(document);
            document.body = new Body(document);
            document.documentElement.appendChild(document.body);
            test.accept(document);
        });
    }

    private Element node(Element parent, String classes) {
        Element element = parent.appendChild(parent.document.createElement("div"));
        element.setAttribute("class", classes);
        return element;
    }
}
