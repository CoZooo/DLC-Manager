package com.cozooo.dlc_manager.author

import com.cozooo.dclanguage.DcDocuments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.io.TempDir
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DcEditorDraftsTest {
    @TempDir lateinit var root: Path

    private fun state(text: String) = buildJsonObject {
        put("targetVersion", "5.0")
        put("documents", buildJsonArray {
            add(buildJsonObject {
                put("id", "1")
                put("type", "info")
                put("name", "example.dc")
                put("rawText", text)
                put("originalText", "")
                put("issues", buildJsonArray {})
                put("isDirty", true)
            })
        })
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    @Test
    fun savesStructuredDcWithUntouchedDocumentTextAndEditorState() {
        val drafts = DcEditorDrafts(root)
        val text = "# 尚未完成\r\n[basic]\r\nidentifier = 'abc\r\n  x = \"\\t\"\n"
        val document = buildJsonObject {
            put("id", "007")
            put("type", "info")
            put("name", "多语言.dc")
            put("rawText", text)
            put("originalText", "# 原文")
            put("isDirty", true)
            put("issues", buildJsonArray {
                add(buildJsonObject {
                    put("line", 3)
                    put("message", "Expected \"'\"")
                })
            })
            put("structuredModel", buildJsonObject {
                put("list", buildJsonArray {})
                put("other", JsonNull)
                put("config/a.b", "false")
            })
        }
        val state = buildJsonObject {
            put("targetVersion", "5.0")
            put("activeDocumentId", JsonNull)
            put("documents", buildJsonArray { add(document) })
        }
        drafts.save(state, "", drafts.load().text("session"))
        val file = DcDocuments.read(root.resolve("workspace.dc")).root()
        assertEquals(1, file.getNumber("format").asInt())
        val stored = file.getObject("state").getArray("documents")[0].asObject()
        assertEquals(text, stored.getString("rawText"))
        assertEquals("007", stored.getString("id"))
        assertTrue(stored.get("isDirty").asBoolean())
        assertEquals(3, stored.getArray("issues")[0].asObject().getNumber("line").asInt())
        assertTrue(stored.getObject("structuredModel").get("other").isNull)
        assertEquals(state, DcEditorDrafts(root).load()["state"])
    }

    @Test
    fun concurrentSessionsPreserveTheLatestDraftInEachWindow() {
        val drafts = DcEditorDrafts(root)
        val first = drafts.load()
        val other = DcEditorDrafts(root).load()
        drafts.save(state("first"), first.text("revision"), first.text("session"))
        val copy = drafts.save(state("second"), other.text("revision"), other.text("session"))
        val newer = drafts.save(state("second!"), other.text("revision"), other.text("session"))
        assertEquals(copy, newer)
        assertEquals(state("first"), drafts.load()["state"])
        val path = Path.of(copy.text("conflict"))
        assertEquals("conflict-${other.text("session")}.dc", path.fileName.toString())
        val recovery = AuthorDc.decodeObject(Files.readString(path))
        assertEquals(state("second!"), recovery["state"])
    }

    @Test
    fun restoresThePreviousRevisionAndNeverOverwritesAFutureFormat() {
        val drafts = DcEditorDrafts(root)
        val first = drafts.load()
        val saved = drafts.save(state("before"), "", first.text("session"))
        drafts.save(state("after"), saved.text("revision"), first.text("session"))
        val file = root.resolve("workspace.dc")
        assertEquals(state("before"), AuthorDc.decodeObject(Files.readString(root.resolve("workspace.previous.dc")))["state"])
        Files.writeString(file, "{")
        val backup = drafts.load()
        assertEquals("true", backup.text("recovered"))
        assertEquals(state("before"), backup["state"])
        drafts.save(state("fixed"), backup.text("revision"), backup.text("session"))
        assertEquals(state("fixed"), drafts.load()["state"])
        val invalid = Files.list(root).use { paths -> paths.filter { it.fileName.toString().startsWith("damaged-") }.findFirst().get() }
        assertEquals("{", Files.readString(invalid))
        assertTrue(invalid.fileName.toString().endsWith(".bak"))
        Files.writeString(file, "format = 888")
        assertFailsWith<IllegalArgumentException> { drafts.load() }
        assertEquals("format = 888", Files.readString(file))
    }

    @Test
    fun protectedBridgeSavesAndAcknowledgesFlushAcrossServerRestarts() {
        val http = HttpClient.newHttpClient()
        val server = DcEditorHostServer(lookup = ModLookupService(Properties()), draftDirectory = root)
        fun post(endpoint: String, content: JsonObject = buildJsonObject {}, token: String = server.token): HttpResponse<String> {
            val uri = URI.create("http://127.0.0.1:${server.port}/__dlc_host/$endpoint")
            val request = HttpRequest.newBuilder(uri).header(DcEditorHostServer.TOKEN_HEADER, token)
                .POST(HttpRequest.BodyPublishers.ofString(content.toString())).build()
            return http.send(request, HttpResponse.BodyHandlers.ofString())
        }
        try {
            server.start()
            assertEquals(403, post("load-draft", token = "another host").statusCode())
            val draft = Json.parseToJsonElement(post("load-draft").body()).jsonObject
            val unsaved = state("# keep\r\n[basic]\r\nidentifier = '尚未完成")
            val body = buildJsonObject {
                put("session", draft.text("session"))
                put("revision", draft.text("revision"))
                put("state", unsaved)
            }
            assertEquals(403, post("save-draft", body, "wrong").statusCode())
            runBlocking {
                assertTrue(server.flushDraft { script ->
                    launch(Dispatchers.IO) {
                        assertEquals(200, post("save-draft", body).statusCode())
                        val ack = buildJsonObject {
                            put("id", script.substringAfter("'").substringBefore("'"))
                            put("saved", true)
                        }
                        assertEquals(204, post("draft-flushed", ack).statusCode())
                    }
                })
            }
            server.stop()
            server.start()
            assertEquals(unsaved, Json.parseToJsonElement(post("load-draft").body()).jsonObject["state"])
        } finally {
            server.stop()
        }
    }
}
