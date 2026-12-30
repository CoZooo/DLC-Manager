package com.cozooo.dlc_manager.author.update

import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@EnabledOnOs(OS.WINDOWS)
class WindowsLinkProbeTest {
    @Test
    fun readsLiveLinkCountEvenWhenTheOtherNameIsOutsideThePack(@TempDir temp: Path) {
        val folder = Files.createDirectory(temp.resolve("pack"))
        val file = Files.writeString(folder.resolve("模组 [v1] & 'test'.jar"), "data")
        val copy = Files.copy(file, folder.resolve("copy.jar"))
        WindowsLinkProbe().use { probe ->
            assertFalse(probe.isLinked(folder))
            assertFalse(probe.isLinked(file))
            val other = Files.createLink(temp.resolve("cached.jar"), file)
            assertTrue(probe.isLinked(file))
            assertTrue(probe.isLinked(other))
            assertFalse(probe.isLinked(copy))
            assertFailsWith<IOException> { probe.isLinked(temp.resolve("missing.jar")) }
            assertTrue(probe.isLinked(file))
        }
    }
}
