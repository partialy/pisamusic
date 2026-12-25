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
      "src/desktopLyric/**/*.test.ts",
      "src/lyricStyles/**/*.test.ts",
      "src/utils/common/QQLyricParser.case.ts",
      "electron/desktopLyric/**/*.test.ts",
      "web/desktopLyric/**/*.test.ts",
    ],
    environment: "node",
  },
});
