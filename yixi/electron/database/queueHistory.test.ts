import {beforeEach,describe,expect,it,vi} from "vitest";
const {settings,identity}=vi.hoisted(()=>({settings:new Map<string,unknown>(),identity:{accountId:"a",deviceIdentity:"device-a"}}));
vi.mock("./index",()=>({getAppDatabase:()=>({getSetting:(key:string)=>settings.has(key)?{value:settings.get(key)}:null,setSetting:(key:string,value:unknown)=>settings.set(key,JSON.parse(JSON.stringify(value))),deleteSetting:(key:string)=>settings.delete(key)})}));
vi.mock("../account/accountLibraryContext",()=>({captureAccountLibrary:()=>({scope:{...identity}})}));
import {recordQueueHistory,listQueueHistory,updateQueueHistoryPosition,deleteQueueHistory,clearQueueHistory} from "./queueHistory";
const track=(id:string,source="kg")=>({id,source,name:id,url:"https://secret.test/private"});
describe("历史队列 settings 存储",()=>{
  beforeEach(()=>{settings.clear();identity.accountId="a";identity.deviceIdentity="device-a";});
  it("100 条快照可恢复来源身份、位置和插播顺序，清理临时 URL",()=>{
    for(let i=0;i<102;i++){
      const queue=[track("a"+i),track("b"+i,"wy")];
      recordQueueHistory({queue,currentIndex:1,currentSong:queue[1],positionSeconds:12,playNextQueue:[queue[1],queue[0]]});
    }
    const entries=listQueueHistory();
    expect(entries).toHaveLength(100);
    expect(entries[0].currentSong).toEqual({id:"b101",source:"wy"});
    expect(entries[0].playNextQueue?.map(song=>song.id)).toEqual(["b101","a101"]);
    expect(entries[0].queue[0]).not.toHaveProperty("url");
    expect(entries.at(-1)?.queue[0].id).toBe("a2");
    updateQueueHistoryPosition({id:"b101",source:"wy"},34.8);
    expect(listQueueHistory()[0].positionSeconds).toBe(34.8);
    expect(deleteQueueHistory(entries[0].id)).toBe(true);
    expect(listQueueHistory()).toHaveLength(99);
    expect(clearQueueHistory()).toBe(true);expect(listQueueHistory()).toEqual([]);
  });
  it("账号与设备隔离，排除私人云盘",()=>{
    const queue=[track("song")];
    recordQueueHistory({queue,currentIndex:0});
    identity.accountId="b";expect(listQueueHistory()).toEqual([]);
    identity.accountId="a";identity.deviceIdentity="device-b";expect(listQueueHistory()).toEqual([]);
    identity.deviceIdentity="device-a";expect(listQueueHistory()).toHaveLength(1);
    recordQueueHistory({queue:[track("pc:kg:private")],currentIndex:0});
    recordQueueHistory({queue,currentIndex:0,playNextQueue:[track("pc:wy:private")]});
    expect(listQueueHistory()).toHaveLength(1);
  });
});
