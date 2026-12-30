const { contextBridge, ipcRenderer } = require("electron");

type WindowLyricSetting = {
  width: number;
  height: number;
  overlayTaskbar: boolean;
  fontSize: number;
  fontFamily: string;
  textColor: string;
  highlightColor: string;
  fontWeight: number;
};

type ShortcutAction =
  | "prev"
  | "next"
  | "play-toggle"
  | "lyric-lock"
  | "lyric-unlock"
  | "favorite-song";

type ShortcutSetting = {
  enabled: boolean;
  global: boolean;
  bindings: Record<ShortcutAction, string>;
};

type Unsubscribe = () => void;

function on(channel: string, callback: (...args: any[]) => void): Unsubscribe {
  const listener = (_event: unknown, ...args: any[]) => callback(...args);
  ipcRenderer.on(channel, listener);
  return () => ipcRenderer.removeListener(channel, listener);
}

function cloneIpcPayload<T>(payload: T, channel?: string): T {
  if (payload === undefined || payload === null) return payload;
  try {
    return JSON.parse(JSON.stringify(payload));
  } catch (error) {
    const suffix = channel ? ` (channel=${channel})` : "";
    const msg = error instanceof Error ? error.message : String(error);
    throw new Error(`IPC payload serialize failed${suffix}: ${msg}`);
  }
}

const windowIpc = {
  minimizeWindow: () => ipcRenderer.send("window:minimize"),
  maximizeWindow: () => ipcRenderer.send("window:maximize-toggle"),
  closeWindow: () => ipcRenderer.send("window:close"),
  hideWindow: () => ipcRenderer.send("window:hide"),
  reloadWindow: () => ipcRenderer.send("window:reload"),
  restartApp: () => ipcRenderer.send("window:restart-app"),
  openDevTools: () => ipcRenderer.send("window:dev-tools"),
  openUrl: (payload: { url: string; mode?: "window" | "external" }) =>
    ipcRenderer.invoke("window:open-url", cloneIpcPayload(payload)),
  executeWindowAction: (uri:string) => ipcRenderer.invoke("window:execute-action", uri),
  getDiscoverPage: () => ipcRenderer.invoke("discover:get-page"),
  getDiscoverLayout: () => ipcRenderer.invoke("discover:get-layout"),
  prepareWebHostPage: (url: string) => ipcRenderer.invoke("webhost:prepare-page", url),
  syncWebHostTheme: (theme: boolean | import("../src/types/sidebarMenu").WebHostThemeState) =>
    ipcRenderer.invoke("webhost:sync-theme", cloneIpcPayload(theme)),
  resolveWebHostH5Url: (routePath: string) => ipcRenderer.invoke("webhost:resolve-h5-url", routePath),
  onWebHostAction: (callback: (id:string) => void) => on("webhost:dispatch-action",callback),
  claimWebHostAction: (id:string) => ipcRenderer.invoke("webhost:claim-action",id),
  finishWebHostAction: (id:string,result:import("../src/action/protocol").ActionResult) => ipcRenderer.send("webhost:action-result",id,cloneIpcPayload(result)),
  onWebHostNavigateBack: (callback: () => void) => on("webhost:navigate-back", callback),
  onWebHostSetTitle: (callback: (title: string) => void) => on("webhost:set-title", callback),
  onWebHostOpenInApp: (callback: (payload: import("../src/types/sidebarMenu").WebHostOpenRoutePayload) => void) =>
    on("webhost:open-in-app", callback),
  onHideWindow: (cb: () => void) => on("window:hide", cb),
  onWindowMinimized: (cb: () => void) => on("window:minimized", cb),
  onWindowMaximized: (callback: () => void) => on("window:maximized", callback),
  onWindowUnmaximized: (callback: () => void) => on("window:unmaximized", callback),
  onRouteSettings: (callback: () => void) => on("route:settings", callback),
};

const lowPowerIpc = {
  getLowPowerState: () => ipcRenderer.invoke("low-power:get-state"),
  setAutoLowPower: (enabled: boolean) => ipcRenderer.invoke("low-power:set-auto", Boolean(enabled)),
  enterLowPowerMode: (options?: { hideWindow?: boolean }) =>
    ipcRenderer.invoke("low-power:enter", cloneIpcPayload(options ?? {})),
  exitLowPowerMode: (options?: { showWindow?: boolean }) =>
    ipcRenderer.invoke("low-power:exit", cloneIpcPayload(options ?? {})),
  onLowPowerStateChanged: (callback: (state: import("../src/types/lowPower").LowPowerState) => void) =>
    on("low-power:state-changed", callback),
};

const startupIpc = {
  notifyStartupReady: () => ipcRenderer.send("startup:renderer-ready"),
  isStartupWindowRevealed: () => ipcRenderer.invoke("startup:is-window-revealed"),
  onStartupWindowRevealed: (callback: () => void) => on("startup:window-revealed", callback),
};

const updaterIpc = {
  getUpdaterState: () => ipcRenderer.invoke("updater:get-state"),
  checkForUpdates: (options?: { manual?: boolean }) =>
    ipcRenderer.invoke("updater:check", cloneIpcPayload(options ?? {})),
  simulateCheckForUpdates: () => ipcRenderer.invoke("updater:simulate-check"),
  downloadUpdate: (options?: { route?: "primary" | "backup" }) =>
    ipcRenderer.invoke("updater:download", cloneIpcPayload(options ?? {})),
  quitAndInstallUpdate: () => ipcRenderer.invoke("updater:quit-and-install"),
  onUpdaterState: (callback: (state: any) => void) => on("updater:state", callback),
};

const logIpc = {
  log: (message: unknown) => ipcRenderer.invoke("app:log", message),
  reportError: (error: unknown, context?: Record<string, unknown>) => {
    try {
      ipcRenderer.send("app:log-error", normalizeError(error, context));
      return Promise.resolve(true);
    } catch {
      return Promise.resolve(false);
    }
  },
  getLogs: (date?: Date | string) => ipcRenderer.invoke("logs:list", date),
  getRecentLogs: (limit?: number) => ipcRenderer.invoke("logs:recent", limit),
  exportRecentLog: () => ipcRenderer.invoke("logs:export"),
  openLogsDir: () => ipcRenderer.invoke("logs:open-dir"),
};

import type {
  DesktopLyricClockSync,
  DesktopLyricPayload,
  DesktopLyricSettingPatch,
  DesktopLyricSettingV2,
} from "../src/types/desktopLyric";

const desktopLyricIpc = {
  openLyricWindow: () => ipcRenderer.invoke("desktop-lyric:open"),
  closeLyricWindow: () => ipcRenderer.invoke("desktop-lyric:close"),
  toggleLyricWindow: () => ipcRenderer.invoke("desktop-lyric:toggle"),
  getDesktopLyricSnapshot: () => ipcRenderer.invoke("desktop-lyric:get-snapshot"),
  syncDesktopLyricClock: (clock: DesktopLyricClockSync) =>
    ipcRenderer.send("desktop-lyric:sync-clock", cloneIpcPayload(clock)),
  setDesktopLyricPayload: (payload: DesktopLyricPayload) =>
    ipcRenderer.send("desktop-lyric:set-lyrics", cloneIpcPayload(payload)),
  patchDesktopLyricSetting: (patch: DesktopLyricSettingPatch) =>
    ipcRenderer.send("desktop-lyric:set-style", cloneIpcPayload(patch)),
  onDesktopLyricSettingChanged: (callback: (setting: DesktopLyricSettingV2) => void) =>
    on("desktop-lyric:setting-changed", callback),
  setDesktopLyricLocked: (locked: boolean) =>
    ipcRenderer.send("desktop-lyric:set-locked", locked),
  changeCurrentSong: (currentSong: any | null) =>
    ipcRenderer.send("player:set-current-song", cloneIpcPayload(currentSong)),
  releaseLocalPlayback: (song: { id: string; source: string; url?: string }) =>
    ipcRenderer.send("player:release-local-file", cloneIpcPayload(song)),
  commitLocalPlayback: (song: { id: string; source: string; url?: string }) =>
    ipcRenderer.invoke("player:commit-local-file", cloneIpcPayload(song)),
  reportLocalPlaybackFailure: (song: { id: string; source: string; url?: string }) =>
    ipcRenderer.invoke("player:report-local-file-failure", cloneIpcPayload(song)),
  isPlaying: (isPlaying: boolean) => ipcRenderer.send("player:set-playing", isPlaying),
  updateTime: (time: number) => ipcRenderer.send("player:update-time", time),
  setLyrics: (lyric: { type: "krc" | "lrc"; data: string }) =>
    ipcRenderer.send("desktop-lyric:set-lyrics", cloneIpcPayload(lyric)),
  setLyricStyle: (config: WindowLyricSetting | Partial<DesktopLyricSettingV2>) =>
    ipcRenderer.send("desktop-lyric:set-style", cloneIpcPayload(config)),
  lockLyric: (lock: boolean) => ipcRenderer.send("desktop-lyric:set-locked", lock),
  onLyricWindowStatus: (callback: (status: boolean) => void) =>
    on("desktop-lyric:status", callback),
  onLyricLockedStatus: (callback: (locked: boolean) => void) =>
    on("desktop-lyric:locked-status", callback),
  onBoundsChanged: (callback: (bounds: { width: number; height: number }) => void) =>
    on("desktop-lyric:bounds-changed", callback),
  onMediaControl: (
    callback: (action: "play" | "pause" | "next" | "prev", ...args: any[]) => void
  ) => on("media-control", callback),
};

// 本机歌单封面：只传受管资源 ID 和公开表单，不传磁盘路径或凭据。
const playlistCoverIpc = {
  selectManagedPlaylistCover: () => ipcRenderer.invoke("playlist-cover:select"),
  importManagedPlaylistCover: (data: ArrayBuffer) => ipcRenderer.invoke("playlist-cover:import", data),
  savePlaylistEdit: (input: import("../src/types/playlistCover").PlaylistEditInput) => ipcRenderer.invoke("playlist-cover:save-edit", cloneIpcPayload(input)),
  retryPlaylistCover: (input: { playlistId: string; identityRevision: number }) => ipcRenderer.invoke("playlist-cover:retry", cloneIpcPayload(input)),
};

