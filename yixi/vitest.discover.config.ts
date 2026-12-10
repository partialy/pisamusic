import {defineConfig} from "vitest/config";
export default defineConfig({test:{include:["electron/system/checkinClient.test.ts","src/types/discoverNative.test.ts"],environment:"node"}});
