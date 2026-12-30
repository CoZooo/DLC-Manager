const assert = require("node:assert/strict");
const fs = require("node:fs");
const test = require("node:test");
const ts = require("typescript");

require.extensions[".ts"] = (module, filename) => {
  const result = ts.transpileModule(fs.readFileSync(filename, "utf8"), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020, esModuleInterop: true }
  });
  module._compile(result.outputText, filename);
};

const { lookupClientOptions } = require("../src/services/modLookup/desktop.ts");
const { ModLookupClientService } = require("../src/services/modLookup/clientService.ts");
const { ModSearchOrchestrator } = require("../src/services/modLookup/core/searchOrchestrator.ts");
const { mergeSearchProjects } = require("../src/services/modLookup/core/crossPlatformMatcher.ts");
const { createZhModIndex } = require("../src/services/modLookup/core/zhIndex.ts");
const { BUILTIN_ZH_DICTIONARY } = require("../src/services/modLookup/core/zhDictionary.ts");
const { applyModLookupToModel, initialLookupEnvironment } = require("../src/services/modLookup/applyLookupResult.ts");
const { documentSchemas, requiredBasicDefaults } = require("../src/schemas/documentSchemas.ts");
const { documentSchemas40 } = require("../src/schemas/documentSchemas40.ts");
const { ALL_DOCUMENT_TYPES, getDocumentSchemas, getOrderedDocumentTypes, isEditorTargetVersion } = require("../src/schemas/versionedSchemas.ts");
const { detectDocumentType } = require("../src/services/document/typeDetection.ts");
const { createEmptyTemplate } = require("../src/services/document/templates.ts");
const { parseStructuredDocument, serializeStructuredDocumentWithPreservedRaw } = require("../src/services/document/simpleDc.ts");
const { translateStaticText } = require("../src/i18n/editorI18n.ts");
const { DesktopDraft, desktopDraftHost } = require("../src/services/document/desktopDraft.ts");
const definition = require("../../../src/main/resources/META-INF/dlc-manager/dlc-definition.json");
const schema = documentSchemas.required;
const parse = (raw) => parseStructuredDocument(raw, schema).model;
const save = (raw, model) => serializeStructuredDocumentWithPreservedRaw(raw, model, schema);

test("only the embedded desktop host opts into durable drafts", (t) => {
  const previous = global.window;
  t.after(() => { global.window = previous; });
  const host = { loadDraft: async () => "", saveDraft: async () => "" };
  global.window = { dlcEditorHost: host, location: { search: "", hash: "" } };
  assert.equal(desktopDraftHost(), null);
  global.window.location.hash = "#embedded=1&locale=en_us";
  assert.ok(desktopDraftHost());
  global.window.__TAURI_INTERNALS__ = {};
  assert.equal(desktopDraftHost(), null);
});

test("editor draft saves are serialized, coalesced and flushed through the latest revision", async () => {
  const writes = [];
  let finish;
  const state = { targetVersion: "5.0", documents: [] };
  const draft = await DesktopDraft.open({
    async loadDraft() { return JSON.stringify({ state, revision: "original", session: "session" }); },
    async saveDraft(value, revision, session) {
      writes.push([value, revision, session]);
      if (writes.length === 1) await new Promise(resolve => { finish = resolve; });
      return JSON.stringify({ revision: String(writes.length) });
    }
  });
  draft.stage(draft.initial);
  draft.stage(draft.initial);
  assert.equal(writes.length, 0);
  const first = { ...state, text: "一" }, last = { ...state, text: "三" };
  draft.stage(JSON.stringify(first));
  const flushed = draft.flush();
  draft.stage(JSON.stringify({ ...state, text: "二" }));
  draft.stage(JSON.stringify(last));
  assert.equal(draft.flush(), flushed);
  assert.deepEqual(writes, [[first, "original", "session"]]);
  finish();
  assert.equal(await flushed, true);
  assert.deepEqual(writes, [[first, "original", "session"], [last, "1", "session"]]);
});

test("draft conflict and failed write retain the local edits without overwriting another revision", async () => {
  let attempts = 0;
  const draft = await DesktopDraft.open({
    async loadDraft() { return JSON.stringify({ session: "s", revision: "base" }); },
    async saveDraft(value, revision) {
      assert.equal(revision, "base");
      assert.deepEqual(value, { text: "local" });
      if (++attempts === 1) throw new Error("disk full");
      return JSON.stringify({ conflict: "recovery.json" });
    }
  });
  draft.stage("{}");
  draft.stage('{"text":"local"}');
  assert.equal(await draft.flush(), false);
  assert.equal(draft.notice.key, "draftSaveFailed");
  assert.equal(await draft.flush(), true);
  assert.equal(attempts, 2);
  assert.deepEqual(draft.notice, { key: "draftConflict", path: "recovery.json" });
});

