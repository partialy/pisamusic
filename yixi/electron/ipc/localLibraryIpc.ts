import { ipcMain } from "electron";
import { listLocalPlaybackKeys } from "../localLibrary/localPlaybackLibrary";
import { resolveLocalSongOrigin } from "../localLibrary/localSongOrigin";
import {
  getOnlineLyricMatch, listLocalLyricMatchKeys, removeLocalLyricMatch, removeOnlineLyricMatch,
  saveLocalLyricMatch, saveOnlineLyricMatch,
} from "../localLibrary/localLyricMatchService";
import { localMediaMatchEnabled,getMediaMatchTask,startMediaMatchTask,controlMediaMatchTask,getMediaMatchStorage,clearMediaMatchStorage,searchMediaMatchReview,previewMediaMatchCandidate,confirmMediaMatchCandidate } from "../localLibrary/batchMediaMatch";
import {
  getLocalLibraryScanStatus,
  getLocalSongCover,
  listLocalSongs,
  removeLocalSongFromList,
  refreshLocalLibrary,
} from "../localLibrary/localLibraryService";

let registered = false;

export function setupLocalLibraryIpc() {
  if (registered) return;
  registered = true;
  ipcMain.handle("library:local:lyric-match:list-keys", () => listLocalLyricMatchKeys());
  ipcMain.handle("library:local:lyric-match:save", (_event, input) => saveLocalLyricMatch(input));
  ipcMain.handle("library:local:lyric-match:remove", (_event, input) => removeLocalLyricMatch(input));
  ipcMain.handle("library:online:lyric-match:get", (_event, input) => getOnlineLyricMatch(input));
  ipcMain.handle("library:online:lyric-match:save", (_event, input) => saveOnlineLyricMatch(input));
  ipcMain.handle("library:online:lyric-match:remove", (_event, input) => removeOnlineLyricMatch(input));
  ipcMain.handle('library:local:match-enabled',()=>localMediaMatchEnabled());
  ipcMain.handle("library:local:media-task:get",()=>getMediaMatchTask());
  ipcMain.handle("library:local:media-task:start",(_event,input)=>startMediaMatchTask(input));
  ipcMain.handle("library:local:media-task:control",(_event,id,action)=>controlMediaMatchTask(id,action));
  ipcMain.handle("library:local:media-task:storage",()=>getMediaMatchStorage());
  ipcMain.handle("library:local:media-task:clear-auto",()=>clearMediaMatchStorage());
  ipcMain.handle("library:local:media-task:search",(_event,taskId,itemId,keyword)=>searchMediaMatchReview(taskId,itemId,keyword));
  ipcMain.handle("library:local:media-task:preview",(_event,input)=>previewMediaMatchCandidate(input));
  ipcMain.handle("library:local:media-task:confirm",(_event,input)=>confirmMediaMatchCandidate(input));

  ipcMain.handle("library:local:songs:list", () => {
    return listLocalSongs();
  });
  ipcMain.handle("library:local:playback-keys", () => listLocalPlaybackKeys());
  ipcMain.handle("library:local:song-origin", (_event, id: unknown) => resolveLocalSongOrigin(id));

  ipcMain.handle("library:local:scan-status", () => {
    return getLocalLibraryScanStatus();
  });

  ipcMain.handle("library:local:refresh", () => {
    return refreshLocalLibrary();
  });

  ipcMain.handle("library:local:cover", (_event, filePath: string) => {
    return getLocalSongCover(filePath);
  });

  ipcMain.handle("library:local:songs:remove", (_event, payload: { filePath?: string; deleteFile?: boolean; localId?: string; fileId?: string }) => {
    return removeLocalSongFromList(payload);
  });
}
