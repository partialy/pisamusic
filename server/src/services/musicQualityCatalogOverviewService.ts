import {
  MUSIC_QUALITY_CATALOG,
  type MusicQualityTier,
} from "../config/musicQualityCatalog";
import { MUSIC_SOURCE_IDS, type MusicSourceId } from "../config/musicSources";
import { readAppConfig } from "../db/configStore";
import { QQ_QUALITY_PRESETS } from "./musicLinks/qq";

export type QualityQueryMode = "native_dynamic" | "server_catalog" | "preview_only" | "disabled";

export type QualityCatalogTierOverview = {
  key: string;
  value: string;
  label: string;
  configuredLabel?: string;
  shortLabel: string;
  rank: number;
  downloadable: boolean;
  category: "basic" | "lossless" | "master_effect" | "preview";
  upstreamField?: string;
  format?: string;
  spatial?: boolean;
  inBootstrapCatalog: boolean;
  customOverride: boolean;
  note?: string;
};

export type QualityCatalogSourceOverview = {
  id: MusicSourceId;
  name: string;
  shortTag: string;
  enabled: boolean;
  downloadEnabled: boolean;
  queryMode: QualityQueryMode;
  queryEndpoint: string;
  notes: string;
  tiers: QualityCatalogTierOverview[];
};

export type QualityCatalogOverviewResponse = {
  updatedAt: number;
  summary: {
    totalSources: number;
    dynamicSources: number;
    totalTiers: number;
    downloadableTiers: number;
  };
  sources: QualityCatalogSourceOverview[];
};

const SOURCE_META: Record<
  MusicSourceId,
  { name: string; shortTag: string; queryMode: QualityQueryMode; queryEndpoint: string; notes: string }
> = {
  kg: {
    name: "酷狗音乐",
    shortTag: "KG",
    queryMode: "native_dynamic",
    queryEndpoint: "POST https://gateway.kugou.com/v2/get_res_privilege/lite (x-router: media.store.kugou.com)",
    notes: "客户端下载前直连官方接口（请求体带 qualities 12 档枚举）；Server 下载预检已放开静态白名单，按官方返回动态展示。",
  },
  "kg-lite": {
    name: "酷狗概念版",
    shortTag: "KL",
    queryMode: "native_dynamic",
    queryEndpoint: "POST https://gateway.kugou.com/v2/get_res_privilege/lite (appid=3116, clientver=11440)",
    notes: "客户端下载前直连官方接口（与 KG 共用 12 档 qualities 枚举）；播放 4 态权益查询仍走 Server /privilege/lite。",
  },
  wy: {
    name: "网易云音乐",
    shortTag: "WY",
    queryMode: "native_dynamic",
    queryEndpoint: "POST /api/song/music/detail/get (client native)",
    notes: "区分 wy-br（旧码率接口）与 wy-level（音质等级接口）；客户端下载前直连官方接口动态合并（含 vivid 臻音全景声）。",
  },
  qq: {
    name: "QQ 音乐",
    shortTag: "QQ",
    queryMode: "native_dynamic",
    queryEndpoint: "POST music.pf_song_detail_svr.get_song_detail_yqq",
    notes: "客户端下载前直连官方曲目详情解析 size_* / size_new[] 动态识别 17 档可用音质；Server 取链校验 QQ_QUALITY_PRESET_MAP。",
  },
  kw: {
    name: "酷我音乐",
    shortTag: "KW",
    queryMode: "server_catalog",
    queryEndpoint: "Server 下发静态目录 / 音源配置",
    notes: "由 Server bootstrap.musicSources.qualities 控制可选与可下载档位，支持在音源配置中补录。",
  },
  soda: {
    name: "汽水音乐",
    shortTag: "SODA",
    queryMode: "server_catalog",
    queryEndpoint: "Server 下发静态目录 / music-service",
    notes: "preview 为试听片段（不可下载），其余 6 档支持下载。",
  },
  migu: {
    name: "咪咕音乐",
    shortTag: "MIGU",
    queryMode: "server_catalog",
    queryEndpoint: "Server 下发静态目录 / music-service",
    notes: "支持 low 至 master 共 7 档，由 Server 白名单与音源配置控制。",
  },
  qianqian: {
    name: "千千音乐",
    shortTag: "QIANQIAN",
    queryMode: "server_catalog",
    queryEndpoint: "Server 下发静态目录 / music-service",
    notes: "支持 low / standard / high / lossless 4 档。",
  },
  fivesing: {
    name: "5sing 音乐",
    shortTag: "5SING",
    queryMode: "server_catalog",
    queryEndpoint: "Server 下发静态目录 / music-service",
    notes: "支持 standard / higher / high 3 档。",
  },
  bilibili: {
    name: "哔哩哔哩音乐",
    shortTag: "BILI",
    queryMode: "server_catalog",
    queryEndpoint: "Server 下发静态目录 / music-service",
    notes: "支持 low / standard / high 3 档。",
  },
  apple: {
    name: "Apple Music",
    shortTag: "APPLE",
    queryMode: "preview_only",
    queryEndpoint: "Server 下发静态目录（仅试听）",
    notes: "仅支持 preview 试听片段，禁止下载。",
  },
  spotify: {
    name: "Spotify",
    shortTag: "SPOTIFY",
    queryMode: "disabled",
    queryEndpoint: "暂未开放",
    notes: "预留音源，当前无有效音质档位。",
  },
  jamendo: {
    name: "Jamendo",
    shortTag: "JAMENDO",
    queryMode: "server_catalog",
    queryEndpoint: "Server 下发静态目录 / music-service",
    notes: "开放源，默认 standard 1 档。",
  },
  joox: {
    name: "JOOX",
    shortTag: "JOOX",
    queryMode: "server_catalog",
    queryEndpoint: "Server 下发静态目录 / music-service",
    notes: "默认 standard 1 档。",
  },
  cloud: {
    name: "共享云盘",
    shortTag: "CLOUD",
    queryMode: "server_catalog",
    queryEndpoint: "Server 签名直链（原文件）",
    notes: "按上传原始音频文件签发，固定 default 1 档，不区分压缩音质。",
  },
};