test("incompatible editor state disables autosave instead of losing future document types", async () => {
  let saves = 0;
  const draft = await DesktopDraft.open({
    async loadDraft() {
      return JSON.stringify({ state: { targetVersion: "5.0", documents: [{ type: "future" }] }, session: "s", revision: "" });
    },
    async saveDraft() { saves++; }
  });
  draft.stage("{}");
  draft.stage('{"documents":[]}');
  assert.equal(await draft.flush(), false);
  assert.equal(draft.notice.key, "draftLoadFailed");
  assert.equal(saves, 0);
});

function editBasic(raw, changes) {
  const model = parse(raw);
  model.basic = { ...model.basic, ...changes };
  return save(raw, model);
}

test("lookup defaults to a compatible release without overriding explicit filters", () => {
  const result = {
    project: { kind: "mod" },
    availableGameVersions: ["26.4-rc-2", "26.3", "1.21.1"],
    availableLoaders: ["fabric", "neoforge"],
    versions: [
      { gameVersions: ["26.4-rc-2"], loaders: ["fabric"], releaseChannel: "beta" },
      { gameVersions: ["26.3"], loaders: ["neoforge"], releaseChannel: "release" },
      { gameVersions: ["1.21.1"], loaders: ["fabric"], releaseChannel: "release" }
    ]
  };
  assert.deepEqual(initialLookupEnvironment(result), { gameVersion: "26.3", loader: "neoforge" });
  assert.deepEqual(initialLookupEnvironment(result, undefined, "fabric"), { gameVersion: "1.21.1", loader: "fabric" });
  assert.equal(initialLookupEnvironment(result, "26.4-rc-2").gameVersion, "26.4-rc-2");
});

test("Embedded editor uses the host catalogs, preserves version metadata and cancels pending work", async (t) => {
  const calls = [];
  const cancelled = [];
  const previous = global.window;
  t.after(() => { global.window = previous; });
  global.window = { dlcEditorHost: {
    modLookupConfig() { return "{}"; },
    requestModLookup(id, url, body, callback) {
      calls.push({ id, url, body });
      if (url.includes("delayed")) return;
      if (url.endsWith("/mods/42")) {
        callback.complete(200, JSON.stringify({ data: { id: 42, slug: "demo", name: "Demo" } }));
        return;
      }
      const data = url.includes("/mods/")
        ? { data: [{ id: 300, fileName: "demo.jar", gameVersions: ["1.20.1", "Forge"],
            hashes: [{ algo: 1, value: "a".repeat(40) }] }] }
        : [{ id: "mr-version", project_id: "mr-project", game_versions: ["1.20.1"], loaders: ["forge"],
            files: [{ filename: "demo.jar", primary: true, hashes: { sha1: "a".repeat(40) } }] }];
      callback.complete(200, JSON.stringify(data));
    },
    cancelModLookup(id) { cancelled.push(id); }
  } };
  const options = lookupClientOptions({ backendBaseUrl: "https://example.org", backendApiKey: "web-only" });
  assert.equal(options.initialSettings.backendApiKey, "");
  const service = new ModLookupClientService(options);
  const result = await service.fetchPairedVersions({
    kind: "mod", slug: "demo", title: "Demo", curseforge: { id: "42" }, modrinth: { id: "mr-project" }
  }, { skipResolve: true });
  assert.ok(calls.some(c => c.url.startsWith("https://api.curseforge.com/v1/mods/42/files?")));
  assert.ok(calls.some(c => c.url === "https://api.modrinth.com/v2/project/mr-project/version"));
  assert.deepEqual(result.availableGameVersions, ["1.20.1"]);
  assert.deepEqual(result.availableLoaders, ["forge"]);
  assert.equal(result.versions[0].confidence, "exact-hash");
  const { download } = applyModLookupToModel({}, documentSchemas.remote, "download", {
    project: result.project, ...result.versions[0]
  });
  assert.equal(download.curseforge_projectid, "42");
  assert.equal(download.curseforge_fileid, "300");
  assert.equal(download.modrinth_projectid, "mr-project");
  assert.equal(download.modrinth_versionid, "mr-version");
  const controller = new AbortController();
  const pending = options.fetchImpl("https://api.modrinth.com/v2/project/delayed", { signal: controller.signal });
  controller.abort();
  await assert.rejects(pending, { name: "AbortError" });
  assert.deepEqual(cancelled, [calls.at(-1).id]);
});

