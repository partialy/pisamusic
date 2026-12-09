import type { MediaCacheSegment } from "./types";

export type MissingRange = {start:number;end:number};
export function missingRanges(total:number, segments:Pick<MediaCacheSegment,"startByte"|"endByte">[]):MissingRange[] {
  if(!Number.isSafeInteger(total)||total<=0)return [];
  const result:MissingRange[]=[];
  let cursor=0;
  for(const s of [...segments].sort((a,b)=>a.startByte-b.startByte)){
    if(s.endByte<cursor||s.startByte>=total)continue;
    if(s.startByte>cursor)result.push({start:cursor,end:s.startByte-1});
    cursor=Math.max(cursor,s.endByte+1);
    if(cursor>=total)break;
  }
  if(cursor<total)result.push({start:cursor,end:total-1});
  return result;
}
export function canFillCache(limit:number,used:number,gaps:MissingRange[]){
  return limit>0&&gaps.length>0&&used>=0&&used+gaps.reduce((n,g)=>n+g.end-g.start+1,0)<=limit;
}

/** Only one background transfer per active track. Abort before switching or foreground misses. */
export class FullCacheCoordinator {
  private activeKey="";
  private generation=0;
  private job:{key:string;controller:AbortController;promise:Promise<void>}|undefined;
  activate(key:string){
    if(this.activeKey!==key){this.generation++;this.cancel();this.activeKey=key;}
  }
  cancel(){this.job?.controller.abort();}
  isActive(key:string){return this.activeKey===key;}
  get size(){return this.job?1:0;}
  start(key:string,run:(signal:AbortSignal)=>Promise<void>):Promise<void>|undefined{
    if(!this.isActive(key))return undefined;
    if(this.job){
      if(!this.job.controller.signal.aborted)return this.job.key===key?this.job.promise:undefined;
      const generation=this.generation;
      return this.job.promise.then(()=>{if(generation===this.generation&&this.isActive(key))return this.start(key,run);});
    }
    const controller=new AbortController();
    const promise=Promise.resolve().then(()=>{if(!controller.signal.aborted)return run(controller.signal);}).catch(()=>{}).finally(()=>{
      if(this.job?.promise===promise)this.job=undefined;
    });
    this.job={key,controller,promise};
    return promise;
  }
}
