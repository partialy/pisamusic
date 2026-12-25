import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    include: [
      "electron/music/artist/**/*.test.ts",
      "electron/database/favoriteArtistRepository.test.ts",
    ],
    environment: "node",
  },
});
