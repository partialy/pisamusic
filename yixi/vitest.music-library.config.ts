import {defineConfig} from "vitest/config";
export default defineConfig({test:{environment:"node",include:["electron/personalCloud/adapter.test.ts","electron/localLibrary/matchPolicy.test.ts","src/utils/queueReorder.test.ts"]}});
