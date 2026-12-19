const assert = require("node:assert/strict");
const fs = require("node:fs");
const http = require("node:http");
const os = require("node:os");
const path = require("node:path");
const test = require("node:test");
const zlib = require("node:zlib");

const { createSearchHttpServer } = require("../dist/server/src/httpServer.js");

function jsonRes(data, status = 200) {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => data
  };
}

test("search server serves healthz, external MOD_INDEX_PATH dictionary search, SHA-1 resolve, paired versions, and CORS checks", async () => {
  const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), "dc-editor-server-test-"));
  const dictPath = path.join(tempDir, "extra-index.json");
  fs.writeFileSync(
    dictPath,
    JSON.stringify([
      {
        zh: "测试魔法扩展",
        aliases: ["测试扩展"],
        en: "Test Magic Addon",
        slug: "test-magic-addon",
        kind: "mod"
      }
    ]),
    "utf8"
  );

  const sha1 = "1234567890abcdef1234567890abcdef12345678";
  const observedCfHeaders = [];

  const mockFetch = async (url, init = {}) => {
    const s = String(url);
    if (s.startsWith("https://api.curseforge.com/v1/mods/search")) {
      observedCfHeaders.push(init.headers?.["x-api-key"]);
      return jsonRes({
        data: [
          {
            id: 555111,
            slug: "test-magic-addon",
            name: "Test Magic Addon",
            summary: "Magic summary",
            classId: 6,
            downloadCount: 95000,
            authors: [{ name: "Tester" }],
            links: { sourceUrl: "https://github.com/example/test-magic" },
            latestFiles: [
              {
                id: 999111,
                displayName: "test-magic-1.0.0.jar",
                fileName: "test-magic-1.0.0.jar",
                fileDate: "2026-02-01T12:00:00Z",
                releaseType: 1,
                gameVersions: ["1.20.1", "Forge"],
                hashes: [{ algo: 1, value: sha1 }]
              }
            ],
            latestFilesIndexes: [
              { gameVersion: "1.20.1", fileId: 999111, filename: "test-magic-1.0.0.jar", releaseType: 1, modLoader: 1 }
            ]
          }
        ]
      });
    }
    if (s.startsWith("https://api.curseforge.com/v1/mods/555111/files")) {
      observedCfHeaders.push(init.headers?.["x-api-key"]);
      return jsonRes({
        data: [
          {
            id: 999111,
            displayName: "test-magic-1.0.0.jar",
            fileName: "test-magic-1.0.0.jar",
            fileDate: "2026-02-01T12:00:00Z",
            releaseType: 1,
            gameVersions: ["1.20.1", "Forge"],
            hashes: [{ algo: 1, value: sha1 }]
          }
        ]
      });
    }
    if (s.startsWith("https://api.curseforge.com/v1/mods/555111")) {
      observedCfHeaders.push(init.headers?.["x-api-key"]);
      return jsonRes({
        data: {
          id: 555111,
          slug: "test-magic-addon",
          name: "Test Magic Addon",
          summary: "Magic summary",
          classId: 6,
          downloadCount: 95000,
          authors: [{ name: "Tester" }],
          links: { sourceUrl: "https://github.com/example/test-magic" },
          latestFilesIndexes: [
            { gameVersion: "1.20.1", fileId: 999111, filename: "test-magic-1.0.0.jar", releaseType: 1, modLoader: 1 }
          ]
        }
      });
    }
    if (s.startsWith("https://api.modrinth.com/v2/search")) {
      return jsonRes({
        hits: [
          {
            project_id: "mr555111",
            slug: "test-magic-addon",
            title: "Test Magic Addon",
            description: "Magic summary",
            author: "Tester",
            project_type: "mod",
            downloads: 40000,
            categories: ["forge"],
            versions: ["1.20.1"]
          }
        ]
      });
    }
    if (s.endsWith("/version_files") && init.method === "POST") {
      return jsonRes({
        [sha1]: {
          id: "mrver999",
          project_id: "mr555111",
          name: "1.0.0",
          version_number: "1.0.0",
          version_type: "release",
          date_published: "2026-02-01T12:02:00Z",
          game_versions: ["1.20.1"],
          loaders: ["forge"],
          files: [{ url: "", filename: "test-magic-1.0.0.jar", primary: true, size: 1, hashes: { sha1 } }]
        }
      });
    }
    if (s.endsWith("/project/mr555111/version")) {
      return jsonRes([
        {
          id: "mrver999",
          project_id: "mr555111",
          name: "1.0.0",
          version_number: "1.0.0",
          version_type: "release",
          date_published: "2026-02-01T12:02:00Z",
          game_versions: ["1.20.1"],
          loaders: ["forge"],
          files: [{ url: "", filename: "test-magic-1.0.0.jar", primary: true, size: 1, hashes: { sha1 } }]
        }
      ]);
    }
    if (s.endsWith("/project/mr555111")) {
      return jsonRes({
        id: "mr555111",
        slug: "test-magic-addon",
        title: "Test Magic Addon",
        description: "Magic summary",
        project_type: "mod",
        downloads: 40000,
        source_url: "https://github.com/example/test-magic",
        game_versions: ["1.20.1"],
        loaders: ["forge"]
      });
    }
    if (s.startsWith("https://mod.mcimirror.top/translate/")) {
      return jsonRes([{ project_id: "mr555111", translated: "魔法扩展中文翻译", original: "Magic summary" }]);
    }
    return jsonRes({}, 404);
  };

  const handle = createSearchHttpServer(
    {
      port: 0,
      host: "127.0.0.1",
      curseforgeApiKey: "secret-cf-key-test",
      apiKeys: ["backend-secret-1", "backend-secret-2"],
      allowedOrigins: ["https://allowed.example.com"],
      corsAllowHeaders: ["apikey", "X-Auth-Token", "x-api-key"],
      rateLimitRpm: 120,
      trustProxy: false,
      modIndexPath: dictPath,
      modIndexReloadMs: 0,
      allowMcimFallback: true,
      enableMcimTranslate: true,
      preferModrinthMirror: false,
      userAgent: "TestAgent/1.0"
    },
    {
      fetchImpl: mockFetch,
      logger: { info: () => {}, warn: () => {}, error: () => {} }
    }
  );

  const bound = await handle.start();
  const baseUrl = `http://127.0.0.1:${bound.port}`;

  try {
    // OPTIONS preflight allows X-API-Key, Authorization, and deduplicated extra CORS headers
    const preflightRes = await fetch(`${baseUrl}/v1/search`, {
      method: "OPTIONS",
      headers: { Origin: "https://allowed.example.com" }
    });
    assert.equal(preflightRes.status, 204);
    const allowHeaders = preflightRes.headers.get("access-control-allow-headers") || "";
    const parsedAllowHeaders = allowHeaders.split(",").map((s) => s.trim()).filter(Boolean);
    assert.ok(parsedAllowHeaders.includes("Content-Type"));
    assert.ok(parsedAllowHeaders.includes("X-API-Key"));
    assert.ok(parsedAllowHeaders.includes("Authorization"));
    assert.ok(parsedAllowHeaders.includes("apikey"));
    assert.ok(parsedAllowHeaders.includes("X-Auth-Token"));
    assert.equal(
      parsedAllowHeaders.filter((h) => h.toLowerCase() === "x-api-key").length,
      1
    );

    // Health check stays unauthenticated
    const healthRes = await fetch(`${baseUrl}/healthz`, {
      headers: { Origin: "https://allowed.example.com" }
    });
    assert.equal(healthRes.status, 200);
    const health = await healthRes.json();
    assert.equal(health.ok, true);
    assert.equal(health.authRequired, true);
    assert.equal(health.curseforgeMode, "official-key");
    assert.equal(health.externalDictionarySize, 1);

    // Disallowed origin rejected
    const forbiddenRes = await fetch(`${baseUrl}/v1/search?q=test`, {
      headers: { Origin: "https://evil.example.com" }
    });
    assert.equal(forbiddenRes.status, 403);

    // Missing or invalid API key rejected with 401
    const noKeyRes = await fetch(`${baseUrl}/v1/search?q=test`, {
      headers: { Origin: "https://allowed.example.com" }
    });
    assert.equal(noKeyRes.status, 401);
    const badKeyRes = await fetch(`${baseUrl}/v1/search?q=test`, {
      headers: {
        Origin: "https://allowed.example.com",
        "X-API-Key": "wrong-key"
      }
    });
    assert.equal(badKeyRes.status, 401);

    // Search via pinyin for external dictionary entry with X-API-Key
    const searchRes = await fetch(`${baseUrl}/v1/search?q=ceshimofakuozhan&kind=mod`, {
      headers: {
        Origin: "https://allowed.example.com",
        "X-API-Key": "backend-secret-1"
      }
    });
    assert.equal(searchRes.status, 200);
    assert.ok((searchRes.headers.get("cache-control") || "").includes("private"));
    const searchData = await searchRes.json();
    assert.equal(searchData.source, "backend");
    assert.equal(searchData.items[0].zhName, "测试魔法扩展");
    assert.equal(searchData.items[0].zhSummary, "魔法扩展中文翻译");
    assert.equal(searchData.items[0].curseforge.id, "555111");
    assert.equal(searchData.items[0].modrinth.id, "mr555111");
    assert.equal(searchData.items[0].curseforge.latestFiles, undefined);
    assert.equal(searchData.items[0].curseforge.latestFilesIndexes, undefined);
    assert.equal(searchData.items[0].aliases, undefined);
    assert.equal(searchData.items[0].relevanceScore, undefined);
    assert.equal(searchData.items[0].pairReason, undefined);
    assert.equal(searchData.items[0].modrinth.gameVersions, undefined);
    assert.equal(searchData.items[0].modrinth.loaders, undefined);

    // Resolve CF -> MR by SHA-1 with Bearer token
    const resolveRes = await fetch(`${baseUrl}/v1/resolve`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Origin: "https://allowed.example.com",
        Authorization: "Bearer backend-secret-2"
      },
      body: JSON.stringify({
        project: {
          key: "cf:555111",
          kind: "mod",
          title: "Test Magic Addon",
          slug: "test-magic-addon",
          authors: ["Tester"],
          downloads: 95000,
          curseforge: {
            id: "555111",
            slug: "test-magic-addon",
            name: "Test Magic Addon",
            latestFiles: [
              {
                id: "999111",
                displayName: "test-magic-1.0.0.jar",
                fileName: "test-magic-1.0.0.jar",
                fileDate: "2026-02-01T12:00:00Z",
                releaseType: 1,
                gameVersions: ["1.20.1"],
                loaders: ["forge"],
                sha1
              }
            ]
          },
          pairConfidence: "single-platform"
        }
      })
    });
    assert.equal(resolveRes.status, 200);
    const resolveData = await resolveRes.json();
    assert.equal(resolveData.project.modrinth.id, "mr555111");
    assert.equal(resolveData.project.pairConfidence, "exact-hash");

    // Versions endpoint with X-API-Key
    const versionsRes = await fetch(`${baseUrl}/v1/versions?cfId=555111&mrId=mr555111&mcVersion=1.20.1&loader=forge`, {
      headers: {
        Origin: "https://allowed.example.com",
        "X-API-Key": "backend-secret-1"
      }
    });
    assert.equal(versionsRes.status, 200);
    assert.ok((versionsRes.headers.get("cache-control") || "").includes("private"));
    const versionsData = await versionsRes.json();
    assert.equal(versionsData.versions.length, 1);
    assert.equal(versionsData.versions[0].confidence, "exact-hash");
    assert.equal(versionsData.versions[0].curseforgeFile.id, "999111");
    assert.equal(versionsData.versions[0].modrinthVersion.id, "mrver999");

    // Server injected secret CF API key upstream without leaking to client
    assert.ok(observedCfHeaders.every((k) => k === "secret-cf-key-test"));
  } finally {
    await handle.stop();
    fs.rmSync(tempDir, { recursive: true, force: true });
  }
});

