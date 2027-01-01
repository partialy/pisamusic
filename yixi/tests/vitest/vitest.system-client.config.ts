import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["electron/system/encryption.test.ts", "electron/system/bootstrapGatewayCache.test.ts", "electron/system/requestHeaders.test.ts", "electron/system/desktopMachineId.test.ts", "src/store/feedbackUnread.test.ts", "electron/system/startupRefreshCoordinator.test.ts", "src/components/home/announcementRead.test.ts", "src/musicQuality/permissionRuntime.test.ts", "electron/system/userPermissionsRefresh.test.ts"],
    environment: "node",
  },
});
