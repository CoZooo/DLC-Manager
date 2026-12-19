import crypto from "node:crypto";
import http, { IncomingMessage, ServerResponse } from "node:http";
import zlib from "node:zlib";
import { ModSearchOrchestrator } from "../../src/services/modLookup/core/searchOrchestrator";
import {
  ConcreteResourceKind,
  ModResourceKind,
  UnifiedModProject
} from "../../src/services/modLookup/core/types";
import {
  CurseForgeClient,
  FetchLike,
  McimTranslateClient,
  ModrinthClient
} from "../../src/services/modLookup/core/upstreamClients";
import { ExternalDictionaryManager } from "./externalIndexLoader";

export interface SearchServerConfig {
  port: number;
  host: string;
  basePath?: string;
  curseforgeApiKey?: string;
  apiKeys?: string[];
  allowedOrigins: string[];
  disableCors?: boolean;
  corsAllowHeaders?: string[];
  rateLimitRpm: number;
  trustProxy: boolean;
  modIndexPath?: string;
  modIndexUrl?: string;
  modIndexReloadMs: number;
  allowMcimFallback: boolean;
  enableMcimTranslate: boolean;
  preferModrinthMirror: boolean;
  userAgent: string;
}

class SlidingWindowLimiter {
  private readonly buckets = new Map<string, number[]>();

  constructor(private readonly maxPerMinute: number) {}

  allow(ip: string): { allowed: boolean; retryAfterSec: number } {
    if (this.maxPerMinute <= 0) {
      return { allowed: true, retryAfterSec: 0 };
    }
    const now = Date.now();
    const cutoff = now - 60000;
    const prev = this.buckets.get(ip) || [];
    const active = prev.filter((ts) => ts > cutoff);
    if (active.length >= this.maxPerMinute) {
      const oldest = active[0];
      const retryAfterSec = Math.max(1, Math.ceil((oldest + 60000 - now) / 1000));
      this.buckets.set(ip, active);
      return { allowed: false, retryAfterSec };
    }
    active.push(now);
    this.buckets.set(ip, active);
    if (this.buckets.size > 5000) {
      for (const [k, list] of this.buckets.entries()) {
        if (list.length === 0 || list[list.length - 1] <= cutoff) {
          this.buckets.delete(k);
        }
      }
    }
    return { allowed: true, retryAfterSec: 0 };
  }
}