test("OBE, OptiBE and word abbreviations find the project before popular substring matches", async () => {
  const index = createZhModIndex(BUILTIN_ZH_DICTIONARY);
  for (const query of ["OBE", "obe", "OptiBE", "Opti BE", "opti-be", "Opti Blk E", "Optimized Block Entities"]) {
    const calls = [];
    const service = new ModSearchOrchestrator({
      getZhIndex: () => index,
      modrinth: { async search(term) {
        calls.push(term.toLowerCase());
        return ["obe", "optimized block entities"].includes(term.toLowerCase())
          ? [{ id: "AtOSAunf", slug: "obe", title: "Optimized Block Entities [OBE]", projectType: "mod", downloads: 3000000 }]
          : [];
      } },
      curseforgeClients: [{ async search() {
        return [{ id: "1", slug: "the-one-probe", name: "The One Probe", kind: "mod",
          downloadCount: 200000000, latestFiles: [], authors: [] }];
      } }]
    });
    const result = await service.search(query, "mod", 1);
    assert.equal(result.items[0]?.slug, "obe", `${query}: ${calls.join(", ")}`);
    assert.ok(calls.length <= 2);
  }
});

test("raw queries survive dictionary expansion and exact slugs outrank repeated partial matches", async () => {
  const index = createZhModIndex([
    { en: "The One Probe", zh: "The One Probe", aliases: ["Probe"], slug: "the-one-probe" },
    { en: "ProbeJS", zh: "ProbeJS", slug: "probejs" }
  ]);
  const exact = { id: "a", title: "Optimized Block Entities [OBE]", slug: "obe", downloads: 10, projectType: "mod" };
  const partial = { id: "b", title: "The One Probe", slug: "the-one-probe", downloads: 100000000, projectType: "mod" };
  const calls = [];
  const service = new ModSearchOrchestrator({
    getZhIndex: () => index,
    modrinth: { async search(term) {
      calls.push(term);
      return term.toLowerCase() === "obe" ? [partial, exact] : [partial];
    } },
    curseforgeClients: [{ async search() { return []; } }]
  });
  const result = await service.search("OBE", "mod");
  assert.deepEqual(result.items.map(item => item.slug), ["obe", "the-one-probe"], calls.join(", "));
  assert.equal(mergeSearchProjects([], [partial, exact], index, "OBE", index.search("OBE"))[0].slug, "obe");
  assert.equal(mergeSearchProjects([], [partial, { ...exact, slug: "other", title: "Optimized Block Entities" }], index, "OBE")[0].slug, "other");
});

test("English abbreviations also work for other indexed names and do not match arbitrary subsequences", () => {
  const entry = { zh: "测试", en: "Dynamic Block Lighting [DBL]", slug: "dynamic-light", kind: "mod" };
  const index = createZhModIndex([entry]);
  for (const term of ["DBL", "DynaBL", "dyna bl", "Dyna Blk L", "dyna-blk-l"]) {
    const hit = index.search(term, "mod")[0];
    assert.equal(hit?.entry, entry, term);
    assert.equal(hit.matchedBy, "initials", term);
  }
  for (const term of ["DynaLB", "Dyna Bkl L", "Dyna Lk L", "Dyna Bl Kl"]) {
    assert.ok(!index.search(term, "mod").some(hit => hit.matchedBy === "initials"), term);
  }
  assert.equal(index.search("DynaBL", "shader").length, 0);
});

test("Embedded editor loads the private index and only falls back on failed catalog operations", async (t) => {
  const previous = global.window;
  t.after(() => { global.window = previous; });
  const calls = [];
  const remote = "https://backup.example/api";
  const index = "https://index.example/mods.csv";
  let failed = false;
  let remoteFailed = false;
  global.window = { dlcEditorHost: {
    modLookupConfig: () => JSON.stringify({ backendBaseUrl: remote, externalIndexUrl: index }),
    requestModLookup(id, url, body, callback) {
      calls.push(url);
      if (url === index) return callback.complete(200, "9999,custom-cf,custom-mr,自定义双端,Custom Dual,CD,customdual");
      if (url.startsWith(remote)) {
        return callback.complete(remoteFailed ? 503 : 200, JSON.stringify({
          project: { title: "Remote" }, items: [{ title: "Remote" }], versions: [{ id: "remote" }]
        }));
      }
      if (url.endsWith("/project/testdirect")) {
        return callback.complete(200, JSON.stringify({ id: "testdirect", slug: "testdirect", title: "Test Direct" }));
      }
      if (failed) return callback.complete(502, "");
      callback.complete(200, JSON.stringify(url.includes("/mods/") ? { data: [] } : { hits: [] }));
    },
    cancelModLookup() {}
  } };
  const service = new ModLookupClientService(lookupClientOptions({}));
  const result = await service.search("自定义双端");
  assert.equal(calls[0], index);
  assert.ok(result.dictionaryMatches > 0);
  assert.ok(calls.some(url => url.includes("custom-mr")));
  assert.ok(calls.some(url => url.includes("custom-cf")));
  assert.equal((await service.search("zzemptyzz")).items.length, 0);
  assert.ok(!calls.some(url => url.startsWith(remote)));
  failed = true;
  assert.equal((await service.search("zzerrorzz")).items[0].title, "Remote");
  assert.match(calls.at(-1), /\/v1\/search\?/);
  assert.equal((await service.search("https://modrinth.com/mod/testdirect")).items[0].title, "Remote");
  assert.equal((await service.resolveExistingIds({ cfId: "123" })).title, "Remote");
  assert.equal(calls.at(-1), remote + "/v1/resolve");
  const project = { kind: "mod", title: "Demo", slug: "demo", curseforge: { id: "123", slug: "demo", name: "Demo" } };
  assert.equal((await service.resolveProjectPair(project)).title, "Remote");
  assert.equal((await service.fetchPairedVersions(project, { skipResolve: true })).versions[0].id, "remote");
  assert.match(calls.at(-1), /\/v1\/versions\?/);
  remoteFailed = true;
  assert.ok((await service.search("zzerrorzz")).warnings.length);
  failed = false;
  assert.equal((await service.search("zzerrorzz")).warnings.length, 0);
  assert.equal(calls.filter(url => url === index).length, 1);
  const controller = new AbortController();
  controller.abort();
  const count = calls.length;
  await assert.rejects(service.search("cancelled", "all", 12, controller.signal), { name: "AbortError" });
  assert.equal(calls.length, count);
});

