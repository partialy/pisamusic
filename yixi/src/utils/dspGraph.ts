import { DEFAULT_DSP_CONFIG, type DspConfig, type DspSnapshot } from "./dspConfig";
import { generateReverbImpulse, reverbActive, reverbImpulseKey, reverbMix } from "./dspReverb";

export const DSP_FADE_SECONDS=.025;
export const dbGain=(db:number)=>10**(db/20);
export type DspRuntimeStatus="not-attached"|"disabled"|"ab-bypass"|"active"|"error";
export function smoothParam(param:AudioParam,value:number,now:number,seconds=DSP_FADE_SECONDS){
  if(typeof param.cancelAndHoldAtTime==="function")param.cancelAndHoldAtTime(now);
  else {const current=param.value;param.cancelScheduledValues(now);param.setValueAtTime(current,now);}
  param.linearRampToValueAtTime(value,now+seconds);
}
const signature=(c:DspConfig)=>JSON.stringify([c.peq.bands.map(b=>b.type),c.output.limiterEnabled,reverbActive(c.reverb)?reverbImpulseKey(c.reverb):"none"]);

type FilterStage={filter:BiquadFilterNode;dry:GainNode;wet:GainNode;output:GainNode};

/** 每条湿路径拥有独立的滤波/卷积历史。普通参数只自动化 AudioParam。 */
export class DspWetGraph {
  public readonly input:GainNode;
  public readonly output:GainNode;
  public readonly key:string;
  private nodes:AudioNode[]=[];
  private hpf:FilterStage;
  private lpf:FilterStage;
  private bands:FilterStage[];
  private tone:BiquadFilterNode[]=[];
  private preamp:GainNode;
  private normalizeGain:GainNode;
  private normalizeAnalyser:AnalyserNode;
  private normalizeTimer:ReturnType<typeof setInterval>|undefined;
  private normalizeSamples:Float32Array<ArrayBuffer>;
  private crossL:GainNode;
  private crossR:GainNode;
  private depthL:GainNode;
  private depthR:GainNode;
  private directL:GainNode;
  private directR:GainNode;
  private midGain:GainNode;
  private sideGain:GainNode;
  private protectedGain:GainNode;
  private protectedOutput:GainNode;
  private sideLow:BiquadFilterNode;
  private sideDelay:DelayNode;
  private sideDry:GainNode;
  private sideWet:GainNode;
  private balanceL:GainNode;
  private balanceR:GainNode;
  private rotation:StereoPannerNode;
  private oscillator:OscillatorNode|null=null;
  private rotationGain:GainNode;
  private reverbDry:GainNode;
  private reverbWet:GainNode;
  private preDelay:DelayNode|null=null;
  private disposed=false;
  private first=true;