const DEFAULT_CORS_ALLOW_HEADERS = ["Content-Type", "X-API-Key", "Authorization"];
const HEADER_TOKEN_PATTERN = /^[!#$%&'*+\-.^_`|~0-9A-Za-z]+$/;

function buildCorsAllowHeaders(extraHeaders?: string[]): string {
  const seen = new Set<string>();
  const ordered: string[] = [];
  for (const raw of [...DEFAULT_CORS_ALLOW_HEADERS, ...(extraHeaders || [])]) {
    const trimmed = raw.trim();
    if (!trimmed || !HEADER_TOKEN_PATTERN.test(trimmed)) {
      continue;
    }
    const lower = trimmed.toLowerCase();
    if (seen.has(lower)) {
      continue;
    }
    seen.add(lower);
    ordered.push(trimmed);
  }
  return ordered.join(", ");
}

export function normalizeBasePath(raw?: string): string {
  const trimmed = (raw || "").trim();
  if (!trimmed) {
    return "";
  }
  const collapsed = trimmed.replace(/\/+/g, "/").replace(/\/+$/, "");
  if (!collapsed || collapsed === "/") {
    return "";
  }
  return collapsed.startsWith("/") ? collapsed : `/${collapsed}`;
}

export function resolveRoutePathname(rawPathname: string, normalizedBasePath: string): string {
  const clean = rawPathname.replace(/\/{2,}/g, "/") || "/";
  const noTrailing = clean.length > 1 ? clean.replace(/\/+$/, "") : clean;
  if (normalizedBasePath) {
    if (noTrailing === normalizedBasePath) {
      return "/";
    }
    if (noTrailing.startsWith(`${normalizedBasePath}/`)) {
      return noTrailing.slice(normalizedBasePath.length);
    }
  }
  return noTrailing;
}

function parseAllowedOrigin(
  requestOrigin: string | undefined,
  allowedOrigins: string[]
): { allowed: boolean; headerValue: string } {
  if (allowedOrigins.length === 0 || allowedOrigins.includes("*")) {
    return { allowed: true, headerValue: "*" };
  }
  if (!requestOrigin) {
    return { allowed: true, headerValue: allowedOrigins[0] };
  }
  const normalized = requestOrigin.trim().toLowerCase();
  const matched = allowedOrigins.find((o) => o.trim().toLowerCase() === normalized);
  if (matched) {
    return { allowed: true, headerValue: requestOrigin };
  }
  return { allowed: false, headerValue: "" };
}

function resolveClientIp(req: IncomingMessage, trustProxy: boolean): string {
  if (trustProxy) {
    const xff = req.headers["x-forwarded-for"];
    const first = Array.isArray(xff) ? xff[0] : xff?.split(",")[0];
    if (first?.trim()) {
      return first.trim();
    }
  }
  return req.socket.remoteAddress || "unknown";
}

function parseKind(raw: string | null): ModResourceKind {
  if (raw === "mod" || raw === "resourcepack" || raw === "datapack" || raw === "shader") {
    return raw;
  }
  return "all";
}

function parseConcreteKind(raw: string | null): ConcreteResourceKind {
  if (raw === "resourcepack" || raw === "datapack" || raw === "shader") {
    return raw;
  }
  return "mod";
}

async function readJsonBody(req: IncomingMessage, maxBytes = 65536): Promise<unknown> {
  const chunks: Buffer[] = [];
  let total = 0;
  for await (const chunk of req) {
    const buf = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk);
    total += buf.length;
    if (total > maxBytes) {
      throw new Error("Request body too large");
    }
    chunks.push(buf);
  }
  if (chunks.length === 0) {
    return {};
  }
  return JSON.parse(Buffer.concat(chunks).toString("utf8"));
}

function mergeVaryHeader(existing: string | undefined, token: string): string {
  const parts = (existing || "")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
  if (!parts.some((p) => p.toLowerCase() === token.toLowerCase())) {
    parts.push(token);
  }
  return parts.join(", ");
}

function slimProjectForHttp(project: UnifiedModProject): UnifiedModProject {
  const isPaired = Boolean(project.curseforge && project.modrinth);
  return {
    key: project.key,
    kind: project.kind,
    title: project.title,
    ...(project.zhName ? { zhName: project.zhName } : {}),
    slug: project.slug,
    ...(project.summary ? { summary: project.summary } : {}),
    ...(project.zhSummary ? { zhSummary: project.zhSummary } : {}),
    ...(project.iconUrl ? { iconUrl: project.iconUrl } : {}),
    authors: project.authors.slice(0, 3),
    downloads: project.downloads,
    ...(project.curseforge
      ? {
          curseforge: {
            id: project.curseforge.id,
            slug: project.curseforge.slug,
            name: project.curseforge.name,
            ...(project.curseforge.url ? { url: project.curseforge.url } : {}),
            ...(!isPaired && project.curseforge.sourceUrl ? { sourceUrl: project.curseforge.sourceUrl } : {}),
            ...(!isPaired && project.curseforge.issuesUrl ? { issuesUrl: project.curseforge.issuesUrl } : {})
          }
        }
      : {}),
    ...(project.modrinth
      ? {
          modrinth: {
            id: project.modrinth.id,
            slug: project.modrinth.slug,
            title: project.modrinth.title,
            ...(project.modrinth.url ? { url: project.modrinth.url } : {}),
            ...(!isPaired && project.modrinth.sourceUrl ? { sourceUrl: project.modrinth.sourceUrl } : {}),
            ...(!isPaired && project.modrinth.issuesUrl ? { issuesUrl: project.modrinth.issuesUrl } : {})
          }
        }
      : {}),
    pairConfidence: project.pairConfidence
  };
}