test("search server loads 7-column CSV via MOD_INDEX_PATH and pairs distinct cfSlug <-> mrSlug", async () => {
  const tempDir = fs.mkdtempSync(path.join(os.tmpdir(), "dc-editor-server-csv-test-"));
  const csvPath = path.join(tempDir, "sample-dictionary.csv");
  fs.writeFileSync(
    csvPath,
    [
      "\uFEFF# Sample header comment",
      "# Format: id,cfSlug,mrSlug,primary,secondary,abbr,modIds",
      "7771,alpha-cf-slug,alpha-mr-slug,阿尔法测试,Alpha Test,AT,alphatest"
    ].join("\n"),
    "utf8"
  );

  const mockFetch = async (url) => {
    const s = String(url);
    if (s.startsWith("https://api.curseforge.com/v1/mods/search")) {
      return jsonRes({
        data: [
          {
            id: 888001,
            slug: "alpha-cf-slug",
            name: "Alpha Test",
            summary: "Alpha CF",
            classId: 6,
            downloadCount: 12000,
            authors: [{ name: "Dev1" }],
            latestFiles: [],
            latestFilesIndexes: []
          }
        ]
      });
    }
    if (s.startsWith("https://api.modrinth.com/v2/search")) {
      return jsonRes({
        hits: [
          {
            project_id: "mrAlpha1",
            slug: "alpha-mr-slug",
            title: "Alpha Test",
            description: "Alpha MR",
            author: "Dev2",
            project_type: "mod",
            downloads: 9000,
            categories: ["fabric"],
            versions: ["1.21.1"]
          }
        ]
      });
    }
    if (s.endsWith("/project/alpha-mr-slug") || s.endsWith("/project/mrAlpha1")) {
      return jsonRes({
        id: "mrAlpha1",
        slug: "alpha-mr-slug",
        title: "Alpha Test",
        description: "Alpha MR",
        project_type: "mod",
        downloads: 9000,
        game_versions: ["1.21.1"],
        loaders: ["fabric"]
      });
    }
    if (s.startsWith("https://mod.mcimirror.top/translate/")) {
      return jsonRes([]);
    }
    return jsonRes({}, 404);
  };

  const handle = createSearchHttpServer(
    {
      port: 0,
      host: "127.0.0.1",
      curseforgeApiKey: "cf-key",
      allowedOrigins: ["*"],
      rateLimitRpm: 0,
      trustProxy: false,
      modIndexPath: csvPath,
      modIndexReloadMs: 0,
      allowMcimFallback: true,
      enableMcimTranslate: true,
      preferModrinthMirror: false,
      userAgent: "TestAgent/1.0"
    },
    {
      fetchImpl: mockFetch,
      logger: { info: () => {}, warn: () => {}, error: () => {} }
    }
  );

  const bound = await handle.start();
  const baseUrl = `http://127.0.0.1:${bound.port}`;

  try {
    const health = await (await fetch(`${baseUrl}/healthz`)).json();
    assert.equal(health.ok, true);
    assert.equal(health.externalDictionarySize, 1);

    const searchData = await (
      await fetch(`${baseUrl}/v1/search?q=aerfaceshi&kind=mod`)
    ).json();
    assert.equal(searchData.items[0].zhName, "阿尔法测试");
    assert.equal(searchData.items[0].curseforge.id, "888001");
    assert.equal(searchData.items[0].modrinth.id, "mrAlpha1");
    assert.equal(searchData.items[0].pairConfidence, "dictionary");

    const resolveData = await (
      await fetch(`${baseUrl}/v1/resolve`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          project: {
            key: "cf:888001",
            kind: "mod",
            title: "Alpha Test",
            slug: "alpha-cf-slug",
            authors: ["Dev1"],
            downloads: 12000,
            curseforge: { id: "888001", slug: "alpha-cf-slug", name: "Alpha Test", latestFiles: [] },
            pairConfidence: "single-platform"
          }
        })
      })
    ).json();
    assert.equal(resolveData.project.modrinth.id, "mrAlpha1");
    assert.equal(resolveData.project.pairConfidence, "dictionary");
  } finally {
    await handle.stop();
    fs.rmSync(tempDir, { recursive: true, force: true });
  }
});

