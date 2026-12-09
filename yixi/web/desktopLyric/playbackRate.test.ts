import {describe,it,expect} from "vitest";
import {DesktopLyricPlaybackClock} from "./playbackClock";
describe("桌面歌词媒体倍率时钟",()=>{
  it("1.5x 与 0.5x 以媒体时间外推，并兼容旧快照",()=>{
    const clock=new DesktopLyricPlaybackClock();
    clock.sync({positionMs:1000,isPlaying:true,playbackRate:1.5,discontinuity:true},100);
    expect(clock.now(1100)).toBe(2500);
    clock.sync({positionMs:2500,isPlaying:true,playbackRate:.5,discontinuity:false},1100);
    expect(clock.now(2100)).toBe(3000);
    clock.sync({positionMs:3000,isPlaying:false,playbackRate:.5,discontinuity:false},2100);
    expect(clock.now(3100)).toBe(3000);
    clock.sync({positionMs:3000,isPlaying:true,discontinuity:true},3100);
    expect(clock.now(4100)).toBe(4000);
  });
});
