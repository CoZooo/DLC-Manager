import { pinyin } from "pinyin-pro";
import { ConcreteResourceKind, DictSearchHit, ModResourceKind, ZhModDictEntry } from "./types";

interface IndexedEntry {
  entry: ZhModDictEntry;
  enLower: string;
  enCompact: string;
  abbreviation: ReturnType<typeof englishAbbreviation>;
  slugLower: string;
  hasPlatformRef: boolean;
  zhTerms: Array<{
    rawLower: string;
    compactLower: string;
    fullPinyin: string;
    initials: string;
    isPrimaryZh: boolean;
  }>;
}

const VALID_KINDS = new Set<ConcreteResourceKind>(["mod", "resourcepack", "datapack", "shader"]);
const CJK_REGEX = /[\u4e00-\u9fff]/;

function normalizeSpaceLower(value: string): string {
  return value.trim().toLowerCase().replace(/\s+/g, " ");
}

function normalizeCompact(value: string): string {
  return value.trim().toLowerCase().replace(/[^a-z0-9\u4e00-\u9fff]+/g, "");
}

export function englishAbbreviation(title: string) {
  const words = title.replace(/\s*(?:\[[a-z0-9]+\]|\([a-z0-9]+\))\s*$/i, "").toLowerCase().match(/[a-z0-9]+/g);
  if (!words || words.length < 2) return undefined;
  return { words, rest: words.slice(1).map(word => word[0]).join("") };
}

export function matchesAbbreviation(query: string, parts: string[], name: ReturnType<typeof englishAbbreviation>): boolean {
  if (!name || query.length < 3 || query.length < name.words.length) return false;
  if (parts.length === name.words.length) {
    return parts.every((part, i) => part[0] === name.words[i][0] && isSubsequence(part, name.words[i]));
  }
  return query.endsWith(name.rest) && name.words[0].startsWith(query.slice(0, -name.rest.length));
}

export function extractPinyinForms(text: string): { full: string; initials: string } {
  const trimmed = text.trim();
  if (!trimmed) {
    return { full: "", initials: "" };
  }
  if (!CJK_REGEX.test(trimmed)) {
    const tokens = trimmed.toLowerCase().split(/[^a-z0-9]+/).filter(Boolean);
    let full = "";
    let initials = "";
    for (const token of tokens) {
      full += token;
      initials += token[0];
    }
    return { full, initials };
  }
  const tokens = pinyin(trimmed, {
    toneType: "none",
    type: "array",
    nonZh: "consecutive"
  });
  let full = "";
  let initials = "";
  for (const token of tokens) {
    const cleaned = token.toLowerCase().replace(/[^a-z0-9]+/g, "");
    if (!cleaned) {
      continue;
    }
    full += cleaned;
    initials += cleaned[0];
  }
  return { full, initials };
}

function isSubsequence(needle: string, haystack: string): boolean {
  if (!needle || needle.length > haystack.length) {
    return false;
  }
  let ni = 0;
  for (let hi = 0; hi < haystack.length && ni < needle.length; hi += 1) {
    if (haystack[hi] === needle[ni]) {
      ni += 1;
    }
  }
  return ni === needle.length;
}

function boundedLevenshtein(a: string, b: string, maxDistance: number): number {
  const lenA = a.length;
  const lenB = b.length;
  if (Math.abs(lenA - lenB) > maxDistance) {
    return maxDistance + 1;
  }
  if (lenA === 0) {
    return lenB;
  }
  if (lenB === 0) {
    return lenA;
  }
  let prev = new Array<number>(lenB + 1);
  let curr = new Array<number>(lenB + 1);
  for (let j = 0; j <= lenB; j += 1) {
    prev[j] = j;
  }
  for (let i = 1; i <= lenA; i += 1) {
    curr[0] = i;
    let rowMin = curr[0];
    for (let j = 1; j <= lenB; j += 1) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      curr[j] = Math.min(
        prev[j] + 1,
        curr[j - 1] + 1,
        prev[j - 1] + cost
      );
      if (curr[j] < rowMin) {
        rowMin = curr[j];
      }
    }
    if (rowMin > maxDistance) {
      return maxDistance + 1;
    }
    const tmp = prev;
    prev = curr;
    curr = tmp;
  }
  return prev[lenB];
}

