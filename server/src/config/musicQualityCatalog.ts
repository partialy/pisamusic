import { QQ_QUALITY_PRESETS, QQ_QUALITY_PRESET_MAP } from "../services/musicLinks/qq";
import type { MusicSourceId } from "./musicSources";

export type MusicQualityTier = {
  key: string;
  value: string;
  label: string;
  rank: number;
  downloadable: boolean;
};

export type MusicQualityOverrides = Record<string, Partial<Pick<MusicQualityTier, "label" | "value">>>;
type MusicQualitySource = MusicSourceId | "cloud";

export const MUSIC_QUALITY_ROW_IDS = [
  "kg", "kg-lite", "wy-br", "wy-level", "kw", "qq", "soda", "migu",
  "qianqian", "fivesing", "bilibili", "apple", "spotify", "jamendo", "joox", "cloud",
] as const;
export type MusicQualityCatalogRowId = typeof MUSIC_QUALITY_ROW_IDS[number];

export const KG_LITE_QUALITY_VALUES = [
  "128", "320", "flac", "high",
  "viper_atmos", "viper_clear", "viper_tape", "viper_hifi",
  "dolby", "multichannel", "acappella", "super",
] as const;
export const KG_LITE_QUALITY_VALUE_SET: ReadonlySet<string> = new Set(KG_LITE_QUALITY_VALUES);

const MAX_QUALITY_SLOTS = 32;

function tier(key: string, label: string, rank: number, downloadable = true): MusicQualityTier {
  return { key, value: key.slice(key.indexOf(":") + 1), label, rank, downloadable };
}

const WY_BR_TIERS: readonly MusicQualityTier[] = [
  tier("wy-br:128000", "标准（128 kbps）", 0), tier("wy-br:320000", "高品质（320 kbps）", 2),
  tier("wy-br:999000", "最高码率", 3),
];

const WY_LEVEL_TIERS: readonly MusicQualityTier[] = [
  tier("wy-level:standard", "标准", 0), tier("wy-level:higher", "较高", 1),
  tier("wy-level:exhigh", "极高", 2), tier("wy-level:lossless", "无损", 3),
  tier("wy-level:hires", "Hi-Res", 4), tier("wy-level:jyeffect", "高清环绕声", 5),
  tier("wy-level:sky", "沉浸环绕声", 6), tier("wy-level:dolby", "杜比全景声", 7),
  tier("wy-level:jymaster", "超清母带", 8), tier("wy-level:vivid", "臻音全景声", 9),
];

// key 保持与 PM 已存的播放选档和下载任务一致。WY 的前缀区分 br 和 level 接口。
export const MUSIC_QUALITY_CATALOG: Record<MusicQualitySource, readonly MusicQualityTier[]> = {
  kg: [
    tier("kg:128", "标准", 0), tier("kg:320", "高品质", 1),
    tier("kg:flac", "FLAC 无损", 2), tier("kg:high", "无损", 3),
    tier("kg:viper_atmos", "蝰蛇全景声", 4), tier("kg:viper_clear", "蝰蛇超清音质", 5),
    tier("kg:viper_tape", "蝰蛇母带", 6), tier("kg:viper_hifi", "蝰蛇 HiFi", 7),
    tier("kg:dolby", "杜比全景声", 8), tier("kg:multichannel", "多声道", 9),
    tier("kg:acappella", "纯人声", 10), tier("kg:super", "至臻音质", 11),
  ],
  "kg-lite": [
    tier("kg-lite:128", "标准", 0), tier("kg-lite:320", "高品质", 1),
    tier("kg-lite:flac", "FLAC 无损", 2), tier("kg-lite:high", "Hi-Res 无损", 3),
    tier("kg-lite:viper_atmos", "蝰蛇全景声", 4), tier("kg-lite:viper_clear", "蝰蛇超清音质", 5),
    tier("kg-lite:viper_tape", "蝰蛇母带", 6), tier("kg-lite:viper_hifi", "蝰蛇 HiFi", 7),
    tier("kg-lite:dolby", "杜比全景声", 8), tier("kg-lite:multichannel", "多声道", 9),
    tier("kg-lite:acappella", "纯人声", 10), tier("kg-lite:super", "至臻音质", 11),
  ],
  wy: [...WY_BR_TIERS, ...WY_LEVEL_TIERS],
  kw: [
    tier("kw:standard", "标准", 0), tier("kw:exhigh", "极高", 1),
    tier("kw:lossless", "无损", 2),
  ],
  qq: [tier("qq:standard", "标准", 3)],
  soda: [
    tier("soda:standard", "标准", 1), tier("soda:higher", "较高品质", 2),
    tier("soda:high", "高品质", 3), tier("soda:spatial", "空间音频", 4),
    tier("soda:lossless", "无损", 5), tier("soda:hires", "Hi-Res 无损", 6),
    tier("soda:preview", "试听片段", 0, false),
  ],
  migu: [
    tier("migu:low", "低品质", 0), tier("migu:standard", "标准", 1), tier("migu:high", "高品质", 2),
    tier("migu:lossless", "无损", 3), tier("migu:hires", "Hi-Res 无损", 4),
    tier("migu:spatial", "空间音频", 5), tier("migu:master", "32 bit 母带", 6),
  ],
  qianqian: [
    tier("qianqian:low", "低品质", 0), tier("qianqian:standard", "标准", 1),
    tier("qianqian:high", "高品质", 2), tier("qianqian:lossless", "无损", 3),
  ],
  fivesing: [tier("fivesing:standard", "标准", 0), tier("fivesing:higher", "较高品质", 1), tier("fivesing:high", "高品质", 2)],
  bilibili: [tier("bilibili:low", "低品质", 0), tier("bilibili:standard", "标准", 1), tier("bilibili:high", "高品质", 2)],
  apple: [tier("apple:preview", "试听片段", 0, false)],
  spotify: [],
  jamendo: [tier("jamendo:standard", "标准", 0)],
  joox: [tier("joox:standard", "标准", 0)],
  cloud: [tier("cloud:default", "默认", 0)],
};

