// Web Audio 唯一音频图谱：PitchShift → DSP V2 或干声 → Analyser → Destination。
import { audioAnalysisService } from "@/audioAnalysis/service";
import pitchShiftWorkletUrl from "@/player/pitchShift.worklet.js?url&no-inline";
import lanCaptureWorkletUrl from "@/utils/lanLink/lanCaptureWorklet.js?url&no-inline";
import { DEFAULT_DSP_CONFIG, type DspSnapshot } from "./dspConfig";
import { DspGraphController, type DspRuntimeStatus } from "./dspGraph";
export { EQUALIZER_FREQUENCIES, BAND_COUNT } from "./dspConfig";

type LanHostAudioConfig = {
  active: true;
  epoch: number;
  playing: boolean;
  syncBufferMs: number;
  calibrationTone: boolean;
  onBoundary: (reason: "SEEK" | "FORMAT_CHANGED") => void;
  onPcmFrame: (pcm: Uint8Array, context: AudioContext, firstOutputSec: number, epoch: number) => void;
};

class EqualizerService {
  private audioContext:AudioContext|null=null;
  private inputNode:GainNode|null=null;
  private dryNode:GainNode|null=null;
  private wetNode:GainNode|null=null;
  private pitchNode:AudioWorkletNode|null=null;
  private pitchInit:Promise<AudioWorkletNode|null>|null=null;
  private pitchRevision=0;
  private pitchConnected=false;
  private pitchReadyAt=0;
  private analyserNode:AnalyserNode|null=null;
  private frequencyBuffer:Uint8Array<ArrayBuffer>|null=null;
  private graph:DspGraphController|null=null;
  private lanCaptureNode:AudioWorkletNode|null=null;
  private lanCaptureInit:Promise<AudioWorkletNode|null>|null=null;
  private lanCaptureConnected=false;
  private lanRevision=0;
  private lanConfig:LanHostAudioConfig|null=null;
  private sources=new WeakMap<HTMLMediaElement,MediaElementAudioSourceNode>();
  private activeMedia:HTMLMediaElement|null=null;
  private activeSource:MediaElementAudioSourceNode|null=null;
  private snapshot:DspSnapshot={revision:0,config:DEFAULT_DSP_CONFIG,abBypass:false};
  private runtime:DspRuntimeStatus="not-attached";
  private listeners=new Set<(status:DspRuntimeStatus)=>void>();
  private readonly onSeeking=()=>{
    this.resetBoundary();
    if (this.lanConfig && !this.lanConfig.calibrationTone) this.lanConfig.onBoundary("SEEK");
  };
  private readonly onSinkChange=()=>this.lanConfig?.onBoundary("FORMAT_CHANGED");