export function parseCsvLine(line: string): string[] {
  const clean = line.endsWith("\r") ? line.slice(0, -1) : line;
  const fields: string[] = [];
  let i = 0;
  const len = clean.length;

  while (true) {
    if (i < len && clean[i] === '"') {
      // RFC 4180 quoted field
      i += 1;
      let value = "";
      while (i < len) {
        const ch = clean[i];
        if (ch === '"') {
          if (i + 1 < len && clean[i + 1] === '"') {
            value += '"';
            i += 2;
          } else {
            i += 1;
            break;
          }
        } else {
          value += ch;
          i += 1;
        }
      }
      while (i < len && clean[i] !== ",") {
        value += clean[i];
        i += 1;
      }
      fields.push(value);
    } else {
      // Unquoted field: keep literal embedded quotes intact (e.g. The "You Will Die" Mod)
      const start = i;
      while (i < len && clean[i] !== ",") {
        i += 1;
      }
      fields.push(clean.slice(start, i));
    }

    if (i < len && clean[i] === ",") {
      i += 1;
      if (i === len) {
        fields.push("");
        break;
      }
      continue;
    }
    break;
  }

  return fields;
}

const CSV_HEADER_KEYS = new Set([
  "zh",
  "en",
  "slug",
  "cfslug",
  "mrslug",
  "cf_slug",
  "mr_slug",
  "aliases",
  "cfid",
  "mrid",
  "cf_id",
  "mr_id",
  "kind"
]);

function parsePositiveInt(raw: string | undefined): number | undefined {
  if (!raw) {
    return undefined;
  }
  const trimmed = raw.trim();
  if (!/^\d+$/.test(trimmed)) {
    return undefined;
  }
  const parsed = Number.parseInt(trimmed, 10);
  return Number.isInteger(parsed) && parsed > 0 ? parsed : undefined;
}

function normalizeKind(raw: string | undefined): ConcreteResourceKind | undefined {
  if (!raw) {
    return undefined;
  }
  const lower = raw.trim().toLowerCase();
  return VALID_KINDS.has(lower as ConcreteResourceKind)
    ? (lower as ConcreteResourceKind)
    : undefined;
}

