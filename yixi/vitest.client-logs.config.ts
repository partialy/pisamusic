import {defineConfig} from "vitest/config";
export default defineConfig({test:{include:["electron/clientLogs/**/*.test.ts"],environment:"node"}});