const settingsIpc = {
  getSetting: (key: string) => ipcRenderer.invoke("settings:get", key),
  setSetting: (key: string, value: any, version?: number) =>
    ipcRenderer.invoke("settings:set", { key, value: cloneIpcPayload(value), version }),
  deleteSetting: (key: string) => ipcRenderer.invoke("settings:delete", key),
  selectDirectory: (title?: string) => ipcRenderer.invoke("dialog:select-directory", title),
  selectPlaylistCover: () => ipcRenderer.invoke("dialog:select-playlist-cover"),
  compressCoverImage: (data: ArrayBuffer): Promise<ArrayBuffer> => ipcRenderer.invoke("image:compress-cover", data),
  importBackgroundImage: (data: ArrayBuffer): Promise<string> => ipcRenderer.invoke("image:import-background", data),
  selectBackgroundImage: () => ipcRenderer.invoke("dialog:select-background-image"),
  selectBackgroundImages: () => ipcRenderer.invoke("dialog:select-background-images"),
  deleteBackgroundImage: (fileUrl: string) => ipcRenderer.invoke("dialog:delete-background-image", fileUrl),
};

const mediaCacheIpc = {
  getLibraryBackupCounts: () => ipcRenderer.invoke("library-backup:counts"),
  exportLibraryBackup: () => ipcRenderer.invoke("library-backup:export"),
  previewLibraryBackup: () => ipcRenderer.invoke("library-backup:preview"),
  restoreLibraryBackup: (confirmationId: string) => ipcRenderer.invoke("library-backup:restore", confirmationId),
  clearLocalBackupLibrary: (revision: number) => ipcRenderer.invoke("library-backup:clear", revision),
  getStorageBreakdown: () => ipcRenderer.invoke("settings-storage:stats"),
  clearStorageCategory: (category: string, revision: number) => ipcRenderer.invoke("settings-storage:clear", category, revision),
  clearAllStorageCaches: (revision: number) => ipcRenderer.invoke("settings-storage:clear-all-caches", revision),
  getImageCacheStatus: () => ipcRenderer.invoke("image-cache:status"),
  isImageCached: (url: string) => ipcRenderer.invoke("image-cache:is-cached", url),
  readCachedImage: (url: string) => ipcRenderer.invoke("image-cache:read", url),
  fetchCachedImage: (url: string, forceRefresh?: boolean) => ipcRenderer.invoke("image-cache:fetch", url, forceRefresh),
  evictCachedImage: (url: string) => ipcRenderer.invoke("image-cache:evict", url),
  clearImageCache: () => ipcRenderer.invoke("image-cache:clear"),
  onRequestCacheStale: (callback: () => void) => on("request-cache:stale", callback),
  getRequestCacheStatus: () => ipcRenderer.invoke("request-cache:status"),
  clearRequestCache: (operation?: string) => ipcRenderer.invoke("request-cache:clear", operation),
  setRequestCacheEnabled: (enabled: boolean) => ipcRenderer.invoke("request-cache:enabled", enabled),
  getMediaCacheStatus: () => ipcRenderer.invoke("media-cache:status"),
  listMediaCacheSongs: (keyword:string,offset:number,limit:number)=>ipcRenderer.invoke("media-cache:list",keyword,offset,limit),
  refreshMediaCachePolicy: () => ipcRenderer.invoke("media-cache:refresh-policy"),
  clearMediaCache: () => ipcRenderer.invoke("media-cache:clear"),
};

const shortcutIpc = {
  applyShortcutSetting: (setting: ShortcutSetting) =>
    ipcRenderer.invoke("shortcut:apply", cloneIpcPayload(setting)),
  onShortcutTrigger: (callback: (action: ShortcutAction) => void) =>
    on("shortcut:trigger", callback),
};

let libraryRevision: number | undefined;
ipcRenderer.on("account:identity-changed", (_event: unknown, revision: number) => { libraryRevision = revision; });
function invokeLibrary(channel: string, payload?: unknown) {
  return ipcRenderer.invoke(channel, cloneIpcPayload(payload), libraryRevision);
}
const libraryIpc = {
  getLibraryIdentity: () => ipcRenderer.invoke("library:identity").then((identity: { identityRevision: number }) => { libraryRevision = Math.max(libraryRevision ?? -1, identity.identityRevision); return identity; }),
  onAccountIdentityChanged: (callback: (revision: number) => void) => on("account:identity-changed", callback),
  getUnassociatedImportPrompt: () => ipcRenderer.invoke("library:unassociated:prompt"),
  previewUnassociatedLibrary: () => ipcRenderer.invoke("library:unassociated:preview"),
  importUnassociatedLibrary: (confirmationId: string) => ipcRenderer.invoke("library:unassociated:import", confirmationId),
  resolveLocalTracks: (tracks: any[]) => ipcRenderer.invoke("library:local:resolve-tracks", cloneIpcPayload(tracks)),
  createUserPlaylistWithTracks: (payload: any) => invokeLibrary("library:playlists:create-with-tracks", payload),
  updateUserPlaylist: (payload: any) => invokeLibrary("library:playlists:update", payload),
  removeUserPlaylist: (payload: { source: string; id: string }) => invokeLibrary("library:playlists:remove", payload),
  bulkAddUserPlaylistTracks: (payload: any) => invokeLibrary("library:playlists:tracks:bulk-add", payload),
  bulkRemoveUserPlaylistTracks: (payload: any) => invokeLibrary("library:playlists:tracks:bulk-remove", payload),
  addSearchHistory: (payload: { keyword: string; source?: string | null }) =>
    ipcRenderer.invoke("library:search-history:add", cloneIpcPayload(payload)),
  listSearchHistory: (limit?: number) =>
    ipcRenderer.invoke("library:search-history:list", limit),
  clearSearchHistory: () => ipcRenderer.invoke("library:search-history:clear"),
  deleteSearchHistory: (id: number) =>
    ipcRenderer.invoke("library:search-history:delete", id),
  addPlayHistory: (track: any) =>
    ipcRenderer.invoke("library:play-history:add", cloneIpcPayload(track)),
  listPlayHistory: (limit?: number) =>
    ipcRenderer.invoke("library:play-history:list", limit),
  listPersonalCloud:(source:"kg"|"wy",page:number)=>ipcRenderer.invoke("personal-cloud:list",source,page),
  downloadPersonalCloud:(source:"kg"|"wy",id:string)=>ipcRenderer.invoke("personal-cloud:download",source,id),
  deletePersonalCloud:(source:"kg"|"wy",id:string)=>ipcRenderer.invoke("personal-cloud:delete",source,id),
  deletePersonalCloudMany:(source:"kg"|"wy",ids:string[])=>ipcRenderer.invoke("personal-cloud:delete-many",source,cloneIpcPayload(ids)),
  getPersonalCloudUploadQueue:(source:"kg"|"wy")=>ipcRenderer.invoke("personal-cloud:upload-queue",source),
  controlPersonalCloudUpload:(source:"kg"|"wy",id:string,action:import("../src/types/personalCloud").PersonalCloudUploadAction)=>ipcRenderer.invoke("personal-cloud:upload-control",source,id,action),
  personalCloudUploadEnabled:()=>ipcRenderer.invoke("personal-cloud:upload-enabled"),
  uploadPersonalCloud:(source:"kg"|"wy")=>ipcRenderer.invoke("personal-cloud:upload",source),
  listQueueHistory:(revision:number)=>ipcRenderer.invoke("library:queue-history:list",revision),
  clearQueueHistory:(revision:number)=>ipcRenderer.invoke("library:queue-history:clear",revision),
  deleteQueueHistory:(id:string,revision:number)=>ipcRenderer.invoke("library:queue-history:delete",id,revision),
  updateQueueHistoryPosition:(song:{source:string;id:string},position:number,revision:number)=>ipcRenderer.invoke("library:queue-history:position",cloneIpcPayload(song),position,revision),
  getQueueSnapshot: () => ipcRenderer.invoke("library:queue-snapshot:get"),
  saveQueueSnapshot: (snapshot: { currentIndex: number; queue: any[]; currentSong?:{source:string;id:string};positionSeconds?:number;playNextQueue?:any[] },revision?:number) =>
    ipcRenderer.invoke("library:queue-snapshot:save", cloneIpcPayload(snapshot),revision),
  getLibrarySort: (scope: string) => invokeLibrary("library:sort:get", { scope }),
  setLibrarySort: (input: import("../src/utils/librarySort").LibrarySortWrite) => invokeLibrary("library:sort:set", input),
  listFavoriteSongs: () => invokeLibrary("library:favorites:songs:list"),
  addFavoriteSong: (track: any) =>
    invokeLibrary("library:favorites:songs:add", cloneIpcPayload(track)),
  ensureFavoriteSong: (track: any) => invokeLibrary("library:favorites:songs:ensure", cloneIpcPayload(track)),
  removeFavoriteSong: (payload: { source: string; id: string }) =>
    invokeLibrary("library:favorites:songs:remove", cloneIpcPayload(payload)),
  toggleFavoriteSong: (track: any) =>
    invokeLibrary("library:favorites:songs:toggle", cloneIpcPayload(track)),
  containsFavoriteSong: (payload: { source: string; id: string }) =>
    invokeLibrary("library:favorites:songs:contains", cloneIpcPayload(payload)),
  listFavoritePlaylists: () =>
    invokeLibrary("library:favorites:playlists:list"),
  addFavoritePlaylist: (playlist: any) =>
    invokeLibrary("library:favorites:playlists:add", cloneIpcPayload(playlist)),
  removeFavoritePlaylist: (payload: { source: string; id: string }) =>
    invokeLibrary("library:favorites:playlists:remove", cloneIpcPayload(payload)),
  toggleFavoritePlaylist: (playlist: any) =>
    invokeLibrary("library:favorites:playlists:toggle", cloneIpcPayload(playlist)),
  containsFavoritePlaylist: (payload: { source: string; id: string }) =>
    invokeLibrary("library:favorites:playlists:contains", cloneIpcPayload(payload)),
  onFavoritesChanged: (callback: () => void) => on("favorites:changed", callback),
  listUserPlaylists: (payload?: { source?: "kg" | "wy" | "kw" | "qq" | "local" | "all" }) =>
    invokeLibrary("library:playlists:list", cloneIpcPayload(payload ?? {})),
  createUserPlaylist: (playlist: any) =>
    invokeLibrary("library:playlists:create", cloneIpcPayload(playlist)),
  upsertUserPlaylist: (playlist: any) =>
    invokeLibrary("library:playlists:upsert", cloneIpcPayload(playlist)),
  replaceUserPlaylists: (payload: { source: "kg" | "wy" | "kw" | "qq"; playlists: any[]; identityRevision?: number }) =>
    invokeLibrary("library:playlists:replace-source", cloneIpcPayload(payload)),
  importUserPlaylists: (payload: { playlists: any[]; identityRevision?: number; qqSessionKey?: string }) =>
    invokeLibrary("library:playlists:import", cloneIpcPayload(payload)),
  listUserPlaylistTracks: (payload: { playlistId: string }) =>
    invokeLibrary("library:playlists:tracks:list", cloneIpcPayload(payload)),
  addUserPlaylistTrack: (payload: { playlistId: string; track: any }) =>
    invokeLibrary("library:playlists:tracks:add", cloneIpcPayload(payload)),
  listUserCloudSongs: (payload?: { cloudSource?: string | "all" }) =>
    ipcRenderer.invoke("library:cloud:songs:list", cloneIpcPayload(payload ?? {})),
  replaceUserCloudSongs: (payload: { cloudSource: string; songs: any[] }) =>
    ipcRenderer.invoke("library:cloud:songs:replace", cloneIpcPayload(payload)),
  localMediaMatchEnabled:()=>ipcRenderer.invoke("library:local:match-enabled"),
  getMediaMatchTask:()=>ipcRenderer.invoke("library:local:media-task:get"),
  startMediaMatchTask:(input:import("../src/types/localMediaMatch").StartMediaMatchInput)=>ipcRenderer.invoke("library:local:media-task:start",cloneIpcPayload(input)),
  controlMediaMatchTask:(id:string,action:import("../src/types/localMediaMatch").MediaMatchAction)=>ipcRenderer.invoke("library:local:media-task:control",id,action),
  getMediaMatchStorage:()=>ipcRenderer.invoke("library:local:media-task:storage"),
  clearMediaMatchStorage:()=>ipcRenderer.invoke("library:local:media-task:clear-auto"),
  searchMediaMatchReview:(taskId:string,itemId:string,keyword:string)=>ipcRenderer.invoke("library:local:media-task:search",taskId,itemId,keyword),
  previewMediaMatchCandidate:(input:import("../src/types/localMediaMatch").MediaMatchCandidateRequest)=>ipcRenderer.invoke("library:local:media-task:preview",cloneIpcPayload(input)),
  confirmMediaMatchCandidate:(input:import("../src/types/localMediaMatch").MediaMatchCandidateRequest&{lyrics:boolean;cover:boolean})=>ipcRenderer.invoke("library:local:media-task:confirm",cloneIpcPayload(input)),
  listLocalLyricMatchKeys: () => ipcRenderer.invoke("library:local:lyric-match:list-keys"),
  saveLocalLyricMatch: (input: import("../src/types/localLyricMatch").SaveLocalLyricMatchPayload) => ipcRenderer.invoke("library:local:lyric-match:save", cloneIpcPayload(input)),
  removeLocalLyricMatch: (input: import("../src/types/localLyricMatch").LocalLyricTarget) => ipcRenderer.invoke("library:local:lyric-match:remove", cloneIpcPayload(input)),
  getOnlineLyricMatch: (input: import("../src/types/localLyricMatch").OnlineLyricTarget) => ipcRenderer.invoke("library:online:lyric-match:get", cloneIpcPayload(input)),
  saveOnlineLyricMatch: (input: import("../src/types/localLyricMatch").SaveOnlineLyricMatchPayload) => ipcRenderer.invoke("library:online:lyric-match:save", cloneIpcPayload(input)),
  removeOnlineLyricMatch: (input: import("../src/types/localLyricMatch").OnlineLyricTarget) => ipcRenderer.invoke("library:online:lyric-match:remove", cloneIpcPayload(input)),
  listLocalSongs: () => ipcRenderer.invoke("library:local:songs:list"),
  listLocalPlaybackKeys: () => ipcRenderer.invoke("library:local:playback-keys"),
  resolveLocalSongOrigin: (id: string) => ipcRenderer.invoke("library:local:song-origin", id),
  getLocalLibraryScanStatus: () => ipcRenderer.invoke("library:local:scan-status"),
  refreshLocalLibrary: () => ipcRenderer.invoke("library:local:refresh"),
  getLocalSongCover: (filePath: string) => ipcRenderer.invoke("library:local:cover", filePath),
  removeLocalSongFromList: (payload: { filePath?: string; deleteFile?: boolean; localId?: string; fileId?: string }) =>
    ipcRenderer.invoke("library:local:songs:remove", cloneIpcPayload(payload)),
  onLocalLibraryScanStarted: (callback: (status: any) => void) =>
    on("local-library:scan-started", callback),
  onLocalLibraryScanFinished: (callback: (status: any) => void) =>
    on("local-library:scan-finished", callback),
  onLocalLibraryScanFailed: (callback: (status: any) => void) =>
    on("local-library:scan-failed", callback),
};

