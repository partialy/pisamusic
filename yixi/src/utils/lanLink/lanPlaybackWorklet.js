// 与测试共用唯一的抖动缓冲。输入和渲染时间均已换算到同一个 AudioContext 时间轴。
function hermite(y0, y1, y2, y3, t) {
  const c0 = y1;
  const c1 = 0.5 * (y2 - y0);
  const c2 = y0 - 2.5 * y1 + 2 * y2 - 0.5 * y3;
  const c3 = 0.5 * (y3 - y0) + 1.5 * (y1 - y2);
  return ((c3 * t + c2) * t + c1) * t + c0;
}

class LanJitterBuffer {
  constructor(rate) {
    this.rate = rate;
    this.cap = Math.floor(rate * 0.8);
    this.crossfade = Math.round(rate * 0.005);
    this.left = new Float32Array(this.cap);
    this.right = new Float32Array(this.cap);
    this.toleranceMs = 15;
    this.gain = 1;
    this.droppedFrames = 0;
    this.underruns = 0;
    this.hardResyncCount = 0;
    this.clear();
  }

  clear() {
    this.read = 0;
    this.write = 0;
    this.available = 0;
    this.seq = null;
    this.epoch = null;
    this.prevL = 0;
    this.prevR = 0;
    this.histL = 0;
    this.histR = 0;
    this.waitForFrame();
  }

  waitForFrame() {
    this.started = false;
    this.headSec = null;
    this.phase = 0;
    this.fadeLeft = 0;
    this.driftMs = 0;
    this.speed = 1;
    this.smoothedSpeed = 1;
    this.state = "BUFFERING";
  }

  discard(n) {
    const actual = Math.min(n, this.available);
    if (actual > 0) {
      let last = this.read + actual - 1;
      if (last >= this.cap) last %= this.cap;
      this.histL = this.left[last];
      this.histR = this.right[last];
    }
    this.read = (this.read + actual) % this.cap;
    this.available -= actual;
    this.headSec += actual / this.rate;
  }

  pushFrame(pcm, targetSec, epoch, seq, discontinuous) {
    const samples = pcm.length / 2;
    if (!Number.isInteger(samples) || samples < 1 || samples > 960 || !Number.isFinite(targetSec)) return;
    if (this.epoch !== null && epoch < this.epoch) return;
    if (this.epoch !== epoch) this.clear();
    const step = this.seq === null ? 1 : (seq - this.seq) >>> 0;
    if (step === 0 || step > 0x7fffffff) return;
    let gap = 0;
    if (step > 1) {
      this.droppedFrames += step - 1;
      // 同代次短缺口（<= 8 帧 / 40ms）保留已排队有效音频，在缺口处补静音。长中断才清队重锚。
      if (step <= 8 && this.available > 0) gap = (step - 1) * samples;
      else this.clear();
    } else if (discontinuous) {
      this.clear();
    }
    this.epoch = epoch;
    this.seq = seq;
    if (!this.available || this.headSec === null) {
      if (this.started && this.headSec !== null && Math.abs(targetSec - this.headSec) > 0.1) this.waitForFrame();
      this.headSec = targetSec;
      this.phase = 0;
    } else {
      const delta = targetSec - (this.headSec + (this.available + gap) / this.rate);
      if (Math.abs(delta) > 0.5) {
        this.read = this.write;
        this.available = gap = 0;
        this.waitForFrame();
        this.headSec = targetSec;
      } else if (Math.abs(delta) > 0.0005) {
        this.headSec += delta * 0.3;
      }
    }
    const overflow = this.available + gap + samples - this.cap;
    if (overflow > 0) {
      this.discard(overflow);
      this.droppedFrames += Math.ceil(overflow / 240);
    }
    for (let i = -gap; i < samples; i++) {
      this.left[this.write] = i < 0 ? 0 : pcm[i * 2] / 32768;
      this.right[this.write] = i < 0 ? 0 : pcm[i * 2 + 1] / 32768;
      if (++this.write === this.cap) this.write = 0;
    }
    this.available += samples + gap;
  }

  underrun() {
    if (this.started) this.underruns++;
    this.prevL = this.prevR = 0;
    this.histL = this.histR = 0;
    this.waitForFrame();
  }

