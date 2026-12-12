import type { Song } from "../types/song";
import type { DynamicDownloadSource, SongDownloadQualityEntry } from "../types/songDownloadQualities";
import type { QualityAccessOption } from "./musicQualityPolicy";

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
  for (let i = 0; i < songs.length; i += 4) {
    if (!isCurrent()) throw new Error("音质查询已取消");
    available.push(...await Promise.all(songs.slice(i, i + 4).map(async song => {
      if (song.source !== source) throw new Error("音源不一致");
      const extra = song.musicServiceExtra ?? {};
      const id = source === "qq" ? extra.songmid || song.urlParam || song.id : song.urlParam || song.id;
      const result = await window.electronAPI.getDownloadSongQualities({
        source, id, albumId: extra.album_id, albumAudioId: extra.album_audio_id,
      });
      return indexAvailableQualities(source, result.qualities);
    })));
  }
  return base.flatMap(option => {
    const matches = available.map(map => map.get(option.key)).filter((q): q is SongDownloadQualityEntry => !!q);
    if (!matches.length) return [];
    const size = matches[0].size;
    const suffix = songs.length > 1 ? "（" + matches.length + "/" + songs.length + " 首）" :
      typeof size === "number" && size > 0 ? " · " + (size / 1048576).toFixed(1) + " MB" : "";
    return [{ ...option, label: option.label + suffix }];
  });
}
