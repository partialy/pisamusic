import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["electron/system/requestHeaders.test.ts", "src/store/feedbackUnread.test.ts", "electron/system/startupRefreshCoordinator.test.ts"],
    environment: "node",
  },
});
