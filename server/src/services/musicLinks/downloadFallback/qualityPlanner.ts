import type { MusicQualityTier } from "../../../config/musicQualityCatalog";

export const DOWNLOAD_FALLBACK_SOURCES = ["kg-lite", "kw", "wy", "qq", "kg"] as const;
export type DownloadFallbackSource = typeof DOWNLOAD_FALLBACK_SOURCES[number];
export type DownloadQualityBand = {
  id: string;
  keys: Partial<Record<DownloadFallbackSource, string[]>>;
};
export type DownloadQualityMapping = {
  bands: DownloadQualityBand[];
  // 特殊档位单独配置，降级关系不得从各平台 rank 推断。
  special: Record<string, { equivalents: DownloadQualityBand["keys"]; downgradeTo?: string }>;
};
export type DownloadQualityCandidate = {
  source: DownloadFallbackSource;
  qualityKey: string;
  band: string;
  downgraded: boolean;
};
export type DownloadFallbackCatalog = Partial<Record<DownloadFallbackSource, readonly MusicQualityTier[]>>;

export function defaultDownloadQualityMapping(): DownloadQualityMapping {
  return {
    bands: [
      { id: "standard", keys: { kg: ["kg:128"], "kg-lite": ["kg-lite:128"], wy: ["wy-level:standard", "wy-br:128000"], kw: ["kw:standard"], qq: ["qq:standard"] } },
      { id: "higher", keys: { wy: ["wy-level:higher"], qq: ["qq:ogg_192", "qq:aac_192"] } },
      { id: "high", keys: { kg: ["kg:320"], "kg-lite": ["kg-lite:320"], wy: ["wy-level:exhigh", "wy-br:320000"], kw: ["kw:exhigh"], qq: ["qq:high", "qq:ogg_320"] } },
      { id: "lossless", keys: { kg: ["kg:flac", "kg:high"], "kg-lite": ["kg-lite:flac", "kg-lite:high"], wy: ["wy-level:lossless", "wy-br:999000"], kw: ["kw:lossless"], qq: ["qq:lossless"] } },
      { id: "hires", keys: { wy: ["wy-level:hires"] } },
      { id: "master", keys: { wy: ["wy-level:jymaster"], qq: ["qq:master"] } },
    ],
    special: {},
  };
}

function isSource(value: string): value is DownloadFallbackSource {
  return (DOWNLOAD_FALLBACK_SOURCES as readonly string[]).includes(value);
}

function validKey(source: DownloadFallbackSource, key: string): boolean {
  const prefixes = source === "wy" ? ["wy-level:", "wy-br:"] : [source + ":"];
  return prefixes.some(prefix => key.startsWith(prefix) && key.length > prefix.length);
}

function object(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === "object" && !Array.isArray(value);
}

export function validateDownloadQualityMapping(raw: unknown): DownloadQualityMapping {
  if (!object(raw) || !Array.isArray(raw.bands) || raw.bands.length < 1 || raw.bands.length > 16 || !object(raw.special)) {
    throw new Error("下载音质映射格式无效");
  }
  const used = new Set<string>();
  const bandIds = new Set<string>();
  const keysOf = (value: unknown): DownloadQualityBand["keys"] => {
    if (!object(value)) throw new Error("音质映射必须为对象");
    const keys: DownloadQualityBand["keys"] = {};
    for (const [source, entries] of Object.entries(value)) {
      if (!isSource(source) || !Array.isArray(entries) || entries.length > 16) throw new Error("音质映射音源无效");
      for (const key of entries) {
        if (typeof key !== "string" || key.length > 100 || !validKey(source, key) || used.has(key)) {
          throw new Error("音质映射包含无效或重复档位");
        }
        used.add(key);
      }
      keys[source] = [...entries];
    }
    return keys;
  };
  const bands = raw.bands.map(entry => {
    if (!object(entry) || typeof entry.id !== "string" || !/^[a-z][a-z0-9_-]{0,31}$/.test(entry.id) || bandIds.has(entry.id)) {
      throw new Error("统一音质档位无效或重复");
    }
    bandIds.add(entry.id);
    return { id: entry.id, keys: keysOf(entry.keys) };
  });
  if (Object.keys(raw.special).length > 16) throw new Error("特殊音质映射过多");
  const special: DownloadQualityMapping["special"] = Object.create(null);
  for (const [key, value] of Object.entries(raw.special)) {
    if (!validKey("kg", key) || used.has(key) || !object(value)) throw new Error("特殊音质映射无效");
    const equivalents = keysOf(value.equivalents);
    if (equivalents.kg?.some(entry => entry !== key)) throw new Error("特殊音质不可隐式改用 KG 其他档位");
    if (value.downgradeTo !== undefined && (typeof value.downgradeTo !== "string" || !bandIds.has(value.downgradeTo))) {
      throw new Error("特殊音质降档目标无效");
    }
    special[key] = { equivalents, ...(typeof value.downgradeTo === "string" ? { downgradeTo: value.downgradeTo } : {}) };
  }
  return { bands, special };
}

/** 仅生成音质候选，不发起搜索、取链或配额操作。音质档优先，音源顺序次之。 */
export function planDownloadQualityCandidates(input: {
  requestedQualityKey: string;
  mapping: DownloadQualityMapping;
  catalog: DownloadFallbackCatalog;
  sources: readonly DownloadFallbackSource[];
  allowQualityDowngrade: boolean;
}): DownloadQualityCandidate[] {
  const { requestedQualityKey, mapping, catalog, allowQualityDowngrade } = input;
  const sources = [...new Set(input.sources)];
  const result: DownloadQualityCandidate[] = [];
  const seen = new Set<string>();
  const allowed = (source: DownloadFallbackSource, key: string) =>
    catalog[source]?.some(tier => tier.key === key && tier.downloadable) === true;
  const add = (source: DownloadFallbackSource, qualityKey: string, band: string, downgraded: boolean) => {
    if (seen.has(qualityKey) || !allowed(source, qualityKey)) return;
    seen.add(qualityKey);
    result.push({ source, qualityKey, band, downgraded });
  };
  if (!allowed("kg", requestedQualityKey)) return result;
  const emit = (band: DownloadQualityBand, downgraded: boolean, original: boolean) => {
    for (const source of sources) {
      const keys = band.keys[source] ?? [];
      if (source === "kg" && original) {
        // KG 原始档位优先，且不把其他 KG 档位视作同档（防止隐式升档）。
        add(source, requestedQualityKey, band.id, downgraded);
      } else {
        for (const key of keys) add(source, key, band.id, downgraded);
      }
    }
  };
  const index = mapping.bands.findIndex(band => band.keys.kg?.includes(requestedQualityKey));
  const special = Object.hasOwn(mapping.special, requestedQualityKey) ? mapping.special[requestedQualityKey] : undefined;
  if (index < 0) {
    if (!special) {
      add("kg", requestedQualityKey, "exact", false);
      return result;
    }
    emit({ id: "special", keys: special.equivalents }, false, true);
    const downgradeIndex = mapping.bands.findIndex(band => band.id === special.downgradeTo);
    if (allowQualityDowngrade && downgradeIndex >= 0) {
      for (let i = downgradeIndex; i >= 0; i--) emit(mapping.bands[i]!, true, false);
    }
    return result;
  }
  for (let i = index; i >= 0; i--) {
    if (i !== index && !allowQualityDowngrade) break;
    emit(mapping.bands[i]!, i !== index, i === index);
  }
  return result;
}
