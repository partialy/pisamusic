import { BrowserWindow, ipcMain } from "electron";
import {listQueueHistory,recordQueueHistory,clearQueueHistory,deleteQueueHistory,updateQueueHistoryPosition,type QueueHistoryInput} from "../database/queueHistory";
import {listPersonalCloud,uploadPersonalCloud,personalCloudUploadEnabled,downloadPersonalCloud,deletePersonalCloud,deletePersonalCloudMany,getPersonalCloudUploadQueue,controlPersonalCloudUpload} from "../personalCloud/service";
import { sortLibraryTracks } from "../../src/utils/librarySort";
import { getAppDatabase } from "../database";
import type { TrackSnapshot } from "../database/appDatabase";
import { captureAccountLibrary, isCurrentLibrary } from "../account/accountLibraryContext";
import { scheduleLibrarySync } from "../sync/syncService";
import { createLocalTrackResolver, prepareLibraryTrack, prepareLibraryTracks } from "../localLibrary/localTrackAccess";
import { setupAccountLibraryIpc } from "./accountLibraryIpc";
import { setupLibraryBackupIpc } from "./libraryBackupIpc";
import { setupStorageIpc } from "./storageIpc";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";
import { getCachedBootstrapSync, getStartupServiceState } from "../system/systemClient";
import { assertPublicSetting } from "./publicSettingsPolicy";
import { currentQqPlaylistSessionKey } from "../cookie/qqWebLogin";

import { setupPlaylistCoverIpc } from "./playlistCoverIpc";
import { setupLyricFontIpc } from "./lyricFontIpc";
import { decoratePlaylist, discardPlaylistCover } from "../playlistCover/coverUploadManager";

let registered = false;

type QueueSnapshotInput = QueueHistoryInput;
function requireQueueHistoryRevision(revision: number) {
  if (captureAccountLibrary().revision !== revision) throw new Error("账号已变化，请重试");
}

