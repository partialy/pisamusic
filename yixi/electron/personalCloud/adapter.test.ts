import {describe,it,expect} from "vitest";
import {parsePersonalCloudPage,firstHttpUrl} from "./adapter";
import {isPersonalCloudSongId} from "../../src/types/personalCloud";
describe("private cloud protocol",()=>{
 it("maps KG capacity, paging and file-specific identity",()=>{
  const p=parsePersonalCloudPage("kg",{status:1,error_code:0,data:{list_count:201,used_size:"1024",max_size:2048,list_ver:7,list:[{kv_id:"kv1",hash:"ABCD",name:"Artist - Track.mp3",author_name:"Artist",audio_id:22,album_audio_id:33,timelen:180}]}},1,100);
  expect(p).toMatchObject({total:201,usedBytes:1024,maxBytes:2048,hasMore:true,listVer:"7"});
  expect(p.rows[0]).toMatchObject({key:"kv1",params:{hash:"abcd",audio_id:"22",album_audio_id:"33"},song:{name:"Track",duration:180000}});
 });
 it("prefers WY private metadata over matched public track",()=>{
  const p=parsePersonalCloudPage("wy",{code:200,count:1,size:"2",maxSize:"10",hasMore:false,data:[{songId:1,privateCloud:{id:2,songId:3,song:"Private",artist:"A"},simpleSong:{id:4,name:"Public",dt:200000},matchType:"unmatched"}]},1,100);
  expect(p.rows[0]).toMatchObject({key:"2",params:{id:"3"},song:{name:"Private",singer:"A"},matchType:"unmatched"});expect(p.hasMore).toBe(false);
 });
 it("rejects authentication failures and malformed list responses",()=>{
  expect(()=>parsePersonalCloudPage("wy",{code:301},1,100)).toThrow();
  expect(()=>parsePersonalCloudPage("kg",{status:1,error_code:0,data:{}},1,100)).toThrow();
  expect(parsePersonalCloudPage("kg",{status:1,error_code:0,data:{list:""}},1,100).rows).toEqual([]);
 });
 it("only accepts usable HTTP URLs and recognizes opaque private references",()=>{
  expect(firstHttpUrl(["file:///tmp/test","https://user:pass@example.org","https://example.org/music"])).toBe("https://example.org/music");
  expect(isPersonalCloudSongId("pc:kg:opaque")).toBe(true);expect(isPersonalCloudSongId("123")).toBe(false);
 });
});
