import type { MusicSourceId } from "./musicSources";

export type MusicQualityTier = {
  key: string;
  value: string;
  label: string;
  rank: number;
  downloadable: boolean;
};

function tier(key: string, label: string, rank: number, downloadable = true): MusicQualityTier {
  return { key, value: key.slice(key.indexOf(":") + 1), label, rank, downloadable };
}

// key 保持与 PM 已存的播放选档和下载任务一致。WY 的前缀区分 br 和 level 接口。
export const MUSIC_QUALITY_CATALOG: Record<MusicSourceId | "cloud", readonly MusicQualityTier[]> = {
  kg: [
    tier("kg:128", "标准", 0), tier("kg:320", "高品质", 1),
    tier("kg:flac", "FLAC 无损", 2), tier("kg:high", "无损", 3),
    tier("kg:viper_atmos", "蝰蛇全景声", 4), tier("kg:viper_clear", "蝰蛇超清音质", 5),
  ],
  wy: [
    tier("wy-br:128000", "标准（128 kbps）", 0), tier("wy-br:320000", "高品质（320 kbps）", 2),
    tier("wy-br:999000", "最高码率", 3),
    tier("wy-level:standard", "标准", 0), tier("wy-level:higher", "较高", 1),
    tier("wy-level:exhigh", "极高", 2), tier("wy-level:lossless", "无损", 3),
    tier("wy-level:hires", "Hi-Res", 4), tier("wy-level:jyeffect", "高清环绕声", 5),
    tier("wy-level:sky", "沉浸环绕声", 6), tier("wy-level:dolby", "杜比全景声", 7),
    tier("wy-level:jymaster", "超清母带", 8),
  ],
  kw: [
    tier("kw:standard", "标准", 0), tier("kw:exhigh", "极高", 1),
    tier("kw:lossless", "无损", 2),
  ],
  qq: [tier("qq:standard", "标准", 0)],
  soda: [
    tier("soda:hires", "Hi-Res 无损", 6), tier("soda:lossless", "无损", 5),
    tier("soda:spatial", "空间音频", 4), tier("soda:high", "高品质", 3),
    tier("soda:higher", "较高品质", 2), tier("soda:standard", "标准", 1),
    tier("soda:preview", "试听片段", 0, false),
  ],
  migu: [
    tier("migu:master", "32 bit 母带", 6), tier("migu:spatial", "空间音频", 5),
    tier("migu:hires", "Hi-Res 无损", 4), tier("migu:lossless", "无损", 3),
    tier("migu:high", "高品质", 2), tier("migu:standard", "标准", 1), tier("migu:low", "低品质", 0),
  ],
  qianqian: [
    tier("qianqian:lossless", "无损", 3), tier("qianqian:high", "高品质", 2),
    tier("qianqian:standard", "标准", 1), tier("qianqian:low", "低品质", 0),
  ],
  fivesing: [tier("fivesing:high", "高品质", 2), tier("fivesing:higher", "较高品质", 1), tier("fivesing:standard", "标准", 0)],
  bilibili: [tier("bilibili:high", "高品质", 2), tier("bilibili:standard", "标准", 1), tier("bilibili:low", "低品质", 0)],
  apple: [tier("apple:preview", "试听片段", 0, false)],
  spotify: [],
  cloud: [tier("cloud:default", "默认", 0)],
};