  private context:AudioContext;
  constructor(context:AudioContext,config:DspConfig){
    this.context=context;
    this.key=signature(config);
    try{
      this.input=this.gain();
      this.output=this.gain(0);
      this.preamp=this.gain();
      this.normalizeGain=this.gain();
      this.normalizeAnalyser=this.keep(context.createAnalyser());
      this.normalizeAnalyser.fftSize=2048;
      this.normalizeSamples=new Float32Array(this.normalizeAnalyser.fftSize);
      this.input.connect(this.normalizeAnalyser);
      this.input.connect(this.preamp);
      this.preamp.connect(this.normalizeGain);
      this.hpf=this.filterStage(this.normalizeGain,"highpass");
      this.lpf=this.filterStage(this.hpf.output,"lowpass");
      let previous:AudioNode=this.lpf.output;
      this.bands=config.peq.bands.map(b=>{
        const stage=this.filterStage(previous,b.type);
        previous=stage.output;return stage;
      });
      const toneTypes:BiquadFilterType[]=["lowshelf","peaking","peaking","peaking","peaking","peaking","peaking","peaking","peaking","highshelf"];
      for(const type of toneTypes){const filter=this.filter(type);this.tone.push(filter);previous.connect(filter);previous=filter;}

      // M/S 矩阵：强制 speakers 语义的双声道输入，确保 mono 的左右通道均有信号。
      const stereo=this.gain();
      stereo.channelCount=2;stereo.channelCountMode="explicit";stereo.channelInterpretation="speakers";
      previous.connect(stereo);
      const split=this.keep(context.createChannelSplitter(2));
      stereo.connect(split);
      const left=this.gain(),right=this.gain();
      this.directL=this.gain();this.directR=this.gain();
      split.connect(this.directL,0);split.connect(this.directR,1);
      this.directL.connect(left);this.directR.connect(right);
      const cross=(output:number,target:GainNode)=>{
        const delay=this.keep(context.createDelay(.01));delay.delayTime.value=.00028;
        const low=this.filter("lowpass");low.frequency.value=720;low.Q.value=-3.0103;
        const gain=this.gain(0);
        split.connect(delay,output);delay.connect(low);low.connect(gain);gain.connect(target);return gain;
      };
      this.crossL=cross(1,left);this.crossR=cross(0,right);
      const mid=this.gain(),side=this.gain(), halfL=this.gain(.5),halfR=this.gain(.5),negR=this.gain(-.5);
      left.connect(halfL);right.connect(halfR);right.connect(negR);
      halfL.connect(mid);halfR.connect(mid);halfL.connect(side);negR.connect(side);
      this.midGain=this.gain();mid.connect(this.midGain);
      this.sideLow=this.filter("lowpass");this.sideLow.Q.value=-3.0103;side.connect(this.sideLow);
      this.protectedGain=this.gain(0);this.sideLow.connect(this.protectedGain);
      // 拓宽高频 side，保留低频 side；相减构造互补频带。
      const high=this.gain(),subtract=this.gain(-1);side.connect(high);this.protectedGain.connect(subtract);subtract.connect(high);
      this.sideDelay=this.keep(context.createDelay(.002));high.connect(this.sideDelay);
      this.sideDry=this.gain();this.sideWet=this.gain(0);high.connect(this.sideDry);this.sideDelay.connect(this.sideWet);
      this.sideGain=this.gain();this.sideDry.connect(this.sideGain);this.sideWet.connect(this.sideGain);
      const widened=this.gain();this.protectedOutput=this.gain();this.protectedGain.connect(this.protectedOutput);this.protectedOutput.connect(widened);this.sideGain.connect(widened);
      const spatialL=this.gain(),spatialR=this.gain(),negativeSide=this.gain(-1);
      this.midGain.connect(spatialL);this.midGain.connect(spatialR);widened.connect(spatialL);widened.connect(negativeSide);negativeSide.connect(spatialR);

      this.balanceL=this.gain();this.balanceR=this.gain();
      spatialL.connect(this.balanceL);spatialR.connect(this.balanceR);
      const depth=(from:AudioNode,to:AudioNode,time:number)=>{
        const delay=this.keep(context.createDelay(.01));delay.delayTime.value=time;
        const gain=this.gain(0);from.connect(delay);delay.connect(gain);gain.connect(to);return gain;
      };
      this.depthL=depth(spatialR,this.balanceL,.0036);
      this.depthR=depth(spatialL,this.balanceR,.0047);
      const merge=this.keep(context.createChannelMerger(2));this.balanceL.connect(merge,0,0);this.balanceR.connect(merge,0,1);
      this.rotation=this.keep(context.createStereoPanner());
      this.rotationGain=this.gain(0);this.rotationGain.connect(this.rotation.pan);
      merge.connect(this.rotation);

      // Reverb 干湿分离：房型/阻尼变更使用独立图谱淡化，非运行中替换 buffer。
      this.reverbDry=this.gain();this.reverbWet=this.gain(0);
      const mix=this.gain();this.rotation.connect(this.reverbDry);this.reverbDry.connect(mix);this.reverbWet.connect(mix);
      if(reverbActive(config.reverb)){
        const highpass=this.filter("highpass");highpass.frequency.value=100;highpass.Q.value=-3.0103;
        const lowpass=this.filter("lowpass");lowpass.frequency.value=Math.min(6500,context.sampleRate*.35);lowpass.Q.value=-3.0103;
        this.preDelay=this.keep(context.createDelay(.1));
        const convolver=this.keep(context.createConvolver());convolver.normalize=false;
        const impulse=generateReverbImpulse(context.sampleRate,config.reverb.mode,Math.round(config.reverb.damping/10)*10);
        const buffer=context.createBuffer(2,impulse[0].length,context.sampleRate);
        impulse.forEach((samples,ch)=>buffer.getChannelData(ch).set(samples));
        convolver.buffer=buffer;
        this.rotation.connect(highpass);highpass.connect(lowpass);lowpass.connect(this.preDelay);
        this.preDelay.connect(convolver);convolver.connect(this.reverbWet);
      }
      if(config.output.limiterEnabled){
        const limiter=this.keep(context.createDynamicsCompressor());
        limiter.threshold.value=-1;limiter.knee.value=0;limiter.ratio.value=20;limiter.attack.value=.001;limiter.release.value=.11;
        const safety=this.keep(context.createWaveShaper());
        // Compressor 为主；仅在超出 sample peak 安全边界时兜底，不声称 true peak limiter。
        safety.curve=Float32Array.from({length:2049},(_,i)=>Math.max(-.996,Math.min(.996,i/1024-1)));
        mix.connect(limiter);limiter.connect(safety);safety.connect(this.output);
      }else mix.connect(this.output);
      this.apply(config);
    }catch(error){this.dispose();throw error;}
  }
  private keep<T extends AudioNode>(node:T):T{this.nodes.push(node);return node;}
  private gain(value=1){const n=this.keep(this.context.createGain());n.gain.value=value;return n;}
  private filter(type:BiquadFilterType){
    const f=this.keep(this.context.createBiquadFilter());f.type=type;return f;
  }
  private filterStage(from:AudioNode,type:BiquadFilterType):FilterStage{
    const filter=this.keep(this.context.createBiquadFilter());filter.type=type;
    const dry=this.gain(1),wet=this.gain(0),output=this.gain();
    from.connect(dry);from.connect(filter);filter.connect(wet);dry.connect(output);wet.connect(output);
    return {filter,dry,wet,output};
  }
  private param(param:AudioParam,value:number){
    if(this.first)param.value=value;
    else smoothParam(param,value,this.context.currentTime);
  }
  private updateFilter(stage:FilterStage,enabled:boolean,hz:number,q:number,gain:number){
    const valid=enabled&&hz<this.context.sampleRate*.475;
    this.param(stage.filter.frequency,Math.min(hz,this.context.sampleRate*.475));
    this.param(stage.filter.Q,q);this.param(stage.filter.gain,gain);
    this.param(stage.dry.gain,valid?0:1);this.param(stage.wet.gain,valid?1:0);
  }
  public apply(c:DspConfig){
    if(this.disposed)return;
    const t=c.tone,s=c.spatial,o=c.output;
    this.param(this.preamp.gain,dbGain(o.preampDb+o.loudnessGainDb*.45));
    this.updateFilter(this.hpf,c.peq.hpfEnabled,c.peq.hpfHz,-3.0103,0);
    this.updateFilter(this.lpf,c.peq.lpfEnabled,c.peq.lpfHz,-3.0103,0);
    c.peq.bands.forEach((b,i)=>this.updateFilter(this.bands[i],b.enabled,b.frequencyHz,b.q,b.gainDb));
    const b=t.bassBoost/1000,p=t.bassPunch/1000,v=t.vocalClarity/1000,w=t.analogWarmth/1000;
    const toneSettings=[
      [t.bassFrequencyHz*1.05,5*b+(o.equalLoudnessEnabled?3:0),1.056],
      [t.bassFrequencyHz*1.32,4*p,1.28],[235,-Math.min(1.9,1.3*b+.8*p),1.4],
      [3150,2.4*t.transientAttack/1000,1.45],[265,-1.6*v,1.2],[2750,4*v,1.08],
      [6200,-Math.min(4,3.4*t.deEsser/1000+.6*v),2.2],[170,2.8*w,.85],[350,1.8*w,1.05],
      [11500,2.2*v+4.2*t.trebleAir/1000-1.8*w+(o.equalLoudnessEnabled?2.4:0),.96],
    ];
    toneSettings.forEach(([hz,gain,q],i)=>{
      const node=this.tone[i];
      this.param(node.frequency,Math.min(hz,this.context.sampleRate*.475));
      this.param(node.gain,hz<this.context.sampleRate*.475?gain:0);this.param(node.Q,q);
    });
    const width=1+s.width*.0008,comp=1/(1+(width-1)*.38),cross=s.crossfeed*.00028,depth=s.depth*.0002;
    this.param(this.directL.gain,1/(1+cross));this.param(this.directR.gain,1/(1+cross));
    this.param(this.crossL.gain,cross/(1+cross));this.param(this.crossR.gain,cross/(1+cross));
    this.param(this.midGain.gain,s.centerRetention*.01*comp);
    this.param(this.sideGain.gain,width*comp);this.param(this.protectedOutput.gain,comp);
    // 低频 side 分支与高频互补分支保持同一补偿系数。
    this.param(this.sideLow.frequency,Math.max(1,s.bassProtectHz));this.param(this.protectedGain.gain,s.bassProtectHz>0?1:0);
    this.param(this.sideDelay.delayTime,s.spatialDelayUs/1e6);
    this.param(this.sideDry.gain,s.spatialDelayUs>0?.65:1);this.param(this.sideWet.gain,s.spatialDelayUs>0?.35:0);
    this.param(this.balanceL.gain,(1-Math.max(0,s.balance))/(1+depth));
    this.param(this.balanceR.gain,(1+Math.min(0,s.balance))/(1+depth));
    this.param(this.depthL.gain,depth);this.param(this.depthR.gain,depth);
    if(s.rotation>0&&!this.oscillator){
      this.oscillator=this.keep(this.context.createOscillator());this.oscillator.type="sine";
      this.oscillator.connect(this.rotationGain);this.oscillator.start();
    }
    if(this.oscillator)this.param(this.oscillator.frequency,.2+1.6*s.rotation/100);
    this.param(this.rotationGain.gain,s.rotation>0?.35:0);
    const mix=reverbMix(c.reverb);
    this.param(this.reverbDry.gain,this.preDelay?mix.dry:1);
    this.param(this.reverbWet.gain,this.preDelay?mix.wet:0);
    if(this.preDelay)this.param(this.preDelay.delayTime,c.reverb.preDelayMs/1000);
    if(o.normalizationEnabled&&!this.normalizeTimer){
      this.normalizeTimer=setInterval(()=>{
        if(this.disposed)return;
        this.normalizeAnalyser.getFloatTimeDomainData(this.normalizeSamples);
        let power=0;for(const sample of this.normalizeSamples)power+=sample*sample;
        const rms=Math.sqrt(power/this.normalizeSamples.length);
        const target=rms>.01?Math.max(dbGain(-9),Math.min(dbGain(6),.22/rms)):1;
        smoothParam(this.normalizeGain.gain,target,this.context.currentTime,.2);
      },100);
    }else if(!o.normalizationEnabled){
      if(this.normalizeTimer)clearInterval(this.normalizeTimer);
      this.normalizeTimer=undefined;this.param(this.normalizeGain.gain,1);
    }
    this.first=false;
  }
  public dispose(){
    if(this.disposed)return;this.disposed=true;
    if(this.normalizeTimer)clearInterval(this.normalizeTimer);
    if(this.oscillator)try{this.oscillator.stop();}catch{}
    for(const node of this.nodes)try{node.disconnect();}catch{}
    this.nodes=[];
  }
}

