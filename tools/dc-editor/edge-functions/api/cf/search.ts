import {
  ALLOWED_CLASS_IDS,
  EdgeOneEventContext,
  fetchCurseForgeJson,
  handlePreflightOrGuard,
  jsonResponse,
  slimCfMod
} from "../../_lib/cfProxy";

export async function onRequest(context: EdgeOneEventContext): Promise<Response> {
  const guard = handlePreflightOrGuard(context);
  if (guard.earlyResponse) {
    return guard.earlyResponse;
  }

  const url = new URL(context.request.url);
  const q = (url.searchParams.get("q") || "").trim();
  const slug = (url.searchParams.get("slug") || "").trim().toLowerCase();
  const rawClassId = Number.parseInt(url.searchParams.get("classId") || "", 10);
  const classId = ALLOWED_CLASS_IDS.has(rawClassId) ? rawClassId : undefined;
  const rawPageSize = Number.parseInt(url.searchParams.get("pageSize") || "20", 10);
  const pageSize = Number.isFinite(rawPageSize) ? Math.min(Math.max(rawPageSize, 1), 50) : 20;

  if (!q && !slug) {
    return jsonResponse(400, { error: "Missing q or slug parameter" }, guard.corsHeaders);
  }

  const runSearch = (extra: Record<string, string>) => {
    const params = new URLSearchParams({
      gameId: "432",
      sortField: "2",
      sortOrder: "desc",
      pageSize: String(pageSize),
      ...(classId ? { classId: String(classId) } : {}),
      ...extra
    });
    return fetchCurseForgeJson<{ data?: Array<Record<string, unknown>> }>(
      `/mods/search?${params.toString()}`,
      guard.apiKey
    );
  };

  const tasks: Array<Promise<{ status: number; ok: boolean; data?: { data?: Array<Record<string, unknown>> } }>> = [];
  if (q) {
    tasks.push(runSearch({ searchFilter: q }));
  }
  if (slug && /^[a-z0-9._-]+$/i.test(slug)) {
    tasks.push(runSearch({ slug }));
  }

  const responses = await Promise.all(tasks);
  const primaryOk = responses.some((res) => res.ok);
  if (!primaryOk) {
    const status = responses[0]?.status || 502;
    return jsonResponse(
      status === 403 || status === 429 ? status : 502,
      { error: "Upstream CurseForge search failed" },
      guard.corsHeaders
    );
  }

  const deduped = new Map<string, Record<string, unknown>>();
  for (const res of responses) {
    if (!res.ok || !Array.isArray(res.data?.data)) {
      continue;
    }
    for (const item of res.data.data) {
      if (!item || typeof item !== "object") {
        continue;
      }
      const itemClassId = typeof item.classId === "number" ? item.classId : 0;
      if (itemClassId && !ALLOWED_CLASS_IDS.has(itemClassId)) {
        continue;
      }
      const id = item.id !== undefined ? String(item.id) : "";
      if (id && !deduped.has(id)) {
        deduped.set(id, slimCfMod(item));
      }
    }
  }

  return jsonResponse(
    200,
    { data: Array.from(deduped.values()) },
    guard.corsHeaders,
    true,
    guard.authEnabled
  );
}
