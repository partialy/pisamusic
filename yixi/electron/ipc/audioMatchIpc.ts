import { randomUUID } from "node:crypto";
import { desktopCapturer, ipcMain, session } from "electron";
import { getAppDatabase } from "../database";
import { requestSystem } from "../system/systemClient";
import type {
  AudioMatchHistoryItem,
  AudioMatchMode,
  AudioMatchRequest,
  AudioMatchResult,
  AudioMatchTrack,
} from "../../src/types/audioMatch";

const HISTORY_SETTING_KEY = "audio-match-history-v1";
const MAX_HISTORY_ITEMS = 50;

let displayMediaHandlerInstalled = false;

function installSystemAudioLoopbackHandler() {
  if (displayMediaHandlerInstalled) return;
  displayMediaHandlerInstalled = true;
  try {
    session.defaultSession.setDisplayMediaRequestHandler(
      async (_request, callback) => {
        try {
          const sources = await desktopCapturer.getSources({ types: ["screen"] });
          if (sources.length > 0) {
            callback({ video: sources[0], audio: "loopback" });
            return;
          }
          callback({});
        } catch {
          callback({});
        }
      },
      { useSystemPicker: false },
    );
  } catch {
    // 某些 Electron 运行环境不支持 setDisplayMediaRequestHandler 时静默降级为麦克风模式
  }
}

function readHistory(): AudioMatchHistoryItem[] {
  const stored = getAppDatabase().getSetting<AudioMatchHistoryItem[]>(HISTORY_SETTING_KEY)?.value;
  return Array.isArray(stored) ? stored : [];
}

function saveHistory(items: AudioMatchHistoryItem[]): AudioMatchHistoryItem[] {
  const bounded = items.slice(0, MAX_HISTORY_ITEMS);
  getAppDatabase().setSetting(HISTORY_SETTING_KEY, bounded, 1);
  return bounded;
}

export function setupAudioMatchIpc() {
  installSystemAudioLoopbackHandler();

  ipcMain.handle(
    "audio-match:match",
    async (
      _event,
      payload: AudioMatchRequest,
    ): Promise<AudioMatchResult> => {
      const pcmBase64 = typeof payload?.pcmBase64 === "string" ? payload.pcmBase64.trim() : "";
      if (!pcmBase64) {
        throw new Error("缺少音频采样数据");
      }
      const mode: AudioMatchMode =
        payload?.mode === "wy" || payload?.mode === "kg" ? payload.mode : "dual";
      const timeoutMs = typeof payload.timeoutMs === "number" && Number.isFinite(payload.timeoutMs)
        ? Math.min(15_000, Math.max(1, Math.floor(payload.timeoutMs)))
        : undefined;
      const response = await requestSystem<AudioMatchResult>("/api/audio/match", {
        method: "POST",
        body: { pcmBase64, mode },
        recordFailure: false,
        signal: timeoutMs === undefined ? undefined : AbortSignal.timeout(timeoutMs),
      });
      if (!response.success && response.code !== 0) {
        throw new Error(response.msg || "听歌识曲失败");
      }
      return (
        response.data ?? {
          primary: null,
          candidates: [],
          sources: {
            wy: { attempted: mode !== "kg", matched: false, count: 0 },
            kg: { attempted: mode !== "wy", matched: false, count: 0 },
          },
        }
      );
    },
  );

  ipcMain.handle("audio-match:history-list", (): AudioMatchHistoryItem[] => {
    return readHistory();
  });

  ipcMain.handle(
    "audio-match:history-add",
    (_event, track: AudioMatchTrack): AudioMatchHistoryItem[] => {
      if (!track || !track.id || !track.name) return readHistory();
      const existing = readHistory().filter(
        (item) => !(item.track.source === track.source && item.track.id === track.id),
      );
      const next: AudioMatchHistoryItem = {
        recordId: randomUUID(),
        recognizedAt: Date.now(),
        track,
      };
      return saveHistory([next, ...existing]);
    },
  );

  ipcMain.handle(
    "audio-match:history-remove",
    (_event, recordId: string): AudioMatchHistoryItem[] => {
      if (!recordId) return readHistory();
      return saveHistory(readHistory().filter((item) => item.recordId !== recordId));
    },
  );

  ipcMain.handle("audio-match:history-clear", (): AudioMatchHistoryItem[] => {
    return saveHistory([]);
  });
}