export function isMusicQualityValueEditable(entry: MusicQualityTier): boolean {
  return entry.key !== "cloud:default" && entry.value !== "preview" && !entry.key.startsWith("kg-lite:");
}

const MUSIC_QUALITY_CATALOG_ROWS: Record<MusicQualityCatalogRowId, readonly MusicQualityTier[]> = {
  kg: MUSIC_QUALITY_CATALOG.kg,
  "kg-lite": MUSIC_QUALITY_CATALOG["kg-lite"],
  "wy-br": WY_BR_TIERS,
  "wy-level": WY_LEVEL_TIERS,
  kw: MUSIC_QUALITY_CATALOG.kw,
  qq: MUSIC_QUALITY_CATALOG.qq,
  soda: MUSIC_QUALITY_CATALOG.soda,
  migu: MUSIC_QUALITY_CATALOG.migu,
  qianqian: MUSIC_QUALITY_CATALOG.qianqian,
  fivesing: MUSIC_QUALITY_CATALOG.fivesing,
  bilibili: MUSIC_QUALITY_CATALOG.bilibili,
  apple: MUSIC_QUALITY_CATALOG.apple,
  spotify: MUSIC_QUALITY_CATALOG.spotify,
  jamendo: MUSIC_QUALITY_CATALOG.jamendo,
  joox: MUSIC_QUALITY_CATALOG.joox,
  cloud: MUSIC_QUALITY_CATALOG.cloud,
};

function rowToSource(row: MusicQualityCatalogRowId): MusicQualitySource {
  return row === "wy-br" || row === "wy-level" ? "wy" : row;
}

function allowsCustomQuality(row: MusicQualityCatalogRowId): boolean {
  return MUSIC_QUALITY_CATALOG_ROWS[row].some(entry => entry.downloadable && isMusicQualityValueEditable(entry));
}

export function parseCustomMusicQualitySlot(
  key: string,
): { row: MusicQualityCatalogRowId; source: MusicQualitySource; slot: number } | undefined {
  const match = /^([a-z0-9-]+)#([1-9]\d*)$/.exec(key);
  if (!match || !Object.prototype.hasOwnProperty.call(MUSIC_QUALITY_CATALOG_ROWS, match[1])) return undefined;
  const row = match[1] as MusicQualityCatalogRowId;
  const slot = Number(match[2]);
  if (slot <= MUSIC_QUALITY_CATALOG_ROWS[row].length || slot > MAX_QUALITY_SLOTS || !allowsCustomQuality(row)) {
    return undefined;
  }
  return { row, source: rowToSource(row), slot };
}

