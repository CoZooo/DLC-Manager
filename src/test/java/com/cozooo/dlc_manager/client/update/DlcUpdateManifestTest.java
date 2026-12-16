package com.cozooo.dlc_manager.client.update;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dclanguage.DcString;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DlcUpdateManifestTest {
    @Test
    void parsesVersionChangelogAndUpdateDLCMConfig() {
        DcObject object = new DcObject()
            .put("version", new DcObject()
                .put("platform", "client")
                .put("base", "1.0.0")
                .put("base_new", "1.1.0")
                .put("dlc_old", "1.0.0")
                .put("dlc_new", "1.0.1"))
            .put("isHidden", true)
            .put("UpdateDLCM", "3.9.4")
            .put("changelog", new DcObject()
                .put("ZH_CN", "中文日志")
                .put("en_us", "English log"));

        DlcUpdateManifest manifest = DlcUpdateManifest.fromDcObject(object);

        assertEquals("client", manifest.getVersion().getPlatform());
        assertEquals("1.0.0", manifest.getVersion().getBase());
        assertEquals("1.1.0", manifest.getVersion().getBaseNew());
        assertEquals("1.0.0", manifest.getVersion().getDlcOld());
        assertEquals("1.0.1", manifest.getVersion().getDlcNew());
        assertTrue(manifest.isHidden());
        assertTrue(manifest.isUpdateDLCM());
        assertEquals("3.9.4", manifest.getUpdateDLCMVersion());
        assertEquals("中文日志", manifest.resolveChangelog("zh_cn"));
        assertEquals("English log", manifest.resolveChangelog("ja_jp"));
    }

    @Test
    void parsesCanonicalVersionKeysAndKeepsLegacyAliasesReadable() {
        DcObject object = new DcObject()
            .put("version", new DcObject()
                .put("platform", "universal")
                .put("version", "2.0.0")
                .put("version_new", "2.1.0"));

        DlcUpdateManifest.VersionInfo info = DlcUpdateManifest.fromDcObject(object).getVersion();

        assertEquals("2.0.0", info.getVersion());
        assertEquals("2.1.0", info.getVersionNew());
        assertEquals("2.0.0", info.getBase());
        assertEquals("2.1.0", info.getBaseNew());
    }

    @Test
    void parsesFileOperations() {
        DcObject object = new DcObject()
            .put("file", new DcObject()
                .put("del", DcArray.ofStrings(List.of("mods/old.jar")))
                .put("add", new DcObject()
                    .put("mods/new.jar", new DcObject()
                        .put("appliedTarget", "mods/new.jar")
                        .put("override", "all"))
                    .put("config/dir/", new DcObject()
                        .put("appliedTarget", "config/dir")
                        .put("override", false)))
                .put("move", new DcObject()
                    .put("mods/a.jar", "mods/b.jar"))
                .put("modify", new DcObject()
                    .put("config/test.json", new DcObject()
                        .put("find", "{\"a\":\"b\", \"target\":\"old\"}")
                        .put("replace", "\"target\":\"new\"")
                        .put("which", -1))));

        DlcUpdateManifest.FileOps ops = DlcUpdateManifest.fromDcObject(object).getFileOps();

        assertEquals(List.of("mods/old.jar"), ops.getDel());
        assertEquals("mods/new.jar", ops.getAdd().get("mods/new.jar").getAppliedTarget());
        assertEquals(DlcUpdateManifest.OverrideMode.ALL, ops.getAdd().get("mods/new.jar").getOverrideMode());
        assertTrue(ops.getAdd().get("config/dir/").isSourceDir());
        assertEquals(DlcUpdateManifest.OverrideMode.FALSE, ops.getAdd().get("config/dir/").getOverrideMode());
        assertEquals("mods/b.jar", ops.getMove().get("mods/a.jar"));
        assertEquals("config/test.json", ops.getModify().get(0).getTargetPath());
        assertEquals("\"target\":\"old\"", ops.getModify().get(0).getNormalizedFind());
        assertTrue(ops.getModify().get(0).getWhich().isLast());
    }

    @Test
    void parsesUpdateOpsIncludingPresetAndFlattensExtraFields() {
        DcObject object = new DcObject()
            .put("update", new DcObject()
                .put("remote", new DcObject()
                    .put("remote.dc", new DcObject()
                        .put("curseforge", "123")
                        .put("download", new DcObject()
                            .put("priority", DcArray.ofStrings(List.of("modrinth", "curseforge"))))
                        .put("directUrl", DcArray.ofStrings(List.of("https://example.com/file.jar")))))
                .put("preset", new DcObject()
                    .put("preset.dc", new DcObject()
                        .put("enable", DcArray.ofStrings(List.of("mods/a.jar")))
                        .put("conflicts", DcArray.ofStrings(List.of("mods/b.jar"))))));

        DlcUpdateManifest.UpdateOps ops = DlcUpdateManifest.fromDcObject(object).getUpdateOps();

        DlcUpdateManifest.UpdateEntry remote = ops.getRemote().get("remote.dc");
        assertEquals("123", remote.getCurseforge());
        assertEquals(DcArray.of(DcString.of("modrinth"), DcString.of("curseforge")), remote.getFields().get("download.priority"));
        assertEquals(DcArray.of(DcString.of("https://example.com/file.jar")), remote.getFields().get("download.directUrl"));

        DlcUpdateManifest.UpdateEntry preset = ops.getPreset().get("preset.dc");
        assertEquals(DcArray.of(DcString.of("mods/a.jar")), preset.getFields().get("enable"));
        assertEquals(DcArray.of(DcString.of("mods/b.jar")), preset.getFields().get("conflicts"));
    }

    @Test
    void updateDLCMFalseOrBlankDoesNotEnableManagerUpdate() {
        DcObject object = new DcObject();
        object.put("UpdateDLCM", false);

        DlcUpdateManifest manifest = DlcUpdateManifest.fromDcObject(object);

        assertFalse(manifest.isUpdateDLCM());
        assertEquals(null, manifest.getUpdateDLCMVersion());
    }
    @Test
    void invalidDcFileDoesNotFallBackToJsonParsing(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        java.nio.file.Path file = directory.resolve("update.dc");
        java.nio.file.Files.writeString(file, "[update]\nname = \"unterminated\n");
        org.junit.jupiter.api.Assertions.assertNull(DlcUpdateManifest.load(file));
    }

    @Test
    void loadsValidUpdateDcFileAndRejectsJsonObjectInDcFile(@org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
        java.nio.file.Path validDc = directory.resolve("valid-update.dc");
        java.nio.file.Files.writeString(validDc, """
            [version]
            base = "1.0.0"
            dlc_new = "1.0.1"

            [file]
              [del]
                "mods/old.jar"
            """);
        DlcUpdateManifest manifest = DlcUpdateManifest.load(validDc);
        org.junit.jupiter.api.Assertions.assertNotNull(manifest);
        assertEquals("1.0.0", manifest.getVersion().getBase());
        assertEquals("1.0.1", manifest.getVersion().getDlcNew());
        assertEquals(List.of("mods/old.jar"), manifest.getFileOps().getDel());

        java.nio.file.Path jsonInDc = directory.resolve("json-update.dc");
        java.nio.file.Files.writeString(jsonInDc, """
            {
              "version": {
                "base": "1.0.0",
                "dlc_new": "1.0.1"
              }
            }
            """);
        org.junit.jupiter.api.Assertions.assertNull(DlcUpdateManifest.load(jsonInDc));
    }
    @Test
    void deleteRulesAllowOptionalHashesAlongsideLegacyPaths() throws Exception {
        var document = DlcUpdateDcParser.parse("""
            [file]
              [del]
                "mods/a.jar":
                  hash = "abc"
                "config/legacy.txt"
                "mods/plain.jar"
            """);
        var ops = DlcUpdateManifest.fromDcObject(document).getFileOps();
        assertEquals(java.util.List.of("mods/a.jar", "config/legacy.txt", "mods/plain.jar"), ops.getDel());
        assertEquals(java.util.Map.of("mods/a.jar", "abc"), ops.getDeleteHashes());
    }

}