export function setupPersistenceIpc() {
  if (registered) return;
  registered = true;
  setupAccountLibraryIpc();
  setupLibraryBackupIpc();
  setupStorageIpc();
  setupPlaylistCoverIpc();
  setupLyricFontIpc();
  ipcMain.handle('library:queue-history:list',(_event,revision:number)=>{requireQueueHistoryRevision(revision);return listQueueHistory();});
  ipcMain.handle('library:queue-history:clear',(_event,revision:number)=>{requireQueueHistoryRevision(revision);return clearQueueHistory();});
  ipcMain.handle('library:queue-history:delete',(_event,id:string,revision:number)=>{requireQueueHistoryRevision(revision);return deleteQueueHistory(id);});
  ipcMain.handle('library:queue-history:position',(_event,song:Pick<TrackSnapshot,"source"|"id">,position:number,revision:number)=>{requireQueueHistoryRevision(revision);updateQueueHistoryPosition(song,position);});
  ipcMain.handle('personal-cloud:list',(_event,source,page)=>listPersonalCloud(source,page));
  ipcMain.handle('personal-cloud:download',(_event,source,id)=>downloadPersonalCloud(source,id));
  ipcMain.handle('personal-cloud:delete',(_event,source,id)=>deletePersonalCloud(source,id));
  ipcMain.handle('personal-cloud:delete-many',(_event,source,ids)=>deletePersonalCloudMany(source,ids));
  ipcMain.handle('personal-cloud:upload-queue',(_event,source)=>getPersonalCloudUploadQueue(source));
  ipcMain.handle('personal-cloud:upload-control',(_event,source,id,action)=>controlPersonalCloudUpload(source,id,action));
  ipcMain.handle('personal-cloud:upload-enabled',()=>personalCloudUploadEnabled());
  ipcMain.handle('personal-cloud:upload',(_event,source)=>uploadPersonalCloud(source));

  ipcMain.handle("settings:get", (_event, key: string) => {
    assertPublicSetting(key);
    return getAppDatabase().getSetting(key);
  });

  ipcMain.handle(
    "settings:set",
    (_event, payload: { key: string; value: unknown; version?: number }) => {
      assertPublicSetting(payload.key);
      return getAppDatabase().setSetting(payload.key, payload.value, payload.version);
    }
  );

  ipcMain.handle("settings:delete", (_event, key: string) => {
    assertPublicSetting(key);
    return getAppDatabase().deleteSetting(key);
  });

  ipcMain.handle(
    "library:search-history:add",
    (_event, payload: { keyword: string; source?: string | null }) => {
      return getAppDatabase().addSearchHistory(payload.keyword, payload.source);
    }
  );

  ipcMain.handle("library:search-history:list", (_event, limit?: number) => {
    return getAppDatabase().listSearchHistory(limit);
  });

  ipcMain.handle("library:search-history:clear", () => {
    return getAppDatabase().clearSearchHistory();
  });

  ipcMain.handle("library:search-history:delete", (_event, id: number) => {
    return getAppDatabase().deleteSearchHistory(id);
  });

  ipcMain.handle("library:play-history:add", (_event, track: TrackSnapshot) => {
    return getAppDatabase().addPlayHistory(track);
  });

  ipcMain.handle("library:play-history:list", (_event, limit?: number) => {
    return getAppDatabase().listPlayHistory(limit);
  });

  ipcMain.handle("library:queue-snapshot:get", () => {
    return getAppDatabase().getQueueSnapshot();
  });

  ipcMain.handle("library:queue-snapshot:save", (_event, snapshot: QueueSnapshotInput, revision?: number) => {
    if(revision !== undefined) requireQueueHistoryRevision(revision);
    if(snapshot.queue.some(s=>/^pc:(kg|wy):/.test(s.id)))return getAppDatabase().getQueueSnapshot();
    const result=getAppDatabase().saveQueueSnapshot(snapshot);recordQueueHistory(snapshot);return result;
  });

  const scoped = (channel: string, write: boolean, work: (context: ReturnType<typeof captureAccountLibrary>, payload: any) => unknown) => {
    ipcMain.handle(channel, (_event, payload, expectedRevision?: number) => {
      const context = captureAccountLibrary();
      if (expectedRevision !== undefined && expectedRevision !== context.revision) throw new Error("账号已变化，请重试");
      if (payload?.identityRevision !== undefined && payload.identityRevision !== context.revision) throw new Error("账号已变化，请重试");
      const result = work(context, payload);
      if (write && isCurrentLibrary(context)) {
        notifyFavoritesChanged();
        notifyMineLibraryChanged();
        scheduleLibrarySync();
      }
      return result;
    });
  };
  scoped("library:sort:get", false, (context, payload) => context.repo.sorts.read(payload.scope));
  scoped("library:sort:set", false, (context, payload) => {
    if (payload.identityRevision !== context.revision) throw new Error("账号已变化，请重试");
    const next = getAppDatabase().applySyncTransaction(() => context.repo.sorts.save(payload));
    if (payload.scope === "favorites") notifyFavoritesChanged();
    else if (payload.scope !== "device") notifyMineLibraryChanged();
    if (payload.scope !== "device" && context.scope.accountId) scheduleLibrarySync();
    return next;
  });
  const permittedPlaylistTracks = (tracks: TrackSnapshot[]) => {
    const bootstrap = getCachedBootstrapSync(), localMode = Boolean(getStartupServiceState().localMode);
    return tracks.filter(track => typeof track.id === "string" && track.id.trim() && canMusicSource(track.source, "playlist", bootstrap, localMode));
  };
  const readTrack = (context: ReturnType<typeof captureAccountLibrary>, track: TrackSnapshot) => prepareLibraryTrack(track, context.repo);
  scoped("library:favorites:songs:list", false, context => {
    const resolve = createLocalTrackResolver(context.repo);
    const rows = context.repo.listFavoriteSongs().map(item => ({ ...item, payload: resolve(item.payload) }));
    return sortLibraryTracks(rows, context.repo.sorts.read("favorites"), row => row.payload);
  });
  scoped("library:favorites:songs:add", true, (context, track) => context.repo.addFavoriteSong(readTrack(context, track)));
  scoped("library:favorites:songs:ensure", true, (context, track) => ({ added: context.repo.ensureFavoriteSong(readTrack(context, track)) }));
  scoped("library:favorites:songs:remove", true, (context, payload) => context.repo.removeFavoriteSong(payload.source, payload.id));
  scoped("library:favorites:songs:toggle", true, (context, track) => context.repo.toggleFavoriteSong(readTrack(context, track)));
  scoped("library:favorites:songs:contains", false, (context, payload) => context.repo.containsFavoriteSong(payload.source, payload.id));
  scoped("library:favorites:playlists:list", false, context => context.repo.listFavoritePlaylists());
  const assertCanCollectOnlinePlaylist = (playlist: { source?: string }) => {
    if (playlist.source === "fivesing" && !canMusicSource("fivesing", "playlistTracks", getCachedBootstrapSync(), Boolean(getStartupServiceState().localMode))) throw new Error("当前歌单仅支持解析和转为本地歌单");
  };
  scoped("library:favorites:playlists:add", true, (context, playlist) => { assertCanCollectOnlinePlaylist(playlist); return context.repo.addFavoritePlaylist(playlist); });
  scoped("library:favorites:playlists:remove", true, (context, payload) => context.repo.removeFavoritePlaylist(payload.source, payload.id));
  scoped("library:favorites:playlists:toggle", true, (context, playlist) => {
    if (!context.repo.containsFavoritePlaylist(playlist.source, playlist.id)) assertCanCollectOnlinePlaylist(playlist);
    return context.repo.toggleFavoritePlaylist(playlist);
  });
  scoped("library:favorites:playlists:contains", false, (context, payload) => context.repo.containsFavoritePlaylist(payload.source, payload.id));
  scoped("library:playlists:list", false, (context, payload) => context.repo.listUserPlaylists(payload?.source).map(item => decoratePlaylist(context, item)));
  scoped("library:playlists:create", true, (context, playlist) => context.repo.createUserPlaylist(playlist).playlist);
  scoped("library:playlists:upsert", true, (context, playlist) => context.repo.upsertUserPlaylist(playlist));
  scoped("library:playlists:replace-source", true, (context, payload) => context.repo.replaceUserPlaylists(payload.source, payload.playlists));
  scoped("library:playlists:import", true, (context, payload) => {
    if (payload?.qqSessionKey !== undefined && payload.qqSessionKey !== currentQqPlaylistSessionKey()) {
      throw new Error("QQ 账号已变化，请重新拉取歌单");
    }
    return context.repo.importUserPlaylists(Array.isArray(payload?.playlists) ? payload.playlists : []);
  });
  scoped("library:playlists:tracks:list", false, (context, payload) => {
    const resolve = createLocalTrackResolver(context.repo);
    const rows = context.repo.listUserPlaylistTracks(payload.playlistId).map(item => ({ ...item, payload: resolve(item.payload) }));
    return sortLibraryTracks(rows, context.repo.sorts.read("local:" + payload.playlistId), row => row.payload);
  });
  scoped("library:playlists:tracks:add", true, (context, payload) => {
    const tracks = permittedPlaylistTracks([readTrack(context, payload.track)]);
    if (!tracks.length) throw new Error("当前音源不允许加入本地歌单");
    return context.repo.addUserPlaylistTracks(payload.playlistId, tracks).tracks;
  });
  scoped("library:playlists:create-with-tracks", true, (context, payload) => {
    const tracks = permittedPlaylistTracks(prepareLibraryTracks(payload.tracks, context.repo));
    if (payload.tracks.length && !tracks.length) throw new Error("暂无允许加入本地歌单的歌曲");
    return context.repo.createUserPlaylist(payload.playlist, tracks);
  });
  scoped("library:playlists:update", true, (context, payload) => context.repo.updateUserPlaylist(payload.playlistId, payload.patch));
  scoped("library:playlists:remove", true, (context, payload) => getAppDatabase().applySyncTransaction(() => { const removed = context.repo.removeUserPlaylist(payload.source, payload.id); if (removed && payload.source === "local") discardPlaylistCover(context, payload.id); return removed; }));
  scoped("library:playlists:tracks:bulk-add", true, (context, payload) => {
    const tracks = permittedPlaylistTracks(prepareLibraryTracks(payload.tracks, context.repo));
    if (payload.tracks.length && !tracks.length) throw new Error("暂无允许加入本地歌单的歌曲");
    return context.repo.addUserPlaylistTracks(payload.playlistId, tracks);
  });
  scoped("library:playlists:tracks:bulk-remove", true, (context, payload) => context.repo.removeUserPlaylistTracks(payload.playlistId, payload.keys));

  ipcMain.handle("library:cloud:songs:list", (_event, payload?: { cloudSource?: string | "all" }) => {
    return getAppDatabase().listUserCloudSongs(payload?.cloudSource);
  });

  ipcMain.handle("library:cloud:songs:replace", (_event, payload: { cloudSource: string; songs: TrackSnapshot[] }) => {
    return getAppDatabase().replaceUserCloudSongs(payload.cloudSource, payload.songs);
  });
}

function notifyFavoritesChanged() {
  BrowserWindow.getAllWindows().forEach((win) => {
    win.webContents.send("favorites:changed");
  });
}

function notifyMineLibraryChanged() {
  BrowserWindow.getAllWindows().forEach((win) => {
    win.webContents.send("mine-library:changed");
  });
}
