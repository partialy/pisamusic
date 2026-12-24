import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["electron/imageCache/**/*.test.ts"],
    environment: "node",
  },
});
