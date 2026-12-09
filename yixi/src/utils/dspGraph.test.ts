import { afterEach,describe,expect,it,vi } from "vitest";
import { DspGraphController,DSP_FADE_SECONDS,smoothParam } from "./dspGraph";
import { createDspSnapshot,migrateLegacyState,normalizeDspConfig,REVERB_MODES,updateDspConfig } from "./dspConfig";
import { generateReverbImpulse,reverbMix } from "./dspReverb";

class Param{
  value=1;
  ramps:{value:number;end:number}[]=[];
  cancelScheduledValues(){}
  cancelAndHoldAtTime(){}
  setValueAtTime(value:number){this.value=value;}
  linearRampToValueAtTime(value:number,end:number){this.value=value;this.ramps.push({value,end});}
}
class Node{
  kind:string;
  gain=new Param();frequency=new Param();Q=new Param();delayTime=new Param();pan=new Param();
  threshold=new Param();knee=new Param();ratio=new Param();attack=new Param();release=new Param();
  fftSize=2048;
  connections=new Set<Node>();disconnected=false;
  constructor(kind:string){this.kind=kind;}
  connect(node:Node){this.connections.add(node);return node;}
  disconnect(node?:Node){if(node)this.connections.delete(node);else{this.connections.clear();this.disconnected=true;}}
  start(){}stop(){}
  getFloatTimeDomainData(array:Float32Array){array.fill(0);}
}
class Context{
  currentTime=1;
  sampleRate=8000;
  nodes:Node[]=[];
  make(kind:string){const n=new Node(kind);this.nodes.push(n);return n;}
  createGain(){return this.make("gain");}
  createBiquadFilter(){return this.make("filter");}
  createAnalyser(){return this.make("analyser");}
  createChannelSplitter(){return this.make("splitter");}
  createChannelMerger(){return this.make("merger");}
  createDelay(){return this.make("delay");}
  createStereoPanner(){return this.make("panner");}
  createOscillator(){return this.make("oscillator");}
  createConvolver(){return this.make("convolver");}
  createDynamicsCompressor(){return this.make("compressor");}
  createWaveShaper(){return this.make("safety");}
  createBuffer(channels:number,length:number){
    const data=Array.from({length:channels},()=>new Float32Array(length));
    return {getChannelData:(ch:number)=>data[ch]};
  }
}
const makeState=(mode:"hall"|"room"="hall")=>{
  const base=migrateLegacyState(null);
  return updateDspConfig(base,normalizeDspConfig({...base.config,enabled:true,reverb:{mode,wet:400,preDelayMs:80,damping:350}}));
};
afterEach(()=>vi.useRealTimers());
describe("DSP Web Audio graph",()=>{
  it("uses a 25 ms linear ramp rather than step gain changes",()=>{
    const param=new Param();
    smoothParam(param as unknown as AudioParam,0,3);
    expect(param.ramps).toEqual([{value:0,end:3+DSP_FADE_SECONDS}]);
  });
  it("releases wet paths after A/B and resumes cleanly without rebuilding the source",()=>{
    vi.useFakeTimers();
    const c=new Context(),input=c.make("input"),output=c.make("output"),statuses:string[]=[];
    const graph=new DspGraphController(c as unknown as AudioContext,input as unknown as AudioNode,output as unknown as AudioNode,s=>statuses.push(s));
    const state=makeState();
    graph.update(createDspSnapshot(state,1,false));vi.advanceTimersByTime(40);
    expect(input.connections.size).toBe(2);
    const old=c.nodes.find(n=>n.kind==="convolver")!;
    expect(old.disconnected).toBe(false);
    graph.update(createDspSnapshot(state,2,true));vi.advanceTimersByTime(40);
    expect(input.connections.size).toBe(1);
    expect(old.disconnected).toBe(true);
    expect([...input.connections][0].gain.value).toBe(1);
    expect(statuses[statuses.length-1]).toBe("ab-bypass");
    graph.update(createDspSnapshot(state,3,false));vi.advanceTimersByTime(40);
    expect(input.connections.size).toBe(2);
    expect(c.nodes.filter(n=>n.kind==="convolver"&&!n.disconnected)).toHaveLength(1);
    expect(statuses[statuses.length-1]).toBe("active");
    graph.resetBoundary(false);
  });
  it("seek/cut clears old convolution and cancels pending room changes",()=>{
    vi.useFakeTimers();
    const c=new Context(),input=c.make("input"),output=c.make("output");
    const graph=new DspGraphController(c as unknown as AudioContext,input as unknown as AudioNode,output as unknown as AudioNode,()=>{});
    graph.update(createDspSnapshot(makeState(),1,false));vi.advanceTimersByTime(40);
    const first=c.nodes.find(n=>n.kind==="convolver")!;
    graph.update(createDspSnapshot(makeState("room"),2,false));
    graph.resetBoundary();
    expect(first.disconnected).toBe(true);
    const next=c.nodes.filter(n=>n.kind==="convolver");
    expect(next).toHaveLength(2);
    vi.advanceTimersByTime(300);
    expect(c.nodes.filter(n=>n.kind==="convolver")).toHaveLength(2);
    expect(input.connections.size).toBe(2);
    graph.resetBoundary(false);
    expect(next.every(n=>n.disconnected)).toBe(true);
    expect(input.connections.size).toBe(1);
  });
  it("does not rebuild the wet graph for gain/Q/wet/predelay adjustments",()=>{
    vi.useFakeTimers();
    const c=new Context(),input=c.make("input"),output=c.make("output");
    const graph=new DspGraphController(c as unknown as AudioContext,input as unknown as AudioNode,output as unknown as AudioNode,()=>{});
    let state=makeState();graph.update(createDspSnapshot(state,1,false));vi.advanceTimersByTime(40);
    const count=c.nodes.length;
    state=updateDspConfig(state,normalizeDspConfig({...state.config,peq:{...state.config.peq,bands:state.config.peq.bands.map((b,i)=>i===0?{...b,gainDb:4,q:2}:b)},reverb:{...state.config.reverb,wet:700,preDelayMs:24}}));
    graph.update(createDspSnapshot(state,2,false));vi.advanceTimersByTime(200);
    expect(c.nodes.length).toBe(count);graph.resetBoundary(false);
  });
});
describe("algorithmic impulse response",()=>{
  it("produces bounded, decaying, decorrelated deterministic impulses for six rooms",()=>{
    const sizes=new Set<number>();
    for(const mode of REVERB_MODES.filter(m=>m!=="none")){
      const [left,right]=generateReverbImpulse(48000,mode,350);
      expect(left.length).toBe(right.length);sizes.add(left.length);
      expect(left.every(Number.isFinite)).toBe(true);
      expect(left.some((v,i)=>v!==right[i])).toBe(true);
      const energy=left.reduce((sum,v)=>sum+v*v,0);
      expect(energy).toBeCloseTo(.36,4);
      const quarter=Math.floor(left.length/4);
      expect(left.slice(-quarter).reduce((sum,v)=>sum+v*v,0)).toBeLessThan(energy*.01);
      expect(generateReverbImpulse(48000,mode,350)[0]).toEqual(left);
    }
    expect(sizes.size).toBe(6);
    expect(generateReverbImpulse(192000,"church",900)[0].length).toBeLessThanOrEqual(192000*2.4);
  });
  it("bypasses wet zero or none and bounds all mix coefficients",()=>{
    expect(reverbMix({mode:"none",wet:1000,preDelayMs:80,damping:900})).toEqual({dry:1,wet:0});
    expect(reverbMix({mode:"hall",wet:0,preDelayMs:0,damping:50})).toEqual({dry:1,wet:0});
    expect(reverbMix({mode:"hall",wet:1000,preDelayMs:80,damping:900})).toEqual({dry:.6799999999999999,wet:.65});
  });
});
