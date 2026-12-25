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
      "electron/system/checkinClient.test.ts",
      "electron/system/qaClient.test.ts",
      "src/types/discoverNative.test.ts",
      "src/utils/qaContent.test.ts",
      "src/store/qa.test.ts",
    ],
    environment: "node",
  },
});
