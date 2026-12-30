package com.cozooo.dlc_manager.author.update

import com.cozooo.dclanguage.DcDocuments
import com.cozooo.dlc_manager.client.update.DlcUpdateDcParser
import com.cozooo.dlc_manager.client.update.DlcUpdateManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateManifestWriterTest {
    private val current = PackVersion("1.0")
    private val options = ReleaseOptions(PackVersion("1.1"))
    private val file = PackFile("object", "a".repeat(64), 42)
    private val page = "config/dlc_manager/desktop/plugins/guide/info/page.dc"
    private val addition = PackChange(page, null, file)

    private fun parse(text: String) =
        assertNotNull(DlcUpdateManifest.fromDcObject(DlcUpdateDcParser.parse(text)))

    @Test
    fun readsOnlyRootVersionAndPrefersCanonicalFieldsWithoutSynthesizingDlc() {
        val text = "\uFEFFbase = 'old'\nVersion = '2.0+rc1'\n[info]\nversion = 'nested'\ndlc = 'ignored'"
        assertEquals(PackVersion("2.0+rc1"), UpdateManifestWriter.readVersion(text))
        assertEquals(PackVersion("1.0"), UpdateManifestWriter.readVersion("base = '1.0'\ndlc = '3'"))
        assertEquals(PackVersion("1.0"), UpdateManifestWriter.readVersion("version = '1.0'\ndlc = 'ignored/value'"))
        assertFailsWith<IllegalArgumentException> { UpdateManifestWriter.readVersion("[info]\nversion = '1.0'") }
        assertFailsWith<IllegalArgumentException> { UpdateManifestWriter.readVersion("version = '../1.0'") }
    }

    @Test
    fun includesDesktopContentButNeverLocalSettingsOrTraversal() {
        for (name in listOf(
            "config/dlc_manager/desktop.dc", "config/dlc_manager/update_skip.dc", "config/dlc_manager/version.dc",
            "DLC/info/version.dc", "DLC/tmp/update/cache", "DLC/update/other.zip", "tools/update-pack/tools/DcReader.java",
            "options.txt", "logs/latest.log", "saves/game/level.dat", "mods/.git/config", "config/.github/nested",
            "../bad", "dir/../bad", "C:/game/foo", "mods//example", "mods/*", "mods/con.jar", "/etc/hosts",
            " saves", " saves/world", "config/file.txt ", "config/./file.txt", "config/ /file.txt",
            "config/ ../file.txt", "config/ .git/config", "mods/ aux.jar", "config/dir /file.txt",
            "config/  ", "config/ ..", "config/ .git", "config/ dir/file.txt", "config/ file.txt ",
        )) assertFalse(UpdateManifestWriter.included(name), name)
        for (name in listOf(
            page, "config/dlc_manager/desktop/extension.dc", "config/dlc_manager/config.dc", "mods/game.jar",
            "mods/ file.jar", "config/slashblade/ sjap_adder-ModuleSwitch.toml",
        )) {
            assertTrue(UpdateManifestWriter.included(name), name)
        }
    }

    @Test
    fun currentProtocolReadsMixedDeletionsOverridesAndDesktopAssets() {
        val changes = listOf(
            PackChange("config/old.txt", file, null),
            PackChange("mods/旧模组.jar", file, null),
            PackChange(page, file, file.copy(blob = "next")),
        )
        val note = "热更新\n#2 / \"test\""
        val settings = options.copy(
            hidden = true, platform = "client", overrides = mapOf(page to "false"),
            changelog = mapOf("zh_cn" to note), updateManager = "5.0.0-beta4",
        )
        val text = UpdateManifestWriter.render(current, settings, changes) { error("Not a semantic DLC configuration") }
        val document = DcDocuments.readText(text).root()
        assertTrue(document.has("hidden"))
        assertEquals(setOf("version", "version_new", "platform"), document.getObject("version").keySet())
        val manifest = parse(text)
        assertTrue(manifest.isHidden)
        assertEquals("client", manifest.version?.platform)
        assertNull(manifest.version?.dlcNew)
        assertEquals(note, manifest.resolveChangelog("zh_cn"))
        assertEquals("5.0.0-beta4", manifest.updateDLCMVersion)
        val files = assertNotNull(manifest.fileOps)
        assertEquals(setOf("config/old.txt", "mods/旧模组.jar"), files.del.toSet())
        assertEquals(mapOf("mods/旧模组.jar" to file.sha256), files.deleteHashes)
        val added = files.add.getValue(page)
        assertEquals(page, added.appliedTarget)
        assertEquals(DlcUpdateManifest.OverrideMode.FALSE, added.overrideMode)
    }

    @Test
    fun ignoresDlcChangesAndRequiresADifferentModpackVersion() {
        val source = UpdateManifestWriter.readVersion("version = '2'\ndlc = '3'")
        val target = options.copy(target = UpdateManifestWriter.readVersion("version = '3'\ndlc = '4'"))
        val text = UpdateManifestWriter.render(source, target, listOf(addition)) { error("unused") }
        val version = assertNotNull(parse(text).version)
        assertEquals("2", version.version)
        assertEquals("3", version.versionNew)
        assertNull(version.dlcOld)
        assertNull(version.dlcNew)
        val same = UpdateManifestWriter.readVersion("version = '2'\ndlc = '4'")
        for (invalid in listOf(same, PackVersion(""), PackVersion("../4"))) {
            assertFailsWith<IllegalArgumentException> {
                UpdateManifestWriter.render(source, target.copy(target = invalid), listOf(addition)) { error("unused") }
            }
        }
    }

    @Test
    fun semanticUpdatesRoundTripThroughTheInstallerAndFallBackForUnrepresentableChanges() {
        val path = "DLC/remote/sample.dc"
        fun update(before: String, after: String, settings: ReleaseOptions = options): DlcUpdateManifest {
            val change = PackChange(path, file, file.copy(blob = "next"))
            return parse(UpdateManifestWriter.render(current, settings, listOf(change)) {
                (if (it == file) before else after).toByteArray()
            })
        }
        val before = "[Basic]\nIdentifier = '示例'\ndependencies = ['a']\n"
        val after = before.replace("['a']", "['a', 'b']") + """
            [download]
            directUrl = 'https://example.org/file#1'
            modrinth_versionid = 'new'
            [DisplayName]
            zh_cn = "示例\n第二行"
        """.trimIndent()
        val changed = update(before, after)
        assertTrue(assertNotNull(changed.fileOps).add.isEmpty())
        val entry = changed.updateOps.remote.getValue("示例")
        assertEquals("new", entry.modrinth)
        assertEquals(listOf("a", "b"), entry.fields.getValue("basic.dependencies").asArray().map { it.asString() })
        assertEquals("https://example.org/file#1", entry.fields.getValue("download.directUrl").asString())
        assertEquals("示例\n第二行", entry.fields.getValue("DisplayName.zh_cn").asString())
        for (manifest in listOf(
            update(after, before),
            update(before, after.replace("示例", "new id")),
            update(before, "$after\n[unknown]\nprop = 1"),
            update(before, after, options.copy(overrides = mapOf(path to "true"))),
        )) {
            assertEquals(setOf(path), assertNotNull(manifest.fileOps).add.keys)
            assertTrue(manifest.updateOps.remote.isEmpty())
        }
        assertFailsWith<IllegalArgumentException> { update(before, "[basic]\nidentifier = [") }
    }

    @Test
    fun semanticUpdatesRequireAUniqueInstallerLookupAcrossBothCompleteSnapshots() {
        val text = "[basic]\nidentifier = 'leaf'\nsource = 'old.jar'\nalarm = true\n"
        val original = file.copy(blob = text)
        fun planned(
            path: String,
            other: String? = null,
            otherText: String = text,
            inTarget: Boolean = true,
            inBaseline: Boolean = true,
        ): DlcUpdateManifest {
            val replacement = if (path.startsWith("DLC/preset/")) text.replace("true", "false") else text.replace("old", "new")
            val updated = file.copy(blob = replacement)
            val sibling = file.copy(blob = otherText)
            val before = mutableMapOf(path to original)
            val target = mutableMapOf(path to updated)
            if (other != null && inBaseline) before[other] = sibling
            if (other != null && inTarget) target[other] = sibling
            return parse(UpdateManifestWriter.render(
                current, options, listOf(PackChange(path, original, updated)), before, target,
            ) { it.blob.toByteArray() })
        }
        for (kind in listOf("info", "remote", "required", "preset")) {
            val path = "DLC/$kind/b.dc"
            val other = "DLC/$kind/a.dc"
            assertTrue(planned(path).fileOps!!.add.isEmpty(), kind)
            for (result in listOf(
                planned(path, other),
                planned(path, other, inTarget = false),
                planned(path, other, inBaseline = false),
            )) assertEquals(setOf(path), result.fileOps!!.add.keys, kind)
        }
        val preset = "DLC/preset/nested/b.dc"
        assertTrue(preset in planned(preset, "DLC/preset/Leaf.dc", "[basic]\nidentifier = 'other'").fileOps!!.add)
        val required = "DLC/required/b.dc"
        assertTrue(required in planned(required, "DLC/required/leaf.dc", "[basic]\nunzip = true").fileOps!!.add)
        val remote = "DLC/remote/b.dc"
        assertTrue(remote in planned(remote, "DLC/remote/folder/a.dc", "[basic]\nsource = 'leaf'").fileOps!!.add)
        for (path in listOf("DLC/remote/redirect/b.dc", "DLC/required/nested/b.dc", "DLC/info/remote/b.dc")) {
            assertTrue(path in planned(path).fileOps!!.add)
        }
    }

    @Test
    fun manualOperationsRejectDirectoriesCollisionsAndChangedSourcesEvenWhenRehearsalIsDisabled() {
        val before = mapOf("config/original" to file, "config/other" to file, "mods/例.jar" to file)
        fun checkMove(from: String, to: String, target: Map<String, PackFile> = before) {
            val dc = "[file.move]\n'$from' = '$to'"
            val text = UpdateManifestWriter.render(current, options.copy(advancedDc = dc, rehearse = false), emptyList()) {
                error("unused")
            }
            UpdateManifestWriter.validateAdvanced(text, before, target)
        }
        checkMove("config/original", "config/new/file")
        for (destination in listOf("config/other", "CONFIG/Other", "Config/new", "config/other/child", "mods")) {
            assertFailsWith<IllegalArgumentException>(destination) { checkMove("config/original", destination) }
        }
        for (source in listOf("config", "config/Original", "missing")) {
            assertFailsWith<IllegalArgumentException>(source) { checkMove(source, "config/new") }
        }
        assertFailsWith<IllegalArgumentException> {
            checkMove("config/original", "config/new", before + ("config/original" to file.copy(blob = "changed")))
        }
        val settings = options.copy(advancedDc = "[file.modify]\n'config' = { find = 'old', replace = 'new' }")
        val text = UpdateManifestWriter.render(current, settings, emptyList()) { error("unused") }
        assertFailsWith<IllegalArgumentException> { UpdateManifestWriter.validateAdvanced(text, before, before) }
    }

    @Test
    fun advancedOperationsCannotChangeTheVersionOrBypassTheFilePolicy() {
        fun advanced(dc: String) = parse(
            UpdateManifestWriter.render(current, options.copy(advancedDc = dc), emptyList()) { error("unused") },
        )
        val manifest = advanced("""
            [file.modify]
            "config/test.txt" = { find = "old", replace = "new", which = "last" }
            [file.move]
            "config/old.txt" = "config/new.txt"
            [update.remote]
            example = { modrinth = "version-id" }
        """.trimIndent())
        assertEquals("version-id", manifest.updateOps.remote["example"]?.modrinth)
        val files = assertNotNull(manifest.fileOps)
        assertTrue(files.modify.single().which.isLast)
        assertEquals("config/new.txt", files.move["config/old.txt"])
        for (dc in listOf(
            "[version]\nversion = '3'",
            "[file.move]\nold = '../other'",
            "[file.move]\nold = 'config/dlc_manager/desktop.dc'",
            "[file.modify]\n'../file' = { find = 'a', replace = 'b' }",
            "[file.modify]\nfile = { find = 'a' }",
            "[file.del]\n'config/forbidden'",
            "[update.preset]\nitem = { modrinth = 'ignored' }",
            "[update.info]\nitem = { 'ignored.field' = 'value' }",
        )) assertFailsWith<IllegalArgumentException>(dc) { advanced(dc) }
    }
}
