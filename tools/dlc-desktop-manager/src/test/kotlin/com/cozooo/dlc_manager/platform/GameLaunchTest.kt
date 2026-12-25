package com.cozooo.dlc_manager.platform

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GameLaunchTest {
    @TempDir
    lateinit var temp: Path

    private fun game(name: String): Path = temp.resolve(name).also {
        it.resolve("mods").createDirectories()
        it.resolve("config").createDirectories()
    }

    @Test
    fun explicitGameWinsOverWorkingDirectoryAndInvalidArgumentsDoNotSelectIt() {
        val cwd = game("previous")
        val game = game("实例 1")
        assertEquals(cwd, GameLaunch.directory(emptyArray(), cwd))
        assertEquals(game, GameLaunch.directory(arrayOf("--other", "value", "--gameDir", game.toString()), cwd))
        assertEquals(game, GameLaunch.directory(arrayOf("--game-dir=../实例 1"), cwd))
        assertEquals(game, GameLaunch.directory(arrayOf(game.toString()), cwd))
        assertNull(GameLaunch.directory(arrayOf("--gameDir"), cwd))
        assertNull(GameLaunch.directory(arrayOf("--gameDir="), cwd))
        assertNull(GameLaunch.directory(arrayOf("--gameDir", "missing"), cwd))
        assertNull(GameLaunch.directory(arrayOf("not-a-game"), cwd))
    }

    @Test
    fun instanceRootsResolveBothPrismDirectoryNames() {
        for (name in listOf("minecraft", ".minecraft")) {
            val game = game("Prism-$name/$name")
            assertEquals(game, GameLaunch.directory(arrayOf(game.parent.toString()), temp))
            assertEquals(game, GameLaunch.directory(emptyArray(), game.parent))
        }
    }

    @Test
    fun latestGameIsBufferedUntilTheWindowCanListen() = runBlocking {
        val first = game("A")
        val second = game("游戏 B")
        val state = temp.resolve("state")
        assertNotNull(SingleInstance.acquireOrForward(null, state)).use { owner ->
            assertNull(SingleInstance.acquireOrForward(first, state))
            assertNull(SingleInstance.acquireOrForward(second, state))
            assertNull(SingleInstance.acquireOrForward(null, state))
            assertEquals(second, withTimeout(5000) { owner.requests.first() })
            assertEquals(0L, Files.size(state.resolve("desktop.lock")))
            assertNull(SingleInstance.acquireOrForward(first, state))
        }
        assertNotNull(SingleInstance.acquireOrForward(second, state)).use {
            assertEquals(0L, Files.size(state.resolve("desktop.lock")))
        }
    }

    @Test
    fun unrelatedLockContentsAreNotOverwritten() {
        val lock = temp.resolve("desktop.lock")
        lock.writeText("unrelated")
        assertFailsWith<IllegalArgumentException> { SingleInstance.acquireOrForward(null, temp) }
        assertEquals("unrelated", lock.readText())
    }
}
