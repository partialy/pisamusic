import { resolve } from "node:path";
import { defineConfig } from "vitest/config";

export default defineConfig({
  resolve: {
    alias: {
      "@": resolve(__dirname, "../../src"),
    },
  },
  test: {
    include: [
      "src/components/fm/fmRadioFaderMath.test.ts",
      "src/utils/fmStreamEngine.test.ts",
      "electron/music/fmService.test.ts",
    ],
    environment: "node",
  },
});
