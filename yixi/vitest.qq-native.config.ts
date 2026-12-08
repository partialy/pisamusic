import { defineConfig } from "vitest/config";
export default defineConfig({ test: { include: ["electron/music/qqNative.test.ts"], environment: "node" } });