const systemIpc = {
  getAppVersion: () => ipcRenderer.invoke("system:get-app-version"),
  getBootstrapConfig: () => ipcRenderer.invoke("system:get-bootstrap"),
  getLoginPageNotice: () => ipcRenderer.invoke("system:get-login-page-notice"),
  getStartupServiceState: () => ipcRenderer.invoke("system:get-startup-service-state"),
  refreshDesktopStartup: (reconnect?: boolean) => ipcRenderer.invoke("system:refresh-desktop-startup", reconnect),
  refreshUserPermissions: () => ipcRenderer.invoke("system:refresh-user-permissions"),
  onRuntimeConfigChanged: (callback: () => void) => on("system:runtime-config-changed", callback),
  getRuntimeEndpoints: (fresh?: boolean) =>
    ipcRenderer.invoke("system:get-runtime-endpoints", fresh),
  getAnnouncements: (options?: { forceRefresh?: boolean }) =>
    ipcRenderer.invoke("system:get-announcements", options),
  getSidebarMenu: (options?: { forceRefresh?: boolean }) =>
    ipcRenderer.invoke("system:get-sidebar-menu", options),
  markAnnouncementRead: (id: string) => ipcRenderer.invoke("system:mark-announcement-read", id),
  getAboutInfo: () => ipcRenderer.invoke("system:get-about-info"),
  getAppShare: () => ipcRenderer.invoke("system:get-app-share"),
  submitFeedback: (payload: {
    feedback_type: string;
    description: string;
    remark?: string;
    device?: Record<string, unknown>;
    images?: {
      name: string;
      type: string;
      size: number;
      data: ArrayBuffer;
    }[];
  }) => ipcRenderer.invoke("system:submit-feedback", payload),
  listFeedback: (payload?: { offset?: number; limit?: number }) =>
    ipcRenderer.invoke("system:list-feedback", cloneIpcPayload(payload ?? {})),
  getFeedbackDetail: (id: string) =>
    ipcRenderer.invoke("system:get-feedback-detail", id),
  getFeedbackFormConfig: () => ipcRenderer.invoke("system:get-feedback-form"),
  markFeedbackRepliesRead: (payload: { ids: string[] }) =>
    ipcRenderer.invoke("system:mark-feedback-replies-read", cloneIpcPayload(payload ?? { all: true })),
  takeUnreadFeedbackReplies: (consume = false, fresh = false) =>
    ipcRenderer.invoke("system:take-unread-feedback-replies", consume, fresh),
  redeemCode: (code: string) => ipcRenderer.invoke("redemption:redeem", code),
  getRedeemRule: () => ipcRenderer.invoke("redemption:rule"),
  getRedemptionHistory: (payload?: { offset?: number; limit?: number }) => ipcRenderer.invoke("redemption:history", payload),
  getExtraQuotaHistory: (payload?: { offset?: number; limit?: number }) => ipcRenderer.invoke("checkin:extra-logs", cloneIpcPayload(payload ?? {})),
  getCheckinStatus: () => ipcRenderer.invoke("checkin:get-status"),
  submitCheckin: () => ipcRenderer.invoke("checkin:submit"),
  getCheckinHistory: (payload?: { offset?: number; limit?: number }) =>
    ipcRenderer.invoke("checkin:get-history", cloneIpcPayload(payload ?? {})),
};

const accountIpc = {
  getAccountSession: () => ipcRenderer.invoke("account:session"),
  uploadAccountAvatar: (data?: ArrayBuffer) => ipcRenderer.invoke("account:upload-avatar", data),
  refreshAccountSession: (options?: { forceNetwork?: boolean }) =>
    ipcRenderer.invoke("account:refresh", options),
  logoutAccount: () => ipcRenderer.invoke("account:logout"),
  sendAccountEmailCode: (payload: { email: string; purpose: "register" | "login" | "reset_password" }) =>
    ipcRenderer.invoke("account:send-email-code", cloneIpcPayload(payload)),
  sendAccountPhoneResetCode: (payload: { phone: string }) =>
    ipcRenderer.invoke("account:send-phone-reset-code", cloneIpcPayload(payload)),
  loginAccountByPassword: (payload: { identifier: string; password: string }) =>
    ipcRenderer.invoke("account:login-password", cloneIpcPayload(payload)),
  loginAccountByCode: (payload: { email: string; code: string }) =>
    ipcRenderer.invoke("account:login-code", cloneIpcPayload(payload)),
  registerAccount: (payload: { email: string; username: string; password: string; code: string }) =>
    ipcRenderer.invoke("account:register", cloneIpcPayload(payload)),
  sendProfileEmailCode: (payload: { email: string }) =>
    ipcRenderer.invoke("account:profile-email-code", cloneIpcPayload(payload)),
  sendProfilePhoneCode: (payload: { phone: string }) =>
    ipcRenderer.invoke("account:profile-phone-code", cloneIpcPayload(payload)),
  updateAccountProfile: (payload: import("../src/types/account").AccountProfileUpdatePayload) =>
    ipcRenderer.invoke("account:update-profile", cloneIpcPayload(payload)),
  changeAccountPassword: (payload: { currentPassword: string; newPassword: string }) =>
    ipcRenderer.invoke("account:change-password", cloneIpcPayload(payload)),
  resetAccountPassword: (payload: import("../src/types/account").AccountPasswordResetPayload) =>
    ipcRenderer.invoke("account:reset-password", cloneIpcPayload(payload)),
};

