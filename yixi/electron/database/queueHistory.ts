import { createHash } from "node:crypto";
import { getAppDatabase } from "./index";
import { captureAccountLibrary } from "../account/accountLibraryContext";
import { normalizeTrackSnapshot } from "./normalizers";
import type { TrackSnapshot } from "./types";
import { isPersonalCloudSongId } from "../../src/types/personalCloud";
import { mergeQueueHistory, normalizeHistoryPosition, type QueueHistoryEntry, type QueueHistoryInput } from "./queueHistoryPolicy";

export type { QueueHistoryEntry, QueueHistoryInput } from "./queueHistoryPolicy";
function key() {
  const { scope } = captureAccountLibrary();
  return "main:queue-history:" + createHash("sha256").update(JSON.stringify(scope)).digest("hex");
}
export function listQueueHistory() {
  return getAppDatabase().getSetting<QueueHistoryEntry[]>(key())?.value ?? [];
}
export function clearQueueHistory() { return getAppDatabase().deleteSetting(key()); }
export function deleteQueueHistory(id: string) {
  const entries = listQueueHistory();
  const next = entries.filter(entry => entry.id !== id);
  if (next.length === entries.length) return false;
  getAppDatabase().setSetting(key(), next);
  return true;
}
export function recordQueueHistory(snapshot: QueueHistoryInput) {
  if (!Array.isArray(snapshot.queue) || !snapshot.queue.length ||
      snapshot.queue.some(s => isPersonalCloudSongId(s.id)) ||
      snapshot.playNextQueue?.some(s => isPersonalCloudSongId(s.id)) ||
      (snapshot.currentSong && isPersonalCloudSongId(snapshot.currentSong.id))) return;
  const queue = snapshot.queue.slice(0, 2000).map(normalizeTrackSnapshot);
  const currentIndex = Math.max(0, Math.min(queue.length - 1, Number.isSafeInteger(snapshot.currentIndex) ? snapshot.currentIndex : 0));
  const currentSong = snapshot.currentSong ?? queue[currentIndex];
  if (!currentSong) return;
  const index = queue.findIndex(s => s.source === currentSong.source && s.id === currentSong.id);
  if (index < 0) return;
  const keyOf = (song: Pick<TrackSnapshot, "source" | "id">) => JSON.stringify([song.source, song.id]);
  const byKey = new Map(queue.map(song => [keyOf(song), song]));
  const playNextQueue = [...new Set((snapshot.playNextQueue ?? []).map(keyOf))]
    .map(key => byKey.get(key)).filter((song): song is TrackSnapshot => Boolean(song));
  const id = createHash("sha256").update(JSON.stringify(queue.map(s => [s.source, s.id]))).digest("hex");
  const entry: QueueHistoryEntry = {
    id, queue, currentIndex: index, currentSong: { source: currentSong.source, id: currentSong.id },
    positionSeconds: normalizeHistoryPosition(snapshot.positionSeconds),
    playNextQueue, updatedAt: new Date().toISOString(),
  };
  getAppDatabase().setSetting(key(), mergeQueueHistory(listQueueHistory(), entry));
}
export function updateQueueHistoryPosition(song: Pick<TrackSnapshot, "source" | "id">, positionSeconds: number) {
  const entries = listQueueHistory();
  const entry = entries[0];
  if (!entry || !song) return;
  const current = entry.currentSong ?? entry.queue[entry.currentIndex];
  if (current?.source !== song.source || current.id !== song.id) return;
  const position = normalizeHistoryPosition(positionSeconds);
  if (entry.positionSeconds === position) return;
  getAppDatabase().setSetting(key(), [{ ...entry, positionSeconds: position }, ...entries.slice(1)]);
}
