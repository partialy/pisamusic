import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["electron/download/**/*.test.ts"],
    environment: "node",
  },
});
