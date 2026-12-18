import crypto from "node:crypto";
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
}

/** 校准值按播放方向和对端设备区分。只保存用户指定的缓冲下限，不保存临时增益、PIN 或会话。 */
export class LanLinkPreferences {
  deviceId: string = crypto.randomUUID();
  config = clampSyncConfig({});
  pinRequired = true;
  private readonly offsets = new Map<string, number>();
  private storage?: PreferenceStorage;
  private pending?: ReturnType<typeof setTimeout>;

  load(storage: PreferenceStorage): void {
    this.storage = storage;
    const data = storage.getSetting<SavedSettings>(KEY)?.value;
    if (data && typeof data.deviceId === "string" && data.deviceId.length > 0) {
      this.deviceId = data.deviceId;
      this.config = clampSyncConfig(data.config ?? {});
      this.pinRequired = data.pinRequired !== false;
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
    if (!peer || this.offset(role, peer) === offset) return;
    const key = role + ":" + peer;
    this.offsets.delete(key);
    this.offsets.set(key, clampDeviceOffsetMs(offset));
    if (this.offsets.size > 128) this.offsets.delete(this.offsets.keys().next().value!);
    this.scheduleSave();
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
        deviceId: this.deviceId, config: this.config, pinRequired: this.pinRequired,
        offsets: [...this.offsets],
      } satisfies SavedSettings);
    } catch (error) {
      console.warn("局域网联动配置保存失败", error);
    }
  }
}
