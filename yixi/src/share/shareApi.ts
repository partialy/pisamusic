import type { CommonPlaylist, Song } from "@/types/song";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import electronAPI from "@/utils/electron";
import {
  toPlaylistSharePayload,
  toSongSharePayload,
  type PublicShareRecord,
  type ShareCreateResult,
} from "./shareModels";

export async function createSongShare(song: Song): Promise<ShareCreateResult> {
  if (!useRuntimeConfigStore().canShareSong(song.source, song.id)) throw new Error("当前音源不支持歌曲分享");
  return electronAPI.createShare({
    type: "song",
    rawJson: toSongSharePayload({ ...song, name: song.name || "\u672a\u77e5\u6b4c\u66f2", singer: song.singer || "\u672a\u77e5\u6b4c\u624b" }),
  }) as Promise<ShareCreateResult>;
}

export async function createPlaylistShare(playlist: CommonPlaylist): Promise<ShareCreateResult> {
  return electronAPI.createShare({
    type: "playlist",
    rawJson: toPlaylistSharePayload(playlist),
  }) as Promise<ShareCreateResult>;
}

export async function getPublicShare(uuid: string): Promise<PublicShareRecord> {
  return electronAPI.getPublicShare(uuid) as Promise<PublicShareRecord>;
}
