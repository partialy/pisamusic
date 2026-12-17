/**
 * 主设备侧 AudioWorklet 采集处理器：
 * 挂载在 DspGraphController 输出节点旁路，将音频统一转换为 48kHz / 2ch / S16LE，
 * 按 20ms (960 samples/ch = 3840 bytes) 切帧并通过 transferable ArrayBuffer 抛给主线程。
 */
const TARGET_RATE = 48000;
const FRAME_SAMPLES = 960;

class LanCaptureProcessor extends AudioWorkletProcessor {
  constructor() {
    super();
    this.active = false;
    this.calibrationTone = false;
    this.hasPrev = false;
    this.prevL = 0;
    this.prevR = 0;
    this.phase = 0;
    this.calCursor = 0;
    this.localCalCursor = 0;
    this.outBuf = new Int16Array(FRAME_SAMPLES * 2);
    this.outCursor = 0;

    this.port.onmessage = (e) => {
      const msg = e.data;
      if (!msg) return;
      if (msg.type === "config") {
        this.active = Boolean(msg.active);
        this.calibrationTone = Boolean(msg.calibrationTone);
        if (!this.active) {
          this.outCursor = 0;
          this.hasPrev = false;
          this.phase = 0;
          this.calCursor = 0;
          this.localCalCursor = 0;
        }
      } else if (msg.type === "reset") {
        this.outCursor = 0;
        this.hasPrev = false;
        this.phase = 0;
      }
    };
  }

  nextCalSample(cursorKey, sr) {
    const interval = sr;
    const pulse = Math.floor(sr * 0.015);
    const pos = this[cursorKey];
    this[cursorKey] = pos + 1 >= interval ? 0 : pos + 1;
    if (pos >= pulse) return 0;
    const env = pos < 64 ? pos / 64 : pos > pulse - 128 ? Math.max(0, pulse - pos) / 128 : 1;
    return Math.sin((2 * Math.PI * 1000 * pos) / sr) * 0.28 * env;
  }

  emitSample(l, r) {
    const pulse = this.calibrationTone ? this.nextCalSample("calCursor", TARGET_RATE) : 0;
    const ml = Math.max(-1, Math.min(1, l + pulse));
    const mr = Math.max(-1, Math.min(1, r + pulse));
    const i = this.outCursor * 2;
    this.outBuf[i] = Math.round(ml * 32767);
    this.outBuf[i + 1] = Math.round(mr * 32767);
    this.outCursor++;
    if (this.outCursor === FRAME_SAMPLES) {
      const copy = new Uint8Array(this.outBuf.buffer.slice(0));
      this.port.postMessage({ type: "pcm", buffer: copy.buffer }, [copy.buffer]);
      this.outCursor = 0;
    }
  }

  process(inputs, outputs) {
    const input = inputs[0];
    const output = outputs[0];
    if (!input || input.length === 0) return true;
    const inL = input[0];
    const inR = input[1] || inL;
    const outL = output && output[0];
    const outR = output && output[1];
    const step = sampleRate / TARGET_RATE;

    for (let i = 0; i < inL.length; i++) {
      const l = inL[i];
      const r = inR[i];
      const localPulse =
        this.active && this.calibrationTone ? this.nextCalSample("localCalCursor", sampleRate) : 0;
      if (outL) outL[i] = Math.max(-1, Math.min(1, l + localPulse));
      if (outR) outR[i] = Math.max(-1, Math.min(1, r + localPulse));

      if (!this.active) continue;
      if (sampleRate === TARGET_RATE && !this.hasPrev && this.phase === 0) {
        this.emitSample(l, r);
        continue;
      }
      if (!this.hasPrev) {
        this.prevL = l;
        this.prevR = r;
        this.hasPrev = true;
        this.phase = 0;
        this.emitSample(l, r);
        this.phase += step;
        continue;
      }
      while (this.phase <= 1) {
        const t = Math.max(0, Math.min(1, this.phase));
        this.emitSample(this.prevL + (l - this.prevL) * t, this.prevR + (r - this.prevR) * t);
        this.phase += step;
      }
      this.phase -= 1;
      this.prevL = l;
      this.prevR = r;
    }
    return true;
  }
}

registerProcessor("lan-capture-processor", LanCaptureProcessor);
