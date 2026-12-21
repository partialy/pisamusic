import { BrowserWindow, ipcMain } from "electron";
import {
  deleteLyricFont,
  downloadLyricFont,
  getLyricFontState,
  importLocalLyricFont,
  readActiveLyricFontBinary,
  refreshLyricFontCatalog,
  selectLyricFont,
} from "../lyricFonts/lyricFontService";
import type { RemoteLyricFontItem } from "../../src/types/lyricFont";

let registered = false;

export function setupLyricFontIpc() {
  if (registered) return;
  registered = true;

  ipcMain.handle("lyric-font:get-state", () => getLyricFontState());
  ipcMain.handle("lyric-font:refresh-catalog", () => refreshLyricFontCatalog());
  ipcMain.handle("lyric-font:download", (event, item: RemoteLyricFontItem) =>
    downloadLyricFont(item, (progress) => {
      if (!event.sender.isDestroyed()) {
        event.sender.send("lyric-font:download-progress", { fontId: item.id, progress });
      }
    })
  );
  ipcMain.handle("lyric-font:import-local", (event) =>
    importLocalLyricFont(BrowserWindow.fromWebContents(event.sender))
  );
  ipcMain.handle("lyric-font:select", (_event, fontId: string) => selectLyricFont(fontId));
  ipcMain.handle("lyric-font:delete", (_event, fontId: string) => deleteLyricFont(fontId));
  ipcMain.handle("lyric-font:read-active-binary", () => readActiveLyricFontBinary());
}
