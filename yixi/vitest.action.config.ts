import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["src/action/actionV2.test.ts"],
    environment: "node",
  },
});
