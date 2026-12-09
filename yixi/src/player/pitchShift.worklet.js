/* Realtime, stereo-linked dual-grain delay-line pitch shifting.
 * playbackRate is handled by the media element with preservesPitch=true.
 * Two complementary Hann windows hide the delay-line resets. No queue/player rebuild.
 */
class PisaPitchShiftProcessor extends AudioWorkletProcessor {
  static get parameterDescriptors() {
    return [{name:"ratio",defaultValue:1,minValue:0.74,maxValue:1.34,automationRate:"k-rate"}];
  }
  constructor() {
    super();
    this.windowFrames=Math.ceil(sampleRate*.08);
    this.minDelay=Math.ceil(sampleRate*.008);
    this.length=this.windowFrames+this.minDelay+4;
    this.buffers=[new Float32Array(this.length),new Float32Array(this.length)];
    this.write=0;
    this.phase=0;
    this.ratio=1;
    this.port.onmessage=event=>{if(event.data==="reset"){this.buffers.forEach(buffer=>buffer.fill(0));this.write=0;this.phase=0;}};
  }
  read(buffer,delay) {
    let position=(this.write-delay+this.length)%this.length;
    const index=Math.floor(position), frac=position-index;
    return buffer[index]*(1-frac)+buffer[(index+1)%this.length]*frac;
  }
  process(inputs,outputs,parameters) {
    const input=inputs[0]||[],output=outputs[0];
    if(!output?.length)return true;
    const target=parameters.ratio[0];
    for(let i=0;i<output[0].length;i++){
      this.ratio+=(target-this.ratio)*.002;
      const phase=this.phase,other=(phase+.5)%1;
      const up=this.ratio>=1;
      const delayA=this.minDelay+(up?1-phase:phase)*this.windowFrames;
      const delayB=this.minDelay+(up?1-other:other)*this.windowFrames;
      const weightA=.5-.5*Math.cos(2*Math.PI*phase);
      const weightB=1-weightA;
      for(let ch=0;ch<output.length;ch++){
        const buffer=this.buffers[ch]||this.buffers[0];
        buffer[this.write]=input[ch]?.[i]??input[0]?.[i]??0;
        output[ch][i]=this.read(buffer,delayA)*weightA+this.read(buffer,delayB)*weightB;
      }
      this.write=(this.write+1)%this.length;
      this.phase=(phase+Math.abs(1-this.ratio)/this.windowFrames)%1;
    }
    return true;
  }
}
registerProcessor("pisa-pitch-shift",PisaPitchShiftProcessor);