const directMessageIpc = {
  listUnreadDirectMessages: () => ipcRenderer.invoke("direct-message:list-unread"),
  dismissDirectMessage: (id: string) => ipcRenderer.send("direct-message:dismiss", id),
};

const syncIpc = {
  getSyncState: () => ipcRenderer.invoke("sync:state"),
  syncNow: () => ipcRenderer.invoke("sync:now"),
  clearSyncState: () => ipcRenderer.invoke("sync:clear-state"),
  notifySyncNetworkOnline: () => ipcRenderer.invoke("sync:network-online"),
  onSyncChanged: (callback: (state: any) => void) => on("sync:changed", callback),
  onMineLibraryChanged: (callback: () => void) => on("mine-library:changed", callback),
};

const shareIpc = {
  createShare: (payload: { type: "song" | "playlist"; rawJson: unknown }) =>
    ipcRenderer.invoke("share:create", cloneIpcPayload(payload)),
  getPublicShare: (uuid: string) => ipcRenderer.invoke("share:public", uuid),
  onExternalShareInvite: (callback: (invite: unknown) => void) =>
    on("share:invite", callback),
};

const musicApiIpc = {
  searchMusic: (payload: {
    source: string;
    keywords: string;
    page?: number;
    pageSize?: number;
    searchRoute?: "legacy" | "music-service";
  }) => ipcRenderer.invoke("music:search", cloneIpcPayload(payload)),
  searchSuggest: (payload: import("./music/types").MusicSuggestParams) =>
    ipcRenderer.invoke("music:search-suggest", cloneIpcPayload(payload)),
  searchPlaylists: (payload: {
    source: "kg" | "wy" | import("../src/musicQuality/musicSourceRuntime").MusicServiceSource;
    keywords: string;
    page?: number;
    pageSize?: number;
  }) => ipcRenderer.invoke("music:search-playlists", cloneIpcPayload(payload)),
  getKgPlaylistTags: () => ipcRenderer.invoke("music:kg-playlist-tags"),
  parseOnlinePlaylist: (payload: { source: import("../src/musicQuality/musicSourceRuntime").MusicServiceSource; link: string }) => ipcRenderer.invoke("music:playlist-parse", cloneIpcPayload(payload)),
  getPlaylistSessionKey: (source: "qq" | "wy") => ipcRenderer.invoke("music:playlist-session-key", source),
  getPlaylistTags: (payload: { source: "kg" | "wy" | import("../src/musicQuality/musicSourceRuntime").MusicServiceSource }) =>
    ipcRenderer.invoke("music:playlist-tags", cloneIpcPayload(payload)),
  getTopPlaylists: (payload: {
    source: "kg" | "wy" | import("../src/musicQuality/musicSourceRuntime").MusicServiceSource;
    categoryId?: string | number;
    cat?: string;
    order?: "hot" | "new";
    page?: number;
    pageSize?: number;
  }) => ipcRenderer.invoke("music:top-playlists", cloneIpcPayload(payload)),
  getTopSongs: (payload: { source: "kg" }) =>
    ipcRenderer.invoke("music:top-songs", cloneIpcPayload(payload)),
  getKgHotSearch: () => ipcRenderer.invoke("music:kg-hot-search"),
  listSongComments: (payload: import("../src/types/songComments").CommentRequest) => ipcRenderer.invoke("music:comments", payload),
  writeSongComment: (payload: import("../src/types/songComments").CommentWriteRequest) => ipcRenderer.invoke("music:comment-write", payload),
  listCommentAccounts: () => ipcRenderer.invoke("music:comment-accounts"),
  resolveKgCommentId: (payload: import("../src/types/songComments").KgCommentIdentity) => ipcRenderer.invoke("music:kg-comment-id", payload),
  resolveQqCommentId: (payload: import("../src/types/songComments").QqCommentIdentity) => ipcRenderer.invoke("music:qq-comment-id", payload),
  getWyPersonalizedPlaylists: (payload?: { limit?: number }) =>
    ipcRenderer.invoke("music:wy-personalized-playlists", cloneIpcPayload(payload ?? {})),
  getWyPersonalizedNewSongs: (payload?: { limit?: number }) =>
    ipcRenderer.invoke("music:wy-personalized-new-songs", cloneIpcPayload(payload ?? {})),
  getKgDailyRecommend: (platform?: string) =>
    ipcRenderer.invoke("music:kg-daily-recommend", platform),
  getHomeRecommendations: (forceRefresh?: boolean) =>
    ipcRenderer.invoke("music:home-recommendations", forceRefresh),
  getPlaylistDetail: (payload: { source: "kg" | "wy"; id: string; forceRefresh?: boolean }) =>
    ipcRenderer.invoke("music:playlist-detail", cloneIpcPayload(payload)),
  getPlaylistTracks: (payload: {
    source: "kg" | "wy" | import("../src/musicQuality/musicSourceRuntime").MusicServiceSource;
    id: string;
    expectedSessionKey?: string | null;
    forceRefresh?: boolean;
    offset?: number;
    page?: number;
    pageSize?: number;
  }) => ipcRenderer.invoke("music:playlist-tracks", cloneIpcPayload(payload)),
  getDynamicCover: (payload: { source: "wy"; id: string | number }) =>
    ipcRenderer.invoke("music:dynamic-cover", cloneIpcPayload(payload)),
  getDownloadSongQualities: (payload: import("../src/types/songDownloadQualities").SongDownloadQualityParams) =>
    ipcRenderer.invoke("music:download-song-qualities", cloneIpcPayload(payload)),
  getKgLiteSongQualities: (payload: import("../src/types/kgLite").KgLiteSongQualitiesParams) =>
    ipcRenderer.invoke("music:kg-lite-song-qualities", cloneIpcPayload(payload)),
  resolveMusicUrl: (payload: {
    source: string;
    id: string;
    qualityKey?: string;
    quality?: string;
    br?: number;
    level?: string;
    musicServiceExtra?: Record<string, string>;
  }) => ipcRenderer.invoke("music:resolve-url", cloneIpcPayload(payload)),
  onPlaybackQualityChanged: (callback: (change: { cacheKey: string; url: string; qualityKey: string }) => void) => on("music:playback-quality-changed", callback),
  onGuestPlaybackQuota: (callback: (failure: { reason: string; message: string; cacheKey: string }) => void) => on("music:playback-quota", callback),
  resolvePlayableUrl: (track: any) =>
    ipcRenderer.invoke("music:resolve-playable-url", cloneIpcPayload(track)),
  fetchLyrics: (payload: {
    source: string;
    id?: string;
    hash?: string;
    musicServiceExtra?: Record<string, string>;
  }) => ipcRenderer.invoke("music:fetch-lyrics", cloneIpcPayload(payload)),
};

const artistApiIpc = {
  searchArtists: (payload: {
    source: import("../src/types/artist").ArtistSource;
    keyword: string;
    nextKey?: string | null;
    pageSize?: number;
    forceRefresh?: boolean;
  }) => ipcRenderer.invoke("artist:search", cloneIpcPayload(payload)),
  getArtistDetail: (payload: {
    source: import("../src/types/artist").ArtistSource;
    artistId: string;
    forceRefresh?: boolean;
  }) => ipcRenderer.invoke("artist:detail", cloneIpcPayload(payload)),
  getArtistSongs: (payload: {
    source: import("../src/types/artist").ArtistSource;
    artistId: string;
    role?: import("../src/types/artist").ArtistRole;
    sort?: import("../src/types/artist").ArtistSongSort;
    nextKey?: string | null;
    pageSize?: number;
    forceRefresh?: boolean;
  }) => ipcRenderer.invoke("artist:songs", cloneIpcPayload(payload)),
  getArtistAvailableRoles: (payload: {
    source: import("../src/types/artist").ArtistSource;
    artistId: string;
  }) => ipcRenderer.invoke("artist:roles", cloneIpcPayload(payload)),
  getArtistAlbums: (payload: {
    source: import("../src/types/artist").ArtistSource;
    artistId: string;
    nextKey?: string | null;
    pageSize?: number;
    forceRefresh?: boolean;
  }) => ipcRenderer.invoke("artist:albums", cloneIpcPayload(payload)),
  getArtistBiography: (payload: {
    source: import("../src/types/artist").ArtistSource;
    artistId: string;
    forceRefresh?: boolean;
  }) => ipcRenderer.invoke("artist:biography", cloneIpcPayload(payload)),
  getAlbumDetail: (payload: {
    source: import("../src/types/artist").ArtistSource;
    albumId: string;
    fallback?: import("../src/types/artist").ArtistAlbum | null;
    forceRefresh?: boolean;
  }) => ipcRenderer.invoke("artist:album-detail", cloneIpcPayload(payload)),
  getAlbumTracks: (payload: {
    source: import("../src/types/artist").ArtistSource;
    albumId: string;
    nextKey?: string | null;
    pageSize?: number;
    forceRefresh?: boolean;
  }) => ipcRenderer.invoke("artist:album-tracks", cloneIpcPayload(payload)),
  resolveSongArtists: (song: {
    source: string;
    id: string;
    singer: string;
    kgMixSongId?: string;
    artists?: import("../src/types/artist").ArtistRef[];
  }) => ipcRenderer.invoke("artist:resolve-song", cloneIpcPayload(song)),
  switchArtistSource: (payload: {
    targetSource: import("../src/types/artist").ArtistSource;
    artistName: string;
  }) => ipcRenderer.invoke("artist:switch-source", cloneIpcPayload(payload)),
  listFavoriteArtists: () => invokeLibrary("artist:favorites:list"),
  containsFavoriteArtist: (payload: {
    source: import("../src/types/artist").ArtistSource;
    artistId: string;
  }) => invokeLibrary("artist:favorites:contains", payload),
  addFavoriteArtist: (payload: import("../src/types/artist").ArtistRef) =>
    invokeLibrary("artist:favorites:add", payload),
  removeFavoriteArtist: (payload: {
    source: import("../src/types/artist").ArtistSource;
    artistId: string;
  }) => invokeLibrary("artist:favorites:remove", payload),
  toggleFavoriteArtist: (payload: import("../src/types/artist").ArtistRef) =>
    invokeLibrary("artist:favorites:toggle", payload),
  onFavoriteArtistsChanged: (callback: () => void) => on("artist:favorites-changed", callback),
};

