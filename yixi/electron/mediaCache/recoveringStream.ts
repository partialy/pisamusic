import type { CacheableRemoteRange } from "./integrity";

/** Resume at the first byte not delivered; never replay bytes or exceed advertised length. */
export function recoveringStream(
  initial:ReadableStream<Uint8Array>,
  range:CacheableRemoteRange,
  reopen:(start:number,end:number,signal:AbortSignal)=>Promise<ReadableStream<Uint8Array>>,
  maxRetries=2,
  externalSignal?:AbortSignal,
):ReadableStream<Uint8Array>{
  const controller=new AbortController();
  const signal=externalSignal?AbortSignal.any([controller.signal,externalSignal]):controller.signal;
  let reader:ReadableStreamDefaultReader<Uint8Array>|undefined=initial.getReader();
  let cursor=range.start,retries=0,ended=false;
  let outputController:ReadableStreamDefaultController<Uint8Array>;
  async function release(cancel:boolean){
    const current=reader;reader=undefined;
    if(!current)return;
    try{if(cancel)await current.cancel();}catch{}finally{try{current.releaseLock();}catch{}}
  }
  function cleanup(){signal.removeEventListener("abort",onAbort);}
  function fail(error:unknown){if(!ended){ended=true;cleanup();outputController.error(error);}}
  function onAbort(){fail(signal.reason);void release(true);}
  return new ReadableStream<Uint8Array>({
    start(output){outputController=output;if(signal.aborted)onAbort();else signal.addEventListener("abort",onAbort,{once:true});},
    async pull(output){
      while(!ended){
        try{
          signal.throwIfAborted();
          const current=reader;
          if(!current)throw new Error("音频续拉未建立");
          const {done,value}=await current.read();
          if(ended)return;
          if(done){
            if(cursor!==range.end+1)throw new Error("音频提前 EOF");
            ended=true;cleanup();await release(false);output.close();return;
          }
          if(!value?.byteLength)continue;
          if(value.byteLength>range.end-cursor+1){fail(new Error("音频超过声明范围"));void release(true);return;}
          cursor+=value.byteLength;output.enqueue(value);return;
        }catch(error){
          if(ended)return;
          await release(true);
          if(ended)return;
          if(cursor>range.end||retries>=maxRetries){fail(error);return;}
          let opened=false,lastError:unknown=error;
          while(!ended&&retries++<maxRetries){
            try{
              signal.throwIfAborted();
              const next=await reopen(cursor,range.end,signal);
              if(ended||signal.aborted){void next.cancel().catch(()=>{});return;}
              reader=next.getReader();opened=true;break;
            }catch(e){
              lastError=e;
              // Fetch connection failures may retry. Policy/representation errors are terminal.
              if(!(e instanceof TypeError)||signal.aborted)break;
            }
          }
          if(!opened){fail(lastError);return;}
        }
      }
    },
    async cancel(){
      if(ended)return;
      ended=true;cleanup();controller.abort();await release(true);
    }
  });
}
