import { resolve } from "path";
import { defineConfig } from "vitest/config";

export default defineConfig({
  resolve: {
    alias: {
      "@": resolve(__dirname, "../../src"),
    },
  },
  test: {
    include: [
      "electron/credentialContribution/leaderboardHelper.test.ts",
      "electron/credentialContribution/localLogin.test.ts",
      "electron/login/**/*.test.ts",
      "src/views/credentialContribution/fireflyRules.test.ts",
      "src/utils/sidebarIconColor.test.ts",
      "src/utils/sidebarBuiltin.test.ts",
    ],
    environment: "node",
  },
});
