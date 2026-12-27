import crypto from "node:crypto";
import { logger } from "../utils/logger";
import { clampDeviceOffsetMs, clampSyncConfig, type LanLinkSyncConfig } from "./protocol";

const KEY = "lan-link-setting";
export interface PreferenceStorage {
  getSetting<T>(key: string): { value: T } | null;
  setSetting(key: string, value: unknown): unknown;
}

interface SavedSettings {
  deviceId: string;
  config: LanLinkSyncConfig;
  pinRequired: boolean;
  offsets: [string, number][];
  lastClientOffset?: number;
}

/** 校准值按播放方向和对端设备区分，并保留最近一次作为客户端的偏移兜底。 */
export class LanLinkPreferences {
  deviceId: string = crypto.randomUUID();
  config = clampSyncConfig({});
  pinRequired = true;
  lastClientOffset?: number;
  private readonly offsets = new Map<string, number>();
  private storage?: PreferenceStorage;
  private pending?: ReturnType<typeof setTimeout>;

  load(storage: PreferenceStorage): void {
    this.storage = storage;
    this.offsets.clear();
    this.lastClientOffset = undefined;
    const data = storage.getSetting<SavedSettings>(KEY)?.value;
    if (data && typeof data.deviceId === "string" && data.deviceId.length > 0) {
      this.deviceId = data.deviceId;
      this.config = clampSyncConfig(data.config ?? {});
      this.pinRequired = data.pinRequired !== false;
      if (typeof data.lastClientOffset === "number" && Number.isFinite(data.lastClientOffset)) {
        this.lastClientOffset = clampDeviceOffsetMs(data.lastClientOffset);
      }
      if (Array.isArray(data.offsets)) {
        for (const entry of data.offsets.slice(-128)) {
          if (Array.isArray(entry) && typeof entry[0] === "string" && Number.isFinite(entry[1])) {
            this.offsets.set(entry[0], clampDeviceOffsetMs(entry[1]));
          }
        }
      }
    } else this.flush();
  }

  offset(role: "host" | "client", peer?: string): number | undefined {
    return peer ? this.offsets.get(role + ":" + peer) : undefined;
  }

  remember(role: "host" | "client", peer: string, offset: number): void {
    const clamped = clampDeviceOffsetMs(offset);
    let changed = false;
    if (role === "client" && this.lastClientOffset !== clamped) {
      this.lastClientOffset = clamped;
      changed = true;
    }
    if (peer && this.offset(role, peer) !== clamped) {
      const key = role + ":" + peer;
      this.offsets.delete(key);
      this.offsets.set(key, clamped);
      if (this.offsets.size > 128) this.offsets.delete(this.offsets.keys().next().value!);
      changed = true;
    }
    if (changed) this.scheduleSave();
  }

  saveHost(pinRequired: boolean, config: LanLinkSyncConfig): void {
    this.pinRequired = pinRequired;
    this.config = clampSyncConfig(config);
    this.scheduleSave();
  }

  private scheduleSave(): void {
    if (this.pending) clearTimeout(this.pending);
    this.pending = setTimeout(() => this.flush(), 250);
  }

  flush(): void {
    if (this.pending) clearTimeout(this.pending);
    this.pending = undefined;
    try {
      this.storage?.setSetting(KEY, {
        deviceId: this.deviceId,
        config: this.config,
        pinRequired: this.pinRequired,
        offsets: [...this.offsets],
        ...(this.lastClientOffset !== undefined ? { lastClientOffset: this.lastClientOffset } : {}),
      } satisfies SavedSettings);
    } catch (error) {
      logger.warn("内网组播配置保存失败", error);
    }
  }
}
