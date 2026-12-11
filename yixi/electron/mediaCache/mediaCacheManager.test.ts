import {afterEach,beforeEach,describe,expect,it,vi} from "vitest";
import {mkdtemp,rm,readdir,writeFile} from "node:fs/promises";
import os from "node:os";
import path from "node:path";
const runtime=vi.hoisted(()=>({root:"",limit:0.1,fetch:vi.fn(),resolve:vi.fn(),fallback:false,fallbackResolve:vi.fn()}));
vi.mock("electron",()=>({net:{fetch:runtime.fetch},BrowserWindow:{getAllWindows:()=>[]}}));
vi.mock("../core/appPaths",()=>({getDatabasePath:(name:string)=>path.join(runtime.root,name),getAppDataPath:()=>runtime.root}));
vi.mock("../database",()=>({getAppDatabase:()=>({getSetting:()=>({value:{cacheLimitGb:runtime.limit}})})}));
vi.mock("../system/systemClient",()=>({getCachedBootstrapSync:()=>null,getStartupServiceState:()=>({localMode:false}),refreshUserPermissions:async()=>{}}));
vi.mock("../music/qualityAccess",()=>({isPlaybackTrackAllowed:()=>true,normalizePlayableTrackForCurrentAccount:(track:any)=>track}));
vi.mock("../music/guestPlaybackQuota",()=>({getGuestPlaybackQuota:()=>null}));
vi.mock("../listenTogether/listenTogetherSocketClient",()=>({isListenTogetherSocketConnected:()=>false}));
vi.mock("../music/musicService",()=>({resolvePlayableUrl:async(track:any,onQuality:any)=>{runtime.resolve(track);onQuality?.(track.qualityKey);return "https://audio.example/"+track.id;}}));
vi.mock("../music/sourceFallback/types",()=>({isExplicitNoSourceError:()=>false,NoAvailableSourceError:Error}));
vi.mock("../music/sourceFallback/singleton",()=>({getPlaybackSourceResolver:()=>({isFallbackEnabledFor:()=>runtime.fallback,isCachedFallbackTargetAllowed:()=>true,resolve:runtime.fallbackResolve}),registerPlaybackSourcePhysicalCacheLookup:()=>{}}));
vi.mock("../utils/logger",()=>({logger:{warn:vi.fn()}}));
vi.mock("../../src/musicQuality/musicSourceRuntime",()=>({canMusicSource:()=>true,isAllSongSource:()=>true,musicServiceMediaHeaders:()=>({}),getMusicServiceBaseUrl:()=>"",getKgLiteServiceBaseUrl:()=>"",isTrialMusicSource:()=>false}));
import {MediaCacheManager} from "./mediaCacheManager";
import {publishAccountIdentity} from "../account/accountIdentity";
const audio=Uint8Array.from({length:320*1024},(_,i)=>i%251);
let manager:MediaCacheManager;
const track=(id:string)=>({source:"kg" as const,id,qualityKey:"kg:standard",forceOriginalSource:true});
function installOrigin(ignoreRange=false){
 runtime.fetch.mockImplementation(async(_url:string,options:RequestInit)=>{
  options.signal?.throwIfAborted();
  const range=new Headers(options.headers).get("range");
  const match=range?.match(/^bytes=(\d+)-(\d*)$/);
  if(ignoreRange||!match)return new Response(audio,{headers:{"content-type":"audio/mpeg","content-length":String(audio.length)}});
  const start=Number(match[1]),end=match[2]?Math.min(audio.length-1,Number(match[2])):audio.length-1;
  return new Response(audio.subarray(start,end+1),{status:206,headers:{"content-type":"audio/mpeg","content-length":String(end-start+1),"content-range":`bytes ${start}-${end}/${audio.length}`}});
 });
}
async function ready(){await vi.waitFor(async()=>{const s=await manager.getStatus();expect(s.readyCount).toBe(1);expect(s.writingCount).toBe(0);},{timeout:5000});}
beforeEach(async()=>{runtime.root=await mkdtemp(path.join(os.tmpdir(),"yixi-media-it-"));runtime.limit=0.1;runtime.fetch.mockReset();runtime.resolve.mockReset();runtime.fallbackResolve.mockReset();runtime.fallback=false;manager=new MediaCacheManager();await manager.initialize();});
afterEach(async()=>{manager.close();await rm(runtime.root,{recursive:true,force:true,maxRetries:5,retryDelay:100});});
describe("MediaCacheManager integration",()=>{
 it("replays complete original cache before fallback or network after restart",async()=>{
  installOrigin();
  const song={...track("cached"),name:"缓存歌曲",singer:"歌手"};
  const first=await manager.preparePlaybackUrl(song);
  await (await manager.handleRequest(new Request(first.url))).arrayBuffer();await ready();
  manager.close();manager=new MediaCacheManager();await manager.initialize();
  runtime.resolve.mockClear();runtime.fetch.mockClear();runtime.fallback=true;
  const replay=await manager.preparePlaybackUrl({...song,forceOriginalSource:false});
  expect(replay.fromCache).toBe(true);
  expect(new Uint8Array(await (await manager.handleRequest(new Request(replay.url))).arrayBuffer())).toEqual(audio);
  expect(runtime.resolve).not.toHaveBeenCalled();expect(runtime.fetch).not.toHaveBeenCalled();
  expect(manager.listSongs("缓存歌曲",0,20)).toMatchObject({total:1,list:[{name:"缓存歌曲",singer:"歌手",status:"ready"}]});
 });

 it("replays a previously switched physical cache after restart without source matching",async()=>{
  installOrigin();runtime.fallback=true;
  runtime.fallbackResolve.mockResolvedValue({actualSong:{source:"wy",id:"mapped",urlParam:"mapped",name:"缓存替代曲",artist:"歌手"},actualQualityKey:"wy:standard",url:"https://audio.example/mapped",isSwitched:true,fromPhysicalCache:false});
  const song={...track("original"),forceOriginalSource:false};
  const first=await manager.preparePlaybackUrl(song);
  await (await manager.handleRequest(new Request(first.url))).arrayBuffer();await ready();
  manager.close();manager=new MediaCacheManager();await manager.initialize();
  runtime.fallbackResolve.mockClear();runtime.resolve.mockClear();runtime.fetch.mockClear();
  const replay=await manager.preparePlaybackUrl(song);
  expect(replay).toMatchObject({fromCache:true,isSwitched:true,actualSource:"wy",actualSongId:"mapped"});
  expect(new Uint8Array(await (await manager.handleRequest(new Request(replay.url))).arrayBuffer())).toEqual(audio);
  expect(runtime.fallbackResolve).not.toHaveBeenCalled();expect(runtime.resolve).not.toHaveBeenCalled();expect(runtime.fetch).not.toHaveBeenCalled();
 });
 it("fills missing ranges after playback and repairs a truncated indexed segment",async()=>{
  installOrigin();const {url}=await manager.preparePlaybackUrl(track("a"));
  const response=await manager.handleRequest(new Request(url,{headers:{range:"bytes=0-"}}));
  expect(new Uint8Array(await response.arrayBuffer())).toEqual(audio);await ready();
  expect(runtime.fetch.mock.calls.some(call=>new Headers(call[1].headers).get("range")==="bytes=262144-327679")).toBe(true);
  const stats=await manager.getStatus();expect(stats.usedBytes).toBe(audio.length);
  const files=await readdir(stats.directory,{recursive:true});const segment=files.find(file=>file.endsWith(".bin"))!;
  await writeFile(path.join(stats.directory,segment),Buffer.from("bad"));
  const repaired=await manager.handleRequest(new Request(url,{headers:{range:"bytes=0-"}}));expect(new Uint8Array(await repaired.arrayBuffer())).toEqual(audio);await ready();
 });
 it("falls back to a whole-file transfer when the origin ignores Range",async()=>{
  installOrigin(true);const {url}=await manager.preparePlaybackUrl(track("b"));
  const response=await manager.handleRequest(new Request(url));expect(new Uint8Array(await response.arrayBuffer())).toEqual(audio);await ready();
  expect((await manager.getStatus()).usedBytes).toBe(audio.length);
 });
 it("cancels old network streams on song or account switch and refuses old descriptors",async()=>{
  let observed:AbortSignal|undefined;
  runtime.fetch.mockImplementation(async(_url:string,options:RequestInit)=>{observed=options.signal!;return new Response(new ReadableStream({pull(){return new Promise(()=>{});}}),{headers:{"content-type":"audio/mpeg","content-length":"327680"}});});
  const a=await manager.preparePlaybackUrl(track("a"));const old=await manager.handleRequest(new Request(a.url));
  const read=old.arrayBuffer();const rejected=expect(read).rejects.toBeDefined();
  await manager.preparePlaybackUrl(track("b"));expect(observed?.aborted).toBe(true);await rejected;
  expect((await manager.handleRequest(new Request(a.url))).status).toBe(410);
  const c=await manager.preparePlaybackUrl(track("c"));publishAccountIdentity();expect((await manager.handleRequest(new Request(c.url))).status).toBe(410);
  await vi.waitFor(async()=>expect((await manager.getStatus()).writingCount).toBe(0),{timeout:5000});
 });
 it("never persists audio when cache is disabled",async()=>{
  runtime.limit=0;await manager.refreshPolicy();installOrigin();
  const {url}=await manager.preparePlaybackUrl(track("d"));const response=await manager.handleRequest(new Request(url));expect(new Uint8Array(await response.arrayBuffer())).toEqual(audio);
  expect(runtime.fetch).toHaveBeenCalledTimes(1);expect((await manager.getStatus()).usedBytes).toBe(0);
 });
});
