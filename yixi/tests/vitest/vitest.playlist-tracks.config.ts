import { resolve } from "path";
import { defineConfig } from "vitest/config";

export default defineConfig({
  resolve: {
    alias: {
      "@": resolve(__dirname, "../../src"),
    },
  },
  test: {
    include: ["src/utils/playlistTracks.test.ts", "src/playlist/*.case.mjs"],
    environment: "node",
  },
});
