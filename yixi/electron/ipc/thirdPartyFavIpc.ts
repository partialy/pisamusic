import { ipcMain } from "electron";
import {
  THIRD_PARTY_FAVORITE_SOURCES,
  type ThirdPartyFavoriteSource,
} from "../../src/types/thirdPartyFavorites";
import { onCookieStoreChanged } from "../cookie/cookieStore";
import { onQqSessionChanged } from "../cookie/qqWebLogin";
import {
  getThirdPartyFavoriteSnapshot,
  getThirdPartyFavoriteSummaries,
  handleThirdPartyCredentialChanged,
  refreshThirdPartyFavoritesIfDue,
  refreshThirdPartyFavoritesNow,
} from "../thirdPartyFav/service";

let registered = false;

function assertSource(raw: unknown): ThirdPartyFavoriteSource {
  if (typeof raw === "string" && (THIRD_PARTY_FAVORITE_SOURCES as readonly string[]).includes(raw)) {
    return raw as ThirdPartyFavoriteSource;
  }
  throw new Error("不支持的三方红心音源");
}

export function setupThirdPartyFavIpc() {
  if (registered) return;
  registered = true;

  onCookieStoreChanged((source) => {
    if (source === "kg" || source === "wy") {
      handleThirdPartyCredentialChanged(source);
    }
  });
  onQqSessionChanged(() => {
    handleThirdPartyCredentialChanged("qq");
  });

  ipcMain.handle("third-party-fav:summaries", () => getThirdPartyFavoriteSummaries());
  ipcMain.handle("third-party-fav:snapshot", (_event, source: unknown) =>
    getThirdPartyFavoriteSnapshot(assertSource(source)),
  );
  ipcMain.handle("third-party-fav:refresh-if-due", (_event, source: unknown) =>
    refreshThirdPartyFavoritesIfDue(assertSource(source)),
  );
  ipcMain.handle("third-party-fav:refresh-now", (_event, source: unknown) =>
    refreshThirdPartyFavoritesNow(assertSource(source)),
  );
}