function parseCsvEntries(text: string): ZhModDictEntry[] {
  const lines = text.split(/\r?\n/);
  const dataRows: string[][] = [];
  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith("#")) {
      continue;
    }
    dataRows.push(parseCsvLine(line));
  }
  if (dataRows.length === 0) {
    return [];
  }

  // Check if first non-comment row is a header row
  const firstLower = dataRows[0].map((c) => c.trim().toLowerCase());
  const headerMatches = firstLower.filter((c) => CSV_HEADER_KEYS.has(c)).length;
  if (headerMatches >= 2) {
    const colIdx = (names: string[]) => firstLower.findIndex((c) => names.includes(c));
    const iZh = colIdx(["zh"]);
    const iEn = colIdx(["en"]);
    const iAliases = colIdx(["aliases"]);
    const iSlug = colIdx(["slug"]);
    const iCfSlug = colIdx(["cfslug", "cf_slug"]);
    const iMrSlug = colIdx(["mrslug", "mr_slug"]);
    const iCfId = colIdx(["cfid", "cf_id"]);
    const iMrId = colIdx(["mrid", "mr_id"]);
    const iKind = colIdx(["kind"]);

    const entries: ZhModDictEntry[] = [];
    for (let r = 1; r < dataRows.length; r += 1) {
      const cols = dataRows[r];
      const zh = iZh >= 0 ? (cols[iZh] || "").trim() : "";
      const en = iEn >= 0 ? (cols[iEn] || "").trim() : "";
      if (!zh && !en) {
        continue;
      }
      const cfSlug = iCfSlug >= 0 ? (cols[iCfSlug] || "").trim().toLowerCase() || undefined : undefined;
      const mrSlug = iMrSlug >= 0 ? (cols[iMrSlug] || "").trim().toLowerCase() || undefined : undefined;
      const rawSlug = iSlug >= 0 ? (cols[iSlug] || "").trim().toLowerCase() || undefined : undefined;
      const slug = rawSlug || cfSlug || mrSlug;
      const aliases = iAliases >= 0
        ? (cols[iAliases] || "")
            .split(/[;|/]/)
            .map((s) => s.trim())
            .filter(Boolean)
        : undefined;
      const cfId = iCfId >= 0 ? parsePositiveInt(cols[iCfId]) : undefined;
      const mrId = iMrId >= 0 ? (cols[iMrId] || "").trim() || undefined : undefined;
      const kind = iKind >= 0 ? normalizeKind(cols[iKind]) : undefined;

      entries.push({
        zh: zh || en,
        ...(aliases && aliases.length > 0 ? { aliases } : {}),
        en: en || zh,
        ...(slug ? { slug } : {}),
        ...(cfSlug ? { cfSlug } : {}),
        ...(mrSlug ? { mrSlug } : {}),
        ...(cfId ? { cfId } : {}),
        ...(mrId ? { mrId } : {}),
        ...(kind ? { kind } : {})
      });
    }
    return entries;
  }

  // 7-column positional format: id, cfSlug, mrSlug, primaryName, secondaryName, abbr, modIds
  const entries: ZhModDictEntry[] = [];
  for (const cols of dataRows) {
    if (cols.length < 4) {
      continue;
    }
    const cfSlug = (cols[1] || "").trim().toLowerCase() || undefined;
    const mrSlug = (cols[2] || "").trim().toLowerCase() || undefined;
    const slug = cfSlug || mrSlug;
    const primary = (cols[3] || "").trim();
    const secondary = (cols[4] || "").trim();
    if (!primary && !secondary) {
      continue;
    }
    const zh = primary || secondary;
    const en = secondary || primary || slug || "";

    const seenAliasLower = new Set<string>([
      zh.toLowerCase(),
      en.toLowerCase()
    ]);
    if (slug) {
      seenAliasLower.add(slug);
    }
    if (cfSlug) {
      seenAliasLower.add(cfSlug);
    }
    if (mrSlug) {
      seenAliasLower.add(mrSlug);
    }

    const aliases: string[] = [];
    const abbrRaw = (cols[5] || "").trim();
    if (abbrRaw) {
      for (const token of abbrRaw.split(/[;/]/)) {
        const cleaned = token.trim();
        const lower = cleaned.toLowerCase();
        if (cleaned && !seenAliasLower.has(lower)) {
          seenAliasLower.add(lower);
          aliases.push(cleaned);
        }
      }
    }

    const modIdsRaw = (cols[6] || "").trim();
    if (modIdsRaw) {
      let addedIds = 0;
      for (const token of modIdsRaw.split(";")) {
        if (addedIds >= 2) {
          break;
        }
        const cleaned = token.trim();
        const lower = cleaned.toLowerCase();
        if (cleaned.length >= 2 && cleaned.length <= 24 && !seenAliasLower.has(lower)) {
          seenAliasLower.add(lower);
          aliases.push(cleaned);
          addedIds += 1;
        }
      }
    }

    entries.push({
      zh,
      ...(aliases.length > 0 ? { aliases } : {}),
      en,
      ...(slug ? { slug } : {}),
      ...(cfSlug ? { cfSlug } : {}),
      ...(mrSlug ? { mrSlug } : {}),
      kind: "mod"
    });
  }
  return entries;
}

