import { defineConfig } from "vitest/config";

export default defineConfig({
  test: { include: ["src/types/redemption.test.ts", "electron/system/redemptionClient.test.ts"], environment: "node" },
});