test("Tauri routes search and POST requests through native IPC and the web keeps fetch", async (t) => {
  const previous = global.window;
  t.after(() => { global.window = previous; });
  global.window = {};
  assert.equal(lookupClientOptions({}).fetchImpl, undefined);
  const calls = [];
  global.window.__TAURI_INTERNALS__ = { invoke: async (command, args) => {
    calls.push({ command, ...args });
    return { status: 200, text: JSON.stringify({ items: [], project: { title: "Resolved" } }) };
  } };
  const options = lookupClientOptions({ backendBaseUrl: "https://example.org/api" });
  const service = new ModLookupClientService(options);
  await service.search("example");
  assert.equal((await service.resolveExistingIds({ cfId: "42" })).title, "Resolved");
  assert.equal(calls[0].command, "mod_lookup");
  assert.match(calls[0].url, /^https:\/\/example.org\/api\/v1\/search\?q=example/);
  assert.deepEqual(calls[1], { command: "mod_lookup", url: "https://example.org/api/v1/resolve", body: '{"cfId":"42"}' });
});

test("required fields and unzip default come from the application definition", () => {
  const basic = definition.profiles.find((profile) => profile.id === "required").categories.find((category) => category.name === "basic");
  const fields = schema.sections.find((section) => section.key === "basic").fields;
  assert.deepEqual(fields.map((field) => field.key), basic.fields.map((field) => field.name));
  assert.equal(fields.find((field) => field.key === "unzip").kind, "boolean");
  assert.equal(requiredBasicDefaults.unzip, false);
  assert.equal(parse(createEmptyTemplate("required")).basic.unzip, false);
  assert.ok(!createEmptyTemplate("remote").includes("unzip"));
  assert.ok(!documentSchemas.remote.sections.find((section) => section.key === "basic").fields.some((field) => field.key === "unzip"));
});

test("omitted unzip stays omitted and saving an untouched document is lossless", () => {
  const raw = '# heading\r\n[basic]\r\nsource  = "pack.zip" # keep\r\ntarget = "mods/"\r\nfuture = { value: true }\r\n';
  assert.equal(parse(raw).basic.unzip, undefined);
  assert.equal(save(raw, parse(raw)), raw);
  assert.equal(editBasic(raw, { unzip: true }), raw + "unzip = true\r\n");
});

test("toggle round trip retains inline comments and both comment styles", () => {
  const raw = '[basic] // config\nsource = "pack.zip"\nunzip  = false   # extraction\ntarget = "mods/" // destination\n';
  const on = editBasic(raw, { unzip: true });
  assert.equal(on, raw.replace("false", "true"));
  assert.equal(parse(on).basic.unzip, true);
  assert.equal(editBasic(on, { unzip: false }), raw);
});

test("directory and rename targets retain exact paths", () => {
  const raw = '[basic]\nsource = "pack.zip"\ntarget = "mods/"\nunzip = false\n';
  for (const target of ["mods/", "config/v1.0/", "mods/renamed.zip", "mods/, config/assets/"]) {
    const output = editBasic(raw, { target: target });
    assert.equal(parse(output).basic.target, target);
    assert.equal(parse(output).basic.unzip, false);
  }
});

test("editing basic preserves unknown fields, multiline data and nested dependencies", () => {
  const raw = [
    '# keep heading', '[download]', 'directUrl = [', '  "https://example.com/a.zip", # keep source', ']',
    '[basic]', 'source = "a.zip"', 'target = "mods/"', 'unzip = false',
    'future = {', '  unzip = "do not change"', '}', 'text = """', '[basic]', 'unzip = false', '"""',
    '[dependencies.child]', '  [basic]', '  source = "child.zip"', '  unzip = true', '  target = "config/"',
    '[future]', 'unknown = true', ''
  ].join("\n");
  const output = editBasic(raw, { unzip: true });
  assert.equal(output, raw.replace('target = "mods/"\nunzip = false', 'target = "mods/"\nunzip = true'));
});

