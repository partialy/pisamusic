import { defineConfig } from "vitest/config";
export default defineConfig({
  test: { include: ["electron/sync/playlistSourceSync.test.ts"], environment: "node" },
});
