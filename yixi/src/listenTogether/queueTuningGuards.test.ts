import {beforeEach,describe,expect,it,vi} from "vitest";
const {audio,room}=vi.hoisted(()=>({
  audio:{reorderQueue:vi.fn(()=>true),reorderPlayNext:vi.fn(()=>true),removePlayNextItem:vi.fn(()=>true),clearPlayNext:vi.fn(()=>true),nextPlay:vi.fn(),restoreQueueHistory:vi.fn(async()=>true),updatePlaybackTuning:vi.fn(async()=>true),play:vi.fn(),removeFromPlaylist:vi.fn()},
  room:{enabled:true,removeQueueItemInRoom:vi.fn(()=>false)},
}));
vi.mock("@/store/audio",()=>({useAudioStore:()=>audio}));
vi.mock("@/store/listenTogether",()=>({useListenTogetherStore:()=>room}));
vi.mock("@/utils/songAvailability",()=>({isSongPlayable:()=>true,resolvePlayableSongs:async(songs:unknown[])=>songs}));
import {usePlaybackCommands} from "./playbackCommands";
import type {Song} from "@/types/song";
const song={source:"kg",id:"1",name:"test"} as Song;
describe("一起听本地队列与变速变调守卫",()=>{
  beforeEach(()=>{vi.clearAllMocks();room.enabled=true;vi.stubGlobal("window",{$message:{info:vi.fn()}});});
  it("房间内不调用本地插播、排序、删除和恢复",async()=>{
    const commands=usePlaybackCommands();
    expect(commands.reorderQueue(0,1)).toBe(false);
    expect(commands.reorderPlayNext(0,1)).toBe(false);
    expect(commands.removePlayNext(song)).toBe(false);
    expect(commands.clearPlayNext()).toBe(false);
    await commands.playNext(song);
    await commands.playNextItem(song);
    commands.removeQueueItem(null,song);
    expect(await commands.restoreQueueHistory([song],song,20,[song],()=>true)).toBe(false);
    expect(await commands.updatePlaybackTuning({enabled:true})).toBe(false);
    for(const fn of [audio.reorderQueue,audio.reorderPlayNext,audio.removePlayNextItem,audio.clearPlayNext,audio.nextPlay,audio.play,audio.removeFromPlaylist,audio.restoreQueueHistory,audio.updatePlaybackTuning])expect(fn).not.toHaveBeenCalled();
  });
  it("退出房间后委托原本地操作",async()=>{
    room.enabled=false;const commands=usePlaybackCommands();
    expect(commands.reorderPlayNext(0,1)).toBe(true);
    expect(commands.clearPlayNext()).toBe(true);
    expect(await commands.restoreQueueHistory([song],song,20,[song],()=>true)).toBe(true);
    expect(await commands.updatePlaybackTuning({enabled:true})).toBe(true);
    expect(audio.restoreQueueHistory).toHaveBeenCalledWith([song],song,20,[song],expect.any(Function));
  });
});
