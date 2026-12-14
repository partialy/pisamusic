import { describe, expect, it, vi } from "vitest";
import type { CommentAccountSession } from "./songCommentAccount";
import type { CommentPage, SongComment } from "../../src/types/songComments";
import { mapComments, mapQqNativeCommentPage } from "./songCommentMappers";
import { commentEpoch, commentResource, invalidateCommentEvidence, recordCommentEvidence, verifiedCommentTarget } from "./songCommentEvidence";

vi.mock("../requestCache/cacheManager",()=>{
  const epochs=new Map<string,string>();
  return {publicRequestCache:{resourceEpoch:(scope:string)=>epochs.get(scope)??"0",bumpResourceEpoch:(scope:string,epoch:string)=>epochs.set(scope,epoch)}};
});
const account:CommentAccountSession={source:"kg",userId:"123",cookie:"fixture",revision:"rev1"};
const row=(id:string,own?:boolean):SongComment=>({id,author:"测试",avatar:"",content:"测试",time:"",likes:0,replyCount:0,specialId:"456",ownedByMe:own});
const page=(...items:SongComment[]):CommentPage=>({items,total:items.length,hasMore:false,resourceId:"456"});
describe("trusted comment evidence",()=>{
  it("only permits actual own comments under the same account/song/root",()=>{
    recordCommentEvidence(account,"100",undefined,undefined,page(row("1",true),row("2",false)),"0");
    expect(verifiedCommentTarget(account,"100",undefined,"1",true,false)?.commentId).toBe("1");
    expect(verifiedCommentTarget(account,"100",undefined,"2",true,false)).toBeUndefined();
    expect(verifiedCommentTarget({...account,revision:"rev2"},"100",undefined,"1",true,false)).toBeUndefined();
    expect(verifiedCommentTarget(account,"101",undefined,"1",true,false)).toBeUndefined();
    recordCommentEvidence(account,"100","9","456",page(row("3",true)),"0");
    expect(verifiedCommentTarget(account,"100","9","3",true,false)).toBeUndefined();
    recordCommentEvidence(account,"100","1","456",page(row("3",true)),"0");
    expect(verifiedCommentTarget(account,"100","1","3",true,false)?.rootId).toBe("1");
  });
  it("invalidates only the shared KG/KL song and rejects stale in-flight reads",()=>{
    recordCommentEvidence(account,"200",undefined,undefined,page(row("1",true)),"0");
    recordCommentEvidence(account,"201",undefined,undefined,page(row("2",true)),"0");
    invalidateCommentEvidence("kg-lite","200");
    expect(commentEpoch("kg","200")).toBe(commentEpoch("kg-lite","200"));
    expect(commentEpoch("kg","200")).not.toBe("0");
    expect(commentEpoch("kg","201")).toBe("0");
    expect(commentResource(account,"200")).toBeUndefined();
    expect(verifiedCommentTarget(account,"200",undefined,"1",true,false)).toBeUndefined();
    expect(verifiedCommentTarget(account,"201",undefined,"2",true,false)).toBeDefined();
    expect(recordCommentEvidence(account,"200",undefined,undefined,page(row("1",true)),"0")).toBe(false);
  });
  it("never assigns anonymous ownership or a rounded id",()=>{
    expect(mapComments([{id:"1",user_id:"123"}],true,true)[0].ownedByMe).toBeUndefined();
    expect(mapComments([{id:"1",user_id:"123"}],true,true,"123",true)[0].ownedByMe).toBe(true);
    expect(mapComments([{id:9007199254740992,user_id:"123"}],true,true,"123",true)).toEqual([]);
    const qq={CommentList:{Comments:[{CmId:"x",IsSelf:1,IsPraised:0}]}};
    expect(mapQqNativeCommentPage(qq).items[0].ownedByMe).toBeUndefined();
    expect(mapQqNativeCommentPage(qq,undefined,false,true).items[0]).toMatchObject({ownedByMe:true,likedByMe:false});
  });
});