const SHORT_LABELS: Record<string, string> = {
  "128": "128",
  "128000": "128",
  "320": "320",
  "320000": "320",
  "999000": "MAX",
  flac: "FLAC",
  high: "HIGH",
  higher: "HIGH",
  standard: "STD",
  low: "LOW",
  exhigh: "EXHIGH",
  lossless: "FLAC",
  hires: "HI-RES",
  jyeffect: "SURROUND",
  sky: "SKY",
  dolby: "DOLBY",
  jymaster: "MASTER",
  vivid: "VIVID",
  viper_atmos: "ATMOS",
  viper_clear: "CLEAR",
  viper_tape: "TAPE",
  viper_hifi: "HIFI",
  multichannel: "MULTI",
  acappella: "VOCAL",
  super: "SUPER",
  preview: "试听",
  default: "默认",
  master: "MASTER",
  dts_x: "DTS:X",
  atmos: "2.0",
  atmos_51: "5.1",
  atmos_71: "7.1",
  nac: "NAC",
  ultra: "640K",
  ogg_320: "320K",
  ogg_192: "192K",
  ogg_96: "96K",
  aac_192: "192K",
  aac_96: "96K",
  aac_48: "48K",
};

const WY_UPSTREAM_FIELD: Record<string, string> = {
  standard: "l",
  higher: "m",
  exhigh: "h",
  lossless: "sq",
  hires: "hr",
  jyeffect: "je",
  sky: "sk",
  dolby: "db",
  jymaster: "jm",
  vivid: "vi",
};

function classifyCategory(value: string, downloadable: boolean): QualityCatalogTierOverview["category"] {
  if (!downloadable || value === "preview") return "preview";
  if (
    ["viper_atmos", "viper_clear", "viper_tape", "viper_hifi", "dolby", "multichannel", "acappella", "super",
      "jyeffect", "sky", "jymaster", "vivid", "master", "dts_x", "atmos", "atmos_51", "atmos_71", "nac", "spatial"]
      .includes(value)
  ) {
    return "master_effect";
  }
  if (["flac", "high", "lossless", "hires", "999000", "ultra"].includes(value)) {
    return "lossless";
  }
  return "basic";
}

