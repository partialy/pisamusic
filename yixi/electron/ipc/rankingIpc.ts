import { ipcMain } from "electron";
import {
  getKgNewSongs,
  getKgRankingVols,
  getRankingDetail,
  getRankingHub,
  getWyNewAlbums,
  getWyNewAlbumsCatalog,
  getWyNewSongs,
  getWyRankingArtists,
} from "../music/rankingService";
import type {
  KgNewSongTab,
  RankingSource,
  WyNewSongArea,
} from "../../src/types/ranking";

let registered = false;

export function registerRankingIpc(): void {
  if (registered) return;
  registered = true;

  ipcMain.handle(
    "ranking:hub",
    (_event, source: RankingSource, forceRefresh?: boolean) =>
      getRankingHub(source, Boolean(forceRefresh)),
  );

  ipcMain.handle(
    "ranking:detail",
    (
      _event,
      payload: {
        source: RankingSource;
        id: string;
        secondaryId?: number;
        page?: number;
        pageSize?: number;
        updateText?: string;
        updateCycleSec?: number;
        isHistoricalVol?: boolean;
        forceRefresh?: boolean;
      },
    ) =>
      getRankingDetail({
        source: payload?.source,
        id: String(payload?.id ?? ""),
        secondaryId:
          payload?.secondaryId !== undefined
            ? Number(payload.secondaryId)
            : undefined,
        page: payload?.page !== undefined ? Number(payload.page) : undefined,
        pageSize:
          payload?.pageSize !== undefined ? Number(payload.pageSize) : undefined,
        updateText:
          payload?.updateText !== undefined
            ? String(payload.updateText)
            : undefined,
        updateCycleSec:
          payload?.updateCycleSec !== undefined
            ? Number(payload.updateCycleSec)
            : undefined,
        isHistoricalVol: Boolean(payload?.isHistoricalVol),
        forceRefresh: Boolean(payload?.forceRefresh),
      }),
  );

  ipcMain.handle(
    "ranking:kg-vols",
    (
      _event,
      payload: { rankId: string; rankCid?: number; forceRefresh?: boolean },
    ) =>
      getKgRankingVols({
        rankId: String(payload?.rankId ?? ""),
        rankCid:
          payload?.rankCid !== undefined ? Number(payload.rankCid) : undefined,
        forceRefresh: Boolean(payload?.forceRefresh),
      }),
  );

  ipcMain.handle(
    "ranking:kg-new-songs",
    (
      _event,
      payload: {
        tab: KgNewSongTab;
        page?: number;
        pageSize?: number;
        forceRefresh?: boolean;
      },
    ) =>
      getKgNewSongs({
        tab: payload?.tab ?? "all",
        page: payload?.page !== undefined ? Number(payload.page) : undefined,
        pageSize:
          payload?.pageSize !== undefined ? Number(payload.pageSize) : undefined,
        forceRefresh: Boolean(payload?.forceRefresh),
      }),
  );

  ipcMain.handle(
    "ranking:wy-new-songs",
    (
      _event,
      payload?: { type?: WyNewSongArea; forceRefresh?: boolean },
    ) =>
      getWyNewSongs({
        type: payload?.type,
        forceRefresh: Boolean(payload?.forceRefresh),
      }),
  );

  ipcMain.handle("ranking:wy-artists", (_event, forceRefresh?: boolean) =>
    getWyRankingArtists(Boolean(forceRefresh)),
  );
  ipcMain.handle("ranking:wy-new-albums", (_event, forceRefresh?: boolean) =>
    getWyNewAlbums(Boolean(forceRefresh)),
  );
  ipcMain.handle(
    "ranking:wy-new-albums-catalog",
    (_event, forceRefresh?: boolean) =>
      getWyNewAlbumsCatalog(Boolean(forceRefresh)),
  );
}
