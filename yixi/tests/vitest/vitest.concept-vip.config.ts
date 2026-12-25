import { defineConfig } from "vitest/config";
export default defineConfig({
  test: { include: ["electron/conceptVip/**/*.test.ts"], environment: "node" },
});
