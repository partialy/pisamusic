import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["electron/music/sourceFallback/**/*.test.ts"],
    environment: "node",
  },
});
