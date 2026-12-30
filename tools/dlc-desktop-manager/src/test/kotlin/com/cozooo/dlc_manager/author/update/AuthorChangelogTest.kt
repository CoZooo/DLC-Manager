package com.cozooo.dlc_manager.author.update

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.client.update.DlcUpdateManifest
import com.cozooo.dlc_manager.client.update.DlcUpdatePackage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AuthorChangelogTest {
    @TempDir lateinit var temp: Path
    private val store get() = AuthorWorkspace(temp.resolve("projects"))

    private fun createPack(name: String): AuthorProject {
        val source = temp.resolve(name).createDirectories()
        val project = store.create(name, source, temp.resolve("out"))
        source.resolve("guide.txt").writeText("New content")
        return project
    }

    private suspend fun AuthorUpdateController.awaitDone() {
        withTimeout(15_000) { while (busy) delay(10) }
        assertTrue(error.isEmpty(), error)
    }

    private suspend fun CoroutineScope.withProject(block: suspend AuthorUpdateController.() -> Unit) {
        val controller = AuthorUpdateController(this, store)
        try {
            controller.start(null)
            controller.awaitDone()
            controller.block()
        } finally {
            controller.shutdown()
        }
    }

    private suspend fun AuthorUpdateController.export(): DlcUpdateManifest {
        showChanges()
        edit(options.copy(rehearse = false))
        reviewChanges()
        awaitDone()
        assertEquals(AuthorPage.REVIEW, page)
        publish()
        awaitDone()
        val release = assertNotNull(project).releases.single()
        return assertNotNull(DlcUpdatePackage.fromZip(release.archive)).manifest
    }

    @Test
    fun aSingleNoteIsShownForEveryPlayerWithoutAddingTranslations() = runBlocking {
        createPack("A")
        withProject {
            showChangelog()
            assertEquals(AuthorPage.CHANGELOG, page)
            val note = "## 新增\n\n- **地图**\n- 修复 \"#42\""
            editNote(note)
            val manifest = export()
            assertEquals(listOf(note), manifest.changelog.values.toList())
            assertEquals(note, manifest.resolveChangelog("zh_cn"))
            assertEquals(note, manifest.resolveChangelog("ja_jp"))
        }
    }

    @Test
    fun emptyNotesAreOmittedFromTheManifest() = runBlocking {
        createPack("A")
        withProject {
            showChangelog()
            editNote("Draft")
            editNote(" \n\t")
            val manifest = export()
            assertTrue(manifest.changelog.isEmpty())
            val release = assertNotNull(project).releases.single()
            assertFalse(DcDocuments.readText(store.manifest(release)).root().has("changelog"))
        }
    }

    @Test
    fun translationsAutosaveOnTheEditorPageAndSurviveReopeningAndExport() = runBlocking {
        createPack("A")
        val notes = mapOf("zh_cn" to "更新\n\n- 修复", "en_us" to "## Update\n\n- Fix", "ja_jp" to "更新内容\n\n- 修正")
        withProject {
            showChangelog()
            val original = notesLanguage
            editNote(notes.getValue(original))
            for ((language, note) in notes - original) {
                addTranslation(language)
                assertEquals(language, notesLanguage)
                editNote(note)
            }
            selectNote(original)
            assertEquals(notes.getValue(original), options.changelog[notesLanguage])
            addTranslation("ja_jp")
            assertEquals(notes, options.changelog)
            withTimeout(10_000) { while (dirty || busy) delay(20) }
            assertEquals(AuthorPage.CHANGELOG, page)
            assertEquals(notes, store.projects().single().draft?.changelog)
        }
        withProject {
            showChangelog()
            selectNote("ja_jp")
            assertEquals("ja_jp", notesLanguage)
            assertEquals(notes, options.changelog)
            val manifest = export()
            assertEquals(notes, manifest.changelog)
            assertEquals(notes["ja_jp"], manifest.resolveChangelog("ja_jp"))
            assertEquals(notes["en_us"], manifest.resolveChangelog("fr_fr"))
        }
    }

    @Test
    fun choosingTheOriginalLanguageKeepsTheTextAndBlankTranslationsDoNotChangeTheFallback() = runBlocking {
        createPack("A")
        withProject {
            edit(options.copy(rehearse = false))
            showChangelog()
            editNote("更新内容")
            addTranslation("JA-JP", original = "zh_cn")
            assertEquals("ja_jp", notesLanguage)
            assertEquals("更新内容", options.changelog["zh_cn"])
            editNote("更新履歴")
            addTranslation("JA_jp")
            addTranslation("not a language")
            assertEquals("更新履歴", options.changelog["ja_jp"])
            addTranslation("en_us")
            editNote("  ")
            reviewChanges()
            awaitDone()
            assertEquals(AuthorPage.REVIEW, page)
            publish()
            awaitDone()
            val release = assertNotNull(project).releases.single()
            val result = assertNotNull(DlcUpdatePackage.fromZip(release.archive)).manifest
            assertEquals(setOf("zh_cn", "ja_jp"), result.changelog.keys)
            assertEquals("更新内容", result.resolveChangelog("fr_fr"))
        }
    }

    @Test
    fun removingATranslationKeepsTheOriginalAndDoesNotLeakAcrossProjects() = runBlocking {
        createPack("A")
        val other = createPack("B")
        withProject {
            showChangelog()
            val original = notesLanguage
            editNote("Original")
            addTranslation("ja_jp")
            editNote("翻訳")
            removeTranslation("ja_jp")
            assertEquals(original, notesLanguage)
            assertEquals(mapOf(original to "Original"), options.changelog)
            showChanges()
            select(other)
            awaitDone()
            showChangelog()
            assertTrue(options.changelog.values.all { it.isBlank() })
            editNote("Second pack")
            showChanges()
            select(projects.single { it.name == "A" })
            awaitDone()
            showChangelog()
            assertEquals(mapOf(original to "Original"), options.changelog)
            assertEquals(listOf("Original"), export().changelog.values.toList())
        }
    }
}
