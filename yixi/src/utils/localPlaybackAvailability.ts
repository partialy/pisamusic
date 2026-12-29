import { shallowRef } from "vue";
import type { Song } from "@/types/song";
import { onDownloadChanged } from "@/utils/api/downloadAPI";
import electronAPI from "@/utils/electron";
import { onLibraryIdentityChanged } from "@/utils/libraryIdentity";

const available = shallowRef(new Set<string>());
let refreshRunning = false;
let refreshPending = false;
let revision = 0;

export function hasLocalPlayback(song: Pick<Song, "source" | "id">): boolean {
  const rawSource = song.source.trim().toLowerCase();
  const source = rawSource === "kgl" ? "kg-lite" : rawSource;
  const id = source === "kg" || source === "kg-lite" ? song.id.trim().toLowerCase() : song.id.trim();
  return available.value.has(`${source}:${id}`);
}

export async function refreshLocalPlaybackAvailability(): Promise<void> {
  refreshPending = true;
  if (refreshRunning) return;
  refreshRunning = true;
  try {
    do {
      refreshPending = false;
      const capturedRevision = revision;
      const keys = await electronAPI.listLocalPlaybackKeys().catch(() => []);
      if (capturedRevision === revision) available.value = new Set(keys);
    } while (refreshPending);
  } finally {
    refreshRunning = false;
  }
}

export function observeLocalPlaybackAvailability(): () => void {
  const refresh = () => void refreshLocalPlaybackAvailability();
  const stopDownload = onDownloadChanged(event => {
    if (event.kind !== "tasks") refresh();
  });
  const stopScan = electronAPI.onLocalLibraryScanFinished(refresh);
  const stopIdentity = onLibraryIdentityChanged(() => {
    revision++;
    available.value = new Set();
    refresh();
  });
  window.addEventListener("focus", refresh);
  refresh();
  return () => {
    revision++;
    refreshPending = false;
    stopDownload();
    stopScan();
    stopIdentity();
    window.removeEventListener("focus", refresh);
  };
}
