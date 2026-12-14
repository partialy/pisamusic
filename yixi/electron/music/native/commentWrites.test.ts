import { describe, expect, it, vi } from "vitest";
import { buildNativeCommentWrite, executeNativeCommentWrite, parseNativeCommentWrite } from "./commentWrites";
import { KG_PROFILE, md5 } from "./protocol";

const kg = "userid=123; token=fixture; dfid=fixture-device; mid=987";
const target = {songId:"1234",specialId:"4567",resourceName:"测试歌曲",rootId:"88",commentId:"99"};
describe("native comment write protocol",()=>{
  it("signs the exact KG send body and uses only upstream host",()=>{
    const wire=buildNativeCommentWrite("kg",kg,target,"send","测试",100);
    const body=String(wire.init.body);
    expect(wire.url.hostname).toBe("gateway.kugou.com");
    expect(wire.url.searchParams.get("childrenid")).toBe("4567");
    expect(wire.url.searchParams.get("r")).toBe("commentsv3/add");
    expect(wire.url.searchParams.get("key")).toBe(md5(String(KG_PROFILE.appid)+KG_PROFILE.salt+KG_PROFILE.clientver+"100987"+body));
    expect(JSON.parse(body).data.album_audio_id).toBe("1234");
  });
  it("separates KL credentials and sends root and immediate target",()=>{
    const cookie=kg+"; KUGOU_API_PLATFORM=lite";
    const reply=buildNativeCommentWrite("kg-lite",cookie,target,"reply","回复",100);
    expect(reply.url.searchParams.get("appid")).toBe("3116");
    expect(reply.url.searchParams.get("tid")).toBe("88");
    expect(reply.url.searchParams.get("pid")).toBe("99");
    expect(reply.url.searchParams.get("is_t")).toBe("0");
    const del=buildNativeCommentWrite("kg-lite",cookie,target,"delete",undefined,100);
    expect(del.init.method).toBe("GET");
    expect(del.url.searchParams.get("cid")).toBe("99");
    expect(del.url.searchParams.get("tid")).toBe("88");
    expect(()=>buildNativeCommentWrite("kg",cookie,target,"delete",undefined,100)).toThrow();
  });
  it("builds WY and QQ authenticated native operations",()=>{
    const wy=buildNativeCommentWrite("wy","MUSIC_U=fixture; __csrf=fixture",target,"delete");
    expect(wy.url.href).toBe("https://music.163.com/weapi/resource/comments/delete");
    const qq=buildNativeCommentWrite("qq","musicid=123; musickey=fixture",target,"reply","回复");
    expect(qq.url.hostname).toBe("u.y.qq.com");
    const body=JSON.parse(String(qq.init.body));
    expect(body.comm.uin).toBe("123");
    expect(body.req_0.method).toBe("AddComment");
    expect(body.req_0.param.RepliedCmId).toBe("99");
  });
  it("rejects missing success fields and unsafe numeric IDs",()=>{
    expect(parseNativeCommentWrite("qq","delete",{code:0,req_0:{code:0,data:{}}}).status).toBe("UNKNOWN_OUTCOME");
    expect(parseNativeCommentWrite("wy","send",{code:200}).status).toBe("UNKNOWN_OUTCOME");
    expect(parseNativeCommentWrite("wy","send",{code:200,comment:{commentId:9007199254740992}}).status).toBe("UNKNOWN_OUTCOME");
    expect(parseNativeCommentWrite("kg","delete",{status:1,error_code:0}).status).toBe("SUCCESS");
    expect(parseNativeCommentWrite("qq","send",{code:0,req_0:{code:0,data:{VerifyUrl:"https://y.qq.com/"}}}).status).toBe("VERIFICATION_REQUIRED");
  });
  it("never retries ambiguous write failures",async()=>{
    const wire=buildNativeCommentWrite("kg",kg,target,"send","测试",100);
    const fetcher=vi.fn(async()=>{throw new Error("timeout");});
    expect((await executeNativeCommentWrite("kg","send",wire,fetcher as typeof fetch)).status).toBe("UNKNOWN_OUTCOME");
    expect(fetcher).toHaveBeenCalledTimes(1);
  });

  it("covers send, root reply and delete across four sources, including saved KG device aliases",()=>{
    const root={...target,rootId:"88",commentId:"88"};
    for(const source of ["kg","kg-lite"] as const){
      const cookie="userid=123; token=fixture; kg_dfid=device123; kg_mid=987"+(source==="kg-lite"?"; KUGOU_API_PLATFORM=lite":"");
      const send=buildNativeCommentWrite(source,cookie,root,"send","测试",100);
      expect(send.url.searchParams.get("mid")).toBe("987");
      expect(send.url.searchParams.get("dfid")).toBe("device123");
      const reply=buildNativeCommentWrite(source,cookie,root,"reply","回复",100);
      expect(reply.url.searchParams.get("pid")).toBe("0");
      expect(reply.url.searchParams.get("is_t")).toBe("1");
      const del=buildNativeCommentWrite(source,cookie,root,"delete",undefined,100);
      expect(del.url.searchParams.has("tid")).toBe(false);
      expect(()=>buildNativeCommentWrite(source,cookie+"; mid=other",root,"delete")).toThrow();
    }
    for(const [action,path] of [["send","add"],["reply","reply"],["delete","delete"]] as const){
      const wy=buildNativeCommentWrite("wy","MUSIC_U=fixture; __csrf=fixture",root,action,"测试");
      expect(wy.url.pathname).toBe("/weapi/resource/comments/"+path);
      expect(wy.init.method).toBe("POST");
      const qq=buildNativeCommentWrite("qq","musicid=123; musickey=fixture",root,action,"测试");
      const req=JSON.parse(String(qq.init.body)).req_0;
      expect(req.method).toBe(action==="delete"?"DelComment":"AddComment");
      if(action==="reply")expect(req.param.RepliedCmId).toBe("88");
      if(action==="delete")expect(req.param.CommentId).toBe("88");
      if(action==="send")expect(req.param).not.toHaveProperty("RepliedCmId");
    }
  });
  it("rejects obsolete like actions even when passed by untyped callers",()=>{
    for(const [source,cookie] of [["kg",kg],["kg-lite",kg+"; KUGOU_API_PLATFORM=lite"],["wy","MUSIC_U=fixture"],["qq","musicid=123; musickey=fixture"]] as const){
      expect(()=>buildNativeCommentWrite(source,cookie,target,"like" as never)).toThrow();
      expect(()=>buildNativeCommentWrite(source,cookie,target,"unlike" as never)).toThrow();
    }
  });
  it("does not label incomplete success responses as definite failures",()=>{
    expect(parseNativeCommentWrite("kg","delete",{error_code:0}).status).toBe("UNKNOWN_OUTCOME");
    expect(parseNativeCommentWrite("qq","delete",{code:null}).status).toBe("UNKNOWN_OUTCOME");
    expect(parseNativeCommentWrite("qq","delete",{code:0,req_0:{code:null}}).status).toBe("UNKNOWN_OUTCOME");
  });
});
