import "dotenv/config";
import { role } from "./services/nodes/config";

async function main() {
  if (role() === "worker") {
    const { startWorker }: typeof import("./bootstrap/workerServer") = require("./bootstrap/workerServer");
    await startWorker();
    return;
  }
  require("./bootstrap/mainServer");
}

void main().catch((error: unknown) => {
  console.error("[bootstrap-server]", error instanceof Error ? error.message : "启动失败");
  process.exit(1);
});
