import {
  EdgeOneEventContext,
  fetchCurseForgeJson,
  handlePreflightOrGuard,
  jsonResponse,
  slimCfFile,
  slimCfMod
} from "../../_lib/cfProxy";

const ALLOWED_LOADER_TYPES = new Set([1, 3, 4, 5, 6]);

export async function onRequest(context: EdgeOneEventContext): Promise<Response> {
  const guard = handlePreflightOrGuard(context);
  if (guard.earlyResponse) {
    return guard.earlyResponse;
  }

  const url = new URL(context.request.url);
  const modIdRaw = (url.searchParams.get("modId") || "").trim();
  if (!/^\d+$/.test(modIdRaw)) {
    return jsonResponse(400, { error: "Invalid modId parameter" }, guard.corsHeaders);
  }

  const includeMod = url.searchParams.get("includeMod") !== "0";
  const gameVersion = (url.searchParams.get("gameVersion") || "").trim();
  const rawLoaderType = Number.parseInt(url.searchParams.get("modLoaderType") || "", 10);
  const modLoaderType = ALLOWED_LOADER_TYPES.has(rawLoaderType) ? rawLoaderType : undefined;
  const rawPageSize = Number.parseInt(url.searchParams.get("pageSize") || "50", 10);
  const pageSize = Number.isFinite(rawPageSize) ? Math.min(Math.max(rawPageSize, 1), 50) : 50;
  const rawIndex = Number.parseInt(url.searchParams.get("index") || "0", 10);
  const index = Number.isFinite(rawIndex) ? Math.max(rawIndex, 0) : 0;

  const fileParams = new URLSearchParams({
    pageSize: String(pageSize),
    index: String(index)
  });
  if (gameVersion && gameVersion !== "all") {
    fileParams.set("gameVersion", gameVersion);
  }
  if (modLoaderType !== undefined) {
    fileParams.set("modLoaderType", String(modLoaderType));
  }

  const modTask = includeMod
    ? fetchCurseForgeJson<{ data?: Record<string, unknown> }>(`/mods/${modIdRaw}`, guard.apiKey)
    : Promise.resolve(null);
  const filesTask = fetchCurseForgeJson<{
    data?: Array<Record<string, unknown>>;
    pagination?: Record<string, unknown>;
  }>(`/mods/${modIdRaw}/files?${fileParams.toString()}`, guard.apiKey);

  const [modRes, filesRes] = await Promise.all([modTask, filesTask]);
  if (!filesRes.ok && (!modRes || !modRes.ok)) {
    const status = filesRes.status === 404 ? 404 : filesRes.status === 429 || filesRes.status === 403 ? filesRes.status : 502;
    return jsonResponse(status, { error: "Upstream CurseForge bundle failed" }, guard.corsHeaders);
  }

  const mod = modRes?.ok && modRes.data?.data ? slimCfMod(modRes.data.data) : null;
  const files = filesRes.ok && Array.isArray(filesRes.data?.data)
    ? filesRes.data.data.map(slimCfFile)
    : [];

  return jsonResponse(
    200,
    {
      mod,
      files,
      pagination: filesRes.ok ? filesRes.data?.pagination ?? null : null
    },
    guard.corsHeaders,
    true,
    guard.authEnabled
  );
}
