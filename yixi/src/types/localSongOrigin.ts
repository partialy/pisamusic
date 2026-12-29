import type { Song } from "./song";

/** 独立的在线操作快照，不包含本机引用或临时取链。 */
export type LocalSongOrigin = {
  song: Song;
  localFormat?: string;
  downloadedQualityKeys: string[];
  completedRequestKeys: string[];
};