test("editing multiline downloads preserves unrelated configuration", () => {
  const raw = '# head\n[download]\ndirectUrl = [\n  "https://example.com/old.zip",\n] # sources\nfuture = 123\n[basic]\nsource = "a.zip"\nunzip = true\n';
  const model = parse(raw);
  model.download.directUrl = ["https://example.com/new.zip"];
  const output = save(raw, model);
  assert.equal(output, raw.replace('[\n  "https://example.com/old.zip",\n]', '["https://example.com/new.zip"]'));
  assert.deepEqual(parse(output).download.directUrl, model.download.directUrl);
});

test("new fields insert in basic without rewriting later sections", () => {
  const raw = '[basic]\nsource = "a.zip"\n\n[dependencies]\n"base"\n[dependencies.child]\n  unzip = false\n';
  const output = editBasic(raw, { unzip: true, target: "mods/" });
  assert.equal(output, raw.replace('[dependencies]\n', 'target = "mods/"\nunzip = true\n[dependencies]\n'));
});

test("required dependency list edits preserve nested dependencies and unknown entries", () => {
  const raw = '[basic]\nsource = "a.zip"\n[dependencies]\n# list\n"old"\nfuture = "keep"\n[dependencies.child]\n  unzip = true\n';
  const model = parse(raw);
  model.dependencies.entries = ["new"];
  const output = save(raw, model);
  assert.equal(output, raw.replace('"old"\n', '').replace('[dependencies.child]', '"new"\n[dependencies.child]'));
});

test("missing basic section and empty values can be edited without corrupting content", () => {
  const raw = '# keep\n[download]\ndirectUrl = []';
  const output = editBasic(raw, { unzip: true, target: "mods/" });
  assert.equal(parse(output).basic.unzip, true);
  assert.equal(parse(output).basic.target, "mods/");
  const empty = '[basic]\ntarget =   # destination\n';
  assert.equal(parse(editBasic(empty, { target: "mods/" })).basic.target, "mods/");
});

