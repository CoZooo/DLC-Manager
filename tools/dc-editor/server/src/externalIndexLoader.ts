import fs from "node:fs/promises";
import { BUILTIN_ZH_DICTIONARY } from "../../src/services/modLookup/core/zhDictionary";
import { ZhModDictEntry } from "../../src/services/modLookup/core/types";
import {
  ZhModIndex,
  createZhModIndex,
  mergeDictionaryEntries,
  parseExternalDictionaryText
} from "../../src/services/modLookup/core/zhIndex";

export interface ExternalDictionaryOptions {
  indexPath?: string;
  indexUrl?: string;
  reloadMs?: number;
  fetchImpl?: typeof fetch;
  logger?: Pick<Console, "info" | "warn">;
}

export class ExternalDictionaryManager {
  private index: ZhModIndex = createZhModIndex(BUILTIN_ZH_DICTIONARY);
  private timer: NodeJS.Timeout | undefined;
  private externalCount = 0;

  constructor(private readonly options: ExternalDictionaryOptions = {}) {}

  getIndex(): ZhModIndex {
    return this.index;
  }

  getStats(): { total: number; builtin: number; external: number } {
    return {
      total: this.index.size,
      builtin: BUILTIN_ZH_DICTIONARY.length,
      external: this.externalCount
    };
  }

  async reload(): Promise<void> {
    const logger = this.options.logger ?? console;
    const collectedExtra: ZhModDictEntry[] = [];

    if (this.options.indexPath?.trim()) {
      const targetPath = this.options.indexPath.trim();
      try {
        const text = await fs.readFile(targetPath, "utf8");
        const normalized = parseExternalDictionaryText(text);
        collectedExtra.push(...normalized);
        logger.info(`[dict] Loaded ${normalized.length} external entries from file (${targetPath})`);
      } catch (error) {
        logger.warn(
          `[dict] Failed to load external dictionary file (${targetPath}): ${
            error instanceof Error ? error.message : String(error)
          }`
        );
      }
    }

    if (this.options.indexUrl?.trim()) {
      const targetUrl = this.options.indexUrl.trim();
      const fetchImpl = this.options.fetchImpl ?? fetch;
      try {
        const controller = new AbortController();
        const timeout = setTimeout(() => controller.abort(), 10000);
        try {
          const response = await fetchImpl(targetUrl, {
            method: "GET",
            signal: controller.signal
          });
          if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
          }
          const text = await response.text();
          const normalized = parseExternalDictionaryText(text);
          collectedExtra.push(...normalized);
          logger.info(`[dict] Loaded ${normalized.length} external entries from URL`);
        } finally {
          clearTimeout(timeout);
        }
      } catch (error) {
        logger.warn(
          `[dict] Failed to fetch external dictionary URL (${targetUrl}): ${
            error instanceof Error ? error.message : String(error)
          }`
        );
      }
    }

    this.externalCount = collectedExtra.length;
    const merged = mergeDictionaryEntries(BUILTIN_ZH_DICTIONARY, collectedExtra);
    this.index = createZhModIndex(merged);
  }

  startPeriodicReload(): void {
    const interval = this.options.reloadMs ?? 0;
    if (!Number.isFinite(interval) || interval < 10000) {
      return;
    }
    this.stop();
    this.timer = setInterval(() => {
      void this.reload();
    }, interval);
    this.timer.unref();
  }

  stop(): void {
    if (this.timer) {
      clearInterval(this.timer);
      this.timer = undefined;
    }
  }
}
