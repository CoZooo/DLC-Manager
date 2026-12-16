package com.cozooo.dlc_manager.core;

import com.cozooo.dclanguage.DcArray;
import com.cozooo.dclanguage.DcDocument;
import com.cozooo.dclanguage.DcDocuments;
import com.cozooo.dclanguage.DcObject;
import com.cozooo.dlc_manager.client.update.DlcUpdateHashIndex;
import com.cozooo.dlc_manager.client.update.DlcUpdateJournal;
import com.cozooo.dlc_manager.platform.PlatformServices;
import com.cozooo.dlc_manager.test.TestPlatformProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.DosFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DlcDcLanguageIntegrationTest {
    @TempDir
    Path directory;

    @Test
    void genericEditsPreserveCommentsUnknownValuesAndLineEndings() throws Exception {
        Path path = directory.resolve("history.dc");
        String source = "\uFEFF# history\r\nformat = 1\r\n\r\n[resources.\"id.with.dots\"]\r\n"
            + "source = 'DLC/downloaded/required/original.jar' # source\r\n"
            + "extension = {\"flags\": [true, null], \"revision\": 123456789012345678901234567890}\r\n";
        Files.writeString(path, source);

        DcObject value = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.GENERIC);
        assertNotNull(value);
        value.getObject("resources").getObject("id.with.dots")
            .put("source", "DLC/downloaded/required/changed.jar");
        assertTrue(DlcDcConfigIO.write(path, value, DlcDcConfigIO.Layout.GENERIC));
        assertEquals(source.replace("original.jar", "changed.jar"), Files.readString(path));
        assertEquals(value, DcDocuments.read(path).toObject());
    }

    @Test
    void structuredNoOpRetainsSectionsWithoutAddingSyntheticFields() throws Exception {
        Path path = directory.resolve("required.dc");
        String source = """
            # user configuration
            [BaSiC]
            Identifier = 'required'
            file_name = "required.jar"
            custom = {"features": [1, true, null]}

            [download]
            directUrl = 'https://example.invalid/file.jar' # keep
            custom_provider = "private"

            [future.integration]
            enabled = true
            """;
        Files.writeString(path, source);
        DcObject value = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.DLC_STRUCTURED);
        assertNotNull(value);
        assertEquals("private", value.get("custom_provider").asString());
        assertTrue(value.getObject("future").getObject("integration").get("enabled").asBoolean());
        assertTrue(DlcDcConfigIO.write(path, value, DlcDcConfigIO.Layout.DLC_STRUCTURED));
        assertEquals(source.replace("file_name", "source"), Files.readString(path));

        value.put("source", "updated.jar");
        assertTrue(DlcDcConfigIO.write(path, value, DlcDcConfigIO.Layout.DLC_STRUCTURED));
        assertEquals(source.replace("file_name", "source").replace("required.jar", "updated.jar"), Files.readString(path));
    }

    @Test
    void unchangedLegacyRelationsRemainInTheirOriginalSections() throws Exception {
        Path path = directory.resolve("legacy.dc");
        String source = """
            [basic]
            identifier = "legacy"
            dependencies = ["first", "second"] # preserved legacy form
            conflicts = "other"
            """;
        Files.writeString(path, source);
        DcObject value = DlcDcFormatUtil.read(path);
        assertNotNull(value);
        value.put("identifier", "changed");
        assertTrue(DlcDcFormatUtil.write(path, value));
        assertEquals(source.replace("\"legacy\"", "\"changed\""), Files.readString(path));
    }

    @Test
    void nestedDependencyEditsKeepQuotedIdentifiersAndUnrelatedBranches() throws Exception {
        Path path = directory.resolve("remote.dc");
        String source = """
            [basic]
            identifier = "root"

            [dependencies]
            "plain.dependency" # keep reference

            [dependencies."branch.with.dots".basic]
            identifier = "branch.with.dots"
            file_name = "before.jar" # branch target

            [dependencies."branch.with.dots".dependencies."nested/path".basic]
            identifier = "nested/path"

            [dependencies."branch.with.dots".download]
            directUrl = "https://example.invalid/branch.jar"

            [conflicts]
            "incompatible.mod"
            """;
        Files.writeString(path, source);
        DcObject value = DlcDcFormatUtil.read(path);
        assertNotNull(value);
        DcObject branch = value.getObject("dependencies").getObject("branch.with.dots");
        assertEquals("nested/path", branch.getObject("dependencies").getObject("nested/path").get("identifier").asString());
        branch.put("file_name", "after.jar");
        assertTrue(DlcDcFormatUtil.write(path, value));
        assertEquals(source.replace("before.jar", "after.jar"), Files.readString(path));
        assertEquals(value, DlcDcFormatUtil.read(path));
    }

    @Test
    void newStructuredDocumentsRoundTripInlineObjectsAndQuotedDependencyNames() throws Exception {
        DcObject object = new DcObject();
        object.put("identifier", "main");
        object.put("directUrl", "https://example.invalid/main.jar");
        DcObject custom = new DcObject();
        custom.put("setting", 3);
        object.put("custom", custom);
        DcObject dependencies = new DcObject();
        dependencies.put("plain/name", "plain/name");
        DcObject branch = new DcObject();
        branch.put("identifier", "branch.with.dots");
        branch.put("file_name", "branch.jar");
        dependencies.put("branch.with.dots", branch);
        object.put("dependencies", dependencies);
        Path path = directory.resolve("created.dc");
        assertTrue(DlcDcFormatUtil.write(path, object));
        DcObject stored = DcDocuments.read(path).toObject();
        assertEquals("main", stored.getObject("basic").get("identifier").asString());
        assertEquals("branch.jar", stored.getObject("dependencies").getObject("branch.with.dots")
            .getObject("basic").get("file_name").asString());
        assertEquals(custom, DlcDcFormatUtil.read(path).getObject("custom"));
    }

    @Test
    void genericDeletionRemovesHistoryEntriesWithoutRestoringStaleValues() throws Exception {
        Path path = directory.resolve("state.dc");
        Files.writeString(path, """
            # records
            [items.first]
            enabled = true
            [items.second]
            enabled = false
            """);
        DcObject value = DlcDcFormatUtil.readGeneric(path);
        value.getObject("items").remove("first");
        assertTrue(DlcDcFormatUtil.writeGeneric(path, value));
        assertFalse(DlcDcFormatUtil.readGeneric(path).getObject("items").has("first"));
        assertTrue(Files.readString(path).contains("# records"));
    }

    @Test
    void noticeRemainsGenericWhenRequestedThroughStructuredLayout() throws Exception {
        Path path = directory.resolve("notice.dc");
        String source = """
            [title]
            en_us = "Information"
            [subhead]
            en_us = "Details"
            [extension]
            enabled = true
            """;
        Files.writeString(path, source);
        DcObject value = DlcDcConfigIO.read(path, DlcDcConfigIO.Layout.DLC_STRUCTURED);
        value.getObject("subhead").put("en_us", "Changed");
        assertTrue(DlcDcConfigIO.write(path, value, DlcDcConfigIO.Layout.DLC_STRUCTURED));
        assertEquals(source.replace("Details", "Changed"), Files.readString(path));
    }

    @Test
    void malformedDocumentsAreRejectedAndNeverOverwritten() throws Exception {
        for (DlcDcConfigIO.Layout layout : DlcDcConfigIO.Layout.values()) {
            Path path = directory.resolve(layout.name() + ".dc");
            String source = "[basic]\nidentifier = \"unterminated\n";
            Files.writeString(path, source);
            assertNull(DlcDcConfigIO.read(path, layout));
            DcObject replacement = new DcObject();
            replacement.put("identifier", "replacement");
            assertFalse(DlcDcConfigIO.write(path, replacement, layout));
            assertEquals(source, Files.readString(path));
        }
    }

    @Test
    void structuredWritesDoNotLoseLargeIntegerChanges() throws Exception {
        Path path = directory.resolve("precise.dc");
        String source = "[basic]\nidentifier = \"precise\"\nfuture_count = 123456789012345678901234567889 # keep\n";
        Files.writeString(path, source);
        DcObject value = DlcDcFormatUtil.read(path);
        value.put("future_count", new java.math.BigInteger("123456789012345678901234567890"));
        assertTrue(DlcDcFormatUtil.write(path, value));
        assertEquals(source.replace("123456789012345678901234567889", "123456789012345678901234567890"), Files.readString(path));
    }

    @Test
    void legacyUnquotedDependencyIdentifiersRetainDotsAndPathSeparators() throws Exception {
        Path path = directory.resolve("legacy-identifiers.dc");
        String source = """
            [basic]
            identifier = "main"
            [dependencies.mods/library.jar] # first branch
              [basic]
              identifier = "library"
              file_name = "old.jar" # selected file
            [dependencies.mods/library.zip]
              [basic]
              identifier = "archive"
            """;
        Files.writeString(path, source);
        DcObject value = DlcDcFormatUtil.read(path);
        assertNotNull(value);
        DcObject dependencies = value.getObject("dependencies");
        assertEquals("library", dependencies.getObject("mods/library.jar").get("identifier").asString());
        assertEquals("archive", dependencies.getObject("mods/library.zip").get("identifier").asString());
        dependencies.getObject("mods/library.jar").put("file_name", "new.jar");
        assertTrue(DlcDcFormatUtil.write(path, value));
        String written = Files.readString(path);
        assertTrue(written.contains("[dependencies.\"mods/library.jar\"] # first branch"));
        assertTrue(written.contains("file_name = \"new.jar\" # selected file"));
        assertEquals(value, DlcDcFormatUtil.read(path));
    }

    @Test
    void legacyNestedBranchesMayReuseChildIdentifiers() throws Exception {
        Path path = directory.resolve("legacy-nested.dc");
        Files.writeString(path, """
            [basic]
            identifier = "main"
            [dependencies.first.parent]
              [basic]
              identifier = "first"
              [dependencies.shared.child]
                [basic]
                identifier = "first-child"
            [dependencies.second.parent]
              [basic]
              identifier = "second"
              [dependencies.shared.child]
                [basic]
                identifier = "second-child"
            """);
        DcObject value = DlcDcFormatUtil.read(path);
        assertNotNull(value);
        DcObject first = value.getObject("dependencies").getObject("first.parent");
        DcObject second = value.getObject("dependencies").getObject("second.parent");
        assertEquals("first-child", first.getObject("dependencies").getObject("shared.child").get("identifier").asString());
        assertEquals("second-child", second.getObject("dependencies").getObject("shared.child").get("identifier").asString());
        first.getObject("dependencies").getObject("shared.child").put("file_name", "child.jar");
        assertTrue(DlcDcFormatUtil.write(path, value));
        assertEquals(value, DlcDcFormatUtil.read(path));
        assertNotNull(DcDocuments.read(path));
    }

    @Test
    void legacyHeaderCompatibilitySkipsMultilineTextAndPreservesUnknownBranchMaps() throws Exception {
        Path path = directory.resolve("legacy-text.dc");
        String source = """
            [basic]
            identifier = "main"
            description = \"\"\"
            [dependencies.not.a.branch]
              [basic]
              identifier = "text only"
            \"\"\"
            [dependencies.branch]
            [dependencies.branch.future]
            setting = "unknown"
            """;
        Files.writeString(path, source);
        DcObject value = DlcDcFormatUtil.read(path);
        assertNotNull(value);
        assertEquals("unknown", value.getObject("dependencies").getObject("branch").getObject("future").get("setting").asString());
        assertTrue(value.get("description").asString().contains("[dependencies.not.a.branch]"));
        assertTrue(DlcDcFormatUtil.write(path, value));
        assertEquals(source, Files.readString(path));
    }

    @Test
    void legacyColonBranchesRetainNestedDependencyContext() throws Exception {
        Path path = directory.resolve("legacy-colon.dc");
        Files.writeString(path, """
            [basic]
            identifier = "main"
            [dependencies]
              "first.parent":
                [basic]
                identifier = "first"
                [dependencies.shared.child]
                  [basic]
                  identifier = "nested"
            """);
        DcObject value = DlcDcFormatUtil.read(path);
        assertNotNull(value);
        assertEquals("nested", value.getObject("dependencies").getObject("first.parent")
            .getObject("dependencies").getObject("shared.child").get("identifier").asString());
        assertTrue(DlcDcFormatUtil.write(path, value));
        assertEquals(value, DlcDcFormatUtil.read(path));
    }

    @Test
    void duplicateDefinitionsFailInsteadOfSilentlyChoosingOne() throws Exception {
        Path path = directory.resolve("duplicate.dc");
        Files.writeString(path, "[basic]\nidentifier = \"first\"\nidentifier = \"second\"\n");
        assertNull(DlcDcFormatUtil.read(path));
        assertNull(DlcDcFormatUtil.readGeneric(path));
    }

    @Test
    void writeGenericRecoversReadOnlyTargetFreshWriteFixesCorruptStateAndDirectoriesFailCleanly() throws Exception {
        Path readOnlyPath = directory.resolve("readonly.dc");
        Files.writeString(readOnlyPath, "value = \"before\"\n");
        var dosView = Files.getFileAttributeView(readOnlyPath, java.nio.file.attribute.DosFileAttributeView.class);
        if (dosView != null) {
            dosView.setReadOnly(true);
        }
        var posixView = Files.getFileAttributeView(readOnlyPath, java.nio.file.attribute.PosixFileAttributeView.class);
        if (posixView != null) {
            posixView.setPermissions(java.util.Set.of(java.nio.file.attribute.PosixFilePermission.OWNER_READ));
        }
        try {
            DcObject updated = new DcObject();
            updated.put("value", "after");
            assertTrue(DlcDcFormatUtil.writeGeneric(readOnlyPath, updated));
            assertEquals("after", DlcDcFormatUtil.readGeneric(readOnlyPath).get("value").asString());
        } finally {
            if (dosView != null) {
                dosView.setReadOnly(false);
            }
            if (posixView != null) {
                posixView.setPermissions(java.util.Set.of(
                    java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                    java.nio.file.attribute.PosixFilePermission.OWNER_WRITE
                ));
            }
        }

        Path corruptedState = directory.resolve("corrupt-state.dc");
        Files.writeString(corruptedState, "shown = \"unterminated\n");
        DcObject replacement = new DcObject();
        replacement.put("recovered", true);
        assertFalse(DlcDcFormatUtil.writeGeneric(corruptedState, replacement));
        assertTrue(DlcDcFormatUtil.writeGenericFresh(corruptedState, replacement));
        assertTrue(DlcDcFormatUtil.readGeneric(corruptedState).get("recovered").asBoolean());

        Path dirTarget = directory.resolve("as-dir.dc");
        Files.createDirectories(dirTarget);
        assertFalse(DlcDcFormatUtil.writeGeneric(dirTarget, replacement));
        assertFalse(DlcDcFormatUtil.writeGenericFresh(dirTarget, replacement));
    }

    @Test
    void writeDocumentCreatesDirsPreservesFormattingPermissionsSymlinksRecoversReadOnlyAndRejectsDirs() throws Exception {
        Path nested = directory.resolve("deep/nested/dir/doc.dc");
        DcDocument initial = DcDocuments.create();
        initial.root().put("value", 1);
        DlcDcFormatUtil.writeDocument(nested, initial);
        assertEquals(1, DcDocuments.read(nested).toObject().get("value").asInt());

        Path formatted = directory.resolve("formatted.dc");
        Files.writeString(formatted, "# keep comment\n[basic]\nvalue = 1 # inline\n");
        PosixFileAttributeView posixView = Files.getFileAttributeView(formatted, PosixFileAttributeView.class);
        Set<PosixFilePermission> customPerms = PosixFilePermissions.fromString("rw-r-----");
        if (posixView != null) {
            posixView.setPermissions(customPerms);
        }
        DcDocument updated = DcDocuments.read(formatted);
        updated.set("basic", "value", 2);
        DlcDcFormatUtil.writeDocument(formatted, updated);
        String written = Files.readString(formatted);
        assertTrue(written.contains("# keep comment"));
        assertTrue(written.contains("# inline"));
        assertEquals(2, DcDocuments.read(formatted).get("basic", "value").asInt());
        if (posixView != null) {
            assertEquals(customPerms, posixView.readAttributes().permissions());
        }

        if (!System.getProperty("os.name").startsWith("Windows")) {
            Path symlinkTarget = directory.resolve("link-target.dc");
            Path symlink = directory.resolve("link.dc");
            Files.writeString(symlinkTarget, "[basic]\nvalue = 10\n");
            Files.createSymbolicLink(symlink, symlinkTarget.getFileName());
            DlcDcFormatUtil.writeDocument(symlink, DcDocuments.read(symlink).set("basic", "value", 20));
            assertTrue(Files.isSymbolicLink(symlink));
            assertEquals(20, DcDocuments.read(symlinkTarget).get("basic", "value").asInt());
        }

        DosFileAttributeView dosView = Files.getFileAttributeView(formatted, DosFileAttributeView.class);
        if (dosView != null) {
            dosView.setReadOnly(true);
        }
        if (posixView != null) {
            posixView.setPermissions(Set.of(PosixFilePermission.OWNER_READ));
        }
        try {
            DlcDcFormatUtil.writeDocument(formatted, DcDocuments.read(formatted).set("basic", "value", 3));
            assertEquals(3, DcDocuments.read(formatted).get("basic", "value").asInt());
        } finally {
            if (dosView != null) {
                dosView.setReadOnly(false);
            }
            if (posixView != null) {
                posixView.setPermissions(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            }
        }

        Path dirTarget = Files.createDirectories(directory.resolve("sub/dir-target.dc"));
        assertThrows(IOException.class, () -> DlcDcFormatUtil.writeDocument(dirTarget, DcDocuments.create()));
        try (var children = Files.list(dirTarget.getParent())) {
            assertEquals(List.of(dirTarget), children.toList());
        }
    }

    @Test
    void jsonBridgeRoundTripsPrimitivesDecimalsNestedContainersAndNulls() {
        DcObject original = new DcObject()
            .put("text", "hello")
            .put("flag", true)
            .put("count", 42L)
            .put("huge", new java.math.BigInteger("123456789012345678901234567890"))
            .put("ratio", new java.math.BigDecimal("3.14159"))
            .putNull("empty")
            .put("items", DcArray.ofStrings(List.of("a", "b")))
            .put("nested", new DcObject().put("inner", 7));
        com.google.gson.JsonObject gson = DlcDcJsonBridge.toGsonObject(original);
        DcObject roundTripped = DlcDcJsonBridge.fromGsonObject(gson);
        assertEquals(original, roundTripped);
    }

    @Test
    void updateHashIndexJournalAndResourceHistoryHandleReadOnlyTargetsAndStalePendingFiles() throws Exception {
        Path game = directory.resolve("game");
        Path dlcRoot = game.resolve("DLC");
        Files.createDirectories(game.resolve("mods"));
        Path modA = Files.writeString(game.resolve("mods/a.jar"), "mod-a");
        Path modB = Files.writeString(game.resolve("mods/b.jar"), "mod-b");

        PlatformServices.setProvider(new TestPlatformProvider(game, game.resolve("config")));
        DlcConfig.setDlcRoot("DLC");
        try {
            DlcUpdateHashIndex.prepare(game, dlcRoot);
            Path hashListPath = dlcRoot.resolve("tmp/update/hash_list.dc");
            assertTrue(Files.exists(hashListPath));
            setReadOnly(hashListPath, true);
            try {
                Files.writeString(modA, "mod-a-updated");
                DlcUpdateHashIndex.invalidate(game, dlcRoot, List.of("mods/a.jar"));
                DlcUpdateHashIndex index = DlcUpdateHashIndex.prepare(game, dlcRoot);
                assertEquals(List.of(modA), index.findDeleteMatches(game, "mods/missing.jar", DlcFileMatch.hash(modA)));
            } finally {
                setReadOnly(hashListPath, false);
            }

            Path journalDir = dlcRoot.resolve("tmp/sync/op-1/journal");
            Path recoveryPath = journalDir.resolve("recovery.dc");
            try (DlcUpdateJournal journal = DlcUpdateJournal.open(game, journalDir)) {
                journal.capture(modA);
                assertTrue(Files.exists(recoveryPath));
                setReadOnly(recoveryPath, true);
                try {
                    journal.capture(modB);
                    assertEquals(2, DcDocuments.read(recoveryPath).toObject().getArray("entries").size());
                } finally {
                    setReadOnly(recoveryPath, false);
                }
            }

            Path reqTmp = Files.createDirectories(dlcRoot.resolve("tmp/required"));
            Files.writeString(reqTmp.resolve("history.pending.dc"), "corrupt = \"unterminated\n");
            Path reqConfig = Files.createDirectories(dlcRoot.resolve("required")).resolve("req.dc");
            Files.writeString(reqConfig, "[basic]\nidentifier = \"req\"\n");
            Path reqDownloaded = Files.createDirectories(dlcRoot.resolve("downloaded/required")).resolve("req.jar");
            Files.writeString(reqDownloaded, "jar");
            DlcResourceHistory.downloaded(dlcRoot, DlcResourceHistory.key(DlcResourceHistory.relativePath(reqConfig), "req"), "req", reqConfig, reqDownloaded);
            assertTrue(Files.exists(reqTmp.resolve("history.dc")));
            assertNotNull(DcDocuments.read(reqTmp.resolve("history.dc")).toObject().getObject("resources"));
        } finally {
            PlatformServices.setProvider(null);
            DlcConfig.setDlcRoot("DLC");
        }
    }

    @Test
    void structuredAliasMigrationLeavesMalformedFilesAndMultilineStringsUntouched() throws Exception {
        Path malformed = directory.resolve("malformed-alias.dc");
        String malformedSource = "[basic]\nidentifier = \"ok\"\nfile_name = \"ok.jar\"\nbroken = \"unterminated\n";
        Files.writeString(malformed, malformedSource);
        DcObject replacement = new DcObject();
        replacement.put("identifier", "ok");
        replacement.put("source", "new.jar");
        assertFalse(DlcDcConfigIO.write(malformed, replacement, DlcDcConfigIO.Layout.DLC_STRUCTURED));
        assertEquals(malformedSource, Files.readString(malformed));

        Path multiline = directory.resolve("multiline-alias.dc");
        String multilineSource = "\uFEFF# header\r\n"
            + "[basic]\r\n"
            + "identifier = \"ml\"\r\n"
            + "file_name = \"before.jar\" # keep comment\r\n"
            + "description = \"\"\"\r\n"
            + "file_name = \"inside_triple_double\"\r\n"
            + "appliedTarget = \"mods/keep.jar\"\r\n"
            + "\"\"\"\r\n"
            + "notes = '''\r\n"
            + "isHidden = true\r\n"
            + "'''\r\n";
        Files.writeString(multiline, multilineSource);
        DcObject loaded = DlcDcConfigIO.read(multiline, DlcDcConfigIO.Layout.DLC_STRUCTURED);
        assertNotNull(loaded);
        loaded.put("source", "after.jar");
        assertTrue(DlcDcConfigIO.write(multiline, loaded, DlcDcConfigIO.Layout.DLC_STRUCTURED));
        String expected = multilineSource
            .replace("file_name = \"before.jar\"", "source = \"after.jar\"");
        assertEquals(expected, Files.readString(multiline));

        Path both = directory.resolve("dual-keys.dc");
        Files.writeString(both, "[basic]\nidentifier = \"dual\"\nsource = \"old.jar\"\nfile_name = \"legacy.jar\"\n");
        DcObject bothLoaded = DlcDcConfigIO.read(both, DlcDcConfigIO.Layout.DLC_STRUCTURED);
        assertNotNull(bothLoaded);
        bothLoaded.put("source", "updated.jar");
        assertTrue(DlcDcConfigIO.write(both, bothLoaded, DlcDcConfigIO.Layout.DLC_STRUCTURED));
        assertEquals("updated.jar", DlcDcConfigIO.read(both, DlcDcConfigIO.Layout.DLC_STRUCTURED).get("source").asString());
    }

    private static void setReadOnly(Path path, boolean readOnly) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        DosFileAttributeView dosView = Files.getFileAttributeView(path, DosFileAttributeView.class);
        if (dosView != null) {
            dosView.setReadOnly(readOnly);
        }
        PosixFileAttributeView posixView = Files.getFileAttributeView(path, PosixFileAttributeView.class);
        if (posixView != null) {
            posixView.setPermissions(readOnly
                ? Set.of(PosixFilePermission.OWNER_READ)
                : Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        }
    }
}
