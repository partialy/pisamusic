import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["electron/ipc/windowIpc.case.ts", "electron/webHost/*.case.ts"],
    environment: "node",
  },
});
