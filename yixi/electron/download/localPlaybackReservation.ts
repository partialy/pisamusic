import { randomUUID } from "node:crypto";
import { acquireFileLock, type FileIdentity } from "./downloadFileLocks";
import type { TrackSnapshot } from "../database/types";

type Reservation = { key: string; token: string; lease: Awaited<ReturnType<typeof acquireFileLock>>; timer?: ReturnType<typeof setTimeout>; onFailure?: () => void };
const pending = new Map<string, Reservation>();
let current: Reservation | undefined;
const songKey = (song: Pick<TrackSnapshot, "id" | "source">) => `${song.source}:${song.id}`;
function tokenOf(song: Partial<TrackSnapshot> | null) {
  try {
    const url = new URL(String(song?.url || ""));
    return url.protocol === "file:" ? url.searchParams.get("pisaPlayback") || "" : "";
  } catch { return ""; }
}

/** Main 从可信索引解析文件后，持共享锁复核，并保留曲目的逻辑身份。 */
export async function reserveLocalPlayback(
  song: Pick<TrackSnapshot, "id" | "source">,
  filePath: string,
  validate?: (file: FileIdentity) => Promise<boolean | { onFailure: () => void }>,
) {
  const key = songKey(song);
  const lease = await acquireFileLock(filePath, `playback:${randomUUID()}`, "shared");
  let onFailure: (() => void) | undefined;
  try {
    const validation = validate ? await validate(lease.file) : true;
    if (!validation) throw new Error("本地音频已变化或不可读");
    if (typeof validation === "object") onFailure = validation.onFailure;
  } catch (error) {
    lease.release();
    throw error;
  }
  const token = randomUUID();
  const reservation: Reservation = { key, token, lease, onFailure };
  pending.set(token, reservation);
  reservation.timer = setTimeout(() => {
    if (pending.get(token) === reservation) { pending.delete(token); lease.release(); }
  }, 60_000);
  return token;
}

/** 当前曲目发布才交接；暂停事件不释放，renderer 的任意 filePath 不构成占用。 */
export function publishPlaybackSong(song: TrackSnapshot | null) {
  const key = song ? songKey(song) : "";
  const token = tokenOf(song);
  const next = pending.get(token);
  if (next && next.key === key) {
    pending.delete(token); clearTimeout(next.timer);
    current?.lease.release(); current = next;
  } else if (current && (current.key !== key || current.token !== token)) { current.lease.release(); current = undefined; }
  // 其他未返回的 prepare 留到显式取消或超时，不能把异步读取空窗暴露给删除。
}
export function commitLocalPlayback(song: TrackSnapshot) {
  if (!song) return;
  const reservation = pending.get(tokenOf(song));
  if (!reservation || reservation.key !== songKey(song)) throw new Error("本地播放预留已失效，请重新播放");
  clearTimeout(reservation.timer);
}
export function reportLocalPlaybackFailure(song: TrackSnapshot) {
  if (!song) return;
  const token = tokenOf(song);
  const reservation = current?.token === token ? current : pending.get(token);
  if (reservation?.key === songKey(song)) reservation.onFailure?.();
}
export function releasePlaybackSong(song: Pick<TrackSnapshot, "id" | "source"> & { url?: string } | null) {
  if (!song || typeof song.id !== "string") return;
  const key = songKey(song);
  const token = tokenOf(song);
  const reservation = pending.get(token);
  if (reservation?.key === key) { clearTimeout(reservation.timer); reservation.lease.release(); pending.delete(token); }
  if (current?.key === key && current.token === token) { current.lease.release(); current = undefined; }
}
export function clearLocalPlaybackReservations() {
  current?.lease.release(); current = undefined;
  for (const reservation of pending.values()) { clearTimeout(reservation.timer); reservation.lease.release(); }
  pending.clear();
}
