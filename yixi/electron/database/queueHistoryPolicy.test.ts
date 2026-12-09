import {describe,it,expect} from "vitest";
import {mergeQueueHistory,normalizeHistoryPosition,type QueueHistoryEntry} from "./queueHistoryPolicy";
const makeEntry=(i:number):QueueHistoryEntry=>({id:String(i),queue:[{source:"kg",id:String(i)},{source:"wy",id:String(i)}],currentIndex:1,currentSong:{source:"wy",id:String(i)},positionSeconds:31.2,playNextQueue:[{source:"kg",id:String(i)}],updatedAt:"2026-12-09"});
describe("历史队列 V2",()=>{
  it("仅保留最近100条且最新快照恢复当前曲目、进度和插播",()=>{
    let entries:QueueHistoryEntry[]=[];
    for(let i=0;i<102;i++)entries=mergeQueueHistory(entries,makeEntry(i));
    expect(entries).toHaveLength(100);
    expect(entries[0]).toEqual(makeEntry(101));
    expect(entries.at(-1)?.id).toBe("2");
    const updated={...makeEntry(50),positionSeconds:53};
    entries=mergeQueueHistory(entries,updated);
    expect(entries[0]).toEqual(updated);
    expect(entries.filter(item=>item.id==="50")).toHaveLength(1);
  });
  it("兼容旧快照并钳制非法进度",()=>{
    expect(normalizeHistoryPosition(undefined)).toBe(0);
    expect(normalizeHistoryPosition(NaN)).toBe(0);
    expect(normalizeHistoryPosition(-3)).toBe(0);
    expect(normalizeHistoryPosition(4.8)).toBe(4.8);
  });
});