/** Pitch 后的独立干声总线。至多两条湿路径，旁路完成后释放所有 DSP 节点。 */
export class DspGraphController {
  private direct:GainNode;
  private current:DspWetGraph|null=null;
  private retiring:DspWetGraph|null=null;
  private pending:ReturnType<typeof setTimeout>|undefined;
  private fade:ReturnType<typeof setTimeout>|undefined;
  private snapshot:DspSnapshot={revision:0,config:DEFAULT_DSP_CONFIG,abBypass:false};
  private context:AudioContext;
  private input:AudioNode;
  private output:AudioNode;
  private status:(status:DspRuntimeStatus)=>void;
  constructor(context:AudioContext,input:AudioNode,output:AudioNode,status:(status:DspRuntimeStatus)=>void){
    this.context=context;this.input=input;this.output=output;this.status=status;
    this.direct=context.createGain();this.input.connect(this.direct);this.direct.connect(output);
  }
  public update(snapshot:DspSnapshot){
    this.snapshot=snapshot;
    if(!snapshot.config.enabled||snapshot.abBypass){
      this.cancelPending();
      smoothParam(this.direct.gain,1,this.context.currentTime);
      for(const graph of [this.current,this.retiring])if(graph)smoothParam(graph.output.gain,0,this.context.currentTime);
      this.finishFade(()=>{this.release(this.current);this.release(this.retiring);this.current=this.retiring=null;});
      this.status(snapshot.abBypass&&snapshot.config.enabled?"ab-bypass":"disabled");
      return;
    }
    if(this.current&&this.current.key===signature(snapshot.config)){
      this.cancelPending();this.current.apply(snapshot.config);
      smoothParam(this.current.output.gain,1,this.context.currentTime);
      smoothParam(this.direct.gain,0,this.context.currentTime);
      if(this.retiring)smoothParam(this.retiring.output.gain,0,this.context.currentTime);
      if(this.fade||this.retiring)this.finishFade(()=>{this.release(this.retiring);this.retiring=null;});
      this.status("active");return;
    }
    if(this.retiring||this.fade){
      // 不增加第三条路径；完成当前淡变后仅应用最新快照。
      this.cancelPending();this.pending=setTimeout(()=>{this.pending=undefined;this.update(this.snapshot);},40);return;
    }
    if(this.current){
      this.cancelPending();
      this.pending=setTimeout(()=>{this.pending=undefined;this.replace();},90);
    }else this.replace();
  }
  private replace(){
    const config=this.snapshot.config;
    if(!config.enabled||this.snapshot.abBypass)return;
    if(this.current?.key===signature(config)){this.update(this.snapshot);return;}
    try{
      const graph=new DspWetGraph(this.context,config);
      this.input.connect(graph.input);graph.output.connect(this.output);
      this.retiring=this.current;this.current=graph;
      smoothParam(this.direct.gain,0,this.context.currentTime);
      smoothParam(graph.output.gain,1,this.context.currentTime);
      if(this.retiring)smoothParam(this.retiring.output.gain,0,this.context.currentTime);
      this.finishFade(()=>{this.release(this.retiring);this.retiring=null;});
      this.status("active");
    }catch(error){
      this.clearWet();this.direct.gain.cancelScheduledValues(this.context.currentTime);this.direct.gain.value=1;this.status("error");
      console.warn("[DSP] 湿路径初始化失败，保留原声",error);
    }
  }
  private cancelPending(){if(this.pending)clearTimeout(this.pending);this.pending=undefined;}
  private finishFade(done:()=>void){
    if(this.fade)clearTimeout(this.fade);
    this.fade=setTimeout(()=>{this.fade=undefined;done();},35);
  }
  private release(graph:DspWetGraph|null){
    if(!graph)return;
    try{this.input.disconnect(graph.input);}catch{}
    graph.dispose();
  }
  private clearWet(){
    this.cancelPending();if(this.fade)clearTimeout(this.fade);this.fade=undefined;
    this.release(this.current);this.release(this.retiring);this.current=this.retiring=null;
  }
  /** Seek/切流立即断开旧卷积器与延迟线，取消房型迟到任务，干声不中断。 */
  public resetBoundary(reconnect=true){
    this.clearWet();
    this.direct.gain.cancelScheduledValues(this.context.currentTime);this.direct.gain.value=1;
    if(reconnect)this.update(this.snapshot);
  }
}
