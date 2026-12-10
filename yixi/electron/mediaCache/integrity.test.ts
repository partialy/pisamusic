import {describe,it,expect} from "vitest";
import {mkdtemp,writeFile,rm} from "node:fs/promises";
import {tmpdir} from "node:os";
import {join} from "node:path";
import {cacheableRemoteRange,validRemoteBodyLength,assertSegmentIntegrity} from "./integrity";
describe("cache integrity",()=>{
 it("rejects unknown totals, wrong ranges and compression",()=>{
  expect(cacheableRemoteRange(new Response("x"),null)).toBeNull();
  expect(cacheableRemoteRange(new Response("x",{headers:{"content-length":"1","content-type":"application/json"}}),null)).toBeNull();
  expect(cacheableRemoteRange(new Response("x",{status:206,headers:{"content-range":"bytes 0-0/*"}}),null)).toBeNull();
  expect(cacheableRemoteRange(new Response("x",{status:206,headers:{"content-range":"bytes 0-0/2"}}),{start:1,end:1})).toBeNull();
  expect(cacheableRemoteRange(new Response("x",{headers:{"content-length":"1","content-encoding":"gzip"}}),null)).toBeNull();
 });
 it("requires the actual body length to match advertised range",()=>{
  const r=cacheableRemoteRange(new Response("123",{status:206,headers:{"content-range":"bytes 2-4/10","content-length":"3","content-type":"audio/mpeg"}}),{start:2,end:4})!;
  expect(r).toEqual({start:2,end:4,total:10});expect(validRemoteBodyLength(r,2)).toBe(false);expect(validRemoteBodyLength(r,3)).toBe(true);
 });
 it("detects a truncated segment on disk",async()=>{
  const dir=await mkdtemp(join(tmpdir(),"pisa-integrity-"));try{const filePath=join(dir,"segment");await writeFile(filePath,"ab");await expect(assertSegmentIntegrity({filePath,sizeBytes:3,startByte:0,endByte:2})).rejects.toThrow();await expect(assertSegmentIntegrity({filePath,sizeBytes:2,startByte:0,endByte:1})).resolves.toBeUndefined();}finally{await rm(dir,{recursive:true,force:true});}
 });
});