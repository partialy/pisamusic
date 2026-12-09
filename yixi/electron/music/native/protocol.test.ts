import {describe,it,expect,vi,afterEach} from "vitest";
import {kgSign,wyEapi,wyWeapi,kgCloudEncrypt,kgCloudDecrypt,decodeKrc} from "./protocol";
import {nativeSearchRaw,nativeCloudRequest} from "./client";
const sample={a:1,keyword:"Pisa",z:{x:"x"}};
describe("KG/WY native protocol",()=>{
 afterEach(()=>vi.unstubAllGlobals());
 it("matches shared Kotlin protocol vectors",()=>{
  expect(kgSign(sample)).toBe("a0038ef29665541297d1ac032db58f64");
  expect(wyEapi("/api/search/get",sample).params).toBe("1AF0E93B0E3EA03CE4E7F1B6AD7BD32BF17699956A99C1B1A9C1433FF5EC273B8D2E0A00D87977239D5EF893704746A9DD026B75F38307D0339D4BC87C4B217B11D21F307ECE77963603DFAB40867B7FCC7634DF2085A46AEF0291C8BDC30FF691ACF5A904B49A8284E9517CE26347F4");
  expect(wyWeapi(sample,"1234567890abcdef")).toEqual({params:"IB0ectLV+Tg4RZJxjfXOEiO77wPPQ8HB7BpbKXirGIv1W5qxKFbGNtgsKq4W0rlWKnIWioZXMTvJSOY2Jst6JYpu1/H8vuNNR/SBNlA/S7s=",encSecKey:"bc05a756cb87b1a2674efda9e90a27d641dcbbe2e6b7be3b61193e47315c298183d409578ac80502bd441d82bf1611d6d9238bcaf64794d096417b726373fdd8cf4a9e9d31d198d6d785ffa3d0a2e8c621b4d6c019fabe0ca6f3a815d9f2a4875a0bcab968f331f394566e1162603ed1dd002aa89b47fd8dcbc77d2c6976efed"});
  const c=kgCloudEncrypt(sample,"abcdef");
  expect(c.body.toString("hex")).toBe("9b22c89f0fba0665ffbe484821a39d27929bf20e3ec98cf251a722a08289a91d4d99bfd9103c6eb09be3e4b718fe4074");
  expect(kgCloudDecrypt(c.body,c.key)).toEqual(sample);
  expect(decodeKrc("a3JjMTjb6kFqAqR2ZQa5mM+BVG82YsiyezJM7lS8")).toBe("[100,100]<0,100,0>test");
  expect(()=>decodeKrc("AAAA")).toThrow();
 });
 it("requests only source endpoints for native search and rejects failures",async()=>{
  const fetch=vi.fn(async (_url:URL)=>new Response(JSON.stringify({status:1,error_code:0,data:{lists:[],total:0}}),{status:200}));
  vi.stubGlobal("fetch",fetch);
  expect(await nativeSearchRaw("kg","test",1,20)).toMatchObject({data:{lists:[]}});
  const target=new URL(String(fetch.mock.calls[0]?.[0]));
  expect(target.hostname).toBe("gateway.kugou.com");expect(target.pathname).toBe("/v2/search/song");
  fetch.mockImplementationOnce(async()=>new Response("",{status:429}));
  await expect(nativeSearchRaw("kg","test",1,20)).rejects.toThrow();
  expect(fetch).toHaveBeenCalledTimes(2);
 });
 it("requires personal session for cloud list",async()=>{
  const fetch=vi.fn();vi.stubGlobal("fetch",fetch);
  await expect(nativeCloudRequest("kg","/user/cloud",{page:1,pagesize:10},"")).rejects.toThrow();
  await expect(nativeCloudRequest("wy","/user/cloud",{limit:10,offset:0},"")).rejects.toThrow();
  expect(fetch).not.toHaveBeenCalled();
 });
});
