import { createHash } from "node:crypto";
import type { DbTransaction } from "../db/core/types";
import * as store from "../db/syncStore";
import { playlistId, SyncValidationError } from "./syncPayloadPolicy";
import { syncKey } from "./syncChangePlanner";

export const SORT = "library_sort";
export const PART = "library_sort_part";
const modes = new Set(["default", "manual", "title_asc", "title_desc", "artist_asc", "artist_desc"]);
const uuid = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
const local = new RegExp("^local:" + uuid + ":" + uuid + "$", "i");
const maxParts = 100;
const maxBytes = 1536 * 1024;

function checkKeys(scope: string, keys: unknown, limit: number): asserts keys is string[] {
  if (!Array.isArray(keys) || keys.length > limit || new Set(keys).size !== keys.length
      || Buffer.byteLength(JSON.stringify(keys)) > maxBytes)
    throw new SyncValidationError("排序列表重复、格式错误或过长");
  for (const key of keys) {
    if (typeof key !== "string" || key.length > 256 || !/^[a-z0-9_-]+:[^\\/?#\s\x00-\x1f\x7f]+$/.test(key)
        || (key.startsWith("local:") && (scope === "favorites" || !local.test(key))))
      throw new SyncValidationError("排序歌曲标识无效");
  }
}

export function validateSort(change: store.SyncChangeInput) {
  const scope = change.itemKey;
  if (scope !== "favorites" && !/^local:[^\\/?#|\s\x00-\x1f\x7f]+$/.test(scope))
    throw new SyncValidationError("排序范围无效");
  const p = change.payload as Record<string, unknown>;
  if (change.itemType === PART) {
    if (change.action !== "upsert" || typeof p.index !== "number" || !Number.isInteger(p.index)
        || p.index < 0 || p.index >= maxParts || Object.keys(p).length !== 2)
      throw new SyncValidationError("排序分块格式无效");
    checkKeys(scope, p.orderedKeys, 1000);
    if (!p.orderedKeys.length) throw new SyncValidationError("排序分块为空");
    return;
  }
  if (change.action === "delete") return;
  if (typeof p.mode !== "string" || !modes.has(p.mode)
      || Object.keys(p).some(k => !["mode", "orderedKeys", "partCount"].includes(k)))
    throw new SyncValidationError("排序模式或字段无效");
  if (p.partCount !== undefined && (p.orderedKeys !== undefined || typeof p.partCount !== "number"
      || !Number.isInteger(p.partCount) || p.partCount < 1 || p.partCount > maxParts))
    throw new SyncValidationError("排序分块数量无效");
  if (p.orderedKeys !== undefined) checkKeys(scope, p.orderedKeys, 100000);
}

function uploadKey(auth: store.SyncAuth, c: store.SyncChangeInput) {
  return createHash("sha256").update(JSON.stringify([auth.deviceId, c.itemKey, c.opId])).digest("hex");
}

// 暂存行不进入日志或快照，不分配同步版本。重试可覆盖同一块，跨服务节点也能接续。
export async function stageSortPart(tx: DbTransaction, auth: store.SyncAuth, c: store.SyncChangeInput) {
  const p = c.payload as { index: number };
  const itemKey = uploadKey(auth, c) + ":" + p.index;
  const now = Date.now();
  const bytes = await store.pendingSortBytes(tx, auth.userId, itemKey, now);
  if (bytes + Buffer.byteLength(JSON.stringify(p)) > 8 * 1024 * 1024)
    throw new SyncValidationError("待提交排序数据过多，请稍后重试");
  await store.insertItems(tx, auth, [{
    ...c, itemKey, version: 0, serverUpdatedAt: now, clientUpdatedAt: c.clientUpdatedAt ?? "",
    deviceId: auth.deviceId, payload: p,
  }]);
}

export async function assembleSort(tx: DbTransaction, auth: store.SyncAuth, c: store.SyncChangeInput) {
  const p = c.payload as { partCount?: number; mode: string };
  if (c.itemType !== SORT || !p.partCount) return;
  const prefix = uploadKey(auth, c) + ":";
  const parts = await store.findItems(tx, auth.userId, Array.from({ length: p.partCount },
    (_, index) => ({ itemType: PART, itemKey: prefix + index })));
  if (parts.length !== p.partCount) throw new SyncValidationError("排序分块不完整，请重新上传");
  const orderedKeys = parts.map(row => JSON.parse(row.payload_json) as {index: number; orderedKeys: string[]})
    .sort((a, b) => a.index - b.index).flatMap(part => part.orderedKeys);
  checkKeys(c.itemKey, orderedKeys, 100000);
  c.payload = { mode: p.mode, orderedKeys };
  await store.removeSortParts(tx, auth.userId, prefix);
}

export function removedSongScope(c: store.SyncChangeInput) {
  if (c.action !== "delete") return null;
  if (c.itemType === "favorite_song") return "favorites";
  const id = c.itemType === "playlist_track" && playlistId(c.itemKey);
  return id ? "local:" + id : null;
}

// 只处理冲突裁决后真正生效的删除。保留排序操作原时钟，避免删歌覆盖并发拖动。
export function pruneRemovedSongs(plan: ReturnType<typeof import("./syncChangePlanner").planSyncChanges>) {
  const removed = new Map<string, Set<string>>();
  for (const change of plan.latest.values()) {
    const scope = removedSongScope(change);
    if (!scope) continue;
    const keys = removed.get(scope) ?? new Set<string>();
    keys.add(scope === "favorites" ? change.itemKey : change.itemKey.slice(change.itemKey.indexOf("|") + 1));
    removed.set(scope, keys);
  }
  for (const [itemKey, keys] of removed) {
    const identity = { itemType: SORT, itemKey };
    const id = syncKey(identity);
    const pending = plan.latest.get(id);
    const old = plan.existing.get(id);
    if (pending?.action === "delete" || (!pending && (!old || Number(old.deleted)))) continue;
    const payload = (pending?.payload ?? JSON.parse(old!.payload_json)) as {mode: string; orderedKeys?: string[]};
    if (!payload.orderedKeys?.length) continue;
    const orderedKeys = payload.orderedKeys.filter(key => !keys.has(key));
    if (orderedKeys.length === payload.orderedKeys.length) continue;
    if (!pending) plan.derived.add(id);
    plan.latest.set(id, {
      ...identity, action: "upsert", payload: { mode: payload.mode, orderedKeys },
      opId: pending?.opId ?? "prune:" + createHash("sha256").update(JSON.stringify([itemKey, old!.server_version])).digest("hex"),
      clientUpdatedAt: pending?.clientUpdatedAt ?? old?.client_updated_at,
    });
  }
}