export function normalizeExternalDictionaryPayload(raw: unknown): ZhModDictEntry[] {
  let list: unknown[] = [];
  if (Array.isArray(raw)) {
    list = raw;
  } else if (raw && typeof raw === "object") {
    const obj = raw as Record<string, unknown>;
    if (Array.isArray(obj.entries)) {
      list = obj.entries;
    } else if (Array.isArray(obj.mods)) {
      list = obj.mods;
    } else if (Array.isArray(obj.data)) {
      list = obj.data;
    }
  }

  const normalized: ZhModDictEntry[] = [];
  for (const item of list) {
    if (!item || typeof item !== "object") {
      continue;
    }
    const rec = item as Record<string, unknown>;
    const zh = typeof rec.zh === "string" ? rec.zh.trim() : "";
    const en = typeof rec.en === "string" ? rec.en.trim() : "";
    if (!zh && !en) {
      continue;
    }
    const aliases = Array.isArray(rec.aliases)
      ? rec.aliases
          .filter((v): v is string => typeof v === "string")
          .map((v) => v.trim())
          .filter(Boolean)
      : undefined;
    const cfSlug = typeof rec.cfSlug === "string" && rec.cfSlug.trim()
      ? rec.cfSlug.trim().toLowerCase()
      : undefined;
    const mrSlug = typeof rec.mrSlug === "string" && rec.mrSlug.trim()
      ? rec.mrSlug.trim().toLowerCase()
      : undefined;
    const rawSlug = typeof rec.slug === "string" && rec.slug.trim()
      ? rec.slug.trim().toLowerCase()
      : undefined;
    const slug = rawSlug || cfSlug || mrSlug;
    const cfId = typeof rec.cfId === "number" && Number.isInteger(rec.cfId) && rec.cfId > 0
      ? rec.cfId
      : typeof rec.cfId === "string"
        ? parsePositiveInt(rec.cfId)
        : undefined;
    const mrId = typeof rec.mrId === "string" && rec.mrId.trim() ? rec.mrId.trim() : undefined;
    const kind = typeof rec.kind === "string" ? normalizeKind(rec.kind) : undefined;

    normalized.push({
      zh: zh || en,
      ...(aliases && aliases.length > 0 ? { aliases } : {}),
      en: en || zh,
      ...(slug ? { slug } : {}),
      ...(cfSlug ? { cfSlug } : {}),
      ...(mrSlug ? { mrSlug } : {}),
      ...(cfId ? { cfId } : {}),
      ...(mrId ? { mrId } : {}),
      ...(kind ? { kind } : {})
    });
  }
  return normalized;
}

export function parseExternalDictionaryText(text: string): ZhModDictEntry[] {
  const withoutBom = text.startsWith("\uFEFF") ? text.slice(1) : text;
  const trimmed = withoutBom.trimStart();
  if (!trimmed) {
    return [];
  }
  if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
    return normalizeExternalDictionaryPayload(JSON.parse(trimmed) as unknown);
  }
  return parseCsvEntries(withoutBom);
}

