import { describe,it,expect } from "vitest";
import { hasDurationMismatch,lyricPreview,makeLimiter,normalizeLocalPath } from "./lyricMatchPolicy";
describe("manual lyric policy",()=>{
 it("validates text, secondary lyrics and duration warning",()=>{
   expect(lyricPreview({krc:"",lrc:"[00:01.00]Hello",tlyric:"[00:01.00]你好"})).toMatchObject({text:"Hello",format:"LRC",translation:true});
   expect(lyricPreview({krc:"",lrc:""})).toBeNull();
   expect(hasDurationMismatch(100000,108000)).toBe(false);
   expect(hasDurationMismatch(100000,108001)).toBe(true);
   expect(normalizeLocalPath("C:/A.mp3")).toBe("c:/a.mp3");
   expect(normalizeLocalPath("/A.mp3")).toBe("/A.mp3");
 });
 it("bounds concurrency",async()=>{
   const limit=makeLimiter(3);let active=0,peak=0;
   await Promise.all(Array.from({length:9},()=>limit(async()=>{peak=Math.max(peak,++active);await new Promise(r=>setTimeout(r,2));active--;})));
   expect(peak).toBe(3);
 });
});