function rawHttpRequest(port, method, rawPath, body, extraHeaders = {}) {
  return new Promise((resolve, reject) => {
    const payload = body === undefined ? undefined : JSON.stringify(body);
    const req = http.request(
      {
        hostname: "127.0.0.1",
        port,
        method,
        path: rawPath,
        headers: {
          ...(payload
            ? {
                "Content-Type": "application/json",
                "Content-Length": Buffer.byteLength(payload)
              }
            : {}),
          ...extraHeaders
        }
      },
      (res) => {
        const chunks = [];
        res.on("data", (chunk) => chunks.push(chunk));
        res.on("end", () => {
          const rawBuf = Buffer.concat(chunks);
          const decoded =
            res.headers["content-encoding"] === "gzip" ? zlib.gunzipSync(rawBuf) : rawBuf;
          const text = decoded.toString("utf8");
          resolve({
            status: res.statusCode,
            headers: res.headers,
            body: text ? JSON.parse(text) : null
          });
        });
      }
    );
    req.on("error", reject);
    if (payload) {
      req.write(payload);
    }
    req.end();
  });
}

test("search server supports BASE_PATH prefix and normalizes redundant slashes safely", async () => {
  const mockFetch = async (url) => {
    const s = String(url);
    if (s.startsWith("https://api.curseforge.com/v1/mods/search")) {
      return jsonRes({
        data: [
          {
            id: 328085,
            slug: "create",
            name: "Create",
            summary: "Create mod",
            classId: 6,
            downloadCount: 100000,
            authors: [{ name: "simibubi" }],
            latestFiles: [],
            latestFilesIndexes: []
          }
        ]
      });
    }
    if (s.startsWith("https://api.modrinth.com/v2/search")) {
      return jsonRes({
        hits: [
          {
            project_id: "LNytGWDc",
            slug: "create",
            title: "Create",
            description: "Create mod",
            author: "simibubi",
            project_type: "mod",
            downloads: 90000,
            categories: ["forge"],
            versions: ["1.20.1"]
          }
        ]
      });
    }
    if (s.includes("/project/LNytGWDc")) {
      return jsonRes({
        id: "LNytGWDc",
        slug: "create",
        title: "Create",
        description: "Create mod",
        project_type: "mod",
        downloads: 90000,
        game_versions: ["1.20.1"],
        loaders: ["forge"]
      });
    }
    if (s.startsWith("https://mod.mcimirror.top/translate/")) {
      return jsonRes([]);
    }
    return jsonRes({}, 404);
  };

  const handle = createSearchHttpServer(
    {
      port: 0,
      host: "127.0.0.1",
      basePath: "/mod-search/",
      curseforgeApiKey: "cf-key",
      allowedOrigins: ["*"],
      rateLimitRpm: 0,
      trustProxy: false,
      modIndexReloadMs: 0,
      allowMcimFallback: true,
      enableMcimTranslate: true,
      preferModrinthMirror: false,
      userAgent: "TestAgent/1.0"
    },
    {
      fetchImpl: mockFetch,
      logger: { info: () => {}, warn: () => {}, error: () => {} }
    }
  );

  const bound = await handle.start();
  try {
    // 1. Prefixed healthz
    const prefixedHealth = await rawHttpRequest(bound.port, "GET", "/mod-search/healthz");
    assert.equal(prefixedHealth.status, 200);
    assert.equal(prefixedHealth.body.ok, true);

    // 2. Unprefixed healthz (Docker HEALTHCHECK)
    const directHealth = await rawHttpRequest(bound.port, "GET", "/healthz");
    assert.equal(directHealth.status, 200);
    assert.equal(directHealth.body.ok, true);

    // 3. Leading double slash does not break WHATWG new URL()
    const doubleSlashHealth = await rawHttpRequest(bound.port, "GET", "//healthz");
    assert.equal(doubleSlashHealth.status, 200);
    assert.equal(doubleSlashHealth.body.ok, true);

    // 4. Redundant leading, internal, and trailing slashes on search
    const searchRes = await rawHttpRequest(
      bound.port,
      "GET",
      "//mod-search//v1/search/?q=create&kind=mod"
    );
    assert.equal(searchRes.status, 200);
    assert.equal(searchRes.body.items[0].curseforge.id, "328085");
    assert.equal(searchRes.body.items[0].modrinth.id, "LNytGWDc");

    // 5. Redundant slashes on POST resolve
    const resolveRes = await rawHttpRequest(bound.port, "POST", "/mod-search//v1/resolve/", {
      mrId: "LNytGWDc"
    });
    assert.equal(resolveRes.status, 200);
    assert.equal(resolveRes.body.project.modrinth.id, "LNytGWDc");

    // 6. Segment boundary safety: /mod-search-other/healthz must 404
    const wrongPrefix = await rawHttpRequest(bound.port, "GET", "/mod-search-other/healthz");
    assert.equal(wrongPrefix.status, 404);
  } finally {
    await handle.stop();
  }
});