export function mergeDictionaryEntries(
  base: ZhModDictEntry[],
  extra: ZhModDictEntry[]
): ZhModDictEntry[] {
  if (extra.length === 0) {
    return base.slice();
  }

  const merged: ZhModDictEntry[] = [];
  const byCfId = new Map<string, number>();
  const byMrId = new Map<string, number>();
  const byCfSlug = new Map<string, number>();
  const byMrSlug = new Map<string, number>();
  const bySlug = new Map<string, number>();
  const byEnCompact = new Map<string, number>();

  const registerKeys = (entry: ZhModDictEntry, index: number) => {
    if (entry.cfId) {
      byCfId.set(String(entry.cfId), index);
    }
    if (entry.mrId) {
      byMrId.set(entry.mrId, index);
    }
    if (entry.cfSlug) {
      const k = entry.cfSlug.toLowerCase();
      if (!byCfSlug.has(k)) {
        byCfSlug.set(k, index);
      }
    }
    if (entry.mrSlug) {
      const k = entry.mrSlug.toLowerCase();
      if (!byMrSlug.has(k)) {
        byMrSlug.set(k, index);
      }
    }
    if (entry.slug) {
      const k = entry.slug.toLowerCase();
      if (!bySlug.has(k)) {
        bySlug.set(k, index);
      }
    }
    const enKey = normalizeCompact(entry.en);
    if (enKey && !byEnCompact.has(enKey)) {
      byEnCompact.set(enKey, index);
    }
  };

  for (const entry of base) {
    const copy: ZhModDictEntry = {
      ...entry,
      aliases: entry.aliases ? [...entry.aliases] : undefined
    };
    const idx = merged.length;
    merged.push(copy);
    registerKeys(copy, idx);
  }

  const compatibleKind = (candidate: ZhModDictEntry, existing: ZhModDictEntry): boolean =>
    !candidate.kind || !existing.kind || candidate.kind === existing.kind;

  const findExistingIndex = (candidate: ZhModDictEntry): number => {
    if (candidate.cfId) {
      const idx = byCfId.get(String(candidate.cfId));
      if (idx !== undefined) {
        return idx;
      }
    }
    if (candidate.mrId) {
      const idx = byMrId.get(candidate.mrId);
      if (idx !== undefined) {
        return idx;
      }
    }
    if (candidate.cfSlug) {
      const idx = byCfSlug.get(candidate.cfSlug.toLowerCase());
      if (idx !== undefined && compatibleKind(candidate, merged[idx])) {
        return idx;
      }
    }
    if (candidate.mrSlug) {
      const idx = byMrSlug.get(candidate.mrSlug.toLowerCase());
      if (idx !== undefined && compatibleKind(candidate, merged[idx])) {
        return idx;
      }
    }
    if (candidate.slug) {
      const idx = bySlug.get(candidate.slug.toLowerCase());
      if (idx !== undefined && compatibleKind(candidate, merged[idx])) {
        return idx;
      }
    }
    const enKey = normalizeCompact(candidate.en);
    if (enKey) {
      const idx = byEnCompact.get(enKey);
      if (idx !== undefined && compatibleKind(candidate, merged[idx])) {
        return idx;
      }
    }
    return -1;
  };

  for (const incoming of extra) {
    const existingIdx = findExistingIndex(incoming);
    if (existingIdx < 0) {
      const idx = merged.length;
      merged.push(incoming);
      registerKeys(incoming, idx);
      continue;
    }
    const existing = merged[existingIdx];
    const aliasSet = new Set<string>([
      ...(existing.aliases || []),
      ...(incoming.aliases || [])
    ]);
    if (incoming.zh && normalizeCompact(incoming.zh) !== normalizeCompact(existing.zh)) {
      aliasSet.add(incoming.zh);
    }
    const updated: ZhModDictEntry = {
      ...existing,
      cfId: existing.cfId ?? incoming.cfId,
      mrId: existing.mrId ?? incoming.mrId,
      cfSlug: existing.cfSlug ?? incoming.cfSlug,
      mrSlug: existing.mrSlug ?? incoming.mrSlug,
      slug: existing.slug ?? incoming.slug ?? incoming.cfSlug ?? incoming.mrSlug,
      kind: existing.kind ?? incoming.kind,
      aliases: aliasSet.size > 0 ? Array.from(aliasSet) : undefined
    };
    merged[existingIdx] = updated;
    registerKeys(updated, existingIdx);
  }
  return merged;
}

export class ZhModIndex {
  private readonly indexed: IndexedEntry[];
  private readonly byCfId = new Map<string, ZhModDictEntry>();
  private readonly byMrId = new Map<string, ZhModDictEntry>();
  private readonly byCfSlug = new Map<string, ZhModDictEntry>();
  private readonly byMrSlug = new Map<string, ZhModDictEntry>();
  private readonly bySlug = new Map<string, ZhModDictEntry>();
  private readonly byEnCompact = new Map<string, ZhModDictEntry>();

  constructor(entries: ZhModDictEntry[]) {
    this.indexed = entries.map((entry) => {
      const terms = [entry.zh, ...(entry.aliases || [])];
      const zhTerms = terms
        .map((term, index) => {
          const forms = extractPinyinForms(term);
          return {
            rawLower: normalizeSpaceLower(term),
            compactLower: normalizeCompact(term),
            fullPinyin: forms.full,
            initials: forms.initials,
            isPrimaryZh: index === 0
          };
        })
        .filter((t) => Boolean(t.rawLower));

      const enLower = normalizeSpaceLower(entry.en);
      const enCompact = normalizeCompact(entry.en);
      const slugLower = (entry.slug || entry.cfSlug || entry.mrSlug || "").trim().toLowerCase();
      const hasPlatformRef = Boolean(entry.cfSlug || entry.mrSlug || entry.slug || entry.cfId || entry.mrId);

      if (entry.cfId) {
        this.byCfId.set(String(entry.cfId), entry);
      }
      if (entry.mrId) {
        this.byMrId.set(entry.mrId, entry);
      }
      if (entry.cfSlug) {
        const key = entry.cfSlug.trim().toLowerCase();
        if (!this.byCfSlug.has(key)) {
          this.byCfSlug.set(key, entry);
        }
      }
      if (entry.mrSlug) {
        const key = entry.mrSlug.trim().toLowerCase();
        if (!this.byMrSlug.has(key)) {
          this.byMrSlug.set(key, entry);
        }
      }
      if (slugLower && !this.bySlug.has(slugLower)) {
        this.bySlug.set(slugLower, entry);
      }
      if (enCompact && !this.byEnCompact.has(enCompact)) {
        this.byEnCompact.set(enCompact, entry);
      }

      return {
        entry,
        enLower,
        enCompact,
        abbreviation: englishAbbreviation(entry.en),
        slugLower,
        hasPlatformRef,
        zhTerms
      };
    });
  }

