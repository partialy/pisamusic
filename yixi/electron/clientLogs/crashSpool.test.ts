import { describe,it,expect } from "vitest";
import { mkdtempSync,readdirSync,readFileSync,rmSync,writeFileSync } from "node:fs";
import os from "node:os";
import path from "node:path";
import { CrashSpool } from "./crashSpool";
import { ClientLogRepository } from "./repository";

describe("CrashSpool",()=>{
 it("retains failed imports and idempotently imports committed records",()=>{
  const dir=mkdtempSync(path.join(os.tmpdir(),"yixi-crash-"));
  const repo=new ClientLogRepository(":memory:");
  try{
   const spool=new CrashSpool(dir);
   expect(spool.write("main_error","guest")).toBe(true);
   const name=readdirSync(dir)[0],file=path.join(dir,name),raw=readFileSync(file);
   spool.importPending(()=>{throw new Error("database locked")});
   expect(readdirSync(dir)).toEqual([name]);
   spool.importPending((scope,events)=>repo.insert(scope,events));
   expect(readdirSync(dir)).toEqual([]);
   writeFileSync(file,raw);
   spool.importPending((scope,events)=>repo.insert(scope,events));
   expect(repo.stats("guest").total).toBe(1);
   expect(repo.list("guest","crash",0,10).list[0].level).toBe("FATAL");
  }finally{repo.close();rmSync(dir,{recursive:true,force:true});}
 });
 it("bounds retained records and discards invalid scope input",()=>{
  const dir=mkdtempSync(path.join(os.tmpdir(),"yixi-crash-"));
  try{
   const spool=new CrashSpool(dir);
   for(let i=0;i<25;i++)expect(spool.write("renderer_error","secret-token")).toBe(true);
   expect(readdirSync(dir)).toHaveLength(20);
   for(const name of readdirSync(dir))expect(readFileSync(path.join(dir,name),"utf8")).not.toContain("secret");
  }finally{rmSync(dir,{recursive:true,force:true});}
 });
});