const thirdPartyFavIpc = {
  getThirdPartyFavoriteSummaries: () => ipcRenderer.invoke("third-party-fav:summaries"),
  getThirdPartyFavoriteSnapshot: (source: import("../src/types/thirdPartyFavorites").ThirdPartyFavoriteSource) =>
    ipcRenderer.invoke("third-party-fav:snapshot", source),
  refreshThirdPartyFavoritesIfDue: (source: import("../src/types/thirdPartyFavorites").ThirdPartyFavoriteSource) =>
    ipcRenderer.invoke("third-party-fav:refresh-if-due", source),
  refreshThirdPartyFavoritesNow: (source: import("../src/types/thirdPartyFavorites").ThirdPartyFavoriteSource) =>
    ipcRenderer.invoke("third-party-fav:refresh-now", source),
  onThirdPartyFavoritesChanged: (
    callback: (source: import("../src/types/thirdPartyFavorites").ThirdPartyFavoriteSource | "all") => void,
  ) => on("third-party-fav:changed", callback),
};

const cookieApiIpc = {
  extraOpenWebLogin: (source: import("../src/types/webMusicAccount").ExtraWebMusicSource) => ipcRenderer.invoke("cookie:extra-web-login",source),
  extraWebLoginStatus: (source: import("../src/types/webMusicAccount").ExtraWebMusicSource) => ipcRenderer.invoke("cookie:extra-web-status",source),
  extraClearWebLogin: (source: import("../src/types/webMusicAccount").ExtraWebMusicSource) => ipcRenderer.invoke("cookie:extra-web-clear",source),
  qqOpenWebLogin: () => ipcRenderer.invoke("cookie:qq-web-login"),
  qqWebLoginStatus: () => ipcRenderer.invoke("cookie:qq-web-status"),
  qqRefreshWebLogin: () => ipcRenderer.invoke("cookie:qq-web-refresh"),
  qqClearWebLogin: () => ipcRenderer.invoke("cookie:qq-web-clear"),
  getQqPlaylistCandidates: (refresh = false) => ipcRenderer.invoke("cookie:qq-playlist-candidates", refresh),
  conceptVipList: (scope?: "auto"|"personal") => ipcRenderer.invoke("concept-vip:list",scope),
  klImportChoices: (scope:"auto"|"personal") => ipcRenderer.invoke("concept-vip:import-choices",scope),
  klImportAccount: (scope:"auto"|"personal",uid:string,from:string,to:string|null) => ipcRenderer.invoke("concept-vip:import-account",scope,uid,from,to),
  conceptVipStartQr: (uid?:string,scope?:"auto"|"personal") => ipcRenderer.invoke("concept-vip:qr-start",uid,scope),
  conceptVipPollQr: (id:string,scope?:"auto"|"personal") => ipcRenderer.invoke("concept-vip:qr-poll",id,scope),
  conceptVipCancelQr: (id?:string,scope?:"auto"|"personal") => ipcRenderer.invoke("concept-vip:qr-cancel",id,scope),
  conceptVipSmsSend: (mobile: string, uid?: string,scope?:"auto"|"personal") =>
    ipcRenderer.invoke("concept-vip:sms-send", mobile, uid,scope),
  conceptVipSmsVerify: (code: string, selectedUserid?: string,scope?:"auto"|"personal") =>
    ipcRenderer.invoke("concept-vip:sms-verify", code, selectedUserid,scope),
  conceptVipSmsCancel: (scope?:"auto"|"personal") => ipcRenderer.invoke("concept-vip:sms-cancel",scope),
  conceptVipRemove: (uid:string,scope?:"auto"|"personal") => ipcRenderer.invoke("concept-vip:remove",uid,scope),
  conceptVipQuery: (uid:string) => ipcRenderer.invoke("concept-vip:vip",uid),
  conceptVipHistory: (uid:string) => ipcRenderer.invoke("concept-vip:history",uid),
  conceptVipVerifyReceipt: (uid:string) => ipcRenderer.invoke("concept-vip:verify-receipt",uid),
  conceptVipBindDevice: (uid:string) => ipcRenderer.invoke("concept-vip:bind-device",uid),
  conceptVipMonitorView: () => ipcRenderer.invoke("concept-vip:monitor-view"),
  conceptVipMonitorSettings: (settings:import("../src/types/conceptVip").ConceptVipMonitorSettings) => ipcRenderer.invoke("concept-vip:monitor-settings",settings),
  conceptVipRunCheckin: (uids: string[]) => ipcRenderer.invoke("concept-vip:run-checkin", cloneIpcPayload(uids)),
  conceptVipCancelCheckin: () => ipcRenderer.invoke("concept-vip:cancel-checkin"),
  conceptVipRunState: () => ipcRenderer.invoke("concept-vip:run-state"),
  conceptVipTodayRecords: () => ipcRenderer.invoke("concept-vip:today-records"),
  conceptVipLogsToday: () => ipcRenderer.invoke("concept-vip:logs-today"),
  conceptVipLogsClear: () => ipcRenderer.invoke("concept-vip:logs-clear"),
  conceptVipCalendarMonth: (uid: string, month: string) => ipcRenderer.invoke("concept-vip:calendar-month", uid, month),
  conceptVipCalendarSync: (uid: string, month?: string) => ipcRenderer.invoke("concept-vip:calendar-sync", uid, month),
  conceptVipAutoSettingsGet: () => ipcRenderer.invoke("concept-vip:auto-settings-get"),
  conceptVipAutoSettingsSave: (settings: import("../src/types/conceptVip").ConceptVipAutoSettings) =>
    ipcRenderer.invoke("concept-vip:auto-settings-save", cloneIpcPayload(settings)),
  onConceptVipLogEvent: (cb: (event: import("../src/types/conceptVip").ConceptVipLogEvent) => void) =>
    on("concept-vip:log-event", cb),
  onConceptVipLogsCleared: (cb: () => void) => on("concept-vip:logs-cleared", cb),
  onConceptVipRunState: (cb: (state: import("../src/types/conceptVip").ConceptVipRunState) => void) =>
    on("concept-vip:run-state", cb),
  onConceptVipCheckinCompleted: (
    cb: (payload: import("../src/types/conceptVip").ConceptVipCheckinCompletedPayload) => void,
  ) => on("concept-vip:checkin-completed", cb),
  onConceptVipOpenPage: (cb: () => void) => on("concept-vip:open-page", cb),
  conceptVipRefreshStates: () => ipcRenderer.invoke("concept-vip:refresh-states"),
  conceptVipRefreshToken: (uid: string) =>
    ipcRenderer.invoke("concept-vip:refresh-token", uid),
  klPersonalProfile: () => ipcRenderer.invoke("concept-vip:personal-profile"),
  klPersonalClear: () => ipcRenderer.invoke("concept-vip:personal-clear"),
  contributionCapabilities: () => ipcRenderer.invoke("contribution:capabilities"),
  discoverContributionLeaderboard: () => ipcRenderer.invoke("contribution:discover-leaderboard"),
  contributionLeaderboard: () => ipcRenderer.invoke("contribution:leaderboard"),
  contributionStart: (input: import("../src/types/credentialContribution").ContributionStart) => ipcRenderer.invoke("contribution:start", cloneIpcPayload(input)),
  contributionStatus: (id: string, retry?:boolean) => ipcRenderer.invoke("contribution:status", id, retry),
  contributionSendSms: (id: string, phone: string) => ipcRenderer.invoke("contribution:sms-send", id, phone),
  contributionVerifySms: (id: string, code: string, selectedUserid?:string) => ipcRenderer.invoke("contribution:sms-verify", id, code, selectedUserid),
  contributionCancel: (id: string) => ipcRenderer.invoke("contribution:cancel", id),
  contributionRewards: (offset: number, source?: string) => ipcRenderer.invoke("contribution:rewards", offset, source),
  listMyCookieContributions: (offset:number) => ipcRenderer.invoke("cookie:contributions", offset),
  withdrawCookieContribution: (id:string,userId:string) => ipcRenderer.invoke("cookie:withdraw-contribution", id,userId),
  getUserCookie: (source: "kg" | "wy") => ipcRenderer.invoke("cookie:get-cookie", source),
  clearUserCookie: (source: "kg" | "wy") => ipcRenderer.invoke("cookie:clear-cookie", source),
  kgSendCaptcha: (payload: { mobile: string }) =>
    ipcRenderer.invoke("cookie:kg-send-captcha", cloneIpcPayload(payload)),
  kgLoginWithCode: (payload: { mobile: string; code: string; selectedUserid?:string }) =>
    ipcRenderer.invoke("cookie:kg-login-with-code", cloneIpcPayload(payload)),
  kgCancelLocalLogin: () => ipcRenderer.invoke("cookie:kg-cancel-local-login"),
  kgStartQrLogin: () => ipcRenderer.invoke("cookie:kg-start-qr-login"),
  kgCheckQrLogin: (payload: { loginId: string }) =>
    ipcRenderer.invoke("cookie:kg-check-qr-login", cloneIpcPayload(payload)),
  wyOpenLoginWindow: (payload: { mode: "pc" | "mobile" }) =>
    ipcRenderer.invoke("cookie:wy-open-login-window", cloneIpcPayload(payload)),
  getCookieAccountProfile: (payload: { source: "kg" | "wy" }) =>
    ipcRenderer.invoke("cookie:account-profile", cloneIpcPayload(payload)),
  refreshCookieAccount: (payload: { source: "kg" | "wy" }) =>
    ipcRenderer.invoke("cookie:refresh-account", cloneIpcPayload(payload)),
  getCookieRefreshState: () => ipcRenderer.invoke("cookie:refresh-state"),
  setCookieAutoRefresh: (enabled: boolean) =>
    ipcRenderer.invoke("cookie:set-auto-refresh", Boolean(enabled)),
  refreshAllCookieAccounts: () => ipcRenderer.invoke("cookie:refresh-all"),
  thirdPartyLoginStart: (payload: { source: "kg" | "kg-lite" | "wy" | "qq"; method: "qr" | "sms" }) =>
    ipcRenderer.invoke("third-party-login:start", cloneIpcPayload(payload)),
  thirdPartyLoginPoll: (sessionId: string) => ipcRenderer.invoke("third-party-login:poll", sessionId),
  thirdPartyLoginSendSms: (payload: { sessionId: string; phone: string }) =>
    ipcRenderer.invoke("third-party-login:send-sms", cloneIpcPayload(payload)),
  thirdPartyLoginVerifySms: (payload: { sessionId: string; code: string; selectedUserid?: string }) =>
    ipcRenderer.invoke("third-party-login:verify-sms", cloneIpcPayload(payload)),
  thirdPartyLoginCancel: (sessionId: string) => ipcRenderer.invoke("third-party-login:cancel", sessionId),
  getCookieDebugUserInfo: (source: "kg" | "wy") =>
    ipcRenderer.invoke("cookie:debug-user-info", source),
  exportCookieFiles: () => ipcRenderer.invoke("cookie:export-files"),
  getCookieUserPlaylists: (payload: {
    source: "kg" | "wy";
    page?: number;
    pageSize?: number;
    uid?: string | number;
    offset?: number;
  }) => ipcRenderer.invoke("cookie:user-playlists", cloneIpcPayload(payload)),
  getWyCloudSongs: (payload: {
    page?: number;
    pageSize?: number;
    offset?: number;
  }) => ipcRenderer.invoke("cookie:wy-cloud-songs", cloneIpcPayload(payload)),
};

