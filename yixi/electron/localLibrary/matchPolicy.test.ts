import {describe,it,expect} from "vitest";
import {selectExactMediaMatch} from "./matchPolicy";
const local={name:"Ａ Song",singer:"Artist",durationMs:180000,album:"Album"};
describe("conservative local lyrics/cover matching",()=>{
 it("matches normalized title, artist and nearby duration",()=>expect(selectExactMediaMatch(local,[{name:"A Song",singer:"artist",durationMs:181000}])).toBeDefined());
 it("rejects wrong artist, missing duration and cover version",()=>expect(selectExactMediaMatch(local,[{name:"A Song",singer:"Other",durationMs:180000},{name:"A Song",singer:"Artist",durationMs:0},{name:"A Song (live)",singer:"Artist",durationMs:180000}])).toBeUndefined());
 it("rejects ambiguous duplicates unless album resolves them uniquely",()=>{const a={...local,album:"Other"},b={...local};expect(selectExactMediaMatch(local,[a,b])).toEqual(b);expect(selectExactMediaMatch(local,[b,b])).toBeUndefined();});
});