function sendJson(
  req: IncomingMessage,
  res: ServerResponse,
  status: number,
  body: unknown,
  extraHeaders: Record<string, string> = {}
): void {
  const rawBuf = Buffer.from(JSON.stringify(body), "utf8");
  const headers: Record<string, string> = {
    "Content-Type": "application/json; charset=utf-8",
    "X-Content-Type-Options": "nosniff",
    ...extraHeaders
  };
  const acceptEncoding = String(req.headers["accept-encoding"] || "");
  if (rawBuf.length >= 512) {
    headers.Vary = mergeVaryHeader(headers.Vary, "Accept-Encoding");
    if (/\bgzip\b/i.test(acceptEncoding)) {
      const gz = zlib.gzipSync(rawBuf, { level: 6 });
      headers["Content-Encoding"] = "gzip";
      headers["Content-Length"] = String(gz.length);
      res.writeHead(status, headers);
      res.end(gz);
      return;
    }
  }
  headers["Content-Length"] = String(rawBuf.length);
  res.writeHead(status, headers);
  res.end(rawBuf);
}

function extractClientApiKey(req: IncomingMessage): string {
  const headerKey = req.headers["x-api-key"];
  const rawXApiKey = Array.isArray(headerKey) ? headerKey[0] : headerKey;
  if (rawXApiKey?.trim()) {
    return rawXApiKey.trim();
  }
  const authHeader = req.headers.authorization;
  const rawAuth = Array.isArray(authHeader) ? authHeader[0] : authHeader;
  if (rawAuth) {
    const match = /^Bearer\s+(.+)$/i.exec(rawAuth.trim());
    if (match?.[1]?.trim()) {
      return match[1].trim();
    }
  }
  return "";
}

function sha256Buffer(value: string): Buffer {
  return crypto.createHash("sha256").update(value, "utf8").digest();
}

function isApiKeyValid(candidate: string, allowedKeyDigests: Buffer[]): boolean {
  if (!candidate) {
    return false;
  }
  const candidateDigest = sha256Buffer(candidate);
  let matched = false;
  for (const allowedDigest of allowedKeyDigests) {
    if (crypto.timingSafeEqual(candidateDigest, allowedDigest)) {
      matched = true;
    }
  }
  return matched;
}

export interface SearchHttpServerHandle {
  server: http.Server;
  dictionaryManager: ExternalDictionaryManager;
  start(): Promise<{ port: number; host: string }>;
  stop(): Promise<void>;
}

