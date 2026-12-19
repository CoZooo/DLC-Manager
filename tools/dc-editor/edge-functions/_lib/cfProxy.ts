export interface EdgeOneEnv {
  CURSEFORGE_API_KEY?: string;
  PROXY_API_KEY?: string;
  ALLOWED_ORIGINS?: string;
}

export interface EdgeOneEventContext {
  request: Request;
  env: EdgeOneEnv;
  params: Record<string, string | string[]>;
  clientIp?: string;
  region?: string;
}

export const CF_OFFICIAL_API_BASE = "https://api.curseforge.com/v1";
export const ALLOWED_CLASS_IDS = new Set([6, 12, 6552, 6945]);
const CACHE_CONTROL_PUBLIC = "public, max-age=600, s-maxage=1800, stale-while-revalidate=3600";
const CACHE_CONTROL_PRIVATE = "private, max-age=300";

function timingSafeEqualString(a: string, b: string): boolean {
  const maxLen = Math.max(a.length, b.length);
  let diff = a.length ^ b.length;
  for (let i = 0; i < maxLen; i += 1) {
    const ca = i < a.length ? a.charCodeAt(i) : 0;
    const cb = i < b.length ? b.charCodeAt(i) : 0;
    diff |= ca ^ cb;
  }
  return diff === 0;
}

function extractRequestApiKey(request: Request): string {
  const direct = request.headers.get("X-API-Key");
  if (direct?.trim()) {
    return direct.trim();
  }
  const auth = request.headers.get("Authorization");
  if (auth) {
    const match = /^Bearer\s+(.+)$/i.exec(auth.trim());
    if (match?.[1]?.trim()) {
      return match[1].trim();
    }
  }
  return "";
}

function validateProxyApiKey(request: Request, env: EdgeOneEnv): { authEnabled: boolean; ok: boolean } {
  const allowedKeys = (env.PROXY_API_KEY || "")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
  if (allowedKeys.length === 0) {
    return { authEnabled: false, ok: true };
  }
  const candidate = extractRequestApiKey(request);
  if (!candidate) {
    return { authEnabled: true, ok: false };
  }
  let matched = false;
  for (const key of allowedKeys) {
    if (timingSafeEqualString(candidate, key)) {
      matched = true;
    }
  }
  return { authEnabled: true, ok: matched };
}

export function resolveCorsHeaders(
  request: Request,
  env: EdgeOneEnv
): { allowed: boolean; headers: Record<string, string> } {
  const origin = request.headers.get("Origin");
  const rawAllowed = (env.ALLOWED_ORIGINS || "*")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);

  if (rawAllowed.length === 0 || rawAllowed.includes("*")) {
    return {
      allowed: true,
      headers: {
        "Access-Control-Allow-Origin": "*",
        "Access-Control-Allow-Methods": "GET, OPTIONS",
        "Access-Control-Allow-Headers": "Content-Type, X-API-Key, Authorization",
        Vary: "Origin"
      }
    };
  }

  if (!origin) {
    return {
      allowed: true,
      headers: {
        "Access-Control-Allow-Origin": rawAllowed[0],
        "Access-Control-Allow-Methods": "GET, OPTIONS",
        "Access-Control-Allow-Headers": "Content-Type, X-API-Key, Authorization",
        Vary: "Origin"
      }
    };
  }

  const normalizedOrigin = origin.toLowerCase();
  const matched = rawAllowed.find((entry) => entry.toLowerCase() === normalizedOrigin);
  if (!matched) {
    return {
      allowed: false,
      headers: { Vary: "Origin" }
    };
  }

  return {
    allowed: true,
    headers: {
      "Access-Control-Allow-Origin": origin,
      "Access-Control-Allow-Methods": "GET, OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type, X-API-Key, Authorization",
      Vary: "Origin"
    }
  };
}

export function jsonResponse(
  status: number,
  body: unknown,
  corsHeaders: Record<string, string>,
  cacheable = false,
  isPrivate = false
): Response {
  const cacheControl = cacheable
    ? (isPrivate ? CACHE_CONTROL_PRIVATE : CACHE_CONTROL_PUBLIC)
    : "no-store";
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "X-Content-Type-Options": "nosniff",
      "Cache-Control": cacheControl,
      ...corsHeaders
    }
  });
}

