package com.cozooo.dlc_manager.author;

import com.sun.net.httpserver.HttpServer;
import javafx.application.Platform;
import javafx.concurrent.Worker;
import javafx.scene.web.WebEngine;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class DlcFxModLookupTest {
    @Test
    void bundledSettingsMatchBuildInputsWithoutPackagingTheSourceFile() throws Exception {
        assertNull(DlcFxModLookup.class.getResource("/META-INF/dlc-manager/mod-lookup.properties"));
        Properties local = new Properties();
        Path file = Path.of("mod-lookup.properties");
        if (Files.isRegularFile(file)) {
            try (var reader = Files.newBufferedReader(file)) {
                local.load(reader);
            }
        }
        Properties bundled = DlcFxModLookup.loadSettings();
        for (String name : new String[]{"MOD_INDEX_URL", "MOD_SEARCH_API_BASE", "MOD_SEARCH_API_KEY",
                "MOD_SEARCH_AUTH_MODE", "MOD_SEARCH_AUTH_HEADER", "MOD_SEARCH_AUTH_QUERY_PARAM"}) {
            String expected = Files.isRegularFile(file) ? local.getProperty(name) : System.getenv(name);
            if (expected == null || expected.isBlank()) expected = "";
            assertTrue(expected.equals(bundled.getProperty(name, "")), name);
        }
    }

    @Test
    void refusesRequestsOutsideTheCatalog() {
        DlcFxModLookup lookup = new DlcFxModLookup(new Properties());
        for (String url : new String[]{
                "https://api.modrinth.com.example.org/v2/search",
                "https://api.modrinth.com/v2/user/private",
                "https://api.curseforge.com/v1/mods/123/files/123/download-url",
                "https://api.curseforge.com/v1/mods/../users",
                "http://localhost:8080/"
        }) {
            assertThrows(IllegalArgumentException.class, () -> lookup.fetch(url, ""));
        }
        assertThrows(IllegalArgumentException.class,
                () -> lookup.fetch("https://api.modrinth.com/v2/search", "{}"));
    }

    @Test
    void dictionaryAndFallbackUseSeparateCredentialsAndRoutes() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                String key = exchange.getRequestHeaders().getFirst("X-API-Key");
                String response = exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + key;
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            String origin = "http://127.0.0.1:" + server.getAddress().getPort();
            Properties settings = new Properties();
            settings.setProperty("MOD_INDEX_URL", origin + "/dict.csv");
            settings.setProperty("MOD_SEARCH_API_BASE", origin + "/api/");
            settings.setProperty("MOD_SEARCH_API_KEY", "test-token");
            DlcFxModLookup lookup = new DlcFxModLookup(settings);
            assertEquals(2, lookup.publicSettings().size());
            assertEquals(origin + "/api", lookup.publicSettings().get("backendBaseUrl"));
            assertEquals("GET /dict.csv null", lookup.fetch(origin + "/dict.csv", "").text());
            assertEquals("GET /api/v1/search?q=abc test-token", lookup.fetch(origin + "/api/v1/search?q=abc", "").text());
            assertEquals("POST /api/v1/resolve test-token", lookup.fetch(origin + "/api/v1/resolve", "{}").text());
            assertEquals("GET /api/v1/versions test-token", lookup.fetch(origin + "/api/v1/versions", "").text());
            assertThrows(IllegalArgumentException.class, () -> lookup.fetch(origin + "/api/other", ""));
            assertThrows(IllegalArgumentException.class, () -> lookup.fetch(origin + "/api/v1/resolve", ""));
            assertThrows(IllegalArgumentException.class, () -> lookup.fetch(origin + "/dict.csv?x", ""));
        } finally {
            server.stop(0);
        }
    }

    private static WebEngine openEditor() throws Exception {
        try {
            Platform.startup(() -> {});
        } catch (IllegalStateException alreadyRunning) {
        }
        CompletableFuture<WebEngine> loaded = new CompletableFuture<>();
        Platform.runLater(() -> {
            WebEngine engine = new WebEngine();
            DlcFxDcEditorLauncher.installBridge(engine, () -> null, "en_us");
            engine.getLoadWorker().stateProperty().addListener((observable, previous, state) -> {
                if (state == Worker.State.SUCCEEDED) loaded.complete(engine);
                if (state == Worker.State.FAILED) loaded.completeExceptionally(engine.getLoadWorker().getException());
            });
            engine.load(DlcFxDcEditorLauncher.indexUrl("en_us"));
        });
        return loaded.get(15, TimeUnit.SECONDS);
    }

    @Test
    void embeddedEditorReceivesAsyncRepliesAndHonorsCancellation() throws Exception {
        WebEngine engine = openEditor();
        assertEquals("object", script(engine, "typeof window.dlcEditorHost"));
        assertEquals("backendBaseUrl,externalIndexUrl",
                script(engine, "Object.keys(JSON.parse(dlcEditorHost.modLookupConfig())).sort().join(',')"));
        script(engine, """
                window.replies = [];
                const cb = { complete(status, text) { replies.push(status); } };
                dlcEditorHost.requestModLookup('cancel', 'https://invalid.example/', '', cb);
                dlcEditorHost.cancelModLookup('cancel');
                dlcEditorHost.requestModLookup('reply', 'https://invalid.example/', '', cb);
                """);
        awaitScript(engine, "replies.length && !!document.querySelector('.toolbar')");
        assertEquals("502", script(engine, "replies.join(',')"));
        assertTrue((boolean) script(engine, "document.styleSheets.length > 0"));
    }

    @Test
    void webViewDisplaysWebpAtItsOriginalDimensions() throws Exception {
        WebEngine engine = openEditor();
        script(engine, """
                window.icon = new Image();
                icon.src = 'data:image/webp;base64,' +
                  'UklGRjwAAABXRUJQVlA4IDAAAADQAQCdASoCAAIAAgA0JaACdLoB+AADsAD+8MQL/yC5YXXI1/8gP+QH/ID/+PIAAAA=';
                """);
        awaitScript(engine, "icon.complete");
        assertEquals(2, script(engine, "icon.naturalWidth"));
        assertEquals(2, script(engine, "icon.naturalHeight"));
    }

    @Test
    void shiftPreservesOnlyCancelledCompositionInModSearch() throws Exception {
        WebEngine engine = openEditor();
        awaitScript(engine, "!!document.querySelector('.type-item[data-type=remote]')");
        script(engine, "document.querySelector('.type-item[data-type=remote]').click()");
        awaitScript(engine, "!!document.querySelector('.type-item.selected[data-type=remote]')");
        script(engine, "document.querySelector('.welcome-actions button').click()");
        awaitScript(engine, "!!document.querySelector('.mod-lookup-trigger')");
        script(engine, "document.querySelector('.mod-lookup-trigger').click()");
        awaitScript(engine, "!!document.querySelector('.mod-lookup-search-box input:enabled')");
        assertEquals("function,function", script(engine, "[typeof Response, typeof AbortController].join(',')"));
        script(engine, """
                const search = document.querySelector('.mod-lookup-search-box input');
                search.focus();
                window.compose = (draft, shift, commit) => {
                  const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
                  const before = search.value;
                  const emit = (type, data) => search.dispatchEvent(new CompositionEvent(type, { bubbles:true, data }));
                  emit('compositionstart', '');
                  emit('compositionupdate', draft);
                  set.call(search, before + draft);
                  search.dispatchEvent(new InputEvent('input', { bubbles:true, isComposing:true, data:draft }));
                  if (shift) search.dispatchEvent(new KeyboardEvent('keydown',
                    { bubbles:true, key:'Shift', shiftKey:true, isComposing:true }));
                  set.call(search, before + commit);
                  search.dispatchEvent(new InputEvent('input', { bubbles:true, isComposing:true,
                    inputType:commit ? 'insertFromComposition' : 'deleteCompositionText' }));
                  emit('compositionend', commit);
                  return search.value;
                };
                """);
        assertEquals("钠", script(engine, "compose('na', false, '钠')"));
        assertEquals("钠", script(engine, "compose('cancel', false, '')"));
        assertEquals("钠sodium", script(engine, "compose('sodium', true, '')"));
        assertEquals("钠sodium中文", script(engine, "compose('zhongwen', true, '中文')"));
        script(engine, "document.querySelector('.mod-lookup-clear-btn').click()");
        awaitScript(engine, "search.value === ''");
    }

    private static void awaitScript(WebEngine engine, String condition) throws Exception {
        for (int i = 0; i < 100; i++) {
            if (Boolean.TRUE.equals(script(engine, condition))) return;
            Thread.sleep(50);
        }
        throw new AssertionError("Timed out waiting for " + condition);
    }

    private static Object script(WebEngine engine, String js) throws Exception {
        FutureTask<Object> call = new FutureTask<>(() -> engine.executeScript(js));
        Platform.runLater(call);
        return call.get(5, TimeUnit.SECONDS);
    }
}
