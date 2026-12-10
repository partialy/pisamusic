import { resolve } from "path";
import { defineConfig } from "vitest/config";
export default defineConfig({
  resolve: { alias: { "@": resolve(__dirname, "src") } },
  test: { include: ["src/settings/**/*.test.ts", "electron/settings/**/*.test.ts"], environment: "node" },
});