  private setRuntime(status:DspRuntimeStatus){
    if(this.runtime===status)return;
    this.runtime=status;this.listeners.forEach(listener=>listener(status));
  }
  public subscribeRuntime(listener:(status:DspRuntimeStatus)=>void){
    this.listeners.add(listener);listener(this.runtime);
    return ()=>{this.listeners.delete(listener);};
  }
  public setSnapshot(snapshot:DspSnapshot){
    this.snapshot=snapshot;
    if(this.activeMedia)this.graph?.update(snapshot);
  }
  private initContext():boolean{
    if(this.audioContext&&this.graph)return true;
    try{
      const AudioCtxClass=window.AudioContext||(window as any).webkitAudioContext;
      if(!AudioCtxClass)return false;
      const context:AudioContext=new AudioCtxClass();
      this.audioContext=context;
      this.inputNode=context.createGain();
      this.dryNode=context.createGain();
      this.wetNode=context.createGain();
      const pitchOutput=context.createGain();
      this.dryNode.gain.value=1;this.wetNode.gain.value=0;
      this.inputNode.connect(this.dryNode);
      this.dryNode.connect(pitchOutput);this.wetNode.connect(pitchOutput);
      this.analyserNode=context.createAnalyser();
      this.analyserNode.fftSize=512;this.analyserNode.smoothingTimeConstant=.78;
      this.frequencyBuffer=new Uint8Array(this.analyserNode.frequencyBinCount);
      this.analyserNode.connect(context.destination);
      this.graph=new DspGraphController(context,pitchOutput,this.analyserNode,status=>this.setRuntime(status));
      return true;
    }catch(error){
      console.warn("[EqualizerService] 初始化 AudioContext 失败:",error);
      this.setRuntime("error");
      if(this.audioContext)void this.audioContext.close().catch(()=>{});
      this.audioContext=null;this.graph=null;this.inputNode=null;this.dryNode=null;this.wetNode=null;
      this.analyserNode=null;this.frequencyBuffer=null;
      return false;
    }
  }
  /** HTMLMediaElement 只创建一次 MediaElementSource；Howler 复用节点时重新接通。 */
  public attach(mediaElement:HTMLMediaElement|null|undefined):void{
    if(!mediaElement||this.activeMedia===mediaElement)return;
    if(!this.initContext()||!this.audioContext||!this.inputNode)return;
    this.releaseMedia();
    try{
      if(!mediaElement.crossOrigin)mediaElement.crossOrigin="anonymous";
      let source=this.sources.get(mediaElement);
      if(!source){source=this.audioContext.createMediaElementSource(mediaElement);this.sources.set(mediaElement,source);}
      // 共享池曾释放到 Destination 的 source 重新接入时先移除旧直通。
      source.disconnect();source.connect(this.inputNode);
      this.activeMedia=mediaElement;this.activeSource=source;
      (mediaElement as any).__pisa_equalizer_connected=true;
      (mediaElement as any).__pisa_analyser_connected=true;
      mediaElement.addEventListener("seeking",this.onSeeking);
      this.graph?.update(this.snapshot);
      audioAnalysisService.bind(this.audioContext, this.inputNode, mediaElement);
    }catch(error){
      console.warn("[EqualizerService] 挂载 AudioElement 失败:",error);
      this.setRuntime("error");
    }
  }
  public hasMediaSource(media:HTMLMediaElement|null|undefined):boolean{return Boolean(media&&this.sources.has(media));}
  public resetBoundary(){
    audioAnalysisService.resetBoundary();
    this.pitchNode?.port.postMessage("reset");
    this.graph?.resetBoundary(Boolean(this.activeMedia));
  }
  /** 切歌/销毁只释放旧输入与湿历史，保留 AudioContext 和可复用 source。 */
  public releaseMedia(){
    audioAnalysisService.unbind();
    if(this.activeMedia && this.lanConfig && !this.lanConfig.calibrationTone) this.resetLanCapture();
    if(this.activeMedia){
      this.activeMedia.removeEventListener("seeking",this.onSeeking);
      (this.activeMedia as any).__pisa_equalizer_connected=false;
      (this.activeMedia as any).__pisa_analyser_connected=false;
    }
    // Howler 的 HTML5 池会被评论语音等独立播放器复用；已创建 MediaElementSource
    // 的元素不能回到原生路由，释放到池前改为 Destination 原声直通，避免静音/串音效。
    if(this.activeSource)try{
      this.activeSource.disconnect();
      if(this.audioContext)this.activeSource.connect(this.audioContext.destination);
    }catch{}
    this.activeMedia=null;this.activeSource=null;
    this.pitchNode?.port.postMessage("reset");
    this.graph?.resetBoundary(false);
    this.setRuntime("not-attached");
  }
  private ensurePitchNode():Promise<AudioWorkletNode|null>{
    if(this.pitchNode)return Promise.resolve(this.pitchNode);
    if(this.pitchInit)return this.pitchInit;
    const context=this.audioContext;
    if(!context?.audioWorklet||!this.inputNode||!this.wetNode)return Promise.resolve(null);
    this.pitchInit=context.audioWorklet.addModule(pitchShiftWorkletUrl).then(()=>{
      const node=new AudioWorkletNode(context,"pisa-pitch-shift",{
        numberOfInputs:1,numberOfOutputs:1,outputChannelCount:[2],channelCount:2,channelCountMode:"explicit",
      });
      this.pitchNode=node;
      return node;
    }).catch(error=>{console.warn("[EqualizerService] 变调处理器不可用",error);return null;})
      .finally(()=>{this.pitchInit=null;});
    return this.pitchInit;
  }
  private crossfadePitch(active:boolean){
    const now=this.audioContext?.currentTime;
    if(now===undefined||!this.dryNode||!this.wetNode)return;
    for(const [gain,target] of [[this.dryNode.gain,active?0:1],[this.wetNode.gain,active?1:0]] as const){
      gain.cancelScheduledValues(now);
      gain.setTargetAtTime(target,now,.015);
    }
  }
  /** 保留 V1 变调生命周期；DSP A/B 仅比较音效，不更改变速/变调。 */
  public async setPitchRatio(ratio:number):Promise<boolean>{
    const revision=++this.pitchRevision;
    if(ratio===1){
      this.crossfadePitch(false);
      setTimeout(()=>{
        if(revision!==this.pitchRevision||!this.pitchConnected||!this.pitchNode)return;
        this.inputNode?.disconnect(this.pitchNode);
        this.pitchNode.disconnect();
        this.pitchConnected=false;
      },120);
      return true;
    }
    if(!this.initContext())return false;
    const node=await this.ensurePitchNode();
    if(revision!==this.pitchRevision)return false;
    if(!node||!this.audioContext||!this.inputNode){this.crossfadePitch(false);return false;}
    const parameter=node.parameters.get("ratio");
    if(!parameter){this.crossfadePitch(false);return false;}
    parameter.setTargetAtTime(ratio,this.audioContext.currentTime,.02);
    if(!this.pitchConnected){
      node.port.postMessage("reset");
      this.inputNode.connect(node);
      node.connect(this.wetNode!);
      this.pitchConnected=true;
      this.pitchReadyAt=Date.now()+100;
    }
    const wait=Math.max(0,this.pitchReadyAt-Date.now());
    if(wait>0)await new Promise<void>(resolve=>setTimeout(resolve,wait));
    if(revision!==this.pitchRevision)return false;
    this.crossfadePitch(true);
    return true;
  }
  public async resume():Promise<void>{
    if(this.audioContext?.state==="suspended")try{await this.audioContext.resume();}
    catch(error){console.warn("[EqualizerService] resume AudioContext 失败:",error);}
  }
  public getFrequencyData():Uint8Array<ArrayBuffer>|null{
    if(!this.analyserNode||!this.frequencyBuffer||!this.activeMedia)return null;
    this.analyserNode.getByteFrequencyData(this.frequencyBuffer);return this.frequencyBuffer;
  }
  public isReady():boolean{return Boolean(this.activeMedia&&this.analyserNode&&this.frequencyBuffer);}

