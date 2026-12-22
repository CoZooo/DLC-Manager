import { ModSearchOrchestrator, type SearchOrchestratorOptions } from "./searchOrchestrator";
import { CurseForgeClient, type FetchLike, McimTranslateClient, ModrinthClient } from "./upstreamClients";

interface SearchBackendOptions {
  fetchImpl?: FetchLike;
  getZhIndex: SearchOrchestratorOptions["getZhIndex"];
  userAgent?: string;
  preferModrinthMirror: boolean;
  allowMcimFallback: boolean;
  enableMcimTranslate?: boolean;
  curseforgeApiKey?: string;
  nativeCurseForge?: boolean;
  edgeBase?: string;
  edgeKey?: string;
  sourceModeForClient?: SearchOrchestratorOptions["sourceModeForClient"];
}

export function createSearchBackend(options: SearchBackendOptions): ModSearchOrchestrator {
  const { fetchImpl, getZhIndex, userAgent, sourceModeForClient } = options;
  const baseUrls = ["https://api.modrinth.com/v2", "https://mod.mcimirror.top/modrinth/v2"];
  if (options.preferModrinthMirror) baseUrls.reverse();
  const curseforgeClients: CurseForgeClient[] = [];
  if (options.nativeCurseForge || options.curseforgeApiKey?.trim()) {
    curseforgeClients.push(new CurseForgeClient({
      transport: "direct", apiKey: options.curseforgeApiKey, fetchImpl
    }));
  }
  if (options.edgeBase?.trim()) {
    curseforgeClients.push(new CurseForgeClient({
      transport: "edge-proxy", baseUrl: options.edgeBase.trim(), apiKey: options.edgeKey, fetchImpl
    }));
  }
  if (!curseforgeClients.length || options.allowMcimFallback) {
    curseforgeClients.push(new CurseForgeClient({ transport: "mcim", fetchImpl }));
  }
  return new ModSearchOrchestrator({
    modrinth: new ModrinthClient({ baseUrls, userAgent, fetchImpl }),
    curseforgeClients,
    translate: options.enableMcimTranslate ? new McimTranslateClient({ fetchImpl }) : undefined,
    getZhIndex,
    defaultSourceMode: sourceModeForClient?.(curseforgeClients[0]) ?? "backend",
    sourceModeForClient
  });
}
