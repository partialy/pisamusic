import test from "node:test";
import assert from "node:assert/strict";
import {Transform} from "node:stream";
import {CustomPlaybackSession} from "./customPlaybackSession.ts";
import type {openCustomMedia} from "./security/customMediaTransport.ts";

test("custom playback uses one live handle, closes stale session and guards seek",async()=>{
 let calls=0,closed=0,permitted=true;
 const observed:AbortSignal[]=[];
 const open:typeof openCustomMedia=async(_url,range,signal)=>{
  calls++;observed.push(signal);
  const start=range?.start??0,end=range?.endInclusive??3;
  const stream=new Transform({transform(chunk,_encoding,callback){callback(null,chunk);}});
  stream.end(Buffer.from("abcd").subarray(start,end+1));
  return {representation:{start,length:end-start+1,total:4},contentType:"audio/mpeg",etag:'"v1"',stream,close:()=>{closed++;stream.destroy();}};
 };
 const player=new CustomPlaybackSession(open);
 const controller=new AbortController();
 const resource={url:"https://example.com/audio.mp3",identity:"custom:test",allowed:()=>permitted};
 const url=player.register(resource,controller.signal);
 assert.equal((await player.handle(new Request("pisacache://custom/invalid"))).status,410);
 assert.equal(calls,0);
 const first=await player.handle(new Request(url,{headers:{range:"bytes=0-1"}}));
 assert.equal(first.status,206);assert.equal(first.headers.get("content-range"),"bytes 0-1/4");assert.equal(await first.text(),"ab");
 const second=await player.handle(new Request(url,{headers:{range:"bytes=-2"}}));
 assert.equal(await second.text(),"cd");assert.equal(closed,2);
 const next=player.register(resource,controller.signal);
 assert.ok(observed.every(signal=>signal.aborted));
 assert.equal((await player.handle(new Request(url))).status,410);
 permitted=false;assert.equal((await player.handle(new Request(next))).status,410);assert.equal(calls,2);
 player.clear();
});
