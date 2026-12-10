import {describe,it,expect} from "vitest";
import {reorderQueueItems} from "./queueReorder";
import {canShareSong,toListenTogetherSong} from "../listenTogether/listenTogetherSong";
import type {Song} from "../types/song";
describe("queue reordering",()=>{
 it("preserves current track reference and does not mutate source",()=>{const a={id:"a"},b={id:"b"},c={id:"c"},list=[a,b,c];const next=reorderQueueItems(list,1,2);expect(next).toEqual([a,c,b]);expect(next?.[2]).toBe(b);expect(list).toEqual([a,b,c]);});
 it("rejects invalid moves",()=>{for(const [a,b] of [[-1,2],[0,3],[0,0],[0,0.5]])expect(reorderQueueItems(["a","b","c"],a,b)).toBeNull();});
 it("does not permit private cloud songs in rooms",()=>{const song={id:"pc:kg:opaque",source:"kg",name:"Private",singer:"A",album:"",cover:"",urlParam:"pc:kg:opaque",duration:1000} as Song;expect(canShareSong(song)).toBe(false);expect(()=>toListenTogetherSong(song)).toThrow();});
});