export function getMusicQualityDefaults(overrides?: MusicQualityOverrides) {
  const defaultCount = Math.max(...MUSIC_QUALITY_ROW_IDS.map(row => MUSIC_QUALITY_CATALOG_ROWS[row].length));
  const customSlots = Object.keys(overrides ?? {}).flatMap(key => parseCustomMusicQualitySlot(key)?.slot ?? []);
  const slotCount = Math.min(MAX_QUALITY_SLOTS, Math.max(defaultCount, ...customSlots) + 1);
  return Object.fromEntries(MUSIC_QUALITY_ROW_IDS.map(row => {
    const entries = MUSIC_QUALITY_CATALOG_ROWS[row];
    const defaults = entries.map(entry => ({
      key: entry.key, label: entry.label, value: entry.value, valueEditable: isMusicQualityValueEditable(entry),
    }));
    if (allowsCustomQuality(row)) {
      for (let slot = entries.length + 1; slot <= slotCount; slot++) {
        defaults.push({ key: `${row}#${slot}`, label: "", value: "", valueEditable: true });
      }
    }
    return [row, defaults];
  }));
}

function customQualityTier(row: MusicQualityCatalogRowId, value: string, label: string): MusicQualityTier {
  if (row === "wy-br") {
    const bitrate = Number(value);
    return tier(`wy-br:${value}`, label, bitrate <= 128000 ? 0 : bitrate <= 320000 ? 2 : 3);
  }
  if (row === "wy-level") {
    const key = `wy-level:${value}`;
    const known = WY_LEVEL_TIERS.find(entry => entry.key === key);
    return tier(key, label, known?.rank ?? -1);
  }
  if (row === "qq") {
    const key = `qq:${value}`;
    const preset = QQ_QUALITY_PRESET_MAP.get(value);
    return tier(key, label, preset?.rank ?? -1);
  }
  const key = `${row}:${value}`;
  const known = MUSIC_QUALITY_CATALOG[rowToSource(row)].find(entry => entry.key === key);
  return tier(key, label, known?.rank ?? -1);
}

function applyEntryOverride(
  entry: MusicQualityTier, entries: readonly MusicQualityTier[], overrides: MusicQualityOverrides,
): MusicQualityTier {
  const override = overrides[entry.key];
  if (!override) return entry;
  const prefix = entry.key.split(":", 1)[0];
  const value = override.value ?? entry.value;
  const key = `${prefix}:${value}`;
  const known = entries.find(candidate => candidate.key === key);
  const rank = prefix === "wy-br"
    ? (Number(value) <= 128000 ? 0 : Number(value) <= 320000 ? 2 : 3)
    : prefix === "qq"
      ? (QQ_QUALITY_PRESET_MAP.get(value)?.rank ?? -1)
      : known?.rank ?? entry.rank;
  return { key, value, label: override.label ?? entry.label, rank, downloadable: entry.downloadable };
}

export function effectiveMusicQualityCatalog(overrides?: MusicQualityOverrides): typeof MUSIC_QUALITY_CATALOG {
  overrides ??= {};
  const catalog = { ...MUSIC_QUALITY_CATALOG };
  const customTiers = Object.entries(overrides).flatMap(([key, entry]) => {
    const slot = parseCustomMusicQualitySlot(key);
    return slot && entry.label && entry.value
      ? [{ ...slot, tier: customQualityTier(slot.row, entry.value, entry.label) }]
      : [];
  }).sort((a, b) => a.slot - b.slot);
  const customForRow = (row: MusicQualityCatalogRowId) =>
    customTiers.filter(entry => entry.row === row).map(entry => entry.tier);
  for (const source of Object.keys(catalog) as MusicQualitySource[]) {
    if (source === "wy") {
      catalog.wy = [
        ...WY_BR_TIERS.map(entry => applyEntryOverride(entry, WY_BR_TIERS, overrides)),
        ...customForRow("wy-br"),
        ...WY_LEVEL_TIERS.map(entry => applyEntryOverride(entry, WY_LEVEL_TIERS, overrides)),
        ...customForRow("wy-level"),
      ];
    } else {
      const entries = MUSIC_QUALITY_CATALOG[source];
      catalog[source] = entries
        .map(entry => applyEntryOverride(entry, entries, overrides))
        .concat(customForRow(source));
    }
  }
  // Keep existing numbered Admin override slots stable, while allowing all verified native QQ formats.
  const qq = [...catalog.qq];
  for (const preset of QQ_QUALITY_PRESETS) {
    if (!qq.some(item => item.value === preset.value)) qq.push(tier("qq:" + preset.value, preset.label, preset.rank));
  }
  catalog.qq = qq;
  if (!catalog.wy.some(item => item.value === "vivid" && item.key.startsWith("wy-level:"))) {
    catalog.wy = [...catalog.wy, tier("wy-level:vivid", "臻音全景声", -1)];
  }
  return catalog;
}
