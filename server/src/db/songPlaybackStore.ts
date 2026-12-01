import { randomUUID } from "node:crypto";
import { getAppDb } from "./appDb";
import type { DbClient, DbTransaction } from "./core/types";
import type { DeviceMessageIdentity } from "../middleware/deviceMessageToken";

type Device = Pick<DeviceMessageIdentity, "kind" | "deviceId">;
export type PlaybackReservation = { requestId: string; device: Device };
const LEASE_MS = 120_000;
export class SongPlaybackStore {
  constructor(private readonly db: DbClient = getAppDb()) {}
  private async lock(tx: DbTransaction, device: Device, now: number) {
    const args = [device.kind, device.deviceId, now, now];
    await tx.execute(tx.dialect === "mysql"
      ? "INSERT INTO song_playback_usage(device_kind,device_id,used_count,created_at,updated_at) VALUES(?,?,0,?,?) ON DUPLICATE KEY UPDATE device_id=device_id"
      : "INSERT OR IGNORE INTO song_playback_usage(device_kind,device_id,used_count,created_at,updated_at) VALUES(?,?,0,?,?)", args);
    const row = await tx.queryOne<{ used_count: number }>("SELECT used_count FROM song_playback_usage WHERE device_kind=? AND device_id=?" + (tx.dialect === "mysql" ? " FOR UPDATE" : ""), [device.kind, device.deviceId]);
    if (!row) throw new Error("游客播放配额记录不存在");
    return Number(row.used_count);
  }
  async reserve(device: Device, limit: number) {
    return this.db.transaction(async tx => {
      const now = Date.now();
      const used = await this.lock(tx, device, now);
      await tx.execute("DELETE FROM song_playback_reservations WHERE device_kind=? AND device_id=? AND expires_at<=?", [device.kind, device.deviceId, now]);
      const row = await tx.queryOne<{ count: number }>("SELECT COUNT(*) AS count FROM song_playback_reservations WHERE device_kind=? AND device_id=?", [device.kind, device.deviceId]);
      const reserved = Number(row?.count ?? 0);
      if (used + reserved >= limit) return { used, reserved, reservation: null };
      const requestId = randomUUID();
      await tx.execute("INSERT INTO song_playback_reservations(request_id,device_kind,device_id,expires_at,created_at) VALUES(?,?,?,?,?)", [requestId, device.kind, device.deviceId, now + LEASE_MS, now]);
      return { used, reserved, reservation: { requestId, device } };
    });
  }
  async commit({requestId, device}: PlaybackReservation) {
    return this.db.transaction(async tx => {
      const now = Date.now();
      await this.lock(tx, device, now);
      const deleted = await tx.execute("DELETE FROM song_playback_reservations WHERE request_id=? AND device_kind=? AND device_id=? AND expires_at>?", [requestId, device.kind, device.deviceId, now]);
      if (deleted.affectedRows !== 1) return false;
      await tx.execute("UPDATE song_playback_usage SET used_count=used_count+1,updated_at=? WHERE device_kind=? AND device_id=?", [now, device.kind, device.deviceId]);
      return true;
    });
  }
  async release({requestId, device}: PlaybackReservation) {
    await this.db.transaction(async tx => {
      await this.lock(tx, device, Date.now());
      await tx.execute("DELETE FROM song_playback_reservations WHERE request_id=? AND device_kind=? AND device_id=?", [requestId, device.kind, device.deviceId]);
    });
  }
}
