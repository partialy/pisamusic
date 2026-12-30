import { contextBridge, ipcRenderer } from "electron";
import type {
  DesktopLyricBounds,
  DesktopLyricClockSync,
  DesktopLyricControlAction,
  DesktopLyricPayload,
  DesktopLyricSecondaryMode,
  DesktopLyricSettingV2,
  DesktopLyricSnapshot,
  DesktopLyricWindowBridge,
} from "../../src/types/desktopLyric";


const desktopLyricWindowBridge: DesktopLyricWindowBridge = {
  ready: () => {
    ipcRenderer.send("desktop-lyric-window:ready");
  },
  control: (action: DesktopLyricControlAction) => {
    ipcRenderer.send("desktop-lyric-window:control", action);
  },
  setLocked: (locked: boolean) => {
    ipcRenderer.send("desktop-lyric-window:set-locked", locked);
  },
  setSecondaryMode: (mode: DesktopLyricSecondaryMode) => {
    ipcRenderer.send("desktop-lyric-window:set-secondary-mode", mode);
  },
  adjustFontSize: (delta: -2 | 2) => {
    ipcRenderer.send("desktop-lyric-window:adjust-font-size", delta);
  },
  requestBounds: (bounds: DesktopLyricBounds) => {
    ipcRenderer.send("desktop-lyric-window:request-bounds", bounds);
  },
  onSnapshot: (callback) => {
    const handler = (
      _event: Electron.IpcRendererEvent,
      snapshot: DesktopLyricSnapshot,
    ) => {
      callback(snapshot);
    };
    ipcRenderer.on("desktop-lyric-window:snapshot", handler);
    return () => {
      ipcRenderer.removeListener("desktop-lyric-window:snapshot", handler);
    };
  },
  onClock: (callback) => {
    const handler = (
      _event: Electron.IpcRendererEvent,
      clock: DesktopLyricClockSync,
    ) => {
      callback(clock);
    };
    ipcRenderer.on("desktop-lyric-window:clock", handler);
    return () => {
      ipcRenderer.removeListener("desktop-lyric-window:clock", handler);
    };
  },
  onLyric: (callback) => {
    const handler = (
      _event: Electron.IpcRendererEvent,
      lyric: DesktopLyricPayload,
    ) => {
      callback(lyric);
    };
    ipcRenderer.on("desktop-lyric-window:lyric", handler);
    return () => {
      ipcRenderer.removeListener("desktop-lyric-window:lyric", handler);
    };
  },
  onSetting: (callback) => {
    const handler = (
      _event: Electron.IpcRendererEvent,
      setting: DesktopLyricSettingV2,
    ) => {
      callback(setting);
    };
    ipcRenderer.on("desktop-lyric-window:setting", handler);
    return () => {
      ipcRenderer.removeListener("desktop-lyric-window:setting", handler);
    };
  },
  onLowPower: (callback) => {
    const handler = (_event: Electron.IpcRendererEvent, active: boolean) => {
      callback(Boolean(active));
    };
    ipcRenderer.on("desktop-lyric-window:low-power", handler);
    return () => {
      ipcRenderer.removeListener("desktop-lyric-window:low-power", handler);
    };
  },
  getActiveLyricFont: () => ipcRenderer.invoke("lyric-font:read-active-binary"),
  onLyricFontChanged: (callback) => {
    const handler = () => {
      callback();
    };
    ipcRenderer.on("desktop-lyric-window:lyric-font-changed", handler);
    return () => {
      ipcRenderer.removeListener("desktop-lyric-window:lyric-font-changed", handler);
    };
  },
  reportError: (payload) => {
    try {
      ipcRenderer.send("app:log-error", {
        ...JSON.parse(JSON.stringify(payload ?? {})),
        process: "desktop-lyric",
        event: payload?.event || "desktop_lyric_error",
        time: payload?.time || new Date().toISOString(),
      });
    } catch {
      /* 忽略日志通道异常 */
    }
  },
};

contextBridge.exposeInMainWorld("desktopLyricWindow", desktopLyricWindowBridge);
