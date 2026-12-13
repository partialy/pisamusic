import {describe,it,expect} from "vitest";
import {defaultMonitor,dueAccounts,putRecord,validateSettings} from "./monitorPolicy";
const now=new Date(2026,11,12,9,0,0).getTime();
describe("read-only membership monitoring",()=>{
  it("defaults off and requires explicit account selection",()=>{
    const d=defaultMonitor();expect(dueAccounts(d,now,"startup")).toEqual([]);
    expect(dueAccounts(d,now,"daily")).toEqual([]);
    expect(dueAccounts({...d,settings:{...d.settings,daily:true}},now,"daily")).toEqual([]);
  });
  it("checks only after the chosen local time",()=>{
    const d=defaultMonitor();d.settings={...d.settings,daily:true,minute:480,accounts:["123"]};
    expect(dueAccounts(d,new Date(2026,11,12,7,59).getTime(),"daily")).toEqual([]);
    expect(dueAccounts(d,now,"daily")).toEqual(["123"]);
    expect(dueAccounts(d,now,"startup")).toEqual([]);
  });
  it("deduplicates startup and daily even after an interrupted attempt",()=>{
    let d=defaultMonitor();d.settings={...d.settings,daily:true,startup:true,accounts:["123","456"]};
    d=putRecord(d,{uid:"123",at:now-1000,state:"checking",trigger:"startup"});
    expect(dueAccounts(d,now,"daily")).toEqual(["456"]);
    expect(dueAccounts(d,now+1000,"startup")).toEqual(["456"]);
    expect(dueAccounts(d,now+172800000,"daily")).toEqual(["123","456"]);
    d=putRecord(d,{uid:"123",at:now-1000,state:"known",active:1,trigger:"startup"});
    expect(d.records).toHaveLength(1);
  });
  it("caps the local journal and rejects invalid settings",()=>{
    let d=defaultMonitor();for(let i=0;i<220;i++)d=putRecord(d,{uid:"123",at:now+i,state:"unknown",trigger:"daily"});
    expect(d.records).toHaveLength(200);
    expect(()=>validateSettings({...d.settings,minute:1440})).toThrow();
    expect(()=>validateSettings({...d.settings,accounts:["123","123"]})).toThrow();
    expect(()=>validateSettings({...d.settings,accounts:Array.from({length:21},(_,i)=>String(i+1))})).toThrow();
  });
});
