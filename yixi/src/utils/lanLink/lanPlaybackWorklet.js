/**
 * 子设备侧 AudioWorklet 低延迟同步播放处理器：
 * 接收带 playAtHostMs/targetAudioTimeMs 相对偏移的 48kHz S16LE 帧，
 * 内部维护环形抖动缓冲并执行死区 / 微调重采样 / 5ms 交叉淡变硬纠偏。
 */
const MAX_SAMPLES = 48000 * 1.2;
const CROSSFADE_SAMPLES = 240; // 5ms @ 48kHz

class LanPlaybackProcessor extends AudioWorkletProcessor {
  constructor() {
    super();
    this.cap = Math.floor(MAX_SAMPLES);
    this.left = new Float32Array(this.cap);
    this.right = new Float32Array(this.cap);
    this.readIdx = 0;
    this.writeIdx = 0;
    this.available = 0;
    this.headTargetSec = null;
    this.phase = 0;
    this.started = false;
    this.driftToleranceMs = 20;
    this.muted = false;
    this.volume = 1;
    this.fadeLeft = 0;
    this.lastL = 0;
    this.lastR = 0;
    this.droppedFrames = 0;
    this.underruns = 0;
    this.hardResyncCount = 0;
    this.lastDriftMs = 0;
    this.syncState = "BUFFERING";
    this.lastReportSec = 0;

    this.port.onmessage = (e) => {
      const msg = e.data;
      if (!msg) return;
      if (msg.type === "clear") {
        this.clearAll();
      } else if (msg.type === "config") {
        if (typeof msg.driftToleranceMs === "number") this.driftToleranceMs = msg.driftToleranceMs;
        if (typeof msg.muted === "boolean") this.muted = msg.muted;
        if (typeof msg.volume === "number") this.volume = Math.max(0, Math.min(1, msg.volume));
      } else if (msg.type === "frame" && msg.buffer) {
        this.pushFrame(new Int16Array(msg.buffer), msg.targetAudioTimeSec, Boolean(msg.discontinuous));
      }
    };
  }

  clearAll() {
    this.readIdx = 0;
    this.writeIdx = 0;
    this.available = 0;
    this.headTargetSec = null;
    this.phase = 0;
    this.started = false;
    this.fadeLeft = 0;
    this.syncState = "BUFFERING";
  }

  discard(n) {
    const actual = Math.min(this.available, n);
    if (actual <= 0) return;
    this.readIdx = (this.readIdx + actual) % this.cap;
    this.available -= actual;
    if (this.headTargetSec !== null) {
      this.headTargetSec += actual / sampleRate;
    }
  }

  pushFrame(int16, targetAudioTimeSec, discontinuous) {
    const count = Math.floor(int16.length / 2);
    if (count <= 0) return;
    if (this.available === 0 || discontinuous) {
      if (discontinuous) {
        this.clearAll();
      } else if (
        this.started &&
        this.headTargetSec !== null &&
        Math.abs(targetAudioTimeSec - this.headTargetSec) > 0.1
      ) {
        this.started = false;
      }
      this.headTargetSec = targetAudioTimeSec;
      this.phase = 0;
    } else if (this.headTargetSec !== null) {
      const expectedTailSec = this.headTargetSec + this.available / sampleRate;
      const tailDeltaSec = targetAudioTimeSec - expectedTailSec;
      if (Math.abs(tailDeltaSec) > 0.5) {
        this.clearAll();
        this.headTargetSec = targetAudioTimeSec;
      } else if (Math.abs(tailDeltaSec) > 0.0005) {
        this.headTargetSec += tailDeltaSec * 0.3;
      }
    }
    const overflow = this.available + count - this.cap;
    if (overflow > 0) {
      this.discard(overflow);
      this.droppedFrames++;
    }
    for (let i = 0; i < count; i++) {
      this.left[this.writeIdx] = int16[i * 2] / 32768;
      this.right[this.writeIdx] = int16[i * 2 + 1] / 32768;
      this.writeIdx++;
      if (this.writeIdx === this.cap) this.writeIdx = 0;
    }
    this.available += count;
  }

  writeFade(outL, outR, i, tl, tr) {
    let fl = tl;
    let fr = tr;
    if (this.fadeLeft > 0) {
      const a = 1 - this.fadeLeft / CROSSFADE_SAMPLES;
      fl = this.lastL + (tl - this.lastL) * a;
      fr = this.lastR + (tr - this.lastR) * a;
      this.fadeLeft--;
    }
    this.lastL = fl;
    this.lastR = fr;
    outL[i] = fl;
    outR[i] = fr;
  }

