import { resolve } from "path";
import { defineConfig } from "vitest/config";
export default defineConfig({
  resolve:{alias:{"@":resolve(__dirname,"../../src")}},
  test:{environment:"node",include:["src/utils/dsp*.test.ts","src/store/equalizerStore.test.ts"]},
});
