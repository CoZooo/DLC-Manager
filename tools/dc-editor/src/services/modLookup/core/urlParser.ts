import { ConcreteResourceKind, DirectLookupInput } from "./types";

function mapModrinthResourceType(segment: string): ConcreteResourceKind | undefined {
  const lower = segment.toLowerCase();
  if (lower === "mod" || lower === "plugin") {
    return "mod";
  }
  if (lower === "resourcepack") {
    return "resourcepack";
  }
  if (lower === "datapack") {
    return "datapack";
  }
  if (lower === "shader") {
    return "shader";
  }
  return undefined;
}

function mapCurseForgeCategory(segment: string): ConcreteResourceKind | undefined {
  const lower = segment.toLowerCase();
  if (lower === "mc-mods" || lower === "bukkit-plugins") {
    return "mod";
  }
  if (lower === "texture-packs") {
    return "resourcepack";
  }
  if (lower === "data-packs") {
    return "datapack";
  }
  if (lower === "shaders") {
    return "shader";
  }
  return undefined;
}

export function parseDirectLookupInput(raw: string): DirectLookupInput | null {
  const trimmed = raw.trim();
  if (!trimmed) {
    return null;
  }

  const cfPrefix = /^cf:([A-Za-z0-9._-]+)(?:\/([0-9]+))?$/i.exec(trimmed);
  if (cfPrefix) {
    return {
      kind: "curseforge",
      projectIdOrSlug: cfPrefix[1],
      versionOrFileId: cfPrefix[2]
    };
  }

  const mrPrefix = /^mr:([A-Za-z0-9._-]+)(?:\/([A-Za-z0-9]+))?$/i.exec(trimmed);
  if (mrPrefix) {
    return {
      kind: "modrinth",
      projectIdOrSlug: mrPrefix[1],
      versionOrFileId: mrPrefix[2]
    };
  }

  if (/^\d{4,9}$/.test(trimmed)) {
    return {
      kind: "numericId",
      projectIdOrSlug: trimmed
    };
  }

  let candidateUrl = trimmed;
  if (/^(?:www\.|legacy\.)?(?:modrinth\.com|curseforge\.com)\//i.test(candidateUrl)) {
    candidateUrl = `https://${candidateUrl}`;
  }

  if (/^https?:\/\//i.test(candidateUrl)) {
    try {
      const parsed = new URL(candidateUrl);
      const host = parsed.hostname.toLowerCase();
      const segments = parsed.pathname.split("/").filter(Boolean);

      if (host === "modrinth.com" || host === "www.modrinth.com") {
        if (segments.length >= 2) {
          const typeSeg = segments[0].toLowerCase();
          if (["mod", "resourcepack", "datapack", "shader", "plugin", "modpack"].includes(typeSeg)) {
            const projectIdOrSlug = decodeURIComponent(segments[1]);
            let versionOrFileId: string | undefined;
            if (segments[2]?.toLowerCase() === "version" && segments[3]) {
              versionOrFileId = decodeURIComponent(segments[3]);
            }
            return {
              kind: "modrinth",
              projectIdOrSlug,
              versionOrFileId,
              resourceKindHint: mapModrinthResourceType(typeSeg)
            };
          }
        }
        if (segments[0]?.toLowerCase() === "project" && segments[1]) {
          let versionOrFileId: string | undefined;
          if (segments[2]?.toLowerCase() === "version" && segments[3]) {
            versionOrFileId = decodeURIComponent(segments[3]);
          }
          return {
            kind: "modrinth",
            projectIdOrSlug: decodeURIComponent(segments[1]),
            versionOrFileId
          };
        }
      }

      if (host === "curseforge.com" || host === "www.curseforge.com" || host === "legacy.curseforge.com") {
        if (segments.length >= 3 && segments[0].toLowerCase() === "minecraft") {
          const category = segments[1].toLowerCase();
          if (["mc-mods", "texture-packs", "data-packs", "shaders", "customization", "bukkit-plugins"].includes(category)) {
            const slug = decodeURIComponent(segments[2]);
            let fileId: string | undefined;
            if (segments[3]?.toLowerCase() === "files" && segments[4] && /^\d+$/.test(segments[4])) {
              fileId = segments[4];
            }
            return {
              kind: "curseforge",
              projectIdOrSlug: slug,
              versionOrFileId: fileId,
              resourceKindHint: mapCurseForgeCategory(category)
            };
          }
        }
        if (segments.length >= 2 && segments[0].toLowerCase() === "projects") {
          return {
            kind: "curseforge",
            projectIdOrSlug: decodeURIComponent(segments[1])
          };
        }
      }
    } catch {
      return null;
    }
  }

  return null;
}
