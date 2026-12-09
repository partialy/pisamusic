import { describe,expect,it,vi } from "vitest";
vi.mock("../system/systemClient",()=>({getCachedBootstrapSync:()=>null,getStartupServiceState:()=>({localMode:false})}));
vi.mock("./cookieRequest",()=>({requestSignedGatewayWithCookie:vi.fn(),buildUrl:vi.fn()}));
import { parseQqValidity,parseQqVip,parseQqHomepage,parseQqPlaylistOwner } from "./qqAccountPolicy";
import { pickQqMusicSession,parseQqRenewedCredential } from "./qqWebLoginPolicy";
import { validateQqAccount } from "./qqAccountClient";
import { isExtraWebLoginNavigation,pickExtraMusicSession,webMusicScopeKey } from "./extraWebLoginPolicy";
import { emptyWebMusicStatus } from "../../src/types/webMusicAccount";
import { canMusicSource } from "../../src/musicQuality/musicSourceRuntime";
const body=(data:unknown)=>({code:0,data});
const credential={cookie:"uin=o123; qm_keyst=old",userId:"123"};
const previous={...emptyWebMusicStatus("qq"),hasCookie:true,userId:"123"};
describe("QQ account",()=>{
 it("distinguishes expiry from unknown responses",()=>{
 expect(parseQqValidity(body({expired:false}))).toBe("valid");expect(parseQqValidity(body({expired:true}))).toBe("expired");expect(parseQqValidity(body({expired:"false"}))).toBe("unchecked");expect(parseQqValidity(null)).toBe("unchecked");
 });
 it("checks VIP expiry and profile ownership",()=>{
 const now=Date.parse("2026-12-09T00:00:00+08:00");
 expect(parseQqVip(body({svip:0,identity:{vip:0,huge_vip:1,huge_vip_end:"2026-12-08 00:00:00"}}),now).isVip).toBe(false);
 expect(parseQqVip(body({svip:0,identity:{vip:0,huge_vip:1,huge_vip_end:"2026-12-10 00:00:00"}}),now).isVip).toBe(true);
 expect(parseQqHomepage(body({base_info:{encrypted_uin:"other",name:"Other"}}),"mine")).toBeNull();
 expect(parseQqPlaylistOwner(body({playlists:[{uin:"456",nick:"Other"},{uin:"123",nick:"Mine",avatar:"//qlogo.cn/a"}]}),"123")).toEqual({nickname:"Mine",avatar:"https://qlogo.cn/a"});
 });
 it("rejects account mismatches and malformed replacement credentials",()=>{
 expect(pickQqMusicSession([{name:"uin",value:"123"},{name:"musicid",value:"456"},{name:"musickey",value:"key"}])).toBeNull();
 expect(()=>parseQqRenewedCredential(credential,{musicid:456,musickey:"new"})).toThrow();
 expect(()=>parseQqRenewedCredential(credential,{musicid:123,musickey:"bad;key"})).toThrow();
 expect(parseQqRenewedCredential(credential,{musicid:123,musickey:"new"}).cookie).toContain("musickey=new");
 });
 it("retains old credentials on network failure and expiry",async()=>{
 const offline=await validateQqAccount(credential,previous,true,()=>{},async()=>{throw Error("offline");});
 expect(offline.session).toEqual(credential);expect(offline.status.validity).toBe("unchecked");
 const expired=await validateQqAccount(credential,previous,true,()=>{},async path=>path.endsWith("check_expired")?body({expired:true}):body({musicid:456,musickey:"new"}));
 expect(expired.status.validity).toBe("expired");expect(expired.session).toEqual(credential);
 });
 it("revalidates refreshed credentials and resolves account profile",async()=>{
 const result=await validateQqAccount(credential,previous,true,()=>{},async(path,s)=>{
 if(path.endsWith("check_expired"))return body({expired:!s.cookie.includes("musickey=new")});
 if(path.endsWith("refresh_credential"))return body({musicid:123,musickey:"new"});
 if(path.endsWith("get_vip_info"))return body({svip:1});
 return body({playlists:[{uin:123,nick:"Mine",avatar:"https://qlogo.cn/avatar"}]});
 });
 expect(result.refreshed).toBe(true);expect(result.status).toMatchObject({validity:"valid",isVip:true,nickname:"Mine",avatar:"https://qlogo.cn/avatar"});
 });
});
describe("extra web login",()=>{
 it("isolates account, device and source; rejects unsafe navigation",()=>{
 expect(new Set([webMusicScopeKey("d","a","migu"),webMusicScopeKey("d","b","migu"),webMusicScopeKey("d","a","fivesing"),webMusicScopeKey("e","a","migu")]).size).toBe(4);
 expect(isExtraWebLoginNavigation("migu","https://music.migu.cn/")).toBe(true);
 expect(isExtraWebLoginNavigation("migu","https://migu.cn.evil.example/")).toBe(false);
 expect(isExtraWebLoginNavigation("migu","http://music.migu.cn/")).toBe(false);
 expect(pickExtraMusicSession("fivesing",[{name:"track",value:"1"}])).toBeNull();
 expect(pickExtraMusicSession("fivesing",[{name:"5sing_auth",value:"good"},{name:"bad;name",value:"bad"}])?.cookie).toBe("5sing_auth=good");
 });
 it("requires explicit backend accountLogin capability",()=>{
 const cfg=(capabilities:string[],enabled=true)=>({musicSources:{sources:{migu:{enabled,trial:true,capabilities}}}}) as Parameters<typeof canMusicSource>[2];
 expect(canMusicSource("migu","accountLogin",null)).toBe(false);
 expect(canMusicSource("migu","accountLogin",cfg(["search"]))).toBe(false);
 expect(canMusicSource("migu","accountLogin",cfg(["accountLogin"],false))).toBe(false);
 expect(canMusicSource("migu","accountLogin",cfg(["accountLogin"]))).toBe(true);
 expect(canMusicSource("migu","accountLogin",cfg(["accountLogin"]),true)).toBe(false);
 });
});
