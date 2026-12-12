import assert from "node:assert/strict";
import {test} from "node:test";
import {spawn} from "node:child_process";
import {once} from "node:events";
import {createServer} from "node:net";
import {mkdtemp,mkdir,rm} from "node:fs/promises";
import path from "node:path";
import {setTimeout as delay} from "node:timers/promises";
const serverRoot=path.resolve(__dirname,"../..");
async function port(){
  const socket=createServer();socket.listen(0,"127.0.0.1");await once(socket,"listening");
  const address=socket.address();assert.ok(address&&typeof address!=="string");
  await new Promise<void>(resolve=>socket.close(()=>resolve()));return address.port;
}
async function verifyStartup(args:string[], overrides:NodeJS.ProcessEnv={}) {
  const parent=path.join(serverRoot,"data");await mkdir(parent,{recursive:true});
  const cwd=await mkdtemp(path.join(parent,"nodes-startup-test-"));
  const env:NodeJS.ProcessEnv={...process.env,...overrides,DB_TYPE:"SQLITE",PISA_APP_DB_PATH:path.join(cwd,"test.db"),PORT:String(await port())};
  delete (env as NodeJS.ProcessEnv).SERVER_ROLE;
  delete (env as NodeJS.ProcessEnv).MUSIC_LINK_REDIS_URL;
  const proc=spawn(process.execPath,args,{cwd,env,stdio:["ignore","pipe","pipe"]});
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

    const invalid=spawn(process.execPath,args,{cwd,env:{...env,SERVER_ROLE:"worker"},stdio:["ignore","ignore","pipe"]});
    let errorOutput="";
    invalid.stderr.on("data",value=>{errorOutput+=String(value);});
    const [code]=await once(invalid,"close");
    assert.equal(code,1);
    assert.match(errorOutput,/从机必须使用 MySQL/);
  }finally{
    if(proc.exitCode===null){const exited=once(proc,"exit");proc.kill();await exited;}
    await rm(cwd,{recursive:true,force:true});
  }
}

test("编译产物的单机启动和从机配置校验",{timeout:30000},async()=>{
  await verifyStartup([path.join(serverRoot,"dist/index.js")]);
});

test("开发源码的单机启动和从机配置校验",{timeout:30000},async()=>{
  const devToolDir=path.dirname(require.resolve("ts-node-dev/package.json"));
  const register=require.resolve("ts-node/register/transpile-only",{paths:[devToolDir]});
  await verifyStartup(["-r",register,path.join(serverRoot,"src/index.ts")],{
    TS_NODE_PROJECT:path.join(serverRoot,"tsconfig.json"),
  });
});