const downloadApiIpc = {
  startDownloadTask: (payload: { song: any; qualityKey?: string; directory: string }) =>
    ipcRenderer.invoke("download:start", cloneIpcPayload(payload)),
  enqueueDownloads: (items: import("../src/types/download").DownloadEnqueueItem[], options?: import("../src/types/download").DownloadEnqueueOptions) => ipcRenderer.invoke("download:enqueue", cloneIpcPayload(items), cloneIpcPayload(options)),
  pauseDownload: (id: string) => ipcRenderer.invoke("download:pause", id),
  resumeDownload: (id: string) => ipcRenderer.invoke("download:resume", id),
  pauseAllDownloads: () => ipcRenderer.invoke("download:pause-all"),
  resumeAllDownloads: () => ipcRenderer.invoke("download:resume-all"),
  cancelDownload: (id: string) => ipcRenderer.invoke("download:cancel", id),
  retryDownload: (id: string) => ipcRenderer.invoke("download:retry", id),
  getDownloadDetail: (id: string) => ipcRenderer.invoke("download:detail", id),
  selectDownloadTaskDirectory: (id: string) => ipcRenderer.invoke("download:select-task-directory", id),
  previewDownloadDelete: (input: { targets?: import("../src/types/download").DownloadFileTarget[]; all?: boolean }) => ipcRenderer.invoke("download:delete-preview", cloneIpcPayload(input)),
  deleteDownloads: (input: { previewId: string; deleteFiles: boolean; confirmed?: boolean }) => ipcRenderer.invoke("download:delete", cloneIpcPayload(input)),
  getDownloadFileDetail: (target: import("../src/types/download").DownloadFileTarget) => ipcRenderer.invoke("download:file-detail", cloneIpcPayload(target)),
  revealDownloadFile: (target: import("../src/types/download").DownloadFileTarget) => ipcRenderer.invoke("download:reveal-file", cloneIpcPayload(target)),
  openDownloadDirectory: (target: import("../src/types/download").DownloadFileTarget) => ipcRenderer.invoke("download:open-directory", cloneIpcPayload(target)),
  repairDownloadFile: (target: import("../src/types/download").DownloadFileTarget) => ipcRenderer.invoke("download:repair", cloneIpcPayload(target)),
  repairDownloadFiles: (targets: import("../src/types/download").DownloadFileTarget[]) => ipcRenderer.invoke("download:repair-batch", cloneIpcPayload(targets)),
  listDownloadFiles: () => ipcRenderer.invoke("download:files"),
  listDownloadTasks: () => ipcRenderer.invoke("download:tasks"),
  listDownloadRecords: () => ipcRenderer.invoke("download:records"),
  listDownloadedSongs: () => ipcRenderer.invoke("download:songs"),
  getSongDownloadQuota: () => ipcRenderer.invoke("download:get-quota"),
  onDownloadChanged: (callback: (event: import("../src/types/download").DownloadChangeEvent) => void) =>
    on("download:changed", callback),
};

function normalizeError(error: unknown, context?: Record<string, unknown>) {
  const safeContext = context ? safeCloneForLog(context) : undefined;
  const fallback = String(error);
  if (error instanceof Error) {
    return {
      name: error.name,
      message: error.message,
      stack: error.stack,
      context: safeContext,
      time: new Date().toISOString(),
    };
  }
  if (typeof error === "object" && error !== null) {
    const value = error as Record<string, unknown>;
    // 已是结构化 RendererErrorReportPayload 时完整透传所有定位字段
    const mergedContext =
      value.context && typeof value.context === "object" && !Array.isArray(value.context)
        ? safeCloneForLog({ ...(value.context as Record<string, unknown>), ...(safeContext ?? {}) })
        : safeContext;
    return {
      ...(typeof value.process === "string" ? { process: value.process } : {}),
      ...(typeof value.event === "string" ? { event: value.event } : {}),
      ...(typeof value.level === "string" ? { level: value.level } : {}),
      name: String(value.name || "Error"),
      message: String(value.message || fallback),
      stack: typeof value.stack === "string" ? value.stack : "",
      ...(typeof value.code === "string" || typeof value.code === "number" ? { code: value.code } : {}),
      ...(typeof value.status === "number" ? { status: value.status } : {}),
      ...(value.cause && typeof value.cause === "object" ? { cause: safeCloneForLog(value.cause) } : {}),
      ...(typeof value.ipcMethod === "string" ? { ipcMethod: value.ipcMethod } : {}),
      ...(typeof value.ipcChannel === "string" ? { ipcChannel: value.ipcChannel } : {}),
      ...(Array.isArray(value.uncloneableArgs) ? { uncloneableArgs: safeCloneForLog(value.uncloneableArgs) } : {}),
      ...(typeof value.route === "string" ? { route: value.route } : {}),
      ...(typeof value.component === "string" ? { component: value.component } : {}),
      ...(typeof value.vueInfo === "string" ? { vueInfo: value.vueInfo } : {}),
      ...(typeof value.filename === "string" ? { filename: value.filename } : {}),
      ...(typeof value.lineno === "number" ? { lineno: value.lineno } : {}),
      ...(typeof value.colno === "number" ? { colno: value.colno } : {}),
      context: mergedContext,
      time: typeof value.time === "string" ? value.time : new Date().toISOString(),
    };
  }
  return {
    name: "Error",
    message: fallback,
    stack: "",
    context: safeContext,
    time: new Date().toISOString(),
  };
}

function safeCloneForLog<T>(value: T): T | undefined {
  try {
    return JSON.parse(JSON.stringify(value));
  } catch {
    return undefined;
  }
}

const utilsIpc = {
  getColorFromUrl: (url: string) => ipcRenderer.invoke("utils:get-color-from-url", url),
};

const listenTogetherIpc = {
  getListenTogetherConfig: () => ipcRenderer.invoke("listen-together:get-config"),
  createListenTogetherRoom: (payload: {
    roomName: string;
    roomId?: string;
    maxPeople?: number;
    memberOperation: boolean;
    replaceExisting?: boolean;
  }) => ipcRenderer.invoke("listen-together:create-room", cloneIpcPayload(payload)),
  getListenTogetherRoom: (roomId: string) =>
    ipcRenderer.invoke("listen-together:get-room", roomId),
  connectListenTogetherSocket: () => ipcRenderer.invoke("listen-together:connect-socket"),
  disconnectListenTogetherSocket: () => ipcRenderer.invoke("listen-together:disconnect-socket"),
  emitListenTogetherCommand: (command: { type: string; roomId: string } & Record<string, unknown>) =>
    ipcRenderer.invoke("listen-together:emit", cloneIpcPayload(command)),
  onListenTogetherConnectionState: (callback: (event: unknown) => void) =>
    on("listen-together:connection", callback),
  onListenTogetherBroadcast: (callback: (message: unknown) => void) =>
    on("listen-together:broadcast", callback),
  onListenTogetherInvite: (callback: (invite: unknown) => void) =>
    on("listen-together:invite", callback),
};

const debugIpc = {
  isDevelopmentRuntime: () => ipcRenderer.invoke("debug:is-development-runtime"),
  getProcessMetrics: () => ipcRenderer.invoke("debug:process-metrics"),
};

const clientLogsIpc = {
  getClientLogStats: (legacy?:boolean) => ipcRenderer.invoke("client-logs:stats",legacy),
  listClientLogs: (query?: import("../src/types/clientLogs").ClientLogQuery) => ipcRenderer.invoke("client-logs:list",cloneIpcPayload(query??{})),
  uploadClientLogs: () => ipcRenderer.invoke("client-logs:upload"),
  clearClientLogs: () => ipcRenderer.invoke("client-logs:clear"),
  getClientLogDetail:(id:string,legacy?:boolean)=>ipcRenderer.invoke("client-logs:detail",id,legacy),
  getClientLogTrace:(id:string,legacy?:boolean)=>ipcRenderer.invoke("client-logs:trace",id,legacy),
  uploadClientLogTrace:(id:string)=>ipcRenderer.invoke("client-logs:upload-trace",id),
  exportClientLogs: (format?:"json"|"zip",query?:import("../src/types/clientLogs").ClientLogQuery) => ipcRenderer.invoke("client-logs:export",format,cloneIpcPayload(query??{})),
};

