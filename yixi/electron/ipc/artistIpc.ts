import { BrowserWindow, ipcMain } from "electron";
import { captureAccountLibrary, isCurrentLibrary } from "../account/accountLibraryContext";
import { getAppDatabase } from "../database";
import {
  getAlbumDetail,
  getAlbumTracks,
  getArtistAlbums,
  getArtistAvailableRoles,
  getArtistBiography,
  getArtistDetail,
  getArtistSongs,
  resolveSongArtists,
  searchArtists,
  switchArtistSource,
} from "../music/artist";
import type {
  ArtistAlbum,
  ArtistRef,
  ArtistRole,
  ArtistSongSort,
  ArtistSource,
} from "../../src/types/artist";
import type { Song } from "../../src/types/song";

let registered = false;

function notifyFavoriteArtistsChanged() {
  BrowserWindow.getAllWindows().forEach((win) => {
    if (!win.isDestroyed()) {
      win.webContents.send("artist:favorites-changed");
    }
  });
}

function captureScopedFavoriteArtists(expectedRevision?: number, payloadRevision?: number) {
  const context = captureAccountLibrary();
  if (expectedRevision !== undefined && expectedRevision !== context.revision) {
    throw new Error("账号已变化，请重试");
  }
  if (payloadRevision !== undefined && payloadRevision !== context.revision) {
    throw new Error("账号已变化，请重试");
  }
  return {
    context,
    repo: getAppDatabase().favoriteArtists(context.scope.accountId),
  };
}

export function setupArtistIpc() {
  if (registered) return;
  registered = true;

  ipcMain.handle(
    "artist:search",
    (
      _event,
      payload: {
        source: ArtistSource;
        keyword: string;
        nextKey?: string | null;
        pageSize?: number;
        forceRefresh?: boolean;
      },
    ) => searchArtists(payload),
  );

  ipcMain.handle(
    "artist:detail",
    (
      _event,
      payload: { source: ArtistSource; artistId: string; forceRefresh?: boolean },
    ) => getArtistDetail(payload),
  );

  ipcMain.handle(
    "artist:songs",
    (
      _event,
      payload: {
        source: ArtistSource;
        artistId: string;
        role?: ArtistRole;
        sort?: ArtistSongSort;
        nextKey?: string | null;
        pageSize?: number;
        forceRefresh?: boolean;
      },
    ) => getArtistSongs(payload),
  );

  ipcMain.handle(
    "artist:roles",
    (_event, payload: { source: ArtistSource; artistId: string }) =>
      getArtistAvailableRoles(payload),
  );

  ipcMain.handle(
    "artist:albums",
    (
      _event,
      payload: {
        source: ArtistSource;
        artistId: string;
        nextKey?: string | null;
        pageSize?: number;
        forceRefresh?: boolean;
      },
    ) => getArtistAlbums(payload),
  );

  ipcMain.handle(
    "artist:biography",
    (
      _event,
      payload: { source: ArtistSource; artistId: string; forceRefresh?: boolean },
    ) => getArtistBiography(payload),
  );

  ipcMain.handle(
    "artist:album-detail",
    (
      _event,
      payload: {
        source: ArtistSource;
        albumId: string;
        fallback?: ArtistAlbum | null;
        forceRefresh?: boolean;
      },
    ) => getAlbumDetail(payload),
  );

  ipcMain.handle(
    "artist:album-tracks",
    (
      _event,
      payload: {
        source: ArtistSource;
        albumId: string;
        nextKey?: string | null;
        pageSize?: number;
        forceRefresh?: boolean;
      },
    ) => getAlbumTracks(payload),
  );

  ipcMain.handle(
    "artist:resolve-song",
    (
      _event,
      song: Pick<Song, "source" | "id" | "singer" | "kgMixSongId" | "artists">,
    ) => resolveSongArtists(song),
  );

  ipcMain.handle(
    "artist:switch-source",
    (_event, payload: { targetSource: ArtistSource; artistName: string }) =>
      switchArtistSource(payload),
  );

  // 本地收藏歌手 IPC：纯本机按 account_id 隔离，严禁触发云同步或写 sync_outbox
  ipcMain.handle(
    "artist:favorites:list",
    (_event, _payload?: unknown, expectedRevision?: number) => {
      const { repo } = captureScopedFavoriteArtists(expectedRevision);
      return repo.list();
    },
  );

  ipcMain.handle(
    "artist:favorites:contains",
    (
      _event,
      payload: { source: ArtistSource; artistId: string; identityRevision?: number },
      expectedRevision?: number,
    ) => {
      const { repo } = captureScopedFavoriteArtists(expectedRevision, payload?.identityRevision);
      return repo.contains(payload.source, payload.artistId);
    },
  );

  ipcMain.handle(
    "artist:favorites:add",
    (
      _event,
      payload: ArtistRef & { identityRevision?: number },
      expectedRevision?: number,
    ) => {
      const { context, repo } = captureScopedFavoriteArtists(
        expectedRevision,
        payload?.identityRevision,
      );
      const item = repo.add(payload);
      if (isCurrentLibrary(context)) notifyFavoriteArtistsChanged();
      return item;
    },
  );

  ipcMain.handle(
    "artist:favorites:remove",
    (
      _event,
      payload: { source: ArtistSource; artistId: string; identityRevision?: number },
      expectedRevision?: number,
    ) => {
      const { context, repo } = captureScopedFavoriteArtists(
        expectedRevision,
        payload?.identityRevision,
      );
      const removed = repo.remove(payload.source, payload.artistId);
      if (removed && isCurrentLibrary(context)) notifyFavoriteArtistsChanged();
      return removed;
    },
  );

  ipcMain.handle(
    "artist:favorites:toggle",
    (
      _event,
      payload: ArtistRef & { identityRevision?: number },
      expectedRevision?: number,
    ) => {
      const { context, repo } = captureScopedFavoriteArtists(
        expectedRevision,
        payload?.identityRevision,
      );
      const result = repo.toggle(payload);
      if (isCurrentLibrary(context)) notifyFavoriteArtistsChanged();
      return result;
    },
  );
}
