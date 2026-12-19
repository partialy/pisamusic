import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: [
      "electron/music/qqNative.test.ts",
      "electron/cookie/qqWebLoginPolicy.case.mjs",
      "electron/login/proxySourceLogin.test.ts",
    ],
    environment: "node",
  },
});
