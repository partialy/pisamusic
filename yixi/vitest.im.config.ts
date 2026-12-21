import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: [
      "src/components/imageEditor/**/*.test.ts",
      "src/feedback/**/*.test.ts",
      "electron/im/**/*.test.ts",
    ],
    environment: "node",
  },
});
