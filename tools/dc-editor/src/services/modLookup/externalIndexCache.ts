import { ZhModDictEntry } from "./core/types";
import { parseExternalDictionaryText } from "./core/zhIndex";

const DB_NAME = "dc-editor-mod-index-v1";
const STORE_NAME = "indexes";
const CACHE_TTL_MS = 7 * 24 * 60 * 60 * 1000;

interface CachedIndexRecord {
  url: string;
  fetchedAt: number;
  entries: ZhModDictEntry[];
}

const memoryIndexCache = new Map<string, CachedIndexRecord>();

function openDb(): Promise<IDBDatabase | null> {
  if (typeof indexedDB === "undefined") {
    return Promise.resolve(null);
  }
  return new Promise((resolve) => {
    try {
      const request = indexedDB.open(DB_NAME, 1);
      request.onupgradeneeded = () => {
        const db = request.result;
        if (!db.objectStoreNames.contains(STORE_NAME)) {
          db.createObjectStore(STORE_NAME, { keyPath: "url" });
        }
      };
      request.onsuccess = () => resolve(request.result);
      request.onerror = () => resolve(null);
    } catch {
      resolve(null);
    }
  });
}

async function readIdbRecord(url: string): Promise<CachedIndexRecord | null> {
  const db = await openDb();
  if (!db) {
    return null;
  }
  return new Promise((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, "readonly");
      const store = tx.objectStore(STORE_NAME);
      const req = store.get(url);
      req.onsuccess = () => resolve((req.result as CachedIndexRecord | undefined) || null);
      req.onerror = () => resolve(null);
    } catch {
      resolve(null);
    }
  });
}

async function writeIdbRecord(record: CachedIndexRecord): Promise<void> {
  const db = await openDb();
  if (!db) {
    return;
  }
  return new Promise((resolve) => {
    try {
      const tx = db.transaction(STORE_NAME, "readwrite");
      const store = tx.objectStore(STORE_NAME);
      store.put(record);
      tx.oncomplete = () => resolve();
      tx.onerror = () => resolve();
    } catch {
      resolve();
    }
  });
}

export async function loadExternalDictionaryEntries(
  url: string,
  fetchImpl: typeof fetch = fetch
): Promise<ZhModDictEntry[]> {
  const trimmed = url.trim();
  if (!trimmed) {
    return [];
  }

  const now = Date.now();
  const mem = memoryIndexCache.get(trimmed);
  if (mem && now - mem.fetchedAt < CACHE_TTL_MS) {
    return mem.entries;
  }

  const idb = await readIdbRecord(trimmed);
  if (idb && now - idb.fetchedAt < CACHE_TTL_MS && Array.isArray(idb.entries)) {
    memoryIndexCache.set(trimmed, idb);
    return idb.entries;
  }

  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 8000);
    try {
      const response = await fetchImpl(trimmed, {
        method: "GET",
        signal: controller.signal
      });
      if (!response.ok) {
        return idb?.entries || [];
      }
      const rawText = await response.text();
      const entries = parseExternalDictionaryText(rawText);
      const record: CachedIndexRecord = { url: trimmed, fetchedAt: now, entries };
      memoryIndexCache.set(trimmed, record);
      void writeIdbRecord(record);
      return entries;
    } finally {
      clearTimeout(timer);
    }
  } catch {
    return idb?.entries || [];
  }
}
