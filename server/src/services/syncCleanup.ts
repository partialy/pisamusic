import { cleanupAuthGuardHistory } from "./authGuardCleanup";
import { cleanupPlaylistCovers } from "./playlistCoverCleanup";
import { configManager } from "../config/configManager";
import { readOperationState, trackBusinessRequest } from "../operations/maintenance";
import { isInstallationReady } from "./setupService";
import { retryCloudMusicDeletions } from "./cloudMusic/cloudMusicAdminService";
import { cleanupUnattachedFeedbackImages } from "./feedbackImageService";
import { cleanupExpiredStorageUploads } from "./storage/storageUploads";
import { cleanupSyncHistory } from "./syncService";
let started = false;
/** 后台清理与业务维护门禁共存；不在模块加载时访问数据库。 */
export function startSyncCleanup(): void {
  if (started)
    return;
  started = true;
  let running = false, lastDay = "";
  const tick = async () => {
    if (running || !configManager.isInitialized() || readOperationState().maintenance || !await isInstallationReady())
      return;
    const day = new Date().toISOString().slice(0, 10);
    running = true;
    const release = trackBusinessRequest();
    try {
      if (!readOperationState().maintenance) {
        await cleanupExpiredStorageUploads();
        if (!readOperationState().maintenance) await cleanupUnattachedFeedbackImages();
        if (!readOperationState().maintenance) await retryCloudMusicDeletions();
        if (day === lastDay || readOperationState().maintenance) return;
        await cleanupSyncHistory();
        if (!readOperationState().maintenance) await cleanupPlaylistCovers();
        if (!readOperationState().maintenance) await cleanupAuthGuardHistory();
        lastDay = day;
      }
    }
    catch (error) {
      console.error("[sync] 历史清理失败", error);
    }
    finally {
      release();
      running = false;
    }
  };
  const timer = setInterval(() => { void tick().catch(error => console.error("[sync] 清理门禁失败", error)); }, 3600000);
  timer.unref();
}
