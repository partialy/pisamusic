import {defineConfig} from "vitest/config";
export default defineConfig({test:{environment:"node",include:["electron/cloudMusic/cloudMusicPage.test.ts","electron/personalCloud/adapter.test.ts","electron/localLibrary/matchPolicy.test.ts","src/utils/queueReorder.test.ts","src/utils/playNextQueue.test.ts","electron/database/queueHistoryPolicy.test.ts","electron/database/queueHistory.test.ts"]}});