  render(outL, outR, nowSec) {
    const count = outL.length;
    outL.fill(0);
    outR.fill(0);
    if (!this.available || this.headSec === null) {
      this.underrun();
      return;
    }

    let start = 0;
    let drift = (nowSec - this.headSec) * 1000;
    if (!this.started) {
      if (drift < -2000) {
        this.clear();
        return;
      }
      start = Math.max(0, Math.round(-drift * this.rate / 1000));
      if (start >= count) return;
      drift += start * 1000 / this.rate;
      this.started = true;
    }
    this.state = "SYNCED";
    this.driftMs = drift;
    let targetSpeed = 1;
    const abs = Math.abs(drift);
    const deadband = Math.min(0.5, this.toleranceMs * 0.05);
    if (abs > this.toleranceMs) {
      this.hardResyncCount++;
      this.state = "RESYNCING";
      this.fadeLeft = this.crossfade;
      this.smoothedSpeed = 1;
      this.speed = 1;
      if (drift < 0) {
        this.started = false;
        return;
      }
      const skip = Math.min(this.available, Math.round(drift * this.rate / 1000));
      this.discard(skip);
      this.droppedFrames += Math.ceil(skip / 240);
    } else {
      if (abs > deadband) {
        const excess = abs - deadband;
        const delta = Math.min(0.001, Math.max(0.00005, excess * 0.0003));
        targetSpeed += drift > 0 ? delta : -delta;
      }
      this.smoothedSpeed += (targetSpeed - this.smoothedSpeed) * 0.2;
      this.speed = this.smoothedSpeed;
    }

    for (let i = start; i < count; i++) {
      if (!this.available) {
        this.underrun();
        break;
      }
      const idx = this.read;
      let l = this.left[idx];
      let r = this.right[idx];
      if (this.phase !== 0 && this.available >= 3) {
        const i2 = idx + 1 === this.cap ? 0 : idx + 1;
        const i3 = i2 + 1 === this.cap ? 0 : i2 + 1;
        l = Math.max(-1, Math.min(1, hermite(this.histL, l, this.left[i2], this.left[i3], this.phase)));
        r = Math.max(-1, Math.min(1, hermite(this.histR, r, this.right[i2], this.right[i3], this.phase)));
      } else if (this.phase !== 0 && this.available === 2) {
        const next = idx + 1 === this.cap ? 0 : idx + 1;
        l += (this.left[next] - l) * this.phase;
        r += (this.right[next] - r) * this.phase;
      }
      l *= this.gain;
      r *= this.gain;
      if (this.fadeLeft > 0) {
        const a = 1 - this.fadeLeft-- / this.crossfade;
        l = this.prevL + (l - this.prevL) * a;
        r = this.prevR + (r - this.prevR) * a;
      }
      outL[i] = this.prevL = l;
      outR[i] = this.prevR = r;
      this.phase += this.speed;
      const advance = Math.floor(this.phase);
      if (advance > 0) {
        this.discard(advance);
        this.phase -= advance;
      }
    }
  }

  metrics() {
    return {
      type: "metrics",
      syncState: this.state,
      driftMs: this.driftMs,
      bufferFillMs: Math.floor(this.available * 1000 / this.rate),
      droppedFrames: this.droppedFrames,
      underruns: this.underruns,
      hardResyncCount: this.hardResyncCount,
    };
  }
}

class LanPlaybackProcessor extends AudioWorkletProcessor {
  constructor() {
    super();
    this.buffer = new LanJitterBuffer(sampleRate);
    this.lastReportSec = 0;
    this.port.onmessage = ({ data }) => {
      if (data?.type === "clear") {
        this.buffer.clear();
      } else if (data?.type === "config") {
        this.buffer.toleranceMs = Math.max(5, Math.min(50, data.driftToleranceMs));
        this.buffer.gain = data.muted ? 0 : Math.max(0, Math.min(1, data.volume));
      } else if (data?.type === "frame" && data.buffer) {
        this.buffer.pushFrame(new Int16Array(data.buffer), data.targetAudioTimeSec,
          data.epoch, data.seq, data.discontinuous);
      }
    };
  }

  process(_inputs, outputs) {
    const [left, right] = outputs[0];
    if (left && right) this.buffer.render(left, right, currentTime);
    if (currentTime - this.lastReportSec >= 0.25) {
      this.lastReportSec = currentTime;
      this.port.postMessage(this.buffer.metrics());
    }
    return true;
  }
}

registerProcessor("lan-playback-processor", LanPlaybackProcessor);
