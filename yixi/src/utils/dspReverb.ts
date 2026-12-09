import { clamp, type ReverbConfig, type ReverbMode } from "./dspConfig";

/** 有界、确定性的双声道算法 IR；不加载外部音频或随机资源。 */
const rooms: Record<Exclude<ReverbMode,"none">,{decay:number;early:number;size:number}> = {
  hall:{decay:1.6,early:.026,size:1.1},room:{decay:.48,early:.009,size:.55},
  church:{decay:2.4,early:.044,size:1.5},stage:{decay:1.12,early:.018,size:.9},
  studio:{decay:.32,early:.006,size:.4},car:{decay:.22,early:.003,size:.25},
};
export function generateReverbImpulse(sampleRate:number,mode:ReverbMode,damping:number):readonly Float32Array[]{
  const rate=Math.round(clamp(sampleRate,48000,8000,192000));
  if(mode==="none")return [new Float32Array([0]),new Float32Array([0])];
  const room=rooms[mode],d=clamp(damping,350,50,900)/1000;
  const length=Math.ceil(rate*room.decay);
  return [0,1].map(channel=>{
    const data=new Float32Array(length);
    const onset=Math.min(length-1,Math.round(rate*room.early*(1+channel*.13)));
    let seed=(0x6d2b79f5+channel*0x1234567)>>>0, low=0,energy=0;
    const cutoff=6500*(1-d)+600;
    const alpha=1-Math.exp(-2*Math.PI*Math.min(cutoff,rate*.4)/rate);
    for(let i=onset;i<length;i++){
      seed=(Math.imul(seed,1664525)+1013904223)>>>0;
      const noise=seed/2147483648-1;
      low+=alpha*(noise-low);
      const t=(i-onset)/Math.max(1,length-onset);
      const value=low*Math.exp(-6.91*t)*(1-t);
      data[i]=value;energy+=value*value;
    }
    // 房型早期反射，左右去相关；控制 IR 能量，避免湿声过载。
    for(let i=0;i<4;i++){
      const index=onset+Math.round(rate*.007*room.size*(i+1)*(1+channel*.1));
      if(index<length){const previous=data[index];data[index]+=(i%2?-1:1)*.22/(i+1);energy+=data[index]**2-previous**2;}
    }
    const scale=.6/Math.sqrt(Math.max(1e-12,energy));
    for(let i=0;i<length;i++)data[i]*=scale;
    return data;
  });
}
export const reverbActive=(r:ReverbConfig)=>r.mode!=="none"&&r.wet>0;
export const reverbImpulseKey=(r:ReverbConfig)=>r.mode+":"+Math.round(r.damping/10)*10;
export function reverbMix(r:ReverbConfig):{dry:number;wet:number}{
  const wet=reverbActive(r)?r.wet/1000:0;
  return {dry:1-wet*.32,wet:wet*.65};
}
/** 边界代次使迟到的房型/调参任务不能将上一首的混响重新挂入。 */
export class DspBoundary {
  private revision=0;
  public capture(){return this.revision;}
  public reset(){return ++this.revision;}
  public current(revision:number){return revision===this.revision;}
}