test("search server gzips large JSON responses and resolves slimmed CF items from in-memory cache", async () => {
  const sha = "c".repeat(40);
  const longSummary = "A very descriptive summary for testing gzip compression. ".repeat(12);
  let cfFileCalls = 0;

  const mockFetch = async (url, init = {}) => {
    const s = String(url);
    if (s.startsWith("https://api.curseforge.com/v1/mods/search")) {
      return jsonRes({
        data: [
          {
            id: 606060,
            slug: "gzip-cf-mod",
            name: "Gzip CF Mod",
            summary: longSummary,
            classId: 6,
            downloadCount: 25000,
            authors: [{ name: "a1" }, { name: "a2" }, { name: "a3" }, { name: "a4" }],
            latestFiles: [
              {
                id: 707070,
                displayName: "gzip-cf-1.0.jar",
                fileName: "gzip-cf-1.0.jar",
                fileDate: "2026-01-01T00:00:00Z",
                releaseType: 1,
                gameVersions: ["1.20.1", "Forge"],
                hashes: [{ algo: 1, value: sha }]
              }
            ],
            latestFilesIndexes: [
              { gameVersion: "1.20.1", fileId: 707070, filename: "gzip-cf-1.0.jar", releaseType: 1, modLoader: 1 }
            ]
          }
        ]
      });
    }
    if (s.includes("/mods/606060/files") || s.endsWith("/mods/606060")) {
      cfFileCalls += 1;
      return jsonRes({ data: [] }, 404);
    }
    if (s.startsWith("https://api.modrinth.com/v2/search")) {
      return jsonRes({ hits: [] });
    }
    if (s.endsWith("/version_files") && init.method === "POST") {
      return jsonRes({
        [sha]: {
          id: "mrGzipVer",
          project_id: "mrGzipProj",
          name: "1.0",
          version_number: "1.0",
          version_type: "release",
          date_published: "2026-01-01T00:00:00Z",
          game_versions: ["1.20.1"],
          loaders: ["forge"],
          files: [{ url: "", filename: "gzip-cf-1.0.jar", primary: true, size: 1, hashes: { sha1: sha } }]
        }
      });
    }
    if (s.endsWith("/project/mrGzipProj")) {
      return jsonRes({
        id: "mrGzipProj",
        slug: "gzip-mr-mod",
        title: "Gzip CF Mod",
        description: "Paired via SHA-1",
        project_type: "mod",
        downloads: 10000,
        game_versions: ["1.20.1"],
        loaders: ["forge"]
      });
    }
    if (s.startsWith("https://mod.mcimirror.top/translate/")) {
      return jsonResponseCompat([]);
    }
    return jsonRes({}, 404);
  };
  const jsonResponseCompat = (data) => jsonRes(data);

  const handle = createSearchHttpServer(
    {
      port: 0,
      host: "127.0.0.1",
      curseforgeApiKey: "cf-key",
      allowedOrigins: ["*"],
      rateLimitRpm: 0,
      trustProxy: false,
      modIndexReloadMs: 0,
      allowMcimFallback: true,
      enableMcimTranslate: true,
      preferModrinthMirror: false,
      userAgent: "TestAgent/1.0"
    },
    {
      fetchImpl: mockFetch,
      logger: { info: () => {}, warn: () => {}, error: () => {} }
    }
  );

  const bound = await handle.start();
  try {
    const searchRes = await rawHttpRequest(
      bound.port,
      "GET",
      "/v1/search?q=gzip-cf-mod&kind=mod",
      undefined,
      { "Accept-Encoding": "gzip" }
    );
    assert.equal(searchRes.status, 200);
    assert.equal(searchRes.headers["content-encoding"], "gzip");
    assert.ok(String(searchRes.headers.vary || "").toLowerCase().includes("accept-encoding"));

    const item = searchRes.body.items[0];
    assert.equal(item.authors.length, 3);
    assert.equal(item.curseforge.latestFiles, undefined);
    assert.equal(item.curseforge.latestFilesIndexes, undefined);

    // Feed the slimmed CF project directly to /v1/resolve; server resolves via cached SHA-1 with 0 CF file calls
    const resolveRes = await rawHttpRequest(bound.port, "POST", "/v1/resolve", { project: item });
    assert.equal(resolveRes.status, 200);
    assert.equal(resolveRes.body.project.modrinth.id, "mrGzipProj");
    assert.equal(resolveRes.body.project.pairConfidence, "exact-hash");
    assert.equal(resolveRes.body.project.curseforge.latestFiles, undefined);
    assert.equal(resolveRes.body.project.modrinth.gameVersions, undefined);
    assert.equal(cfFileCalls, 0);
  } finally {
    await handle.stop();
  }
});

