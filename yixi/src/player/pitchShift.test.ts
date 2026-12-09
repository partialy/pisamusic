import {describe,it,expect} from "vitest";
import {readFileSync} from "node:fs";
import {runInNewContext} from "node:vm";
describe("音高 worklet",()=>{
  it("输出有限且独立提高/降低频率",()=>{
    const source=readFileSync(new URL("./pitchShift.worklet.js",import.meta.url),"utf8");
    const sampleRate=48000;
    let Constructor:any;
    class FakeAudioWorkletProcessor {port={onmessage:null};}
    runInNewContext(source,{AudioWorkletProcessor:FakeAudioWorkletProcessor,sampleRate,registerProcessor:(_name:string,ctor:any)=>{Constructor=ctor;}});
    function dominant(ratio:number){
      const processor=new Constructor();
      const output:number[]=[];
      for(let start=0;start<sampleRate*2;start+=128){
        const samples=Float32Array.from({length:128},(_,i)=>Math.sin(2*Math.PI*440*(start+i)/sampleRate));
        const result=new Float32Array(128);
        processor.process([[samples,samples]],[[result,new Float32Array(128)]],{ratio:[ratio]});
        if(start>sampleRate)output.push(...result);
      }
      expect(output.every(Number.isFinite)).toBe(true);
      expect(Math.max(...output.map(Math.abs))).toBeLessThanOrEqual(1.001);
      // 测量稳态频谱峰；双窗处理允许少量调制旁带。
      let best=0,peak=-1;
      for(let f=300;f<=620;f+=2){
        let real=0,imag=0;
        for(let i=0;i<output.length;i+=4){
          const phase=2*Math.PI*f*i/sampleRate;
          real+=output[i]*Math.cos(phase);imag+=output[i]*Math.sin(phase);
        }
        const power=real*real+imag*imag;
        if(power>peak){peak=power;best=f;}
      }
      return best;
    }
    expect(Math.abs(dominant(2**(5/12))-440*2**(5/12))).toBeLessThan(15);
    expect(Math.abs(dominant(2**(-5/12))-440*2**(-5/12))).toBeLessThan(15);
  });
});
