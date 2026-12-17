import { ipcMain, type BrowserWindow } from "electron";
import { lanLinkManager } from "../lanLink/lanLinkManager";
import type {
  LanLinkPlaybackSnapshot,
  LanLinkResetReason,
  LanLinkSyncConfig,
  LanLinkSyncState,
  LanLinkTrackSnapshot,
} from "../lanLink/protocol";

let registered = false;

export function setupLanLinkIpc(getMainWindow: () => BrowserWindow | null): void {
  if (registered) return;
  registered = true;

  lanLinkManager.on("stateChanged", (snapshot) => {
    const win = getMainWindow();
    if (win && !win.isDestroyed()) {
      win.webContents.send("lan-link:state-changed", snapshot);
    }
  });

  lanLinkManager.on("clientStreamReset", (payload) => {
    const win = getMainWindow();
    if (win && !win.isDestroyed()) {
      win.webContents.send("lan-link:client-stream-reset", payload);
    }
  });

  lanLinkManager.on("clientAudioFrame", (frame) => {
    const win = getMainWindow();
    if (win && !win.isDestroyed()) {
      win.webContents.send("lan-link:client-audio-frame", frame);
    }
  });

  ipcMain.handle("lan-link:get-state", () => lanLinkManager.snapshot);
  ipcMain.handle("lan-link:start-host", (_e, pinRequired?: boolean) =>
    lanLinkManager.startHost(pinRequired ?? true),
  );
  ipcMain.handle("lan-link:stop", () => lanLinkManager.stopAll());
  ipcMain.handle("lan-link:start-scan", () => lanLinkManager.startScanning());
  ipcMain.handle("lan-link:stop-scan", () => lanLinkManager.stopScanning());
  ipcMain.handle(
    "lan-link:connect",
    (
      _e,
      params: { hostIp: string; wsPort: number; pin?: string | null; deviceOffsetMs?: number },
    ) => lanLinkManager.connectToHost(params),
  );
  ipcMain.handle("lan-link:disconnect", () => lanLinkManager.stopAll());
  ipcMain.handle(
    "lan-link:set-pin-policy",
    (_e, payload: { pinRequired: boolean; pinCode?: string }) => {
      lanLinkManager.setPinPolicy(payload.pinRequired, payload.pinCode);
      return lanLinkManager.snapshot;
    },
  );
  ipcMain.handle("lan-link:regen-pin", () => lanLinkManager.regeneratePin());
  ipcMain.handle("lan-link:update-sync-config", (_e, partial: Partial<LanLinkSyncConfig>) => {
    lanLinkManager.updateSyncConfig(partial);
    return lanLinkManager.snapshot;
  });
  ipcMain.handle("lan-link:set-calibration-tone", (_e, enabled: boolean) => {
    lanLinkManager.setCalibrationTone(Boolean(enabled));
    return lanLinkManager.snapshot;
  });
  ipcMain.handle(
    "lan-link:control-client",
    (
      _e,
      payload: {
        clientId: string;
        muted?: boolean;
        volume?: number;
        deviceOffsetMs?: number;
      },
    ) => {
      lanLinkManager.controlClient(payload.clientId, {
        muted: payload.muted,
        volume: payload.volume,
        deviceOffsetMs: payload.deviceOffsetMs,
      });
      return lanLinkManager.snapshot;
    },
  );
  ipcMain.handle("lan-link:kick-client", (_e, clientId: string) => {
    lanLinkManager.kickClient(clientId);
    return lanLinkManager.snapshot;
  });
  ipcMain.handle("lan-link:set-client-offset", (_e, offsetMs: number) => {
    lanLinkManager.setLocalClientOffset(offsetMs);
    return lanLinkManager.snapshot;
  });
  ipcMain.handle("lan-link:set-client-muted", (_e, muted: boolean) => {
    lanLinkManager.setLocalClientMuted(Boolean(muted));
    return lanLinkManager.snapshot;
  });
  ipcMain.handle(
    "lan-link:update-track",
    (_e, payload: { track: LanLinkTrackSnapshot | null; resetStream?: boolean }) => {
      lanLinkManager.updateTrack(payload.track, payload.resetStream ?? true);
    },
  );
  ipcMain.handle(
    "lan-link:update-playback",
    (
      _e,
      payload: {
        status: LanLinkPlaybackSnapshot["status"];
        positionMs: number;
        playbackRate?: number;
        resetReason?: LanLinkResetReason;
      },
    ) => {
      lanLinkManager.updatePlaybackState(
        payload.status,
        payload.positionMs,
        payload.playbackRate ?? 1.0,
        payload.resetReason,
      );
    },
  );

  // 高频 50fps PCM 二进制帧与遥测走单向 send，零 invoke Promise 开销
  ipcMain.on("lan-link:host-pcm", (_e, payload: Uint8Array, sampleCount?: number) => {
    if (payload && payload.byteLength > 0) {
      lanLinkManager.pushHostPcmFrame(
        payload instanceof Uint8Array ? payload : new Uint8Array(payload),
        sampleCount,
      );
    }
  });
  ipcMain.on(
    "lan-link:client-metrics",
    (
      _e,
      telemetry: {
        syncState?: LanLinkSyncState;
        driftMs?: number;
        bufferFillMs?: number;
        droppedFrames?: number;
        underruns?: number;
        hardResyncCount?: number;
      },
    ) => {
      if (telemetry) lanLinkManager.updateClientTelemetry(telemetry);
    },
  );
}

export async function disposeLanLink(): Promise<void> {
  await lanLinkManager.dispose();
}
