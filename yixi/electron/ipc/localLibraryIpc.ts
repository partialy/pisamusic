import { ipcMain } from "electron";
import { listLocalLyricMatchKeys, saveLocalLyricMatch, removeLocalLyricMatch } from "../localLibrary/localLyricMatchService";
import {batchMatchLocalMedia,localMediaMatchEnabled} from "../localLibrary/batchMediaMatch";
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
  ipcMain.handle('library:local:match-enabled',()=>localMediaMatchEnabled());
  ipcMain.handle('library:local:batch-match',(_event,ids)=>batchMatchLocalMedia(ids));

  ipcMain.handle("library:local:songs:list", () => {
    return listLocalSongs();
  });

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
