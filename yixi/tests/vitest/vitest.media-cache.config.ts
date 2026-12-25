import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: [
      "electron/mediaCache/**/*.test.ts",
      "src/utils/audioPlaybackPolicy.test.ts",
      "src/utils/noSourceSkipGuard.test.ts",
    ],
    environment: "node",
  },
});
