import { defineConfig } from "vitest/config";
export default defineConfig({ test: { include: ["electron/music/native/protocol.test.ts", "electron/music/native/accountDeviceStore.test.ts", "electron/music/native/commentWrites.test.ts", "electron/music/songCommentEvidence.test.ts"], environment: "node" } });