export function handlePreflightOrGuard(
  context: EdgeOneEventContext
): { earlyResponse?: Response; apiKey: string; corsHeaders: Record<string, string>; authEnabled: boolean } {
  const { request, env } = context;
  const cors = resolveCorsHeaders(request, env);

  if (request.method === "OPTIONS") {
    if (!cors.allowed) {
      return {
        earlyResponse: jsonResponse(403, { error: "Origin not allowed" }, cors.headers),
        apiKey: "",
        corsHeaders: cors.headers,
        authEnabled: false
      };
    }
    return {
      earlyResponse: new Response(null, { status: 204, headers: cors.headers }),
      apiKey: "",
      corsHeaders: cors.headers,
      authEnabled: false
    };
  }

  if (!cors.allowed) {
    return {
      earlyResponse: jsonResponse(403, { error: "Origin not allowed" }, cors.headers),
      apiKey: "",
      corsHeaders: cors.headers,
      authEnabled: false
    };
  }

  if (request.method !== "GET") {
    return {
      earlyResponse: jsonResponse(405, { error: "Method Not Allowed" }, cors.headers),
      apiKey: "",
      corsHeaders: cors.headers,
      authEnabled: false
    };
  }

  const proxyAuth = validateProxyApiKey(request, env);
  if (!proxyAuth.ok) {
    return {
      earlyResponse: jsonResponse(
        401,
        { error: "Invalid or missing proxy API key" },
        cors.headers
      ),
      apiKey: "",
      corsHeaders: cors.headers,
      authEnabled: true
    };
  }

  const apiKey = env.CURSEFORGE_API_KEY?.trim() || "";
  if (!apiKey) {
    return {
      earlyResponse: jsonResponse(
        503,
        { error: "CURSEFORGE_API_KEY is not configured" },
        cors.headers
      ),
      apiKey: "",
      corsHeaders: cors.headers,
      authEnabled: proxyAuth.authEnabled
    };
  }

  return { apiKey, corsHeaders: cors.headers, authEnabled: proxyAuth.authEnabled };
}

export function slimCfFile(raw: Record<string, unknown>): Record<string, unknown> {
  const hashes = Array.isArray(raw.hashes)
    ? raw.hashes.filter(
        (h): h is Record<string, unknown> =>
          Boolean(h && typeof h === "object" && ((h as Record<string, unknown>).algo === 1 || (h as Record<string, unknown>).algo === 2))
      )
    : [];

  return {
    id: raw.id,
    displayName: raw.displayName,
    fileName: raw.fileName,
    fileDate: raw.fileDate,
    releaseType: raw.releaseType,
    downloadUrl: raw.downloadUrl,
    fileLength: raw.fileLength,
    gameVersions: Array.isArray(raw.gameVersions) ? raw.gameVersions : [],
    hashes
  };
}

export function slimCfMod(raw: Record<string, unknown>): Record<string, unknown> {
  const links = (raw.links && typeof raw.links === "object" ? raw.links : {}) as Record<string, unknown>;
  const logo = (raw.logo && typeof raw.logo === "object" ? raw.logo : null) as Record<string, unknown> | null;
  const authors = Array.isArray(raw.authors)
    ? raw.authors
        .filter((a): a is Record<string, unknown> => Boolean(a && typeof a === "object"))
        .map((a) => ({ name: a.name }))
    : [];
  const latestFiles = Array.isArray(raw.latestFiles)
    ? raw.latestFiles
        .filter((f): f is Record<string, unknown> => Boolean(f && typeof f === "object"))
        .slice(0, 10)
        .map(slimCfFile)
    : [];
  const latestFilesIndexes = Array.isArray(raw.latestFilesIndexes)
    ? raw.latestFilesIndexes.slice(0, 80)
    : [];

  return {
    id: raw.id,
    slug: raw.slug,
    name: raw.name,
    summary: raw.summary,
    classId: raw.classId,
    downloadCount: raw.downloadCount,
    links: {
      websiteUrl: links.websiteUrl,
      sourceUrl: links.sourceUrl,
      issuesUrl: links.issuesUrl,
      wikiUrl: links.wikiUrl
    },
    ...(logo ? { logo: { thumbnailUrl: logo.thumbnailUrl, url: logo.url } } : {}),
    authors,
    latestFiles,
    latestFilesIndexes
  };
}

export async function fetchCurseForgeJson<T>(
  pathWithQuery: string,
  apiKey: string
): Promise<{ status: number; ok: boolean; data?: T }> {
  const response = await fetch(`${CF_OFFICIAL_API_BASE}${pathWithQuery}`, {
    method: "GET",
    headers: {
      Accept: "application/json",
      "x-api-key": apiKey
    }
  });
  if (!response.ok) {
    return { status: response.status, ok: false };
  }
  const data = (await response.json()) as T;
  return { status: response.status, ok: true, data };
}
