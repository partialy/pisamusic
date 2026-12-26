import { ipcMain } from "electron";
import {
  getKgConceptScenes,
  getKgFmCatalog,
  getKgSceneSongs,
  getKgStationSongs,
  getQqGuessRecommend,
  getQqSimilarSongs,
  getWyDailyStyleConfigs,
  getWyDailyStyleSongs,
  getWyPersonalFm,
  getWySportBpm,
} from "../music/fmService";
import type { WyFmMoodKey, WyFmSceneKey } from "../../src/types/fm";
import type { Song } from "../../src/types/song";

let registered = false;

export function registerFmIpc(): void {
  if (registered) return;
  registered = true;

  ipcMain.handle("fm:kg-scenes", () => getKgConceptScenes());

  ipcMain.handle("fm:kg-scene-songs", (_event, tagId: number) =>
    getKgSceneSongs(Number(tagId)),
  );

  ipcMain.handle("fm:kg-catalog", (_event, forceRefresh?: boolean) =>
    getKgFmCatalog(Boolean(forceRefresh)),
  );

  ipcMain.handle(
    "fm:kg-station-songs",
    (
      _event,
      payload: { fmId: string; fmType?: number; offset?: number; size?: number },
    ) =>
      getKgStationSongs(
        String(payload?.fmId ?? ""),
        payload?.fmType ?? 2,
        payload?.offset ?? 0,
        payload?.size ?? 20,
      ),
  );

  ipcMain.handle(
    "fm:wy-personal",
    (
      _event,
      payload: { mode: WyFmMoodKey | "SCENE_RCMD"; submode?: WyFmSceneKey },
    ) => getWyPersonalFm(payload?.mode ?? "DEFAULT", payload?.submode),
  );

  ipcMain.handle("fm:wy-sport-bpm", (_event, bpm: number) =>
    getWySportBpm(Number(bpm)),
  );

  ipcMain.handle("fm:wy-style-configs", () => getWyDailyStyleConfigs());

  ipcMain.handle(
    "fm:wy-style-songs",
    (_event, payload: { categoryId: number; tagId: number }) =>
      getWyDailyStyleSongs(Number(payload?.categoryId), Number(payload?.tagId)),
  );

  ipcMain.handle("fm:qq-guess", () => getQqGuessRecommend());

  ipcMain.handle("fm:qq-similar", (_event, seedSong: Song) =>
    getQqSimilarSongs(seedSong),
  );
}
