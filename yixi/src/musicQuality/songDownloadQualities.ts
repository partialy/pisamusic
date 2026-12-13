import type { Song } from "../types/song";
import type { DynamicDownloadSource, SongDownloadQualityEntry } from "../types/songDownloadQualities";
import { parseDynamicQualityOption, type QualityAccessOption } from "./musicQualityPolicy";

const QQ_BUILTIN_LABELS: Record<string, string> = {
  aac_48: "AAC 48K",
  aac_96: "AAC 96K",
  ogg_96: "OGG 96K",
  standard: "标准",
  aac_192: "AAC 192K",
  ogg_192: "OGG 192K",
  high: "MP3 320K",
  ogg_320: "OGG 320K",
  ultra: "OGG 640K",
  lossless: "SQ 无损",
  master: "臻品母带",
  dts_x: "DTS:X",
  atmos: "臻品音质 2.0",
  atmos_51: "臻品全景声 5.1",
  atmos_71: "臻品全景声 7.1",
  dolby: "杜比全景声",
  nac: "AI Codec",
};

export function supportsDynamicDownloadQuality(source: string): source is DynamicDownloadSource {
  return ["kg", "kg-lite", "wy", "qq"].includes(source);
}

export function indexAvailableQualities(source: DynamicDownloadSource, entries: SongDownloadQualityEntry[]) {
  const map = new Map<string, SongDownloadQualityEntry>();
  for (const q of entries) {
    if (q.exists !== true || typeof q.quality !== "string") continue;
    map.set((source === "wy" ? "wy-level" : source) + ":" + q.quality, q);
    if (source === "wy") {
      const br = ({ standard: 128000, higher: 192000, exhigh: 320000, lossless: 999000 } as Record<string, number>)[q.quality];
      if (br) map.set("wy-br:" + br, q);
    }
  }
  return map;
}

export async function queryDownloadQualityOptions(songs: Song[], base: QualityAccessOption[], isCurrent: () => boolean = () => true): Promise<QualityAccessOption[]> {
  const source = songs[0]?.source;
  if (!source || !supportsDynamicDownloadQuality(source)) return base;
  const available: Map<string, SongDownloadQualityEntry>[] = [];
  const api = (globalThis as { window?: { electronAPI?: { getDownloadSongQualities: (p: any) => Promise<any> } } }).window?.electronAPI;
  if (!api) throw new Error("音质查询接口不可用");
  for (let i = 0; i < songs.length; i += 4) {
    if (!isCurrent()) throw new Error("音质查询已取消");
    available.push(...await Promise.all(songs.slice(i, i + 4).map(async song => {
      if (song.source !== source) throw new Error("音源不一致");
      const extra = song.musicServiceExtra ?? {};
      const id = source === "qq" ? extra.songmid || song.urlParam || song.id : song.urlParam || song.id;
      const result = await api.getDownloadSongQualities({
        source, id, albumId: extra.album_id, albumAudioId: extra.album_audio_id,
      });
      return indexAvailableQualities(source, result.qualities);
    })));
  }
  const mergedBase: QualityAccessOption[] = [...base];
  const seenKeys = new Set(mergedBase.map(o => o.key));
  for (const map of available) {
    for (const [key, entry] of map) {
      if (seenKeys.has(key)) continue;
      seenKeys.add(key);
      const val = entry.quality;
      const label = source === "qq" ? (QQ_BUILTIN_LABELS[val] ?? val)
        : (source === "wy" && val === "vivid" ? "臻音全景声" : val);
      const parsed = parseDynamicQualityOption(key, { label });
      if (!parsed) continue;
      mergedBase.push({
        ...parsed,
        enabled: true,
        loginRequired: false,
        unlockRequired: false,
      });
    }
  }
  return mergedBase.flatMap(option => {
    const matches = available.map(map => map.get(option.key)).filter((q): q is SongDownloadQualityEntry => !!q);
    if (!matches.length) return [];
    const size = matches[0].size;
    const suffix = songs.length > 1 ? "（" + matches.length + "/" + songs.length + " 首）" :
      typeof size === "number" && size > 0 ? " · " + (size / 1048576).toFixed(1) + " MB" : "";
    return [{ ...option, label: option.label + suffix }];
  });
}