  get size(): number {
    return this.indexed.length;
  }

  findByProject(info: {
    cfId?: string;
    mrId?: string;
    cfSlug?: string;
    mrSlug?: string;
    slug?: string;
    title?: string;
  }): ZhModDictEntry | undefined {
    if (info.cfId && this.byCfId.has(String(info.cfId))) {
      return this.byCfId.get(String(info.cfId));
    }
    if (info.mrId && this.byMrId.has(info.mrId)) {
      return this.byMrId.get(info.mrId);
    }
    if (info.cfSlug) {
      const hit = this.byCfSlug.get(info.cfSlug.trim().toLowerCase());
      if (hit) {
        return hit;
      }
    }
    if (info.mrSlug) {
      const hit = this.byMrSlug.get(info.mrSlug.trim().toLowerCase());
      if (hit) {
        return hit;
      }
    }
    if (info.slug) {
      const lower = info.slug.trim().toLowerCase();
      const hit = this.bySlug.get(lower) || this.byCfSlug.get(lower) || this.byMrSlug.get(lower);
      if (hit) {
        return hit;
      }
    }
    if (info.title) {
      const hit = this.byEnCompact.get(normalizeCompact(info.title));
      if (hit) {
        return hit;
      }
    }
    return undefined;
  }

  search(query: string, kind: ModResourceKind = "all", limit = 12): DictSearchHit[] {
    const qRaw = normalizeSpaceLower(query);
    const qCompact = normalizeCompact(query);
    const qPinyin = extractPinyinForms(query).full;
    const isAsciiOnly = /^[a-z0-9\s._-]+$/i.test(query.trim());
    const parts = isAsciiOnly ? qRaw.match(/[a-z0-9]+/g) : null;

    if (!qRaw && !qCompact) {
      return [];
    }

    const hits: DictSearchHit[] = [];
    const matchedItems = new Set<IndexedEntry>();

    // Pass 1: exact / prefix / substring / pinyin / initials matching
    for (const item of this.indexed) {
      if (kind !== "all" && item.entry.kind && item.entry.kind !== kind) {
        continue;
      }

      let bestScore = 0;
      let matchedBy: DictSearchHit["matchedBy"] = "fuzzy";

      const record = (score: number, reason: DictSearchHit["matchedBy"]) => {
        if (score > bestScore) {
          bestScore = score;
          matchedBy = reason;
        }
      };

      const cfSlugLower = item.entry.cfSlug?.toLowerCase();
      const mrSlugLower = item.entry.mrSlug?.toLowerCase();
      for (const s of [item.slugLower, cfSlugLower, mrSlugLower]) {
        if (!s) {
          continue;
        }
        if (s === qRaw || s === qCompact) {
          record(120, "slug");
        } else if (s.startsWith(qRaw)) {
          record(96, "slug");
        } else if (s.includes(qRaw)) {
          record(78, "slug");
        }
      }

      if (item.enLower === qRaw || item.enCompact === qCompact) {
        record(118, "en");
      } else if (parts && matchesAbbreviation(qCompact, parts, item.abbreviation)) {
        record(112, "initials");
      } else if (item.enLower.startsWith(qRaw) || (qCompact && item.enCompact.startsWith(qCompact))) {
        record(94, "en");
      } else if (item.enLower.includes(qRaw) || (qCompact && item.enCompact.includes(qCompact))) {
        record(76, "en");
      }

      for (const term of item.zhTerms) {
        const reason: DictSearchHit["matchedBy"] = term.isPrimaryZh ? "zh" : "alias";
        const bonus = term.isPrimaryZh ? 4 : 0;

        if (term.rawLower === qRaw || (qCompact && term.compactLower === qCompact)) {
          record(122 + bonus, reason);
        } else if (term.rawLower.startsWith(qRaw) || (qCompact && term.compactLower.startsWith(qCompact))) {
          record(100 + bonus, reason);
        } else if (term.rawLower.includes(qRaw) || (qCompact && term.compactLower.includes(qCompact))) {
          record(82 + bonus, reason);
        }

        if (qCompact && isAsciiOnly) {
          if (term.fullPinyin === qCompact) {
            record(110 + bonus, "pinyin");
          } else if (term.fullPinyin.startsWith(qCompact) && qCompact.length >= 2) {
            record(90 + bonus, "pinyin");
          } else if (term.fullPinyin.includes(qCompact) && qCompact.length >= 3) {
            record(72 + bonus, "pinyin");
          }

          if (term.initials === qCompact && qCompact.length >= 2) {
            record(106 + bonus, "initials");
          } else if (term.initials.startsWith(qCompact) && qCompact.length >= 2) {
            record(88 + bonus, "initials");
          } else if (term.initials.includes(qCompact) && qCompact.length >= 3) {
            record(70 + bonus, "initials");
          }
        }
      }

      if (!isAsciiOnly && qPinyin.length >= 2) {
        for (const term of item.zhTerms) {
          if (term.fullPinyin === qPinyin) {
            record(104, "pinyin");
          } else if (term.fullPinyin.includes(qPinyin)) {
            record(74, "pinyin");
          }
        }
      }

      if (bestScore > 0) {
        matchedItems.add(item);
        hits.push({
          entry: item.entry,
          score: bestScore + (item.hasPlatformRef ? 2 : 0),
          matchedBy
        });
      }
    }

    // Pass 2: fuzzy subsequence & bounded Levenshtein only when Pass 1 produced fewer than `limit` hits
    if (hits.length < limit && qCompact.length >= 3) {
      for (const item of this.indexed) {
        if (matchedItems.has(item)) {
          continue;
        }
        if (kind !== "all" && item.entry.kind && item.entry.kind !== kind) {
          continue;
        }

        let bestScore = 0;
        const recordFuzzy = (score: number) => {
          if (score > bestScore) {
            bestScore = score;
          }
        };

        if (item.enCompact && isSubsequence(qCompact, item.enCompact)) {
          recordFuzzy(54);
        }
        if (isAsciiOnly) {
          for (const term of item.zhTerms) {
            if (term.fullPinyin && isSubsequence(qCompact, term.fullPinyin)) {
              recordFuzzy(56);
            } else if (term.fullPinyin && qCompact.length >= 5) {
              const dist = boundedLevenshtein(qCompact, term.fullPinyin, 2);
              if (dist <= 2) {
                recordFuzzy(64 - dist * 8);
              }
            }
          }
        }
        if (item.enCompact && qCompact.length >= 4) {
          const dist = boundedLevenshtein(qCompact, item.enCompact, 2);
          if (dist <= 2) {
            recordFuzzy(66 - dist * 8);
          }
        }

        if (bestScore > 0) {
          hits.push({
            entry: item.entry,
            score: bestScore + (item.hasPlatformRef ? 2 : 0),
            matchedBy: "fuzzy"
          });
        }
      }
    }

    hits.sort((a, b) => {
      if (b.score !== a.score) {
        return b.score - a.score;
      }
      if (a.entry.zh.length !== b.entry.zh.length) {
        return a.entry.zh.length - b.entry.zh.length;
      }
      return a.entry.en.localeCompare(b.entry.en);
    });

    return hits.slice(0, limit);
  }
}

export function createZhModIndex(entries: ZhModDictEntry[] = []): ZhModIndex {
  return new ZhModIndex(entries);
}
