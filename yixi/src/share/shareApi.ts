import type { CommonPlaylist, Song } from "@/types/song";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import {
  toPlaylistSharePayload,
  toSongSharePayload,
  type PublicShareRecord,
  type ShareCreateResult,
} from "./shareModels";

export async function createSongShare(song: Song): Promise<ShareCreateResult> {
  if (!useRuntimeConfigStore().canShareSong(song.source, song.id)) throw new Error("\u5f53\u524d\u97f3\u6e90\u4e0d\u652f\u6301\u6b4c\u66f2\u5206\u4eab");
  return window.electronAPI.createShare({
    type: "song",
    rawJson: toSongSharePayload(song),
  }) as Promise<ShareCreateResult>;
}

export async function createPlaylistShare(playlist: CommonPlaylist): Promise<ShareCreateResult> {
  return window.electronAPI.createShare({
    type: "playlist",
    rawJson: toPlaylistSharePayload(playlist),
  }) as Promise<ShareCreateResult>;
}

export async function getPublicShare(uuid: string): Promise<PublicShareRecord> {
  return window.electronAPI.getPublicShare(uuid) as Promise<PublicShareRecord>;
}
