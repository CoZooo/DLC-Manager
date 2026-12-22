import { invoke } from "@tauri-apps/api/core";
import { embeddedHost, isTauriRuntime } from "../../runtime/tauri";
import type { ModLookupClientOptions } from "./clientService";
import { getDefaultModLookupSettings, type ModLookupEnvDefaults } from "./config";

interface LookupResponse {
  status: number;
  text: string;
}

let sequence = 0;

function desktopFetch(host: ReturnType<typeof embeddedHost>): typeof fetch {
  return async (input, init) => {
    const url = String(input);
    const body = typeof init?.body === "string" ? init.body : "";
    const signal = init?.signal;
    const id = `${Date.now()}-${++sequence}`;
    const abortError = new DOMException("Aborted", "AbortError");
    if (signal?.aborted) throw abortError;
    let abort: (() => void) | undefined;
    const pending = new Promise<LookupResponse>((resolve, reject) => {
      abort = () => {
        reject(abortError);
        host?.cancelModLookup(id);
      };
      signal?.addEventListener("abort", abort, { once: true });
      if (host) {
        host.requestModLookup(id, url, body, {
          complete: (status, text) => resolve({ status, text })
        });
      } else {
        invoke<LookupResponse>("mod_lookup", { url, body }).then(resolve, reject);
      }
    });
    try {
      const result = await pending;
      return new Response(result.text || null, { status: result.status });
    } finally {
      if (abort) signal?.removeEventListener("abort", abort);
    }
  };
}

export function lookupClientOptions(env: ModLookupEnvDefaults): ModLookupClientOptions {
  const host = embeddedHost();
  const tauri = isTauriRuntime();
  const defaults = host ? { ...JSON.parse(host.modLookupConfig()), allowMcimCfFallback: false } : env;
  return {
    initialSettings: getDefaultModLookupSettings(defaults),
    localFirst: Boolean(host),
    persistSettings: false,
    fetchImpl: host || tauri ? desktopFetch(host) : undefined,
    nativeCurseForge: Boolean(host) || (tauri && env.nativeCurseForge),
    enableMcimTranslate: tauri && env.enableMcimTranslate
  };
}
