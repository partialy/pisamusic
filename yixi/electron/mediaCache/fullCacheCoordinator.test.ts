import {describe,it,expect} from "vitest";
import {FullCacheCoordinator,missingRanges,canFillCache} from "./fullCacheCoordinator";
import {recoveringStream} from "./recoveringStream";
import {MediaCacheRepository} from "./cacheRepository";

describe("full cache",()=>{
 it("computes missing ranges and checks actual capacity",()=>{
  const gaps=missingRanges(12,[{startByte:2,endByte:5},{startByte:4,endByte:7},{startByte:10,endByte:11}]);
  expect(gaps).toEqual([{start:0,end:1},{start:8,end:9}]);
  expect(canFillCache(12,8,gaps)).toBe(true);
  expect(canFillCache(11,8,gaps)).toBe(false);
  expect(canFillCache(0,0,gaps)).toBe(false);
 });
 it("single flights and cancels on switch",async()=>{
  const c=new FullCacheCoordinator();c.activate("a");
  let calls=0;let signal!:AbortSignal;
  const first=c.start("a",async s=>{calls++;signal=s;await new Promise<void>(resolve=>s.addEventListener("abort",()=>resolve(),{once:true}));});
  expect(c.start("a",async()=>{calls++})).toBe(first);
  await Promise.resolve();expect(calls).toBe(1);
  c.activate("b");expect(signal.aborted).toBe(true);
  await first;expect(c.size).toBe(0);
  expect(c.start("a",async()=>{})).toBeUndefined();
 });
 it("queues the new active key after old cancelled transfer settles",async()=>{const c=new FullCacheCoordinator();c.activate("a");let finish!:()=>void;const old=c.start("a",()=>new Promise<void>(r=>{finish=r;}));await Promise.resolve();c.activate("b");let calls=0;const next=c.start("b",async()=>{calls++;});expect(calls).toBe(0);finish();await old;await next;expect(calls).toBe(1);});
 it("resumes at the exact missing byte after EOF",async()=>{
  const requests:number[][]=[];
  const stream=recoveringStream(new Response("ab").body!,{start:0,end:4,total:5},async(start,end)=>{
   requests.push([start,end]);return new Response("cde").body!;
  });
  expect(await new Response(stream).text()).toBe("abcde");expect(requests).toEqual([[2,4]]);
 });
 it("rejects a repeatedly truncated stream",async()=>{
  const stream=recoveringStream(new Response("a").body!,{start:0,end:4,total:5},async()=>new Response("").body!,1);
  await expect(new Response(stream).text()).rejects.toThrow("音频提前 EOF");
 });
 it("invalidates only the bad segment and preserves expected length",()=>{
  const r=new MediaCacheRepository(":memory:");
  try{
   r.upsertEntry({cacheKey:"a",source:"kg",songId:"b",qualityKey:"c",totalBytes:4});
   r.recordSegment({cacheKey:"a",startByte:0,endByte:1,filePath:"a",sizeBytes:2});
   r.recordSegment({cacheKey:"a",startByte:2,endByte:3,filePath:"b",sizeBytes:2});
   expect(r.getEntry("a")?.status).toBe("ready");
   expect(r.invalidateSegment(r.listSegments("a")[0])).toBe(true);
   expect(r.getEntry("a")).toMatchObject({totalBytes:4,cachedBytes:2,status:"partial"});
   expect(r.listSegments("a")).toHaveLength(1);
  }finally{r.close();}
 });
});
