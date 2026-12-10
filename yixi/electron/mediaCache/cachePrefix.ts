/** Cap the faster cache branch of a tee. Never await tee.cancel(): its peer may still play. */
export function cachePrefix(body:ReadableStream<Uint8Array>,bytes:number){
 const reader=body.getReader();
 let remaining=bytes,finished=false;
 function finish(){if(finished)return;finished=true;void reader.cancel().catch(()=>{});try{reader.releaseLock();}catch{}}
 return new ReadableStream<Uint8Array>({
  async pull(output){
   if(finished)return;
   try{
    if(remaining<=0){finish();output.close();return;}
    const {done,value}=await reader.read();
    if(finished)return;
    if(done){finish();output.close();return;}
    const chunk=value.subarray(0,remaining);
    remaining-=chunk.byteLength;output.enqueue(chunk);
    if(remaining===0){finish();output.close();}
   }catch(error){if(!finished){finish();output.error(error);}}
  },
  cancel(){finish();}
 });
}
