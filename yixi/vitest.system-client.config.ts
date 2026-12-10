import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["electron/system/requestHeaders.test.ts", "src/store/feedbackUnread.test.ts"],
    environment: "node",
  },
});