const cloudMusicIpc = {
  getCloudMusicSummary: () => ipcRenderer.invoke("cloud-music:summary"),
  searchCloudMusic: (input: { keyword?: string; offset?: number; limit?: number }) =>
    ipcRenderer.invoke("cloud-music:search", cloneIpcPayload(input)),
  getCloudMusicTrack: (uuid: string) =>
    ipcRenderer.invoke("cloud-music:detail", uuid),
  createCloudMusicSubmitSession: (input: any) =>
    ipcRenderer.invoke("cloud-music:submit:create-session", cloneIpcPayload(input)),
  reserveCloudMusicSubmitAsset: (payload: { uuid: string; input: any }) =>
    ipcRenderer.invoke("cloud-music:submit:reserve-asset", cloneIpcPayload(payload)),
  cloudMusicUploadR2Blob: (payload: { id: string; data: ArrayBuffer; partNumber: number | null }) =>
    ipcRenderer.invoke("cloud-music:submit:upload-r2-blob", payload),
  completeCloudMusicSubmitAsset: (payload: { uuid: string; kind: "audio" | "cover-uploaded" | "lyrics" }) =>
    ipcRenderer.invoke("cloud-music:submit:complete-asset", cloneIpcPayload(payload)),
  removeCloudMusicSubmitCover: (payload: { uuid: string }) =>
    ipcRenderer.invoke("cloud-music:submit:remove-cover", cloneIpcPayload(payload)),
  saveCloudMusicSubmission: (payload: { uuid: string; input: any }) =>
    ipcRenderer.invoke("cloud-music:submit:save", cloneIpcPayload(payload)),
  getMyCloudMusicSubmissions: (payload?: { offset?: number; limit?: number }) =>
    ipcRenderer.invoke("cloud-music:submit:my-history", cloneIpcPayload(payload)),
  resubmitCloudMusicTrack: (payload: { uuid: string; input: any }) =>
    ipcRenderer.invoke("cloud-music:submit:resubmit", cloneIpcPayload(payload)),
};

const listeningIpc = {
  observeListeningPlayback: (observation: any) =>
    ipcRenderer.send("listening:observe", cloneIpcPayload(observation)),
  getListeningSummary: (options?: { forceRefresh?: boolean }) =>
    ipcRenderer.invoke("listening:summary", cloneIpcPayload(options)),
  getListeningInsights: (days?: 7 | 30) => ipcRenderer.invoke("listening:insights", days),
  getListeningTracks: (payload?: import("../src/types/listening").ListeningTrackQuery) =>
    ipcRenderer.invoke("listening:tracks", cloneIpcPayload(payload ?? {})),
  onListeningSummaryUpdated: (
    callback: (payload: { accountId: string; summary: import("../src/types/listening").ListeningSummary }) => void,
  ) => on("listening:summary-updated", callback),
};

const playerControlsIpc = {
  startPlayerControlsTracking: () => ipcRenderer.send("player-controls:tracking:start"),
  stopPlayerControlsTracking: () => ipcRenderer.send("player-controls:tracking:stop"),
  notifyPlayerControlsInteraction: () => ipcRenderer.send("player-controls:interaction"),
  onPlayerControlsVisibility: (
    callback: (event: import("../src/types/playerControls").PlayerControlsVisibilityEvent) => void,
  ) => on("player-controls:visibility", callback),
};

const qaIpc = {
  getQaPublicList: (query?: import("../src/types/qa").QaListQuery) =>
    ipcRenderer.invoke("qa:list", cloneIpcPayload(query ?? {})),
  getQaItemDetail: (id: string) => ipcRenderer.invoke("qa:detail", id),
  getQaItemComments: (id: string, query?: import("../src/types/qa").QaPageQuery) =>
    ipcRenderer.invoke("qa:comments", cloneIpcPayload({ id, ...(query ?? {}) })),
  getQaCommentReplies: (commentId: string, query?: import("../src/types/qa").QaPageQuery) =>
    ipcRenderer.invoke("qa:replies", cloneIpcPayload({ commentId, ...(query ?? {}) })),
  submitQaQuestion: (input: import("../src/types/qa").QaSubmitQuestionInput) =>
    ipcRenderer.invoke("qa:submit-question", cloneIpcPayload(input)),
  getMyQaQuestions: (query?: import("../src/types/qa").QaPageQuery) =>
    ipcRenderer.invoke("qa:my-questions", cloneIpcPayload(query ?? {})),
  getMyQaQuestionDetail: (id: string) => ipcRenderer.invoke("qa:my-question-detail", id),
  postQaComment: (id: string, input: import("../src/types/qa").QaPostCommentInput) =>
    ipcRenderer.invoke("qa:post-comment", cloneIpcPayload({ id, input })),
};

const customSourceIpc = {
  customSourceList: () => ipcRenderer.invoke("custom-source:list"),
  customSourceConfigureDownload: (mode:import("./customSource/types").ProviderMode) => ipcRenderer.invoke("custom-source:configure-download",mode),
  customSourceConfigure: (enabled:boolean, mode:import("./customSource/types").ProviderMode) => ipcRenderer.invoke("custom-source:configure",enabled,mode),
  customSourceSetEnabled: (id:string, enabled:boolean) => ipcRenderer.invoke("custom-source:set-enabled",id,enabled),
  customSourceReorder: (ids:string[]) => ipcRenderer.invoke("custom-source:reorder",cloneIpcPayload(ids)),
  customSourcePreviewFile: (updateId?:string) => ipcRenderer.invoke("custom-source:preview-file",updateId),
  customSourcePreviewUrl: (url:string,updateId?:string) => ipcRenderer.invoke("custom-source:preview-url",url,updateId),
  customSourceCheckUpdate: (id:string) => ipcRenderer.invoke("custom-source:check-update",id),
  customSourcePreviewRollback: (id:string) => ipcRenderer.invoke("custom-source:preview-rollback",id),
  customSourceConfirm: (token:string) => ipcRenderer.invoke("custom-source:confirm",token),
  customSourceCancel: (token:string) => ipcRenderer.invoke("custom-source:cancel",token),
  customSourceDelete: (id:string) => ipcRenderer.invoke("custom-source:delete",id),
  customSourceReadCode: (id:string) => ipcRenderer.invoke("custom-source:read-code",id),
  customSourceTest: (id:string) => ipcRenderer.invoke("custom-source:test",id),
  customSourceExport: (id:string) => ipcRenderer.invoke("custom-source:export",id),
  onCustomSourceChanged: (callback:(revision:number)=>void) => on("custom-source:changed",callback),
};

const notificationIpc = {
  getNotificationSummary: (fresh = false) =>
    ipcRenderer.invoke("notifications:summary", Boolean(fresh)),
  listNotifications: (query?: import("../src/types/notification").NotificationListQuery) =>
    ipcRenderer.invoke("notifications:list", cloneIpcPayload(query ?? {})),
  getNotificationDetail: (id: string, markRead = true) =>
    ipcRenderer.invoke("notifications:detail", cloneIpcPayload({ id, markRead })),
  markNotificationRead: (id: string) =>
    ipcRenderer.invoke("notifications:mark-read", id),
  markAllNotificationsRead: (category?: import("../src/types/notification").NotificationCategory | "all") =>
    ipcRenderer.invoke("notifications:mark-all-read", category),
  appealNotification20028: (credentialId: string, notificationId?: string) =>
    ipcRenderer.invoke("notifications:appeal-20028", cloneIpcPayload({ credentialId, notificationId })),
};

const imIpc = {
  getImConfig: () => ipcRenderer.invoke("im:get-config"),
  ensureImAuthorConversation: () => ipcRenderer.invoke("im:ensure-author-conversation"),
  listImConversations: (params?: { offset?: number; limit?: number; archived?: boolean; keyword?: string }) =>
    ipcRenderer.invoke("im:list-conversations", cloneIpcPayload(params ?? {})),
  listImMessages: (params: {
    conversationId: string;
    offset?: number;
    limit?: number;
    snapshotSeq?: number;
    afterSeq?: number;
  }) => ipcRenderer.invoke("im:list-messages", cloneIpcPayload(params)),
  sendImMessage: (params: {
    conversationId: string;
    clientMessageId: string;
    content?: string;
    messageType?: import("../src/types/im").ImMessageType;
    fileId?: string;
    isOriginal?: boolean;
  }) => ipcRenderer.invoke("im:send-message", cloneIpcPayload(params)),
  moderateImMessage: (params: {
    conversationId: string;
    messageId: string;
    action: import("../src/types/im").ImMessageModerationAction;
  }) => ipcRenderer.invoke("im:moderate-message", cloneIpcPayload(params)),
  markImConversationRead: (params: { conversationId: string; throughSeq: number }) =>
    ipcRenderer.invoke("im:mark-read", cloneIpcPayload(params)),
  getImUnreadSummary: () => ipcRenderer.invoke("im:get-unread"),
  muteImUser: (params: { userId: string; mutedUntil?: number | null; reason?: string }) =>
    ipcRenderer.invoke("im:mute-user", cloneIpcPayload(params)),
  unmuteImUser: (userId: string) => ipcRenderer.invoke("im:unmute-user", userId),
  getImUserDetail: (userId: string) => ipcRenderer.invoke("im:get-user-detail", userId),
  connectImSocket: () => ipcRenderer.invoke("im:connect-socket"),
  disconnectImSocket: () => ipcRenderer.invoke("im:disconnect-socket"),
  syncImSocket: (params?: { offset?: number; limit?: number }) =>
    ipcRenderer.invoke("im:sync-socket", cloneIpcPayload(params ?? {})),
  setImViewState: (payload: { modalOpen?: boolean; activeConversationId?: string }) =>
    ipcRenderer.send("im:set-view-state", cloneIpcPayload(payload)),
  pickImLocalFile: () => ipcRenderer.invoke("im:pick-file"),
  uploadImAttachment: (input: {
    uploadId: string;
    conversationId: string;
    kind: "image" | "file";
    fileName: string;
    mimeType: string;
    data?: ArrayBuffer;
    filePath?: string;
    sendOriginal?: boolean;
    policy?: Partial<import("../src/types/im").ImAttachmentPolicyDto> | null;
  }) => ipcRenderer.invoke("im:upload-attachment", input),
  handleImAttachmentFileAction: (params: {
    url: string;
    fileName: string;
    fileId?: string;
    action: "open" | "reveal" | "save-as";
  }) => ipcRenderer.invoke("im:attachment-file-action", cloneIpcPayload(params)),
  onImConnection: (callback: (event: import("../src/types/im").ImConnectionEvent) => void) =>
    on("im:connection", callback),
  onImEvent: (callback: (payload: import("../src/types/im").ImServerPushEvent) => void) =>
    on("im:event", callback),
  onImUploadProgress: (callback: (payload: import("../src/types/im").ImUploadProgressEvent) => void) =>
    on("im:upload-progress", callback),
  onImOpenConversation: (callback: (payload: { conversationId: string }) => void) =>
    on("im:open-conversation", callback),
  onImInAppNotify: (callback: (payload: import("../src/types/im").ImInAppNotifyPayload) => void) =>
    on("im:in-app-notify", callback),
};