test("ZIP-only help is localized and does not hide the flag for unresolved filenames", () => {
  const fields = schema.sections.find((section) => section.key === "basic").fields;
  const unzip = fields.find((field) => field.key === "unzip");
  const target = fields.find((field) => field.key === "target");
  assert.equal(unzip.visibleWhen, undefined);
  assert.match(translateStaticText("zh_cn", unzip.help), /仅对 \.zip 生效/);
  assert.match(translateStaticText("en_us", unzip.help), /Only affects \.zip/);
  for (const locale of ["zh_cn", "en_us"]) {
    assert.match(translateStaticText(locale, target.help), /mods\//);
    assert.match(translateStaticText(locale, target.help), /renamed\.zip/);
  }
});

test("editing legacy dependency lists replaces the source and retains comments", () => {
  const raw = '[basic]\nsource = "a.zip"\ndependencies = "old" # preserve note\n';
  const model = parse(raw);
  model.dependencies.entries = ["new"];
  const output = save(raw, model);
  assert.ok(!output.includes('dependencies = "old"'));
  assert.ok(output.includes("# preserve note"));
  assert.deepEqual(parse(output).dependencies.entries, ["new"]);
});

test("collection include and inline remote sections use collection fields", () => {
  const raw = [
    "[basic]",
    'type = "collection"',
    'include = ["child"]',
    "[remote.example]",
    'target = "mods/example.jar"',
    'directUrl = ["https://example.com/example.jar"]',
    'priority = ["directUrl"]',
    ""
  ].join("\n");
  const parsed = parseStructuredDocument(raw, documentSchemas.info);
  assert.deepEqual(parsed.model.basic.include, ["child"]);
  assert.deepEqual(parsed.model["remote.example"].directUrl, ["https://example.com/example.jar"]);
  assert.deepEqual(parsed.model["remote.example"].priority, ["directUrl"]);
  assert.equal(parsed.issues.some((issue) => issue.severity === "error"), false);
  const output = serializeStructuredDocumentWithPreservedRaw(raw, parsed.model, documentSchemas.info);
  assert.deepEqual(parseStructuredDocument(output, documentSchemas.info).model["remote.example"].directUrl, ["https://example.com/example.jar"]);
});

test("collection inline remote entries are declared one by one", () => {
  const info = documentSchemas.info;
  assert.ok(!info.sections.some((section) => section.key === "remote"));
  assert.deepEqual(info.prefixSections.map((item) => item.prefix), ["remote"]);
  const templateFields = info.prefixSections[0].template.fields.map((field) => field.key);
  for (const key of ["target", "directUrl", "priority", "modrinth_projectid", "curseforge_fileid"]) {
    assert.ok(templateFields.includes(key), key);
  }
  assert.equal(documentSchemas40.info.prefixSections, undefined);
});

test("multiple inline remote sections round-trip independently", () => {
  const raw = [
    "[basic]",
    'type = "collection"',
    'source = "collections/pack.mrpack"',
    "[remote.first]",
    'source = "first.jar"',
    'target = "mods/first.jar"',
    'directUrl = ["https://example.com/first.jar"]',
    "",
    "[remote.second]",
    'source = "second.jar"',
    'target = "config/second.toml"',
    'priority = ["modrinth", "curseforge"]',
    ""
  ].join("\n");
  const parsed = parseStructuredDocument(raw, documentSchemas.info);
  assert.deepEqual(parsed.model["remote.first"].directUrl, ["https://example.com/first.jar"]);
  assert.deepEqual(parsed.model["remote.second"].priority, ["modrinth", "curseforge"]);
  assert.equal(parsed.model.remote, undefined);
  const output = serializeStructuredDocumentWithPreservedRaw(raw, parsed.model, documentSchemas.info);
  assert.ok(!output.includes("[remote.*]"));
  const reparsed = parseStructuredDocument(output, documentSchemas.info);
  assert.deepEqual(reparsed.model["remote.first"], parsed.model["remote.first"]);
  assert.deepEqual(reparsed.model["remote.second"], parsed.model["remote.second"]);
});

test("all existing document templates still parse and serialize", () => {
  for (const type of Object.keys(documentSchemas)) {
    if (!documentSchemas[type].supportsStructured) {
      continue;
    }
    const template = createEmptyTemplate(type);
    const parsed = parseStructuredDocument(template, documentSchemas[type]);
    assert.ok(parsed.model, type);
    assert.ok(!parsed.issues.some((issue) => issue.severity === "error"), type);
    const output = serializeStructuredDocumentWithPreservedRaw(template, parsed.model, documentSchemas[type]);
    assert.ok(!parseStructuredDocument(output, documentSchemas[type]).issues.some((issue) => issue.severity === "error"), type);
  }
});

test("legacy base fields migrate to canonical version fields", () => {
  const legacyVersion = 'base = "1.0.0"\ndlc = "1.0.0"\n';
  const versionModel = parseStructuredDocument(legacyVersion, documentSchemas.version).model;
  assert.equal(versionModel.__root__.version, "1.0.0");
  assert.equal(versionModel.__root__.base, undefined);
  assert.match(serializeStructuredDocumentWithPreservedRaw(legacyVersion, versionModel, documentSchemas.version), /version = "1.0.0"/);

  const legacyUpdate = '[version]\nplatform = "universal"\nbase = "1.0.0"\nbase_new = "1.1.0"\n';
  const updateModel = parseStructuredDocument(legacyUpdate, documentSchemas.update).model;
  assert.equal(updateModel.version.version, "1.0.0");
  assert.equal(updateModel.version.version_new, "1.1.0");
  assert.equal(updateModel.version.base, undefined);
  assert.match(serializeStructuredDocumentWithPreservedRaw(legacyUpdate, updateModel, documentSchemas.update), /version_new = "1.1.0"/);
});

test("generic registration has no application fields before explicit registration", () => {
  const { DcLanguages, DcField, registerDefinition } = require("../../dclanguage/js/registry.ts");
  const language = DcLanguages.create();
  assert.deepEqual(language.rootCategory.fields, []);
  assert.equal(registerDefinition({ formatVersion: 1, profiles: [] }).size, 0);
  const options = language.registerMainCategory("options", false);
  const enabled = language.addField(options, new DcField({ name: "enabled", type: "boolean", defaultValue: false }), false);
  assert.equal(language.category(["OPTIONS"]).fields[0], enabled);
  assert.equal(enabled.defaultValue, false);
  assert.throws(() => language.addField(options, new DcField({ name: "ENABLED", type: "boolean" }), false), /already registered/);
  const foreign = DcLanguages.create().registerMainCategory("options", false);
  assert.throws(() => language.addField(foreign, new DcField({ name: "count", type: "number" }), false), /does not belong/);
  assert.throws(() => registerDefinition({ formatVersion: 2, profiles: [] }), /Unsupported/);
  assert.throws(() => registerDefinition({ profiles: [{ id: "a", categories: [] }, { id: "a", categories: [] }] }), /duplicate/);
});


function versionFields(version, type, sectionKey) {
  const section = getDocumentSchemas(version)[type].sections.find((item) => item.key === sectionKey);
  return section ? section.fields : [];
}

test("versioned schema exposes distinct document lists", () => {
  assert.deepEqual(getOrderedDocumentTypes("4.0").filter((type) => type === "required_notice" || type === "folder_metadata"), ["required_notice"]);
  assert.deepEqual(getOrderedDocumentTypes("5.0").filter((type) => type === "required_notice" || type === "folder_metadata"), ["folder_metadata"]);
  assert.ok(ALL_DOCUMENT_TYPES.includes("required_notice"));
  assert.ok(ALL_DOCUMENT_TYPES.includes("folder_metadata"));
  assert.ok(isEditorTargetVersion("4.0"));
  assert.ok(isEditorTargetVersion("5.0"));
  assert.ok(!isEditorTargetVersion("4.1"));
});

test("the embedded editor uses host diagnostics for 5.0 and resumes form editing after repair", async (t) => {
  const { LocalBackend } = require("../src/services/backend/LocalBackend.ts");
  const previous = global.window;
  t.after(() => { global.window = previous; });
  const broken = '[ui]\nbackgroundImage = "art/a.png';
  const fixed = broken + '"';
  const syntax = { severity: "error", source: "syntax", line: 2, message: "Unterminated string" };
  const requests = [];
  global.window = { dlcEditorHost: {
    diagnostics: async (profile, text) => {
      requests.push([profile, text]);
      return JSON.stringify(text === broken ? [syntax] : []);
    }
  } };
  const backend = new LocalBackend("5.0");
  const invalid = await backend.parse("config", broken);
  assert.equal(invalid.model, null);
  assert.deepEqual(await backend.validate("config", broken, invalid.model, invalid.issues), [syntax]);
  assert.equal((await backend.parse("config", fixed)).model.ui.backgroundImage, "art/a.png");
  await new LocalBackend("4.0").parse("config", "[ui]\nShowOnFirstRun = true");
  assert.deepEqual(requests, [["config", broken], ["config", fixed]]);
});

test("5.0 desktop artwork edits preserve unknown fields, comments and line endings", () => {
  const schema = documentSchemas.config;
  assert.ok(!versionFields("4.0", "config", "ui").some((field) => field.key === "backgroundImage"));
  const ui = schema.sections.find((section) => section.key === "ui");
  const field = ui.fields.find((item) => item.key === "backgroundImage");
  assert.equal(field.kind, "text");
  assert.equal(ui.fields.some((item) => item.key === "modpackUrl"), false);
  assert.ok(schema.sections.find((section) => section.key === "modpack").fields.some((item) => item.key === "modpackUrl"));
  for (const locale of ["zh_cn", "en_us"]) {
    assert.notEqual(translateStaticText(locale, field.help), field.help);
  }
  const raw = '# Keep\r\n[ui]\r\nbackgroundImage  =  "art/a.png"  # Desktop\r\nextraField = 9\r\n[future]\r\nenabled = true\r\n';
  const model = parseStructuredDocument(raw, schema).model;
  model.ui.backgroundImage = "art/b.png";
  assert.equal(serializeStructuredDocumentWithPreservedRaw(raw, model, schema), raw.replace("art/a.png", "art/b.png"));
});

test("config fields do not leak across versions", () => {
  const ui40 = versionFields("4.0", "config", "ui");
  const ui50 = versionFields("5.0", "config", "ui");
  assert.ok(ui40.some((field) => field.key === "serverSupport"));
  assert.ok(ui40.some((field) => field.key === "ShowOnFirstRun"));
  assert.ok(ui40.some((field) => field.key === "WaitingTime"));
  assert.ok(!ui50.some((field) => field.key === "serverSupport"));
  assert.ok(ui50.some((field) => field.key === "showOnFirstRun"));
  assert.ok(ui50.some((field) => field.key === "waitingTime"));

  const downloads40 = versionFields("4.0", "config", "downloads");
  const downloads50 = versionFields("5.0", "config", "downloads");
  assert.ok(downloads40.some((field) => field.key === "downloadMirrorProbeCount"));
  assert.ok(downloads40.some((field) => field.key === "downloadMirrorProbeStrategy"));
  assert.ok(!downloads50.some((field) => field.key === "downloadMirrorProbeCount"));

  const modpack50 = versionFields("5.0", "config", "modpack");
  assert.ok(modpack50.some((field) => field.key === "packUpdateChannel"));
  assert.ok(!versionFields("4.0", "config", "modpack").some((field) => field.key === "packUpdateChannel"));
  assert.match(createEmptyTemplate("config", "5.0"), /\npackUpdateChannel = "all"\n/);
  assert.doesNotMatch(createEmptyTemplate("config", "4.0"), /packUpdateChannel/);
  assert.doesNotMatch(createEmptyTemplate("config", "5.0"), /serverSupport/);
  assert.match(createEmptyTemplate("config", "4.0"), /smart_precheck/);
});

test("5.0 custom release API edits preserve the repository URL and path placeholders", () => {
  const fields = versionFields("5.0", "config", "modpack");
  const api = fields.find((field) => field.key === "updateGitApi");
  const path = fields.find((field) => field.key === "updateGitApiPath");
  assert.deepEqual(api.options.map((option) => option.value), ["auto", "v5", "gitlab", "custom"]);
  assert.deepEqual(path.visibleWhen, { sectionKey: "modpack", fieldKey: api.key, equals: "custom" });
  for (const locale of ["zh_cn", "en_us"]) {
    assert.match(translateStaticText(locale, api.help), /custom/);
    assert.match(translateStaticText(locale, path.help), /\{owner\}.*\{repo\}.*\{project\}/);
  }
  assert.ok(!versionFields("4.0", "config", "modpack").some((field) => field.key.startsWith("updateGitApi")));
  assert.doesNotMatch(createEmptyTemplate("config", "4.0"), /updateGitApi/);

  const raw = createEmptyTemplate("config", "5.0").replace('updateGitRepo = ""', 'updateGitRepo = "http://[::1]:8080/group/pack" # local');
  const model = parseStructuredDocument(raw, documentSchemas.config).model;
  assert.equal(model.modpack.updateGitApi, "auto");
  assert.equal(model.modpack.updateGitApiPath, "");
  model.modpack.updateGitApi = "custom";
  model.modpack.updateGitApiPath = "/mirror/{project}/releases";
  const saved = serializeStructuredDocumentWithPreservedRaw(raw, model, documentSchemas.config);
  assert.equal(saved, raw.replace('updateGitApi = "auto"', 'updateGitApi = "custom"')
    .replace('updateGitApiPath = ""', 'updateGitApiPath = "/mirror/{project}/releases"'));
});

test("version and update templates use the selected version format", () => {
  const version40 = createEmptyTemplate("version", "4.0");
  assert.match(version40, /^base = "1\.0\.0"/m);
  assert.match(version40, /^dlc = ""/m);
  assert.doesNotMatch(version40, /^version = /m);

  const version50 = createEmptyTemplate("version", "5.0");
  assert.match(version50, /^version = /m);
  assert.doesNotMatch(version50, /^base = /m);

  const update40 = createEmptyTemplate("update", "4.0");
  assert.match(update40, /^base = ""/m);
  assert.match(update40, /^base_new = ""/m);
  assert.doesNotMatch(update40, /^version = /m);

  const update50 = createEmptyTemplate("update", "5.0");
  assert.match(update50, /^version = ""/m);
  assert.doesNotMatch(update50, /^base = ""/m);
  assert.doesNotMatch(update50, /^base_new = ""/m);
});

test("document detection follows the target version", () => {
  assert.equal(detectDocumentType("DLC/required/notice.dc", "", "4.0"), "required_notice");
  assert.equal(detectDocumentType("DLC/required/notice.dc", "", "5.0"), "notice");
  assert.equal(detectDocumentType("DLC/foo/_metadata.dc", "", "5.0"), "folder_metadata");
});

test("4.0 templates parse without errors for every ordered type", () => {
  const schemas = getDocumentSchemas("4.0");
  for (const type of getOrderedDocumentTypes("4.0")) {
    if (!schemas[type].supportsStructured) {
      continue;
    }
    const parsed = parseStructuredDocument(createEmptyTemplate(type, "4.0"), schemas[type]);
    assert.ok(!parsed.issues.some((issue) => issue.severity === "error"), `${type}: ${JSON.stringify(parsed.issues)}`);
  }
});

test("legacy fields stay hidden in 5.0 and visible in 4.0", () => {
  const version50 = versionFields("5.0", "version", "__root__");
  const version40 = versionFields("4.0", "version", "__root__");
  const update50 = versionFields("5.0", "update", "version");
  const update40 = versionFields("4.0", "update", "version");
  assert.ok(version50.find((field) => field.key === "base").hiddenInForm);
  assert.ok(version50.find((field) => field.key === "dlc").hiddenInForm);
  assert.ok(!version40.find((field) => field.key === "base").hiddenInForm);
  assert.ok(!version40.find((field) => field.key === "dlc").hiddenInForm);
  assert.ok(update50.find((field) => field.key === "dlc").hiddenInForm);
  assert.ok(!update40.find((field) => field.key === "dlc").hiddenInForm);
});

test("collection fields stay in the 5.0 info schema", () => {
  assert.ok(versionFields("5.0", "info", "basic").some((field) => field.key === "include"));
  assert.ok(!versionFields("4.0", "info", "basic").some((field) => field.key === "include"));
});

test("5.0 notice template omits neverShow while 4.0 keeps it for compatibility", () => {
  assert.doesNotMatch(createEmptyTemplate("notice", "5.0"), /neverShow/);
  assert.match(createEmptyTemplate("notice", "4.0"), /\nneverShow = false\n/);
});
