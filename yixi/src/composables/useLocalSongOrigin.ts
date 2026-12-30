import { onScopeDispose, shallowRef, watch, type Ref } from "vue";
import { useRuntimeConfigStore } from "@/store/runtimeConfig";
import type { LocalSongOrigin } from "@/types/localSongOrigin";
import type { Song } from "@/types/song";
import { onDownloadChanged } from "@/utils/api/downloadAPI";
import { captureLibraryRevision, isCurrentLibraryRevision, onLibraryIdentityChanged } from "@/utils/libraryIdentity";
import electronAPI, { isElectron } from "@/utils/electron";

export type LocalSongDownload = {
  localSong: Song;
  origin: LocalSongOrigin;
  isCurrent?: () => boolean;
};

export async function resolveLocalSongOrigin(song: Song): Promise<LocalSongOrigin | null> {
  const runtime = useRuntimeConfigStore();
  if (song.source !== "local" || song.playable === false || runtime.localMode || !isElectron()) return null;
  const revision = await captureLibraryRevision();
  const original = await electronAPI.resolveLocalSongOrigin(song.id);
  return isCurrentLibraryRevision(revision) && !runtime.localMode ? original : null;
}

export async function refreshLocalSongOrigin(
  song: Song,
  expected: LocalSongOrigin,
  isCurrent: () => boolean = () => true,
): Promise<LocalSongOrigin | null> {
  if (!isCurrent()) return null;
  const original = await resolveLocalSongOrigin(song).catch(() => null);
  if (!isCurrent()) return null;
  if (original?.song.source === expected.song.source && original?.song.id === expected.song.id) return original;
  window.$message?.warning("原曲信息已变化或不可用，请重新打开操作菜单");
  return null;
}

export function useLocalSongOrigin(song: Readonly<Ref<Song | null | undefined>>) {
  const runtime = useRuntimeConfigStore();
  const origin = shallowRef<LocalSongOrigin | null>(null);
  let generation = 0;

  function update() {
    const request = ++generation;
    const target = song.value;
    origin.value = null;
    if (target?.source !== "local") return;
    void resolveLocalSongOrigin(target).then(result => {
      if (request === generation) origin.value = result;
    }).catch(() => {});
  }

  watch(
    [() => song.value?.source, () => song.value?.id, () => song.value?.playable, () => runtime.localMode],
    update,
    { immediate: true, flush: "sync" },
  );
  const stopIdentity = onLibraryIdentityChanged(update);
  const stopDownload = onDownloadChanged(event => {
    if (event.kind !== "tasks") update();
  });
  const stopScan = electronAPI.onLocalLibraryScanFinished?.(update);
  onScopeDispose(() => {
    generation++;
    stopIdentity();
    stopDownload();
    stopScan?.();
  });
  return origin;
}
