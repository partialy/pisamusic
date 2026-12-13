import { beforeEach, describe, expect, it, vi } from "vitest";
const mocks = vi.hoisted(() => ({
  session: {loggedIn:true, token:"jwt-a", user:{id:"a"}},
  attempt:1, request:vi.fn(), refresh:vi.fn(),
}));
vi.mock("../account/accountIdentity",()=>({currentAuthAttempt:()=>mocks.attempt}));
vi.mock("../system/systemClient",()=>({
  getAccountSession:()=>mocks.session,
  requestSystemWithStatus:mocks.request,
  refreshAccountSession:mocks.refresh,
  unwrapResponse:(body:{success:boolean;data:unknown})=>{if(!body.success)throw new Error("request failed");return body.data;},
}));
import {fetchListeningInsights,fetchListeningTracks,listeningTracksQuery} from "./listeningClient";
const success=(data:unknown)=>({httpStatus:200,body:{success:true,code:0,data}});
beforeEach(()=>{mocks.request.mockReset();mocks.refresh.mockReset();mocks.session={loggedIn:true,token:"jwt-a",user:{id:"a"}};mocks.attempt=1;});
describe("listening insight and track query",()=>{
  it("requests both ranges with explicit account token",async()=>{
    mocks.request.mockResolvedValue(success({days:7}));
    await fetchListeningInsights(7);
    await fetchListeningInsights(30);
    expect(mocks.request.mock.calls.map(c=>c[0])).toEqual(["/api/listening/insights?days=7","/api/listening/insights?days=30"]);
    expect(mocks.request.mock.calls[0][1].token).toBe("jwt-a");
  });
  it("only downgrades missing insights",async()=>{
    mocks.request.mockResolvedValueOnce({httpStatus:404,body:{success:false,code:404}}).mockResolvedValueOnce({httpStatus:500,body:{success:false,code:500}});
    expect(await fetchListeningInsights()).toBeNull();
    await expect(fetchListeningInsights()).rejects.toThrow();
  });
  it("passes pagination, sort and source",async()=>{
    mocks.request.mockResolvedValue(success({list:[],total:0,hasMore:false}));
    await fetchListeningTracks({offset:20,limit:20,source:"kw",sort:"playCount"});
    expect(mocks.request.mock.calls[0][0]).toBe("/api/listening/tracks?offset=20&limit=20&source=kw&sort=playCount");
    expect(listeningTracksQuery({source:"kg-lite"}).query.get("source")).toBe("kg-lite");
    expect(listeningTracksQuery({offset:-5,limit:100}).query.toString()).toBe("offset=0&limit=50");
  });
  it("does not request tracks for guests",async()=>{
    mocks.session={loggedIn:false,token:"",user:{id:""}};
    expect((await fetchListeningTracks()).list).toEqual([]);
    expect(mocks.request).not.toHaveBeenCalled();
  });
  it("rejects late results after account switch",async()=>{
    let resolve!:(value:unknown)=>void;
    mocks.request.mockReturnValue(new Promise(r=>{resolve=r;}));
    const pending=fetchListeningInsights();
    mocks.session={loggedIn:true,token:"jwt-b",user:{id:"b"}};mocks.attempt++;
    resolve(success({days:7}));
    await expect(pending).rejects.toThrow("账号状态已变更");
  });
});
