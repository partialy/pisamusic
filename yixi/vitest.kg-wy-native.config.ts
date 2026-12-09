import { defineConfig } from "vitest/config";
export default defineConfig({ test: { include: ["electron/music/native/protocol.test.ts"], environment: "node" } });
