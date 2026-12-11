import "dotenv/config";
import { role } from "./services/nodes/config";
async function main(){
  if(role()==="worker"){const {startWorker}=await import("./bootstrap/workerServer.js");await startWorker();}
  else await import("./bootstrap/mainServer.js");
}
void main().catch(e=>{console.error("[bootstrap-server]",e instanceof Error?e.message:"启动失败");process.exit(1);});