  process(_inputs, outputs) {
    const output = outputs[0];
    if (!output || !output[0]) return true;
    const outL = output[0];
    const outR = output[1] || output[0];
    const count = outL.length;
    const gain = this.muted ? 0 : this.volume;

    if (this.available === 0 || this.headTargetSec === null) {
      if (this.started) {
        this.underruns++;
        this.resetOnUnderrun();
      }
      outL.fill(0);
      outR.fill(0);
      this.lastL = 0;
      this.lastR = 0;
      this.syncState = "BUFFERING";
      this.maybeReport();
      return true;
    }

    const driftMs = (currentTime - this.headTargetSec) * 1000;

    if (!this.started) {
      if (this.headTargetSec - currentTime > 2.0) {
        this.clearAll();
        this.lastDriftMs = 0;
        outL.fill(0);
        outR.fill(0);
        this.syncState = "BUFFERING";
        this.maybeReport();
        return true;
      }
      if (currentTime + count / sampleRate < this.headTargetSec) {
        this.lastDriftMs = 0;
        outL.fill(0);
        outR.fill(0);
        this.syncState = "BUFFERING";
        this.maybeReport();
        return true;
      }
      this.started = true;
      this.lastDriftMs = 0;
      this.syncState = "SYNCED";
    }

    this.lastDriftMs = driftMs;

    const absDrift = Math.abs(driftMs);
    const deadband = Math.min(5, this.driftToleranceMs * 0.25);
    let rate = 1;

    if (absDrift > this.driftToleranceMs) {
      this.hardResyncCount++;
      this.syncState = "RESYNCING";
      this.fadeLeft = CROSSFADE_SAMPLES;
      const errSamples = Math.round((driftMs / 1000) * sampleRate);
      if (errSamples > 0) {
        this.discard(Math.min(this.available - 1, errSamples));
        this.droppedFrames++;
      } else {
        const pad = Math.min(count, Math.abs(errSamples));
        for (let i = 0; i < pad; i++) {
          outL[i] = 0;
          outR[i] = 0;
        }
        this.maybeReport();
        return true;
      }
    } else if (absDrift > deadband) {
      this.syncState = "SYNCED";
      const ratio = Math.min(1, absDrift / Math.max(1, this.driftToleranceMs));
      const delta = Math.max(0.002, ratio * 0.008);
      rate = driftMs > 0 ? 1 + delta : 1 - delta;
    } else {
      this.syncState = "SYNCED";
    }

    let hitUnderrun = false;
    for (let i = 0; i < count; i++) {
      if (this.available < 2) {
        if (this.available === 1) {
          this.writeFade(outL, outR, i, this.left[this.readIdx] * gain, this.right[this.readIdx] * gain);
          this.readIdx = (this.readIdx + 1) % this.cap;
          this.available = 0;
          this.headTargetSec += 1 / sampleRate;
          this.phase = 0;
        } else {
          hitUnderrun = true;
          outL.fill(0, i);
          outR.fill(0, i);
          this.lastL = 0;
          this.lastR = 0;
          break;
        }
        continue;
      }
      const next = this.readIdx + 1 === this.cap ? 0 : this.readIdx + 1;
      const t = this.phase;
      const l = (this.left[this.readIdx] + (this.left[next] - this.left[this.readIdx]) * t) * gain;
      const r = (this.right[this.readIdx] + (this.right[next] - this.right[this.readIdx]) * t) * gain;
      this.writeFade(outL, outR, i, l, r);
      this.phase += rate;
      const adv = Math.floor(this.phase);
      if (adv > 0) {
        this.discard(adv);
        this.phase -= adv;
      }
    }
    if (hitUnderrun) {
      this.underruns++;
      this.resetOnUnderrun();
      this.syncState = "BUFFERING";
    }

    this.maybeReport();
    return true;
  }

  resetOnUnderrun() {
    this.started = false;
    this.headTargetSec = null;
    this.phase = 0;
    this.fadeLeft = 0;
    this.lastDriftMs = 0;
  }

  maybeReport() {
    if (currentTime - this.lastReportSec < 0.25) return;
    this.lastReportSec = currentTime;
    this.port.postMessage({
      type: "metrics",
      syncState: this.syncState,
      driftMs: this.lastDriftMs,
      bufferFillMs: Math.floor((this.available * 1000) / sampleRate),
      droppedFrames: this.droppedFrames,
      underruns: this.underruns,
      hardResyncCount: this.hardResyncCount,
    });
  }
}

registerProcessor("lan-playback-processor", LanPlaybackProcessor);
