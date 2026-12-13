export type MusicSourceMeta = {
  code: string;
  name: string;
  color: string;
};

export const MUSIC_SOURCE_META: Record<string, MusicSourceMeta> = {
  kg: { code: "KG", name: "酷狗音乐", color: "blue" },
  "kg-lite": { code: "KL", name: "酷狗概念版", color: "geekblue" },
  wy: { code: "WY", name: "网易云音乐", color: "red" },
  kw: { code: "KW", name: "酷我音乐", color: "gold" },
  qq: { code: "QQ", name: "QQ 音乐", color: "green" },
  migu: { code: "MG", name: "咪咕音乐", color: "magenta" },
  fivesing: { code: "5SING", name: "5sing", color: "cyan" },
  qianqian: { code: "QQIAN", name: "千千音乐", color: "volcano" },
  soda: { code: "SODA", name: "汽水音乐", color: "lime" },
  bilibili: { code: "BILI", name: "哔哩哔哩", color: "pink" },
  apple: { code: "APPLE", name: "Apple Music", color: "purple" },
  spotify: { code: "SPOTIFY", name: "Spotify", color: "green" },
  cloud: { code: "CLOUD", name: "网盘音乐", color: "default" },
};

export const FALLBACK_SOURCE_COLORS: Record<"kg" | "kg-lite" | "wy" | "kw" | "qq", string> = {
  kg: MUSIC_SOURCE_META.kg.color,
  "kg-lite": MUSIC_SOURCE_META["kg-lite"].color,
  wy: MUSIC_SOURCE_META.wy.color,
  kw: MUSIC_SOURCE_META.kw.color,
  qq: MUSIC_SOURCE_META.qq.color,
};

export function musicSourceColor(source?: string | null): string {
  if (!source) return "default";
  return MUSIC_SOURCE_META[source.toLowerCase()]?.color ?? "default";
}

export function musicSourceCode(source?: string | null): string {
  if (!source) return "—";
  return MUSIC_SOURCE_META[source.toLowerCase()]?.code ?? source.toUpperCase();
}

export function musicSourceName(source?: string | null): string {
  if (!source) return "—";
  return MUSIC_SOURCE_META[source.toLowerCase()]?.name ?? source;
}

/** 标准完整名称，如「酷狗音乐（KG）」 */
export function musicSourceFullLabel(source?: string | null): string {
  if (!source) return "—";
  const meta = MUSIC_SOURCE_META[source.toLowerCase()];
  if (!meta) return source;
  return `${meta.name}（${meta.code}）`;
}
