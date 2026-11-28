import type { Song } from "@/types/song";
import { batchSongKey } from "@/composables/useBatchSelection";
import { getVisibleQualityOptions, type QualityAccessLevel } from "@/musicQuality/musicQualityPolicy";
import type { BootstrapConfigLike } from "@/musicQuality/musicSourceRuntime";
import { canMusicSource } from "@/musicQuality/musicSourceRuntime";
import { isQualitySource, type QualitySource } from "@/utils/musicQuality";

export function planBatchDownloads(
  songs: readonly Song[],
  options: {
    bootstrap?: BootstrapConfigLike | null;
    localMode?: boolean;
    access?: QualityAccessLevel;
  } = {},
) {
  const groups = new Map<QualitySource, Song[]>();
  const keys = new Set<string>();
  const access = options.access ?? "vip";
  let skipped = 0;
  for (const song of songs) {
    const key = batchSongKey(song);
    if (
      !isQualitySource(song.source)
      || !canMusicSource(song.source, "download", options.bootstrap, options.localMode)
      || getVisibleQualityOptions(song.source, access, options.bootstrap, true).length === 0
      || song.playable === false
      || keys.has(key)
    ) {
      skipped++;
      continue;
    }
    keys.add(key);
    const group = groups.get(song.source) ?? [];
    group.push(song);
    groups.set(song.source, group);
  }
  return { groups, skipped, count: keys.size, total: songs.length };
}
