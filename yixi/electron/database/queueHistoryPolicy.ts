import type { QueueSnapshot, TrackSnapshot } from "./types";

export const QUEUE_HISTORY_LIMIT = 100;
export type QueueHistoryInput = Pick<QueueSnapshot, "currentIndex" | "queue"> & {
  currentSong?: Pick<TrackSnapshot, "source" | "id">;
  positionSeconds?: number;
  playNextQueue?: TrackSnapshot[];
};
export type QueueHistoryEntry = QueueSnapshot & Omit<QueueHistoryInput, "currentIndex" | "queue"> & { id: string };
export function normalizeHistoryPosition(value: unknown): number {
  return typeof value === "number" && Number.isFinite(value) ? Math.max(0, value) : 0;
}
export function mergeQueueHistory(entries: QueueHistoryEntry[], entry: QueueHistoryEntry): QueueHistoryEntry[] {
  return [entry, ...entries.filter(item => item.id !== entry.id)].slice(0, QUEUE_HISTORY_LIMIT);
}