export function createSearchHttpServer(
  config: SearchServerConfig,
  deps: {
    fetchImpl?: FetchLike;
    dictionaryManager?: ExternalDictionaryManager;
    logger?: Pick<Console, "info" | "warn" | "error">;
  } = {}
): SearchHttpServerHandle {
  const logger = deps.logger ?? console;
  const startedAt = Date.now();
  const dictionaryManager =
    deps.dictionaryManager
    ?? new ExternalDictionaryManager({
      indexPath: config.modIndexPath,
      indexUrl: config.modIndexUrl,
      reloadMs: config.modIndexReloadMs,
      fetchImpl: deps.fetchImpl,
      logger
    });

  const mrBases = config.preferModrinthMirror
    ? ["https://mod.mcimirror.top/modrinth/v2", "https://api.modrinth.com/v2"]
    : ["https://api.modrinth.com/v2", "https://mod.mcimirror.top/modrinth/v2"];

  const modrinth = new ModrinthClient({
    baseUrls: mrBases,
    userAgent: config.userAgent,
    fetchImpl: deps.fetchImpl
  });

  const curseforgeClients: CurseForgeClient[] = [];
  if (config.curseforgeApiKey?.trim()) {
    curseforgeClients.push(
      new CurseForgeClient({
        transport: "direct",
        apiKey: config.curseforgeApiKey.trim(),
        fetchImpl: deps.fetchImpl
      })
    );
  }
  if (!config.curseforgeApiKey?.trim() || config.allowMcimFallback) {
    curseforgeClients.push(
      new CurseForgeClient({
        transport: "mcim",
        fetchImpl: deps.fetchImpl
      })
    );
  }

  const translate = config.enableMcimTranslate
    ? new McimTranslateClient({ fetchImpl: deps.fetchImpl })
    : undefined;

  const orchestrator = new ModSearchOrchestrator({
    modrinth,
    curseforgeClients,
    translate,
    getZhIndex: () => dictionaryManager.getIndex(),
    defaultSourceMode: "backend",
    sourceModeForClient: () => "backend"
  });

  const normalizedApiKeys = Array.from(
    new Set((config.apiKeys || []).map((k) => k.trim()).filter(Boolean))
  );
  const apiKeyDigests = normalizedApiKeys.map(sha256Buffer);
  const authRequired = apiKeyDigests.length > 0;
  const corsAllowHeadersValue = buildCorsAllowHeaders(config.corsAllowHeaders);
  const normalizedBasePath = normalizeBasePath(config.basePath);
  const limiter = new SlidingWindowLimiter(config.rateLimitRpm);

  const server = http.createServer(async (req, res) => {
    const requestOrigin = typeof req.headers.origin === "string" ? req.headers.origin : undefined;
    const cors = config.disableCors
      ? { allowed: true, headerValue: "" }
      : parseAllowedOrigin(requestOrigin, config.allowedOrigins);
    const corsHeaders: Record<string, string> = config.disableCors
      ? {}
      : cors.allowed
        ? {
            "Access-Control-Allow-Origin": cors.headerValue,
            "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
            "Access-Control-Allow-Headers": corsAllowHeadersValue,
            "Access-Control-Max-Age": "86400",
            Vary: "Origin"
          }
        : { Vary: "Origin" };

    if (req.method === "OPTIONS") {
      if (!cors.allowed) {
        sendJson(req, res, 403, { error: "Origin not allowed" }, corsHeaders);
        return;
      }
      res.writeHead(204, corsHeaders);
      res.end();
      return;
    }

    if (!cors.allowed) {
      sendJson(req, res, 403, { error: "Origin not allowed" }, corsHeaders);
      return;
    }

    const rawReqUrl = req.url || "/";
    const safeReqUrl = rawReqUrl.startsWith("/")
      ? rawReqUrl.replace(/^\/+/, "/")
      : `/${rawReqUrl}`;
    const urlObj = new URL(safeReqUrl, `http://${req.headers.host || "localhost"}`);
    const pathname = resolveRoutePathname(urlObj.pathname, normalizedBasePath);

    if (req.method === "GET" && pathname === "/healthz") {
      const stats = dictionaryManager.getStats();
      sendJson(
        req,
        res,
        200,
        {
          ok: true,
          authRequired,
          curseforgeMode: config.curseforgeApiKey?.trim() ? "official-key" : "mcim-fallback",
          dictionarySize: stats.total,
          builtinDictionarySize: stats.builtin,
          externalDictionarySize: stats.external,
          uptimeSeconds: Math.floor((Date.now() - startedAt) / 1000)
        },
        corsHeaders
      );
      return;
    }

    const ip = resolveClientIp(req, config.trustProxy);
    const rate = limiter.allow(ip);
    if (!rate.allowed) {
      sendJson(
        req,
        res,
        429,
        { error: "Rate limit exceeded" },
        {
          ...corsHeaders,
          "Retry-After": String(rate.retryAfterSec)
        }
      );
      return;
    }

    if (authRequired && !isApiKeyValid(extractClientApiKey(req), apiKeyDigests)) {
      sendJson(req, res, 401, { error: "Invalid or missing API key" }, corsHeaders);
      return;
    }

    const abortController = new AbortController();
    res.on("close", () => {
      if (!res.writableEnded) {
        abortController.abort();
      }
    });

    try {
      if (req.method === "GET" && pathname === "/v1/search") {
        const q = (urlObj.searchParams.get("q") ?? urlObj.searchParams.get("query") ?? "").trim();
        const kind = parseKind(urlObj.searchParams.get("kind"));
        const limitRaw = Number.parseInt(urlObj.searchParams.get("limit") || "12", 10);
        const limit = Number.isFinite(limitRaw) ? Math.min(Math.max(limitRaw, 1), 30) : 12;
        const result = await orchestrator.search(q, kind, limit, abortController.signal);
        const slimResult = {
          ...result,
          items: result.items.map(slimProjectForHttp)
        };
        sendJson(req, res, 200, slimResult, {
          ...corsHeaders,
          "Cache-Control": authRequired ? "private, max-age=180" : "public, max-age=180"
        });
        return;
      }

      if (req.method === "POST" && pathname === "/v1/resolve") {
        const body = (await readJsonBody(req)) as {
          project?: UnifiedModProject;
          cfId?: string;
          mrId?: string;
        };
        if (body.project) {
          const resolved = await orchestrator.resolveProjectPair(body.project, abortController.signal);
          sendJson(
            req,
            res,
            200,
            { project: slimProjectForHttp(resolved.project), source: "backend" },
            corsHeaders
          );
          return;
        }
        const resolved = await orchestrator.resolveFromExistingIds(
          { cfId: body.cfId, mrId: body.mrId },
          abortController.signal
        );
        if (!resolved) {
          sendJson(req, res, 404, { error: "Project not found" }, corsHeaders);
          return;
        }
        sendJson(req, res, 200, { project: slimProjectForHttp(resolved), source: "backend" }, corsHeaders);
        return;
      }

      if (req.method === "GET" && pathname === "/v1/versions") {
        const cfId = urlObj.searchParams.get("cfId")?.trim() || "";
        const mrId = urlObj.searchParams.get("mrId")?.trim() || "";
        if (!cfId && !mrId) {
          sendJson(req, res, 400, { error: "Missing cfId or mrId" }, corsHeaders);
          return;
        }
        const mcVersion = urlObj.searchParams.get("mcVersion")?.trim() || undefined;
        const loader = urlObj.searchParams.get("loader")?.trim() || undefined;
        const includePreRelease = urlObj.searchParams.get("includePreRelease") !== "false";
        const skipResolve = urlObj.searchParams.get("skipResolve") === "1" || urlObj.searchParams.get("skipResolve") === "true";

        const kind = parseConcreteKind(urlObj.searchParams.get("kind"));
        const slug = urlObj.searchParams.get("slug")?.trim() || cfId || mrId;
        const title = urlObj.searchParams.get("title")?.trim() || slug;

        const seedProject: UnifiedModProject = {
          key: cfId && mrId ? `pair:${cfId}:${mrId}` : cfId ? `cf:${cfId}` : `mr:${mrId}`,
          kind,
          title,
          slug,
          authors: [],
          downloads: 0,
          ...(cfId
            ? {
                curseforge: {
                  id: cfId,
                  slug,
                  name: title
                }
              }
            : {}),
          ...(mrId
            ? {
                modrinth: {
                  id: mrId,
                  slug,
                  title
                }
              }
            : {}),
          pairConfidence: cfId && mrId ? "dictionary" : "single-platform"
        };

        const versionsResult = await orchestrator.fetchPairedVersions(
          seedProject,
          {
            gameVersion: mcVersion,
            loader,
            includePreRelease,
            skipResolve
          },
          abortController.signal
        );
        sendJson(
          req,
          res,
          200,
          { ...versionsResult, project: slimProjectForHttp(versionsResult.project) },
          {
            ...corsHeaders,
            "Cache-Control": authRequired ? "private, max-age=300" : "public, max-age=300"
          }
        );
        return;
      }

      sendJson(req, res, 404, { error: "Not found" }, corsHeaders);
    } catch (error) {
      if (abortController.signal.aborted) {
        return;
      }
      logger.error("[server] Request failed:", error);
      sendJson(
        req,
        res,
        502,
        { error: error instanceof Error ? error.message : "Upstream request failed" },
        corsHeaders
      );
    }
  });

  return {
    server,
    dictionaryManager,
    async start() {
      await dictionaryManager.reload();
      dictionaryManager.startPeriodicReload();
      await new Promise<void>((resolve, reject) => {
        server.once("error", reject);
        server.listen(config.port, config.host, () => {
          server.off("error", reject);
          resolve();
        });
      });
      const address = server.address();
      const boundPort = typeof address === "object" && address ? address.port : config.port;
      return { port: boundPort, host: config.host };
    },
    async stop() {
      dictionaryManager.stop();
      await new Promise<void>((resolve, reject) => {
        server.close((err) => (err ? reject(err) : resolve()));
      });
    }
  };
}