test("search server sets Access-Control-Max-Age and omits CORS headers when disableCors is true", async () => {
  const baseConfig = {
    port: 0,
    host: "127.0.0.1",
    rateLimitRpm: 0,
    trustProxy: false,
    modIndexReloadMs: 0,
    allowMcimFallback: true,
    enableMcimTranslate: false,
    preferModrinthMirror: false,
    userAgent: "TestAgent/1.0"
  };

  const handleWithCors = createSearchHttpServer(
    { ...baseConfig, allowedOrigins: ["https://dc.cozooo.com"] },
    { logger: { info: () => {}, warn: () => {}, error: () => {} } }
  );
  const boundWithCors = await handleWithCors.start();
  try {
    const preflight = await rawHttpRequest(
      boundWithCors.port,
      "OPTIONS",
      "/v1/search?q=dlc",
      undefined,
      { Origin: "https://dc.cozooo.com" }
    );
    assert.equal(preflight.status, 204);
    assert.equal(preflight.headers["access-control-allow-origin"], "https://dc.cozooo.com");
    assert.equal(preflight.headers["access-control-max-age"], "86400");
  } finally {
    await handleWithCors.stop();
  }

  const handleWithoutCors = createSearchHttpServer(
    { ...baseConfig, allowedOrigins: [], disableCors: true },
    { logger: { info: () => {}, warn: () => {}, error: () => {} } }
  );
  const boundWithoutCors = await handleWithoutCors.start();
  try {
    const preflight = await rawHttpRequest(
      boundWithoutCors.port,
      "OPTIONS",
      "/v1/search?q=dlc",
      undefined,
      { Origin: "https://dc.cozooo.com" }
    );
    assert.equal(preflight.status, 204);
    assert.equal(preflight.headers["access-control-allow-origin"], undefined);
    assert.equal(preflight.headers["access-control-max-age"], undefined);

    const health = await rawHttpRequest(
      boundWithoutCors.port,
      "GET",
      "/healthz",
      undefined,
      { Origin: "https://dc.cozooo.com" }
    );
    assert.equal(health.status, 200);
    assert.equal(health.headers["access-control-allow-origin"], undefined);
  } finally {
    await handleWithoutCors.stop();
  }
});
