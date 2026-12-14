import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {ScriptStore} from "./scriptStore.ts";
import {parseCapabilities,toLxPlatform} from "./protocol.ts";
import {planCandidates} from "./routingPolicy.ts";
const caps=parseCapabilities({sources:{wy:{type:"music",actions:["musicUrl"],qualitys:["128k","bad"]}}});
test("store, ordering, persistence, routing and integrity",()=>{
 const dir=fs.mkdtempSync(path.join(os.tmpdir(),"pisa-source-test-"));
 try{
 const store=new ScriptStore(dir);
 const a=store.importValidated("/**\n * @name A\n */\n",caps);
 const b=store.importValidated("/**\n * @name B\n */\n",caps);
 assert.throws(()=>store.importValidated(store.readCode(a.id),caps),/DUPLICATE/);
 assert.deepEqual(planCandidates(store.snapshot(),"wy","128k",true),[{kind:"builtin"}]);
 store.setEnabled(a.id,true);store.setEnabled(b.id,true);store.reorder([b.id,a.id]);
 store.configure(true,"custom_first");
 const restored=new ScriptStore(dir);
 assert.deepEqual(planCandidates(restored.snapshot(),"wy","128k",true).map(x=>x.kind==="custom"?x.id:x.kind),[b.id,a.id,"builtin"]);
 assert.deepEqual(planCandidates(restored.snapshot(),"wy","128k",false),[{kind:"builtin"}]);
 restored.configure(true,"custom_only");assert.deepEqual(planCandidates(restored.snapshot(),"wy","128k",false),[]);
 assert.deepEqual(planCandidates(restored.snapshot(),"wy","flac",true),[]);
 assert.deepEqual(planCandidates(restored.snapshot(),undefined,"128k",true),[{kind:"builtin"}]);
 assert.equal(toLxPlatform("qq"),"tx");assert.equal(toLxPlatform("kg-lite"),undefined);
 restored.remove(a.id);assert.equal(restored.snapshot().scripts.length,1);
 }finally{fs.rmSync(dir,{recursive:true,force:true})}
});
