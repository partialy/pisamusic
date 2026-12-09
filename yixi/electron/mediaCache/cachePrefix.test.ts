import {describe,it,expect} from "vitest";
import {cachePrefix} from "./cachePrefix";
import {recoveringStream} from "./recoveringStream";
describe("bounded foreground cache",()=>{
 it("releases cache branch at prefix without truncating the player",async()=>{
  const bytes=Uint8Array.from({length:4096},(_,i)=>i%251);
  const [player,cache]=new Response(bytes).body!.tee();
  expect(new Uint8Array(await new Response(cachePrefix(cache,256)).arrayBuffer())).toEqual(bytes.subarray(0,256));
  expect(new Uint8Array(await new Response(player).arrayBuffer())).toEqual(bytes);
 });
 it("external cancellation interrupts a stalled stream and does not reconnect",async()=>{
  const controller=new AbortController();let cancelled=false,calls=0;
  const body=new ReadableStream<Uint8Array>({pull(){return new Promise(()=>{});},cancel(){cancelled=true;}});
  const stream=recoveringStream(body,{start:0,end:3,total:4},async()=>{calls++;return new Response("abcd").body!;},2,controller.signal);
  const read=new Response(stream).arrayBuffer();controller.abort(new Error("switch"));
  await expect(read).rejects.toThrow("switch");expect(calls).toBe(0);expect(cancelled).toBe(true);
 });
 it("retries a transient reopen error but not an incompatible representation",async()=>{
  let calls=0;
  const stream=recoveringStream(new Response("ab").body!,{start:0,end:3,total:4},async()=>{if(++calls===1)throw new TypeError("network");return new Response("cd").body!;});
  expect(await new Response(stream).text()).toBe("abcd");expect(calls).toBe(2);
  calls=0;const terminal=recoveringStream(new Response("ab").body!,{start:0,end:3,total:4},async()=>{calls++;throw new Error("incompatible");});
  await expect(new Response(terminal).text()).rejects.toThrow("incompatible");expect(calls).toBe(1);
 });
});
