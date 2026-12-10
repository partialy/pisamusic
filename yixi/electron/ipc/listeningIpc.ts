import { ipcMain } from "electron";
import { getListeningManager } from "../listening";
import { fetchListeningInsights, fetchListeningTracks } from "../listening/listeningClient";
import type { ListeningPlaybackObservation, ListeningTrackQuery } from "../../src/types/listening";

let registered = false;

export function setupListeningIpc() {
  if (registered) return;
  registered = true;

  ipcMain.on("listening:observe", (_event, observation: ListeningPlaybackObservation) => {
    if (!observation || typeof observation !== "object") return;
    getListeningManager().observe({
      track: observation.track ?? null,
      active: Boolean(observation.active),
      terminalReason: observation.terminalReason ?? null,
    });
  });

  ipcMain.handle("listening:summary", async (_event, options?: { forceRefresh?: boolean }) => {
    return getListeningManager().getCurrentSummary(options);
  });

  ipcMain.handle("listening:insights", (_event, days?: 7 | 30) => fetchListeningInsights(days));
  ipcMain.handle("listening:tracks", (_event, params?: ListeningTrackQuery) => {
    return fetchListeningTracks(params);
  });
}