function buildSourceTiers(
  sourceId: MusicSourceId,
  configured: readonly MusicQualityTier[],
): QualityCatalogTierOverview[] {
  const configuredMap = new Map(configured.map((t) => [t.key, t]));
  if (sourceId === "qq") {
    const seen = new Set<string>();
    const list: QualityCatalogTierOverview[] = [];
    for (const preset of QQ_QUALITY_PRESETS) {
      const key = `qq:${preset.value}`;
      seen.add(key);
      const cfg = configuredMap.get(key);
      list.push({
        key,
        value: preset.value,
        label: preset.label,
        ...(cfg && cfg.label !== preset.label ? { configuredLabel: cfg.label } : {}),
        shortLabel: SHORT_LABELS[preset.value] ?? preset.value.toUpperCase(),
        rank: cfg?.rank ?? preset.rank,
        downloadable: cfg ? cfg.downloadable : true,
        category: classifyCategory(preset.value, true),
        upstreamField: preset.sizeField,
        format: `${preset.prefix} · ${preset.ext}`,
        spatial: preset.spatial,
        inBootstrapCatalog: Boolean(cfg),
        customOverride: Boolean(cfg && cfg.label !== preset.label),
      });
    }
    for (const cfg of configured) {
      if (seen.has(cfg.key)) continue;
      list.push({
        key: cfg.key,
        value: cfg.value,
        label: cfg.label,
        shortLabel: SHORT_LABELS[cfg.value] ?? cfg.value.toUpperCase().slice(0, 6),
        rank: cfg.rank,
        downloadable: cfg.downloadable,
        category: classifyCategory(cfg.value, cfg.downloadable),
        inBootstrapCatalog: true,
        customOverride: true,
        note: "后台自定义补充档位",
      });
    }
    return list;
  }

  const builtin = MUSIC_QUALITY_CATALOG[sourceId] ?? [];
  const seen = new Set<string>();
  const list: QualityCatalogTierOverview[] = [];
  for (const tier of builtin) {
    seen.add(tier.key);
    const cfg = configuredMap.get(tier.key);
    const upstreamField = sourceId === "wy"
      ? (tier.key.startsWith("wy-br:") ? `br=${tier.value}` : WY_UPSTREAM_FIELD[tier.value])
      : (sourceId === "kg" || sourceId === "kg-lite" ? `qualities["${tier.value}"]` : undefined);
    list.push({
      key: tier.key,
      value: tier.value,
      label: tier.label,
      ...(cfg && cfg.label !== tier.label ? { configuredLabel: cfg.label } : {}),
      shortLabel: SHORT_LABELS[tier.value] ?? tier.value.toUpperCase().slice(0, 6),
      rank: cfg?.rank ?? tier.rank,
      downloadable: cfg ? cfg.downloadable : tier.downloadable,
      category: classifyCategory(tier.value, tier.downloadable),
      ...(upstreamField ? { upstreamField } : {}),
      inBootstrapCatalog: Boolean(cfg),
      customOverride: Boolean(cfg && cfg.label !== tier.label),
    });
  }
  for (const cfg of configured) {
    if (seen.has(cfg.key)) continue;
    list.push({
      key: cfg.key,
      value: cfg.value,
      label: cfg.label,
      shortLabel: SHORT_LABELS[cfg.value] ?? cfg.value.toUpperCase().slice(0, 6),
      rank: cfg.rank,
      downloadable: cfg.downloadable,
      category: classifyCategory(cfg.value, cfg.downloadable),
      inBootstrapCatalog: true,
      customOverride: true,
      note: "后台自定义补充档位",
    });
  }
  return list;
}

export async function getAdminQualityCatalogOverview(): Promise<QualityCatalogOverviewResponse> {
  const { bootstrap } = await readAppConfig();
  const sourcesCfg = bootstrap.musicSources;

  const sources: QualityCatalogSourceOverview[] = MUSIC_SOURCE_IDS.map((id) => {
    const meta = SOURCE_META[id];
    const sourceRuntime = sourcesCfg?.sources?.[id];
    const configuredTiers = sourcesCfg?.qualities?.[id] ?? MUSIC_QUALITY_CATALOG[id] ?? [];
    const tiers = buildSourceTiers(id, configuredTiers);
    const enabled = sourceRuntime ? sourceRuntime.enabled : (id !== "spotify" && id !== "kg-lite");
    const downloadEnabled = sourceRuntime
      ? sourceRuntime.capabilities.includes("download")
      : (id !== "apple" && id !== "spotify");

    return {
      id,
      name: meta.name,
      shortTag: meta.shortTag,
      enabled,
      downloadEnabled,
      queryMode: meta.queryMode,
      queryEndpoint: meta.queryEndpoint,
      notes: meta.notes,
      tiers,
    };
  });

  const allTiers = sources.flatMap((s) => s.tiers);
  return {
    updatedAt: Date.now(),
    summary: {
      totalSources: sources.length,
      dynamicSources: sources.filter((s) => s.queryMode === "native_dynamic").length,
      totalTiers: allTiers.length,
      downloadableTiers: allTiers.filter((t) => t.downloadable).length,
    },
    sources,
  };
}