  private ensureLanCaptureNode():Promise<AudioWorkletNode|null>{
    if(this.lanCaptureNode)return Promise.resolve(this.lanCaptureNode);
    if(this.lanCaptureInit)return this.lanCaptureInit;
    const context=this.audioContext;
    if(!context?.audioWorklet)return Promise.resolve(null);
    this.lanCaptureInit=context.audioWorklet.addModule(lanCaptureWorkletUrl).then(()=>{
      const node=new AudioWorkletNode(context,"lan-capture-processor",{
        numberOfInputs:1,numberOfOutputs:1,outputChannelCount:[2],channelCount:2,channelCountMode:"explicit",
      });
      node.port.onmessage=(event)=>{
        const msg=event.data;
        if(msg?.type==="pcm" && msg.buffer && msg.revision===this.lanRevision && msg.epoch===this.lanConfig?.epoch){
          this.lanConfig?.onPcmFrame(new Uint8Array(msg.buffer), context, msg.startSec, msg.epoch);
        }
      };
      this.lanCaptureNode=node;
      return node;
    }).catch(error=>{
      console.warn("[EqualizerService] 局域网音频采集处理器不可用:",error);
      return null;
    }).finally(()=>{this.lanCaptureInit=null;});
    return this.lanCaptureInit;
  }

  get lanHostActive():boolean { return this.lanConfig !== null; }

  private resetLanCapture() {
    const config = this.lanConfig;
    this.lanCaptureNode?.port.postMessage({
      type: "config",
      revision: ++this.lanRevision,
      active: Boolean(config),
      playing: config?.playing,
      epoch: config?.epoch,
      syncBufferMs: config?.syncBufferMs,
      calibrationTone: config?.calibrationTone,
    });
  }

  /** HOST 采集处理器内置本机采样延迟。异步加载完成时只允许最近一次配置挂接音频图。 */
  public async setLanHostCapture(options: LanHostAudioConfig | { active: false }):Promise<boolean>{
    this.lanRevision++;
    if(!options.active){
      this.lanConfig=null;
      this.resetLanCapture();
      if(this.lanCaptureConnected&&this.analyserNode&&this.audioContext){
        this.audioContext.removeEventListener("sinkchange", this.onSinkChange);
        try{this.analyserNode.disconnect();}catch{}
        try{this.lanCaptureNode?.disconnect();}catch{}
        this.analyserNode.connect(this.audioContext.destination);
        this.lanCaptureConnected=false;
      }
      return true;
    }

    this.lanConfig=options;
    if(!this.initContext()||!this.audioContext||!this.analyserNode)return false;
    if(this.audioContext.state==="suspended") await this.resume();
    const node=await this.ensureLanCaptureNode();
    if(this.lanConfig!==options)return true;
    if(!node||!this.audioContext||!this.analyserNode)return false;
    this.resetLanCapture();
    if(!this.lanCaptureConnected){
      this.audioContext.addEventListener("sinkchange", this.onSinkChange);
      try{this.analyserNode.disconnect();}catch{}
      this.analyserNode.connect(node);
      node.connect(this.audioContext.destination);
      this.lanCaptureConnected=true;
    }
    return true;
  }
}
export const equalizerService=new EqualizerService();
