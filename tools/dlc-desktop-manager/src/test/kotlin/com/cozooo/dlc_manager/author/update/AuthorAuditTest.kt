package com.cozooo.dlc_manager.author.update

import com.cozooo.dlc_manager.author.update.AuthorAudit.Kind
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AuthorAuditTest {
    @Test
    fun fabricAliasesAndConflictsAreScopedToTheLoader(@TempDir temp: Path) {
        val source = temp.toRealPath()
        jar(source, "provider", "fabric.mod.json" to """
            {"schemaVersion":1,"id":"provider","version":"2","provides":["shared","clash"]}
        """, "META-INF/jars/nested.jar" to "nested")
        jar(source, "consumer", "fabric.mod.json" to """
            {"schemaVersion":1,"id":"consumer","version":"1","provides":["clash"],
             "depends":{"minecraft":"*","java":">=17","shared":[">=2","<1"],"absent":"*"},
             "breaks":{"provider":"<3"},"suggests":{"cosmetic":"*"}}
        """)
        jar(source, "forge", "META-INF/mods.toml" to """
            [[mods]]
            modId="absent"
            version="2"
        """)
        val report = AuthorAudit.inspect(source, emptyMap())
        assertEquals(3, report.jars)
        assertEquals("fabric:clash", report.entries.single { it.kind == Kind.DUPLICATE }.detail)
        assertTrue(report.entries.single { it.kind == Kind.MISSING }.detail.contains("fabric:absent"))
        assertTrue(report.entries.single { it.kind == Kind.CONFLICT }.detail.contains("fabric:provider"))
        assertTrue(report.entries.single { it.kind == Kind.OPTIONAL }.detail.contains("fabric:cosmetic"))
        assertEquals("META-INF/jars/nested.jar", report.entries.single { it.kind == Kind.NESTED }.detail)
    }

    @Test
    fun neoForgeParsesTypedDependenciesAndManifestVersion(@TempDir temp: Path) {
        val source = temp.toRealPath()
        jar(source, "example", "META-INF/MANIFEST.MF" to "Manifest-Version: 1.0\nImplementation-Version: 2.4\n\n",
            "META-INF/neoforge.mods.toml" to """
                [[mods]]
                modId="example"
                version="${'$'}{file.jarVersion}"
                [[mods]]
                modId="second"
                version="1"
                [[dependencies.example]]
                modId="second"
                type="incompatible"
                versionRange="[1,2)"
                [[dependencies.example]]
                modId="lib"
                type="required"
            """)
        val entries = AuthorAudit.inspect(source, emptyMap()).entries
        assertEquals(2, entries.count { it.kind == Kind.MOD })
        assertTrue(entries.single { it.kind == Kind.CONFLICT }.detail.contains("neoforge:example  2.4"))
        assertTrue(entries.single { it.kind == Kind.MISSING }.detail.contains("neoforge:lib"))
    }

    @Test
    fun reportsExactDcReferencesAndSameContentRenamesWithoutWriting(@TempDir temp: Path) {
        val source = temp.toRealPath()
        val replacement = jar(source, "next", "fabric.mod.json" to """{"schemaVersion":1,"id":"test","version":"1"}""")
        val old = PackFile("ignored", replacement.sha256(), Files.size(replacement))
        val path = Files.createDirectories(source.resolve("DLC/info")).resolve("example.dc")
        val text = """
            # old.jar
            [basic]
            type = "mod"
            fileNames = ["old.jar", "another-old.jar"]
            [download]
            directUrl = "https://example.org/old.jar?ref=1"
        """.trimIndent()
        Files.writeString(path, text)
        val report = AuthorAudit.inspect(source, mapOf("mods/old.jar" to old))
        val hits = report.entries.filter { it.kind == Kind.REFERENCE }
        assertEquals(2, hits.size)
        assertTrue(hits.all { it.detail.endsWith("old.jar → mods/next.jar") })
        assertEquals(text, Files.readString(path))
    }

    @Test
    fun unreadableAndOversizeDescriptorsDoNotHideTheNextJar(@TempDir temp: Path) {
        val source = temp.toRealPath()
        jar(source, "huge", "fabric.mod.json" to " ".repeat(1_048_577))
        Files.writeString(source.resolve("mods/broken.jar"), "bad jar")
        jar(source, "other", "fabric.mod.json" to """{"schemaVersion":1,"id":"other","version":"1"}""")
        val report = AuthorAudit.inspect(source, emptyMap())
        assertEquals(2, report.entries.count { it.kind == Kind.INVALID })
        assertEquals("mods/other.jar", report.entries.single { it.kind == Kind.MOD }.source)
    }

    private fun jar(root: Path, name: String, vararg entries: Pair<String, String>): Path {
        val file = Files.createDirectories(root.resolve("mods")).resolve("$name.jar")
        ZipOutputStream(Files.newOutputStream(file)).use { output ->
            for ((path, value) in entries) {
                output.putNextEntry(ZipEntry(path))
                output.write(value.toByteArray())
                output.closeEntry()
            }
        }
        return file
    }
}
