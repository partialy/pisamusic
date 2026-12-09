import type { CacheableRemoteRange } from "./integrity";

/** Resume at the first byte not delivered; never replay bytes or exceed advertised length. */
export function recoveringStream(
  initial:ReadableStream<Uint8Array>,
  range:CacheableRemoteRange,
  reopen:(start:number,end:number,signal:AbortSignal)=>Promise<ReadableStream<Uint8Array>>,
  maxRetries=2,
):ReadableStream<Uint8Array>{
  const controller=new AbortController();
  let reader=initial.getReader(),cursor=range.start,retries=0;
  let cancelled=false;
  return new ReadableStream<Uint8Array>({
    async pull(output){
      while(!cancelled){
        try{
          const {done,value}=await reader.read();
          if(cancelled)return;
          if(done){
            if(cursor!==range.end+1)throw new Error("音频提前 EOF");
            reader.releaseLock();output.close();return;
          }
          if(!value?.byteLength)continue;
          if(value.byteLength>range.end-cursor+1)throw new Error("音频超过声明范围");
          cursor+=value.byteLength;output.enqueue(value);
          return;
        }catch(error){
          if(cancelled)return;
          try{await reader.cancel();}catch{}finally{reader.releaseLock();}
          if(cursor>range.end||retries++>=maxRetries){output.error(error);return;}
          try{
            const next=await reopen(cursor,range.end,controller.signal);
            if(cancelled){await next.cancel();return;}
            reader=next.getReader();
          }catch(reopenError){if(!cancelled)output.error(reopenError);return;}
        }
      }
    },
    async cancel(){
      cancelled=true;controller.abort();
      try{await reader.cancel();}catch{}
    }
  });
}
