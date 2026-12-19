// 作为独立模块由 audioWorklet.addModule 加载。采集和本机输出共用首采样时间线。
const TARGET_RATE = 48000;
const FRAME_SAMPLES = 240; // 5ms @ 48kHz

function clickWave(rate, accent) {
  const wave = new Float32Array(Math.floor(rate * 0.022));
  const freq = accent ? 1480 : 1000;
  const amp = accent ? 0.68 : 0.52;
  for (let i = 0; i < wave.length; i++) {
    const t = i / rate;
    const phase = 2 * Math.PI * freq * t;
    const tone = Math.sin(phase) * 0.78 + Math.sin(2 * phase) * 0.22;
    wave[i] = tone * amp * Math.min(1, t / 0.001) * Math.exp(-t / 0.0055);
  }
  return wave;
}

function hermite(y0, y1, y2, y3, t) {
  const c0 = y1;
  const c1 = 0.5 * (y2 - y0);
  const c2 = y0 - 2.5 * y1 + 2 * y2 - 0.5 * y3;
  const c3 = 0.5 * (y3 - y0) + 1.5 * (y1 - y2);
  return ((c3 * t + c2) * t + c1) * t + c0;
}

class LanCaptureProcessor extends AudioWorkletProcessor {
  constructor() {
    super();
    this.active = false;
    this.calibration = false;
    this.playing = false;
    this.epoch = 0;
    this.revision = 0;
    this.outBuf = new Int16Array(FRAME_SAMPLES * 2);
    this.click = clickWave(sampleRate, false);
    this.accent = clickWave(sampleRate, true);
    this.cap = Math.ceil(sampleRate * 0.45);
    this.crossfade = Math.round(sampleRate * 0.005);
    this.localL = new Float32Array(this.cap);
    this.localR = new Float32Array(this.cap);
    this.delaySamples = Math.round(sampleRate * 80 / 1000);
    this.step = sampleRate / TARGET_RATE;
    this.reset();
    this.port.onmessage = ({ data }) => {
      if (data?.type !== "config") return;
      const nextActive = Boolean(data.active);
      const nextEpoch = data.epoch ?? 0;
      const nextCal = Boolean(data.calibrationTone);
      const nextDelay = Math.round(sampleRate * Math.max(40, Math.min(400, data.syncBufferMs ?? 80)) / 1000);
      const sameStream = this.active && nextActive && this.epoch === nextEpoch && this.calibration === nextCal;
      this.active = nextActive;
      this.epoch = nextEpoch;
      this.revision = data.revision ?? 0;
      this.playing = Boolean(data.playing);
      this.calibration = nextCal;
      if (sameStream) {
        if (nextDelay !== this.delaySamples) {
          if (this.filled >= this.delaySamples) this.fadeLeft = this.crossfade;
          this.delaySamples = nextDelay;
        }
      } else {
        this.delaySamples = nextDelay;
        this.reset();
      }
    };
  }

  reset() {
    this.writeCursor = 0;
    this.filled = 0;
    this.fadeLeft = 0;
    this.prevOutL = 0;
    this.prevOutR = 0;
    this.hasPrev = false;
    this.h0L = this.h1L = this.h2L = this.h3L = 0;
    this.h0R = this.h1R = this.h2R = this.h3R = 0;
    this.phase = 0;
    this.tick = 0;
    this.outCursor = 0;
  }

  emitSample(l, r, sampleTime) {
    if (this.outCursor === 0) {
      this.startSec = sampleTime + this.delaySamples / sampleRate;
    }
    const i = this.outCursor * 2;
    this.outBuf[i] = Math.max(-32768, Math.min(32767, Math.round(l * 32768)));
    this.outBuf[i + 1] = Math.max(-32768, Math.min(32767, Math.round(r * 32768)));
    if (++this.outCursor === FRAME_SAMPLES) {
      const buffer = this.outBuf.buffer;
      this.port.postMessage({
        type: "pcm", buffer, epoch: this.epoch, revision: this.revision, startSec: this.startSec,
      }, [buffer]);
      this.outBuf = new Int16Array(FRAME_SAMPLES * 2);
      this.outCursor = 0;
    }
  }

  process(inputs, outputs) {
    const [outL, outR] = outputs[0];
    if (!outL || !outR) return true;
    const inL = inputs[0]?.[0];
    const inR = inputs[0]?.[1] || inL;
    if (!this.active) {
      if (inL) {
        outL.set(inL);
        outR.set(inR);
      }
      return true;
    }
    if (!this.playing && !this.calibration) return true;

    for (let i = 0; i < outL.length; i++) {
      let l, r;
      if (this.calibration) {
        const wave = this.tick < sampleRate ? this.accent : this.click;
        l = r = wave[this.tick % sampleRate] || 0;
        if (++this.tick === sampleRate * 4) this.tick = 0;
      } else {
        l = inL?.[i] ?? 0;
        r = inR?.[i] ?? 0;
      }

      this.localL[this.writeCursor] = l;
      this.localR[this.writeCursor] = r;
      if (this.filled < this.cap) this.filled++;

      let delayedL = 0;
      let delayedR = 0;
      if (this.filled > this.delaySamples) {
        let readIdx = this.writeCursor - this.delaySamples;
        if (readIdx < 0) readIdx += this.cap;
        delayedL = this.localL[readIdx];
        delayedR = this.localR[readIdx];
      }
      if (this.fadeLeft > 0) {
        const a = 1 - this.fadeLeft-- / this.crossfade;
        delayedL = this.prevOutL + (delayedL - this.prevOutL) * a;
        delayedR = this.prevOutR + (delayedR - this.prevOutR) * a;
      }
      outL[i] = this.prevOutL = delayedL;
      outR[i] = this.prevOutR = delayedR;

      if (++this.writeCursor >= this.cap) this.writeCursor = 0;

      if (sampleRate === TARGET_RATE) {
        this.emitSample(l, r, currentTime + i / sampleRate);
      } else {
        if (!this.hasPrev) {
          this.hasPrev = true;
          this.h0L = this.h1L = this.h2L = this.h3L = l;
          this.h0R = this.h1R = this.h2R = this.h3R = r;
          this.emitSample(l, r, currentTime + i / sampleRate);
          this.phase = this.step;
        } else {
          this.h0L = this.h1L; this.h1L = this.h2L; this.h2L = this.h3L; this.h3L = l;
          this.h0R = this.h1R; this.h1R = this.h2R; this.h2R = this.h3R; this.h3R = r;
          while (this.phase <= 1) {
            const t = this.phase;
            this.emitSample(
              Math.max(-1, Math.min(1, hermite(this.h0L, this.h1L, this.h2L, this.h3L, t))),
              Math.max(-1, Math.min(1, hermite(this.h0R, this.h1R, this.h2R, this.h3R, t))),
              currentTime + (i - 1 + t) / sampleRate,
            );
            this.phase += this.step;
          }
          this.phase -= 1;
        }
      }
    }
    return true;
  }
}

registerProcessor("lan-capture-processor", LanCaptureProcessor);
