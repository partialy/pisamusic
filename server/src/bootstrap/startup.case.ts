import assert from "node:assert/strict";
import {test} from "node:test";
import {spawn} from "node:child_process";
import {once} from "node:events";
import {createServer} from "node:net";
import {mkdtemp,mkdir,rm} from "node:fs/promises";
import path from "node:path";
import {setTimeout as delay} from "node:timers/promises";
const entry=path.resolve(__dirname,"../index.js");
async function port(){
  const socket=createServer();socket.listen(0,"127.0.0.1");await once(socket,"listening");
  const address=socket.address();assert.ok(address&&typeof address!=="string");
  await new Promise<void>(resolve=>socket.close(()=>resolve()));return address.port;
}
test("原单机入口无需节点配置即可启动；错误从机角色拒绝启动",{timeout:30000},async()=>{
  const parent=path.resolve(__dirname,"../../data");await mkdir(parent,{recursive:true});
  const cwd=await mkdtemp(path.join(parent,"nodes-startup-test-"));
  const env={...process.env,DB_TYPE:"SQLITE",PISA_APP_DB_PATH:path.join(cwd,"test.db"),PORT:String(await port())};
  delete (env as NodeJS.ProcessEnv).SERVER_ROLE;
  delete (env as NodeJS.ProcessEnv).MUSIC_LINK_REDIS_URL;
  const proc=spawn(process.execPath,[entry],{cwd,env,stdio:["ignore","pipe","pipe"]});
  let log="";proc.stdout.on("data",v=>log+=String(v));proc.stderr.on("data",v=>log+=String(v));
  try{
    let response:Response|undefined;
    for(let i=0;i<200;i++){
      if(proc.exitCode!==null)throw new Error(log);
      try{response=await fetch("http://127.0.0.1:"+env.PORT+"/api/health",{signal:AbortSignal.timeout(500)});if(response.ok)break;}catch{}
      await delay(50);
    }
    assert.ok(response?.ok,log);
    assert.equal((await fetch("http://127.0.0.1:"+env.PORT+"/internal/nodes/register",{method:"POST",headers:{"Content-Type":"application/json"},body:"{}"})).status,404);
  }finally{
    if(proc.exitCode===null){const exited=once(proc,"exit");proc.kill();await exited;}
    await rm(cwd,{recursive:true,force:true});
  }
  const invalid=spawn(process.execPath,[entry],{env:{...env,SERVER_ROLE:"worker"},stdio:"ignore"});
  const [code]=await once(invalid,"exit");assert.equal(code,1);
});
