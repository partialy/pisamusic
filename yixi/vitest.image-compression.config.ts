import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: ["electron/images/imageCompression.test.ts", "src/utils/api/cloudSubmitAPI.image.test.ts"],
    environment: "node",
  },
});
