import { defineConfig } from "vitest/config";

export default defineConfig({
  test: { include: ["src/types/redemption.test.ts", "src/composables/useRedemptionDialog.test.ts", "src/router/redemptionRoute.test.ts", "electron/system/redemptionClient.test.ts"], environment: "node" },
});