const lanLinkIpc = {
  lanLinkClockUs: () => ipcRenderer.invoke("lan-link:clock-us"),
  lanLinkGetState: () => ipcRenderer.invoke("lan-link:get-state"),
  lanLinkStartHost: (pinRequired?: boolean) => ipcRenderer.invoke("lan-link:start-host", pinRequired),
  lanLinkStop: () => ipcRenderer.invoke("lan-link:stop"),
  lanLinkStartScan: () => ipcRenderer.invoke("lan-link:start-scan"),
  lanLinkStopScan: () => ipcRenderer.invoke("lan-link:stop-scan"),
  lanLinkConnect: (params: { hostIp: string; wsPort: number; pin?: string | null; deviceOffsetMs?: number; hostIdHint?: string }) =>
    ipcRenderer.invoke("lan-link:connect", params),
  lanLinkDisconnect: () => ipcRenderer.invoke("lan-link:disconnect"),
  lanLinkSetPinPolicy: (payload: { pinRequired: boolean; pinCode?: string }) =>
    ipcRenderer.invoke("lan-link:set-pin-policy", payload),
  lanLinkRegenPin: () => ipcRenderer.invoke("lan-link:regen-pin"),
  lanLinkUpdateSyncConfig: (partial: Partial<import("../src/types/lanLink").LanLinkSyncConfig>) =>
    ipcRenderer.invoke("lan-link:update-sync-config", partial),
  lanLinkSetCalibrationTone: (enabled: boolean) => ipcRenderer.invoke("lan-link:set-calibration-tone", enabled),
  lanLinkControlClient: (payload: { clientId: string; muted?: boolean; volume?: number; deviceOffsetMs?: number }) =>
    ipcRenderer.invoke("lan-link:control-client", payload),
  lanLinkKickClient: (clientId: string) => ipcRenderer.invoke("lan-link:kick-client", clientId),
  lanLinkSetClientOffset: (offsetMs: number) => ipcRenderer.invoke("lan-link:set-client-offset", offsetMs),
  lanLinkSetClientMuted: (muted: boolean) => ipcRenderer.invoke("lan-link:set-client-muted", muted),
  lanLinkUpdateTrack: (payload: { track: any; resetStream?: boolean }) =>
    ipcRenderer.invoke("lan-link:update-track", payload),
  lanLinkUpdatePlayback: (payload: { status: string; positionMs: number; playbackRate?: number; resetReason?: string }) =>
    ipcRenderer.invoke("lan-link:update-playback", payload),
  lanLinkSendHostPcm: (pcm: Uint8Array, sampleCount?: number, playAtHostUs?: number, epoch?: number) =>
    ipcRenderer.send("lan-link:host-pcm", pcm, sampleCount, playAtHostUs, epoch),
  lanLinkSendClientMetrics: (telemetry: any) => ipcRenderer.send("lan-link:client-metrics", telemetry),
  onLanLinkStateChanged: (callback: (snapshot: any) => void) => on("lan-link:state-changed", callback),
  onLanLinkClientStreamReset: (callback: (payload: any) => void) => on("lan-link:client-stream-reset", callback),
  onLanLinkClientAudioFrame: (callback: (frame: any) => void) => on("lan-link:client-audio-frame", callback),
};

const lyricFontIpc = {
  lyricFontGetState: () => ipcRenderer.invoke("lyric-font:get-state"),
  lyricFontRefreshCatalog: () => ipcRenderer.invoke("lyric-font:refresh-catalog"),
  lyricFontDownload: (item: import("../src/types/lyricFont").RemoteLyricFontItem) =>
    ipcRenderer.invoke("lyric-font:download", item),
  lyricFontImportLocal: () => ipcRenderer.invoke("lyric-font:import-local"),
  lyricFontSelect: (fontId: string) => ipcRenderer.invoke("lyric-font:select", fontId),
  lyricFontDelete: (fontId: string) => ipcRenderer.invoke("lyric-font:delete", fontId),
  lyricFontReadActiveBinary: () => ipcRenderer.invoke("lyric-font:read-active-binary"),
  onLyricFontChanged: (callback: (snapshot: import("../src/types/lyricFont").LyricFontStateSnapshot) => void) =>
    on("lyric-font:changed", callback),
  onLyricFontDownloadProgress: (callback: (payload: { fontId: string; progress: number }) => void) =>
    on("lyric-font:download-progress", callback),
};

const audioMatchIpc = {
  matchAudioPcm: (payload: import("../src/types/audioMatch").AudioMatchRequest) =>
    ipcRenderer.invoke("audio-match:match", cloneIpcPayload(payload)),
  listAudioMatchHistory: () => ipcRenderer.invoke("audio-match:history-list"),
  addAudioMatchHistory: (track: import("../src/types/audioMatch").AudioMatchTrack) =>
    ipcRenderer.invoke("audio-match:history-add", cloneIpcPayload(track)),
  removeAudioMatchHistory: (recordId: string) =>
    ipcRenderer.invoke("audio-match:history-remove", recordId),
  clearAudioMatchHistory: () => ipcRenderer.invoke("audio-match:history-clear"),
};

const fmApiIpc = {
  fmGetKgScenes: () => ipcRenderer.invoke("fm:kg-scenes"),
  fmGetKgSceneSongs: (tagId: number) => ipcRenderer.invoke("fm:kg-scene-songs", tagId),
  fmGetKgCatalog: (forceRefresh?: boolean) => ipcRenderer.invoke("fm:kg-catalog", forceRefresh),
  fmGetKgStationSongs: (payload: { fmId: string; fmType?: number; offset?: number; size?: number }) =>
    ipcRenderer.invoke("fm:kg-station-songs", cloneIpcPayload(payload)),
  fmGetWyPersonal: (payload: {
    mode: import("../src/types/fm").WyFmMoodKey | "SCENE_RCMD";
    submode?: import("../src/types/fm").WyFmSceneKey;
  }) => ipcRenderer.invoke("fm:wy-personal", cloneIpcPayload(payload)),
  fmGetWySportBpm: (bpm: number) => ipcRenderer.invoke("fm:wy-sport-bpm", bpm),
  fmGetWyStyleConfigs: () => ipcRenderer.invoke("fm:wy-style-configs"),
  fmGetWyStyleSongs: (payload: { categoryId: number; tagId: number }) =>
    ipcRenderer.invoke("fm:wy-style-songs", cloneIpcPayload(payload)),
  fmGetQqGuess: () => ipcRenderer.invoke("fm:qq-guess"),
  fmGetQqSimilar: (seedSong: import("../src/types/song").Song) =>
    ipcRenderer.invoke("fm:qq-similar", cloneIpcPayload(seedSong)),
};

const rankingApiIpc = {
  rankingGetHub: (source: import("../src/types/ranking").RankingSource, forceRefresh?: boolean) =>
    ipcRenderer.invoke("ranking:hub", source, forceRefresh),
  rankingGetDetail: (payload: {
    source: import("../src/types/ranking").RankingSource;
    id: string;
    secondaryId?: number;
    page?: number;
    pageSize?: number;
    updateText?: string;
    updateCycleSec?: number;
    isHistoricalVol?: boolean;
    forceRefresh?: boolean;
  }) => ipcRenderer.invoke("ranking:detail", cloneIpcPayload(payload)),
  rankingGetKgVols: (payload: { rankId: string; rankCid?: number; forceRefresh?: boolean }) =>
    ipcRenderer.invoke("ranking:kg-vols", cloneIpcPayload(payload)),
  rankingGetKgNewSongs: (payload: {
    tab: import("../src/types/ranking").KgNewSongTab;
    page?: number;
    pageSize?: number;
    forceRefresh?: boolean;
  }) => ipcRenderer.invoke("ranking:kg-new-songs", cloneIpcPayload(payload)),
  rankingGetWyNewSongs: (payload?: {
    type?: import("../src/types/ranking").WyNewSongArea;
    forceRefresh?: boolean;
  }) => ipcRenderer.invoke("ranking:wy-new-songs", cloneIpcPayload(payload ?? {})),
  rankingGetWyArtists: (forceRefresh?: boolean) =>
    ipcRenderer.invoke("ranking:wy-artists", Boolean(forceRefresh)),
  rankingGetWyNewAlbums: (forceRefresh?: boolean) =>
    ipcRenderer.invoke("ranking:wy-new-albums", Boolean(forceRefresh)),
  rankingGetWyNewAlbumsCatalog: (forceRefresh?: boolean) =>
    ipcRenderer.invoke("ranking:wy-new-albums-catalog", Boolean(forceRefresh)),
};

contextBridge.exposeInMainWorld("electronAPI", {
  ...rankingApiIpc,
  ...fmApiIpc,
  ...audioMatchIpc,
  ...lyricFontIpc,
  ...customSourceIpc,
  ...windowIpc,
  ...startupIpc,
  ...updaterIpc,
  ...logIpc,
  ...desktopLyricIpc,
  ...systemIpc,
  ...qaIpc,
  ...notificationIpc,
  ...accountIpc,
  ...directMessageIpc,
  ...imIpc,
  ...syncIpc,
  ...shareIpc,
  ...musicApiIpc,
  ...artistApiIpc,
  ...thirdPartyFavIpc,
  ...cookieApiIpc,
  ...downloadApiIpc,
  ...mediaCacheIpc,
  ...settingsIpc,
  ...playlistCoverIpc,
  ...shortcutIpc,
  ...libraryIpc,
  ...utilsIpc,
  ...listenTogetherIpc,
  ...lanLinkIpc,
  ...debugIpc,
  ...clientLogsIpc,
  ...cloudMusicIpc,
  ...listeningIpc,
  ...playerControlsIpc,
  ...lowPowerIpc,
});
