package com.cozooo.dlc_manager.author.update

import com.cozooo.dlc_manager.i18n.I18n
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthorUpdateControllerTest {
    @TempDir
    lateinit var temp: Path

    @Test
    fun automaticDraftSaveIsSilentButAnExplicitSaveConfirmsTheResult() = runBlocking {
        val workspace = AuthorWorkspace(temp.resolve("state"))
        val source = temp.resolve("pack").createDirectories()
        workspace.create("Pack", source, temp.resolve("out"))
        val controller = AuthorUpdateController(this, workspace)
        try {
            controller.start(source)
            controller.awaitDone()
            controller.edit(controller.options.copy(hidden = true))
            assertTrue(controller.flushDraft())
            assertTrue(assertNotNull(workspace.projects().single().draft).hidden)
            assertTrue(controller.message.isEmpty())
            controller.edit(controller.options.copy(hidden = false))
            controller.save()
            controller.awaitDone()
            assertEquals("saved", controller.message)
        } finally {
            controller.shutdown()
        }
    }

    @Test
    fun switchingProjectsSavesTheSelectionAndRebindsTheReviewedPreview() = runBlocking {
        val workspace = AuthorWorkspace(temp.resolve("state"))
        val source = temp.resolve("first").createDirectories()
        val output = temp.resolve("output")
        workspace.create("A", source, output)
        val other = workspace.create("B", temp.resolve("second").createDirectories(), output)
        source.resolve("a.txt").writeText("included")
        source.resolve("b.txt").writeText("deferred")

        val controller = AuthorUpdateController(this, workspace)
        try {
            controller.start(null)
            controller.awaitDone()
            controller.include(listOf("b.txt"), included = false)
            controller.edit(controller.options.copy(target = PackVersion("2.0"), rehearse = false))
            controller.select(other)
            controller.awaitDone()
            assertEquals("B", controller.project?.name)
            assertTrue(controller.held.isEmpty())
            controller.select(controller.projects.first { it.name == "A" })
            controller.awaitDone()
            assertEquals(setOf("b.txt"), controller.held)
            assertEquals(PackVersion("2.0"), controller.options.target)
            controller.edit(controller.options.copy(hidden = true))
            controller.save()
            controller.awaitDone()
            controller.reviewChanges()
            controller.awaitDone()
            val manifest = assertNotNull(controller.review).manifest
            assertTrue(manifest.contains("a.txt"))
            assertFalse(manifest.contains("b.txt"))
            controller.showChanges()
            controller.publish()
            assertFalse(controller.busy)
            assertNull(controller.review)
            assertFalse(output.exists())

            controller.reviewChanges()
            controller.awaitDone()
            controller.publish()
            controller.awaitDone()
            assertEquals(AuthorPage.HISTORY, controller.page)
            assertTrue(assertNotNull(controller.project).releases.single().archive.exists())
            controller.scan()
            controller.awaitDone()
            assertEquals(listOf("b.txt"), controller.preview?.changes?.map { it.path })
        } finally {
            controller.shutdown()
        }
    }

    @Test
    fun applyingProjectSettingsRefreshesChangesWithoutDroppingTheDraftOrPublishingExclusions() = runBlocking {
        val workspace = AuthorWorkspace(temp.resolve("state"))
        val source = temp.resolve("source").createDirectories()
        val cached = source.resolve("cache").createDirectories().resolve("old.txt")
        cached.writeText("Before")
        workspace.create("First", source, temp.resolve("old-output"))
        cached.writeText("After")
        source.resolve("kept.txt").writeText("Keep this change")
        val controller = AuthorUpdateController(this, workspace)
        try {
            controller.start(source)
            controller.awaitDone()
            assertEquals(2, controller.preview?.changes?.size)
            controller.edit(controller.options.copy(target = PackVersion("2.0")))
            controller.showSettings()
            controller.settings = assertNotNull(controller.settings).copy(
                name = "Renamed", output = temp.resolve("output").toString(),
                watch = false, excludes = "cache/**\n\ncache/**",
            )
            controller.saveSettings()
            controller.awaitDone()
            val project = assertNotNull(controller.project)
            assertEquals("Renamed", project.name)
            assertEquals(listOf("cache/**"), project.excludes)
            assertEquals(PackVersion("2.0"), project.draft?.target)
            assertFalse(project.watch)
            assertEquals(listOf("kept.txt"), controller.preview?.changes?.map { it.path })
            controller.reviewChanges()
            controller.awaitDone()
            assertFalse(assertNotNull(controller.review).manifest.contains("cache/"))
        } finally {
            controller.shutdown()
        }
    }

    @Test
    fun directoryReviewRequiresAnExplicitOverwriteAndRefreshesTheSourceWithoutLosingTheDraft() = runBlocking {
        val workspace = AuthorWorkspace(temp.resolve("state"))
        val source = temp.resolve("source").createDirectories()
        val project = workspace.create("Pack", source, temp.resolve("output"))
        val file = source.resolve("guide.txt")
        file.writeText("Released")
        val release = workspace.publish(workspace.review(workspace.scan(project),
            ReleaseOptions(PackVersion("2"), rehearse = false, hidden = true), emptySet())).releases.single()
        file.writeText("Edited")
        val controller = AuthorUpdateController(this, workspace)
        try {
            controller.start(source)
            controller.awaitDone()
            val notes = mapOf("en_us" to "Next update")
            controller.edit(controller.options.copy(target = PackVersion("3"), changelog = notes))
            controller.showHistory()
            controller.reviewPolicy(release)
            assertFalse(controller.options.hidden)
            controller.applyPolicy()
            assertTrue(controller.options.hidden)
            assertEquals(PackVersion("3"), controller.options.target)
            assertEquals(notes, controller.options.changelog)
            controller.browse(release)
            controller.awaitDone()
            val browser = assertNotNull(controller.directory)
            browser.select(listOf("guide.txt"), true)
            browser.reviewSelection()
            controller.awaitDone()
            assertEquals(DirectoryPage.REVIEW, browser.page)
            assertTrue(browser.selected.isEmpty())
            browser.apply()
            assertEquals("Edited", file.readText())
            browser.select(listOf("guide.txt"), true)
            browser.apply()
            controller.awaitDone()
            browser.back()
            controller.awaitDone()
            assertEquals("Released", file.readText())
            assertTrue(assertNotNull(controller.preview).changes.isEmpty())
            assertEquals(notes, assertNotNull(workspace.projects().single().draft).changelog)
        } finally {
            controller.shutdown()
        }
    }

    @Test
    fun historicalDraftResumesWithTheSameSnapshotUntilAnExplicitRescan() = runBlocking {
        val workspace = AuthorWorkspace(temp.resolve("state"))
        val source = temp.resolve("source").createDirectories()
        val file = source.resolve("note.txt")
        var project = workspace.create("Pack", source, temp.resolve("output"))
        for (version in listOf("2", "3")) {
            file.writeText(version)
            project = workspace.publish(workspace.review(workspace.scan(project),
                ReleaseOptions(PackVersion(version), rehearse = false), emptySet()))
        }
        val older = project.releases.last()
        val first = AuthorUpdateController(this, workspace)
        try {
            first.start(source)
            first.awaitDone()
            first.showHistory()
            first.historical(older)
            first.awaitDone()
            first.edit(first.options.copy(target = PackVersion("4")))
            assertTrue(first.flushDraft())
        } finally {
            first.shutdown()
        }
        val resumed = AuthorUpdateController(this, workspace)
        try {
            resumed.start(null)
            resumed.awaitDone()
            val historical = assertNotNull(resumed.preview)
            assertTrue(historical.historical)
            assertEquals(older.baseline, historical.tree)
            assertEquals(PackVersion("4"), resumed.options.target)
            resumed.scan()
            resumed.awaitDone()
            assertFalse(assertNotNull(resumed.preview).historical)
            assertNull(workspace.projects().single().draftReleaseId)
            assertEquals("3", file.readText())
        } finally {
            resumed.shutdown()
        }
    }

    @Test
    fun changesAfterReviewCannotBeExportedAsTheReviewedPackage() = runBlocking {
        val workspace = AuthorWorkspace(temp.resolve("state"))
        val source = temp.resolve("source").createDirectories()
        val output = temp.resolve("output")
        workspace.create("A", source, output)
        val file = source.resolve("note.txt")
        file.writeText("Original")
        val controller = AuthorUpdateController(this, workspace)
        try {
            controller.start(source)
            controller.awaitDone()
            controller.edit(controller.options.copy(rehearse = false))
            controller.reviewChanges()
            controller.awaitDone()
            assertEquals(AuthorPage.REVIEW, controller.page)
            file.writeText("Updated since approval")
            controller.publish()
            withTimeout(15_000L) { while (controller.busy) delay(10) }
            assertFalse(output.exists())
            assertTrue(controller.stale)
            assertEquals(I18n.tr("dlc_manager.author.update.stale"), controller.error)
            assertNull(controller.review)
            assertEquals(AuthorPage.CHANGES, controller.page)
        } finally {
            controller.shutdown()
        }
    }

    private suspend fun AuthorUpdateController.awaitDone() {
        withTimeout(15_000L) { while (busy) delay(10) }
        assertTrue(error.isEmpty(), error)
    }
}
