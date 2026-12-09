import { app } from "electron";

// Main-process gates are also checked by the privileged operation, not just its UI.
export function releaseFeatures() {
  return { batchLocalMediaMatch: !app.isPackaged, personalCloudUpload: !app.isPackaged };
}
