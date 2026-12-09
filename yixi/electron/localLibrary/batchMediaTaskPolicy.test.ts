import { describe,it,expect,vi } from "vitest";
import { recoverMediaTask,transitionMediaTask,canReplaceResource,retryDelay } from "./batchMediaTaskPolicy";
import { rankMediaMatches,autoMediaMatch } from "./matchPolicy";
import type {MediaMatchTask} from "../../src/types/localMediaMatch";
vi.mock("../database",()=>({getAppDatabase:()=>{throw new Error("not used");}}));
import { splitAutoMedia } from "./matchedMediaStore";
const task:MediaMatchTask={id:"t",state:"running",createdAt:0,updatedAt:0,scope:"all",concurrency:3,lyrics:true,cover:true,replaceAuto:false,items:[{id:"1",name:"song",singer:"artist",durationMs:100000,fingerprint:"f",state:"matched"},{id:"2",name:"song",singer:"artist",durationMs:100000,fingerprint:"f2",state:"running"}]};
describe("local media task",()=>{
 it("recovers interrupted task without reprocessing committed item",()=>{
  const recovered=recoverMediaTask(task);expect(recovered.state).toBe("paused");expect(recovered.items.map(i=>i.state)).toEqual(["matched","pending"]);expect(transitionMediaTask(recovered,"resume").state).toBe("running");expect(transitionMediaTask(recovered,"cancel").items.map(i=>i.state)).toEqual(["matched","cancelled"]);
 });
 it("manual/original resources cannot be auto replaced or cleaned",()=>{
  expect(canReplaceResource("MANUAL",false,false,true,true)).toBe(false);expect(canReplaceResource("AUTO",true,false,true,true)).toBe(false);expect(canReplaceResource("AUTO",false,true,true,true)).toBe(false);
  expect(canReplaceResource("AUTO",false,false,true,true)).toBe(true);
  expect(splitAutoMedia({cover:"manual",coverMethod:"MANUAL",lyrics:{krc:"",lrc:"auto"}})).toEqual({cover:"manual",coverMethod:"MANUAL"});
 });
 it("backs off on 429 and temporary errors",()=>{expect(retryDelay({status:429},0)).toBe(2000);expect(retryDelay({status:429},1)).toBe(4000);expect(retryDelay({status:403},0)).toBe(0);});
 it("rejects version conflicts and ambiguous candidates",()=>{
  const local={name:"Song",singer:"Artist",durationMs:100000};
  const ranked=rankMediaMatches(local,[{...local,id:"a"},{...local,id:"b"},{...local,id:"c",name:"Song (live)"}]);
  expect(ranked).toHaveLength(2);expect(autoMediaMatch(local,ranked)).toBeUndefined();expect(autoMediaMatch(local,ranked.slice(0,1))?.id).toBe("a");
 });
});
