import { SearchServerConfig, createSearchHttpServer } from "./httpServer";

function loadConfigFromEnv(): SearchServerConfig {
  const port = Number.parseInt(process.env.PORT || "8787", 10);
  const rateLimitRpm = Number.parseInt(process.env.RATE_LIMIT_RPM || "120", 10);
  const modIndexReloadMs = Number.parseInt(process.env.MOD_INDEX_RELOAD_MS || "0", 10);
  const rawAllowedOriginsEnv = (process.env.ALLOWED_ORIGINS || "*").trim();
  const disableCors =
    process.env.CORS_ENABLED === "false"
    || rawAllowedOriginsEnv.toLowerCase() === "off";
  const rawOrigins = disableCors
    ? []
    : rawAllowedOriginsEnv
        .split(",")
        .map((s) => s.trim())
        .filter(Boolean);
  const corsAllowHeaders = (process.env.CORS_ALLOW_HEADERS || "")
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
  const apiKeys = Array.from(
    new Set(
      [
        ...(process.env.API_KEYS || "").split(","),
        process.env.API_KEY || ""
      ]
        .map((s) => s.trim())
        .filter(Boolean)
    )
  );

  return {
    port: Number.isFinite(port) && port >= 0 ? port : 8787,
    host: (process.env.HOST || "0.0.0.0").trim(),
    basePath: process.env.BASE_PATH?.trim() || undefined,
    curseforgeApiKey: process.env.CURSEFORGE_API_KEY?.trim() || undefined,
    apiKeys,
    allowedOrigins: disableCors ? [] : rawOrigins.length > 0 ? rawOrigins : ["*"],
    disableCors,
    corsAllowHeaders,
    rateLimitRpm: Number.isFinite(rateLimitRpm) && rateLimitRpm >= 0 ? rateLimitRpm : 120,
    trustProxy: process.env.TRUST_PROXY === "true",
    modIndexPath: process.env.MOD_INDEX_PATH?.trim() || undefined,
    modIndexUrl: process.env.MOD_INDEX_URL?.trim() || undefined,
    modIndexReloadMs: Number.isFinite(modIndexReloadMs) ? modIndexReloadMs : 0,
    allowMcimFallback: process.env.ALLOW_MCIM_FALLBACK !== "false",
    enableMcimTranslate: process.env.ENABLE_MCIM_TRANSLATE === "true",
    preferModrinthMirror: process.env.PREFER_MODRINTH_MIRROR === "true",
    userAgent: (process.env.USER_AGENT || "DLC-Manager-DC-Editor-Search/1.0").trim()
  };
}

async function main() {
  const config = loadConfigFromEnv();
  if (!config.curseforgeApiKey) {
    console.warn("[server] CURSEFORGE_API_KEY is not set; CurseForge queries will fall back to MCIM.");
  }

  const handle = createSearchHttpServer(config);
  const bound = await handle.start();
  const stats = handle.dictionaryManager.getStats();
  const authMode = config.apiKeys && config.apiKeys.length > 0 ? "enabled" : "open";
  console.log(
    `[server] dc-editor search backend listening on http://${bound.host}:${bound.port} (basePath=${config.basePath || "/"}, dictionary=${stats.total}, auth=${authMode})`
  );

  const shutdown = async () => {
    await handle.stop();
    process.exit(0);
  };
  process.on("SIGINT", () => void shutdown());
  process.on("SIGTERM", () => void shutdown());
}

void main();
