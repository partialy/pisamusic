import {describe,it,expect} from "vitest";
import {normalizePlaybackTuning,resolvePlaybackTuning,DEFAULT_PLAYBACK_TUNING} from "./playbackTuning";
describe("播放变速变调",()=>{
  it("默认关闭并钳制参数到 PM 档位",()=>{
    expect(normalizePlaybackTuning(null)).toEqual(DEFAULT_PLAYBACK_TUNING);
    expect(normalizePlaybackTuning({enabled:true,speedStep:100,pitchSemitones:-30})).toEqual({enabled:true,speedStep:15,pitchSemitones:-5});
    expect(normalizePlaybackTuning({speedStep:NaN,pitchSemitones:Infinity})).toEqual(DEFAULT_PLAYBACK_TUNING);
    expect(normalizePlaybackTuning({speedStep:5.2,pitchSemitones:3.6})).toEqual({enabled:false,speedStep:5,pitchSemitones:4});
  });
  it("音高与速度独立，进入一起听旁路且退出恢复保存配置",()=>{
    const config={enabled:true,speedStep:13,pitchSemitones:-4};
    const desired=resolvePlaybackTuning(config,false);
    expect(desired.speed).toBe(1.3);
    expect(desired.pitchRatio).toBeCloseTo(2**(-4/12));
    expect(resolvePlaybackTuning(config,true)).toEqual({speed:1,pitchSemitones:0,pitchRatio:1});
    expect(config).toEqual({enabled:true,speedStep:13,pitchSemitones:-4});
    expect(resolvePlaybackTuning(config,false)).toEqual(desired);
    expect(resolvePlaybackTuning({...config,enabled:false},false)).toEqual({speed:1,pitchSemitones:0,pitchRatio:1});
  });
});
